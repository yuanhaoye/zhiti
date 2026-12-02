package com.zhiti.roleplay;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 副角色的「判断器」：这一轮该不该让某个配角接一句话。
 *
 * <p>为什么需要它：主角的 system 里虽然写了「需要时可以用【名字】开口」，
 * 但模型几乎永远只演主角——它更愿意把配角写进旁白里。所以每轮结束后
 * 单独问一次很便宜的小模型：这一轮话头轮到谁了？不轮到就什么都不做。</p>
 *
 * <p>代价控制：只在有副角色、普通模式、且这一轮「沾到」某个副角色
 * （用户点名 / 主演提到 / 距上次配角发言 ≥3 轮）时才问；输出限 80 token。</p>
 */
final class SideTalk {

    /** 上次配角开口时的用户回合数，用来做低频兜底。 */
    private static String lastConv = "";
    private static int lastTurn = -99;
    private static volatile boolean busy;

    private SideTalk() {
    }

    /**
     * 判断并（可能）补一句。done 在 UI 线程回调；不需要接话时回调 null。
     */
    static void maybe(final Store.Conversation conversation, final String reply,
                      final java.util.function.Consumer<Store.Msg> done) {
        if (conversation == null || reply == null || reply.trim().isEmpty()) {
            done.accept(null);
            return;
        }
        Side side = Side.of(conversation);
        if (side == null || busy) {
            done.accept(null);
            return;
        }
        final String player = PlayerRole.callName(conversation);
        final List<Side.Member> cast = new ArrayList<>();
        for (Side.Member member : side.members) {
            if (member == null || member.archived || member.name == null
                    || member.name.trim().isEmpty()) {
                continue;
            }
            // 玩家自己扮演的人不该由模型替他说话
            if (player != null && !player.isEmpty() && player.equals(member.name.trim())) {
                continue;
            }
            cast.add(member);
        }
        if (cast.isEmpty()) {
            done.accept(null);
            return;
        }
        final String userText = lastUser(conversation);
        if (userText.isEmpty()) {
            done.accept(null);
            return;
        }
        if (!worth(conversation, cast, userText, reply)) {
            done.accept(null);
            return;
        }
        busy = true;

        StringBuilder head = new StringBuilder();
        head.append("你在给一场文字角色扮演做「这句该谁接」的路由判断。\n");
        head.append("主演：").append(star(conversation)).append("\n");
        head.append("玩家扮演：").append(player).append("（不要替他/她说话）\n");
        head.append("在场的配角：\n");
        for (Side.Member member : cast) {
            head.append("- ").append(member.name);
            if (member.relation != null && !member.relation.trim().isEmpty()) {
                head.append("（").append(member.relation.trim()).append("）");
            }
            if (member.brief != null && !member.brief.trim().isEmpty()) {
                head.append("：").append(clip(member.brief.trim(), 60));
            }
            head.append('\n');
        }
        head.append("任务：判断玩家这一句是在对谁说，并让那个人接一句。\n");
        head.append("规则：\n");
        head.append("1. 玩家点名、或明显是在问某个配角的（「光头，你说话啊」「警长，你怎么看」），就由他/她接。\n");
        head.append("2. 玩家说的是主角（点名主演、或没点名、或只是叙述），写「不接」——主演已经回过了。\n");
        head.append("3. 被点名的人不在名单里也可以接：只要上下文能看出他是谁；看不出是谁就写「不接」。\n");
        head.append("4. 接的时候只写一句台词或一个动作，不超过 50 字，符合这个人物的身份和说话方式，不要重复主演刚说过的内容。\n");
        head.append("只输出一行，二选一：\n");
        head.append("不接\n");
        head.append("名字｜台词\n");
        head.append("例子：玩家说「（看向门口）光头，你刚才说的话警长也听见了」→ 光头｜我、我什么都没说，警长您别听她瞎讲。\n");
        head.append("例子：玩家说「coco，你说话啊」而 coco 是主演 → 不接\n");
        head.append("例子：玩家说「今天真累」→ 不接\n");

        StringBuilder scene = new StringBuilder();
        scene.append("最近几轮：\n");
        List<Store.Msg> msgs = conversation.messages;
        int from = Math.max(0, msgs.size() - 6);
        for (int i = from; i < msgs.size(); i++) {
            Store.Msg msg = msgs.get(i);
            if (msg == null || msg.content == null || msg.content.trim().isEmpty()) {
                continue;
            }
            String who = "user".equals(msg.role)
                    ? "玩家"
                    : (msg.speaker == null || msg.speaker.isEmpty() ? star(conversation) : msg.speaker);
            scene.append(who).append("：").append(clip(msg.content.trim(), 120)).append('\n');
        }
        scene.append("\n这一轮玩家说：").append(clip(userText, 160)).append('\n');
        scene.append("主演刚回：").append(clip(reply.trim(), 200)).append('\n');
        scene.append("要不要让配角接一句？");

        ChatClient client = new ChatClient(true);
        client.send(java.util.Collections.singletonList(
                        new Store.Msg("user", scene.toString(), 0)),
                head.toString(), 80, new ChatClient.Stream() {
                    @Override
                    public void onDelta(String value) {
                    }

                    @Override
                    public void onDone(String full, double rate) {
                        busy = false;
                        Store.Msg extra = parse(full, cast, userText, conversation);
                        Logs.add("sidetalk: " + (full == null ? "" : full.trim())
                                + " -> " + (extra == null ? "none" : extra.speaker));
                        if (extra != null) {
                            lastConv = conversation.id;
                            lastTurn = turns(conversation);
                        }
                        done.accept(extra);
                    }

                    @Override
                    public void onError(String message) {
                        busy = false;
                        done.accept(null);
                    }
                });
    }

    /** 这一轮值不值得问一次：沾到副角色、玩家说的是短句，或距上次配角开口已 3 轮。 */
    private static boolean worth(Store.Conversation conversation, List<Side.Member> cast,
                                 String userText, String reply) {
        for (Side.Member member : cast) {
            String name = member.name == null ? "" : member.name.trim();
            if (name.isEmpty()) {
                continue;
            }
            if (userText.contains(name) || reply.contains(name)) {
                return true;
            }
            for (String alias : member.aliases) {
                if (alias != null && alias.trim().length() >= 2
                        && (userText.contains(alias.trim()) || reply.contains(alias.trim()))) {
                    return true;
                }
            }
        }
        // 短句多半是在对话里点名/追问：交给判断器看，别漏掉名单外刚出场的人
        if (userText.trim().length() <= 40) {
            return true;
        }
        return conversation.id != null && conversation.id.equals(lastConv)
                && turns(conversation) - lastTurn >= 3;
    }

    /** 解析「名字｜台词」；名字必须在名单里，或至少在玩家这一轮里出现过。 */
    private static Store.Msg parse(String raw, List<Side.Member> cast, String userText,
                                   Store.Conversation conversation) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty() || value.startsWith("不接") || value.contains("不接")) {
            return null;
        }
        int bar = value.indexOf('｜');
        if (bar < 0) {
            bar = value.indexOf('|');
        }
        if (bar <= 0) {
            return null;
        }
        String name = value.substring(0, bar).trim();
        String line = value.substring(bar + 1).trim();
        // 模型可能带「接｜名字｜台词」
        if (name.startsWith("接")) {
            name = name.substring(1).trim();
            int again = line.indexOf('｜');
            if (again < 0) {
                again = line.indexOf('|');
            }
            if (again > 0) {
                name = line.substring(0, again).trim();
                line = line.substring(again + 1).trim();
            }
        }
        name = name.replaceAll("^[【\\[（(]+|[】\\]）)]+$", "").trim();
        if (line.startsWith("【") || line.startsWith("[")) {
            int close = Math.max(line.indexOf('】'), line.indexOf(']'));
            if (close > 0) {
                line = line.substring(close + 1).trim();
            }
        }
        if (name.isEmpty() || name.length() > 12 || line.isEmpty()) {
            return null;
        }
        // 主演已经在上面说完了，不要再以主演的名字补一条
        String own = star(conversation);
        if (own != null && !own.isEmpty() && own.equals(name)) {
            return null;
        }
        boolean known = false;
        for (Side.Member member : cast) {
            if (member.name != null && name.equals(member.name.trim())) {
                known = true;
                break;
            }
            for (String alias : member.aliases) {
                if (alias != null && name.equals(alias.trim())) {
                    name = member.name == null ? name : member.name.trim();
                    known = true;
                    break;
                }
            }
            if (known) {
                break;
            }
        }
        if (!known && !userText.contains(name)) {
            return null;
        }
        if (line.length() > 120) {
            line = line.substring(0, 120) + "…";
        }
        return new Store.Msg("assistant", line, 0, name);
    }

    private static String lastUser(Store.Conversation conversation) {
        if (conversation == null || conversation.messages == null) {
            return "";
        }
        for (int i = conversation.messages.size() - 1; i >= 0; i--) {
            Store.Msg msg = conversation.messages.get(i);
            if (msg != null && "user".equals(msg.role) && msg.content != null) {
                return msg.content.trim();
            }
        }
        return "";
    }

    private static int turns(Store.Conversation conversation) {
        int count = 0;
        if (conversation != null && conversation.messages != null) {
            for (Store.Msg msg : conversation.messages) {
                if ("user".equals(msg.role)) {
                    count++;
                }
            }
        }
        return count;
    }

    private static String star(Store.Conversation conversation) {
        if (conversation == null || conversation.characterId == null) {
            return "主角";
        }
        CharacterCard card = CharacterStore.get(conversation.characterId);
        return card == null || card.name == null || card.name.trim().isEmpty() ? "主角" : card.name.trim();
    }

    private static String clip(String text, int max) {
        String value = text == null ? "" : text.replace('\n', ' ').trim();
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
