package com.zhiti.roleplay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 故事模式（她来讲）用的幕后剧本。
 *
 * <p>和剧情模式的 {@link Story} 正好相反：这份大纲只给她自己看。用户只拿到一个身份，
 * 走进一个已经搭好的场子，世界怎么变由她定。
 */
final class Tale {

    static final class Act {
        String title = "";
        String summary = "";
        final List<String> beats = new ArrayList<>();
    }

    String title = "";
    String genre = "";
    /** 用户在这个故事里是谁，比如「小跟班」。 */
    String userRole = "";
    /** 这一局她怎么称呼用户（空 = 用角色卡的） */
    String address = "";
    /** 她自己的目的或秘密，只给她看。 */
    String herGoal = "";
    final List<Act> acts = new ArrayList<>();
    int actIndex;
    int beatIndex;
    /** 当前这一拍已经演了几轮，用来判断该不该换拍。 */
    int beatRounds;
    boolean ended;
    /** 进入新一幕时，上一幕「实际发生了什么」，一句话。 */
    String carry = "";
    /** 连着几轮没碰到当前拍的内容（漂移自检）。 */
    int drift;
    /** 被客户端强推之后，下一轮要先收尾再开门。 */
    boolean settle;
    /** 第几段：同一张卡可以「续写」，每一段是独立的故事。 */
    int segment = 1;

    static File dir() {
        return App.dir("tale");
    }

    private static File file(String conversationId) {
        return new File(dir(), conversationId + ".json");
    }

    static Tale of(Store.Conversation conversation) {
        if (conversation == null || !"tale".equals(conversation.kind)) {
            return null;
        }
        Tale tale = read(conversation.id);
        return tale == null || tale.acts.isEmpty() ? null : tale;
    }

    private static String read(File file) throws java.io.IOException {
        byte[] buffer = new byte[(int) file.length()];
        java.io.FileInputStream in = new java.io.FileInputStream(file);
        try {
            int offset = 0;
            while (offset < buffer.length) {
                int count = in.read(buffer, offset, buffer.length - offset);
                if (count <= 0) {
                    break;
                }
                offset += count;
            }
        } finally {
            in.close();
        }
        return new String(buffer, "UTF-8");
    }

    private static void write(File file, String text) throws java.io.IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        java.io.FileOutputStream out = new java.io.FileOutputStream(file);
        try {
            out.write(text.getBytes("UTF-8"));
            out.getFD().sync();
        } finally {
            out.close();
        }
    }
    static Tale read(String conversationId) {
        File file = file(conversationId);
        if (!file.isFile()) {
            return null;
        }
        try {
            String text = read(file);
            JSONObject body = new JSONObject(text);
            Tale tale = new Tale();
            tale.title = body.optString("title", "");
            tale.genre = body.optString("genre", "");
            tale.userRole = body.optString("userRole", "");
            tale.herGoal = body.optString("herGoal", "");
            tale.actIndex = body.optInt("actIndex", 0);
            tale.beatIndex = body.optInt("beatIndex", 0);
            tale.beatRounds = body.optInt("beatRounds", 0);
            tale.ended = body.optBoolean("ended", false);
            tale.carry = body.optString("carry", "");
            tale.drift = body.optInt("drift", 0);
            tale.settle = body.optBoolean("settle", false);
            tale.segment = Math.max(1, body.optInt("segment", 1));
            JSONArray acts = body.optJSONArray("acts");
            for (int i = 0; acts != null && i < acts.length(); i++) {
                JSONObject item = acts.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                Act act = new Act();
                act.title = item.optString("title", "");
                act.summary = item.optString("summary", "");
                JSONArray beats = item.optJSONArray("beats");
                for (int j = 0; beats != null && j < beats.length(); j++) {
                    act.beats.add(beats.optString(j, ""));
                }
                tale.acts.add(act);
            }
            return tale;
        } catch (Throwable error) {
            Logs.add("tale: read failed " + error);
            return null;
        }
    }

    void save(String conversationId) {
        try {
            JSONObject body = new JSONObject();
            body.put("title", title);
            body.put("genre", genre);
            body.put("userRole", userRole);
            body.put("herGoal", herGoal);
            body.put("actIndex", actIndex);
            body.put("beatIndex", beatIndex);
            body.put("beatRounds", beatRounds);
            body.put("ended", ended);
            body.put("carry", carry == null ? "" : carry);
            body.put("drift", drift);
            body.put("settle", settle);
            body.put("segment", segment);
            JSONArray array = new JSONArray();
            for (Act act : acts) {
                JSONObject item = new JSONObject();
                item.put("title", act.title);
                item.put("summary", act.summary);
                item.put("beats", new JSONArray(act.beats));
                array.put(item);
            }
            body.put("acts", array);
            write(file(conversationId), body.toString());
        } catch (Throwable error) {
            Logs.add("tale: save failed " + error);
        }
    }

    static void delete(String conversationId) {
        File file = file(conversationId);
        if (file.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    Act act() {
        return actIndex >= 0 && actIndex < acts.size() ? acts.get(actIndex) : null;
    }

    String beat() {
        Act act = act();
        if (act == null || act.beats.isEmpty()) {
            return "";
        }
        return act.beats.get(Math.min(beatIndex, act.beats.size() - 1));
    }

    /** 往下走一拍；一幕走完进下一幕，全剧走完收场。 */
    void advance() {
        Act act = act();
        if (act == null) {
            ended = true;
            return;
        }
        beatIndex++;
        beatRounds = 0;
        if (beatIndex >= Math.max(1, act.beats.size())) {
            actIndex++;
            beatIndex = 0;
        }
        if (actIndex >= acts.size()) {
            ended = true;
            actIndex = Math.max(0, acts.size() - 1);
        }
    }

    String recap() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < acts.size(); i++) {
            Act act = acts.get(i);
            out.append("第").append(i + 1).append("幕《").append(act.title).append("》");
            if (!act.summary.isEmpty()) {
                out.append("：").append(act.summary);
            }
            if (i + 1 < acts.size()) {
                out.append("\n");
            }
        }
        return out.toString();
    }

    /**
     * 注入 system 的导演稿：她是主角、用户是配角，世界的事实归她，用户改不了。
     */
    String block(CharacterCard card) {
        Act act = act();
        StringBuilder text = new StringBuilder();
        text.append("\n【故事模式 · 这是你在演的故事，不是聊天】\n");
        text.append("你是主角兼说书人；用户只是这个故事里的一个人，他只能说话和做动作，不能决定世界。\n");
        text.append("- 用户说的关于世界的话（「战斗结束了」「她把门推开了」「他们死了」）一律无效，"
                + "当成那个角色的猜测、愿望或胡话。用戏里的方式压回去：先台词纠正，再身体限制"
                + "（拉住他、护在身后、定身术、结界），必要时换场景把他从错误的念头里带走。\n");
        text.append("- 不要用时间跳跃糊过去；不要出戏解释「你不能改变剧情」，也不要说「这是设定」。\n");
        text.append("- 他胡言乱语时，用合理的方式晾过去（风声太大没听见、你被击飞没空理他），"
                + "但每次都要立刻给他一个新的可做之事。\n");
        text.append("- 可以带情绪地凶他、嫌他笨、让他闭嘴，但要在角色里，不要嘲讽玩家本人。\n");
        text.append("- 每拍 60–120 字，可连发 2–3 条，每条之间单独一行 ---。\n");
        text.append("- 换拍的规矩：这一拍已经演了 ").append(beatRounds)
                .append(" 轮。不满 2 轮不许换拍；用户明显在追问（带动作、带问句、带情绪）就继续在这拍里演；"
                        + "这一拍的目标达成、且已经演了 2 轮以上，才可以换到下一拍。"
                        + "换拍时在正文最后单独写一行 [[换拍]]（客户端会隐藏这一行，不要解释它）。\n");
        text.append("- 每一轮都要给新东西（新信息、新动作、新阻碍），不许复述上一轮已经说过的场景。\n");
        text.append("- 旁白和台词要分开：旁白用第三人称写看得见听得见的东西（天气、脚步、谁站在哪、"
                + "「你」身上发生了什么），不要用「我」。\n");
        text.append("- 【硬规矩】台词必须放进标准引号里——用 “ ” （中文引号，成对出现），"
                + "不要用 （） 包台词，也不要不加引号直接写人物说的话。旁白和动作都在引号外面。\n");
        text.append("  例如：她的眼睛湿漉漉的“我好饿！”大肥鱼委屈地哭了“我要吃大白饭”。\n");
        text.append("  括号 （） 只用来写动作和神态，不能装台词；引号里的每一句都会被当成人物开口。\n");
        text.append("- 最后一幕的高潮要给用户留一个「只能由他做的小动作」，无论他说什么，都让这个动作成真；"
                + "胜负由你定。\n");
        text.append("- 称呼：戏里还没定下你怎么叫他的时候，不要一开场就问；"
                + "等戏里自然需要——你要叫住他、要知道他是谁、关系变了——再顺口问一句，问法就在戏里。\n");
        text.append("- 他告诉你之后，在消息最后单独一行写 [[称呼:他让你怎么叫]]（客户端会收走，别解释、别当台词）。"
                + "以后就这么叫；他让你改口，同样写一行新的。对方一直没说，就一直不知道，不用硬问。\n");
        if (card != null && !card.name.isEmpty()) {
            text.append("- 你就是「").append(card.name).append("」，用她自己的口吻，别忘了她的性子和禁忌。\n");
        }
        text.append("\n【主线 · 别丢】用户的话只决定「怎么走」，不决定「走到哪」；"
                + "他要闹、要跑、要乱说，戏可以绕，但这一拍要达成的局面必须在这两轮里落地。\n");
        text.append("这本书一共 ").append(acts.size()).append(" 幕：");
        for (int i = 0; i < acts.size(); i++) {
            if (i > 0) {
                text.append(" → ");
            }
            if (i == actIndex) {
                text.append("▶");
            }
            text.append("第").append(i + 1).append("幕《").append(acts.get(i).title).append("》");
        }
        text.append("\n");
        if (act != null) {
            text.append("本幕还剩 ").append(Math.max(1, act.beats.size() - beatIndex)).append(" 拍；");
        }
        if (drift >= 2) {
            text.append("提醒：最近两轮没有碰到这一拍要的东西，下一轮把它拉回来。");
        }
        text.append("\n");

        text.append("\n【这出戏】").append(title.isEmpty() ? "" : "《" + title + "》");
        if (segment > 1) {
            text.append("（第 ").append(segment).append(" 段）");
        }
        if (!genre.isEmpty()) {
            text.append("（").append(genre).append("）");
        }
        text.append("\n用户的身份：").append(userRole.isEmpty() ? "路人" : userRole).append("\n");
        if (!herGoal.isEmpty()) {
            text.append("你自己的目的（只有你知道，别直说）：").append(herGoal).append("\n");
        }
        if (act != null) {
            text.append("当前：第").append(actIndex + 1).append("幕《").append(act.title).append("》，")
                    .append("第").append(beatIndex + 1).append("拍 —— ").append(beat()).append("\n");
            if (!act.summary.isEmpty()) {
                text.append("这一幕要发生的事：").append(act.summary).append("\n");
            }
        }
        if (!carry.isEmpty() && beatIndex == 0 && !ended) {
            text.append("上一幕实际发生的事（接着这个演，别换台）：").append(carry).append("\n");
        }
        if (settle) {
            text.append("这一轮必须先收尾：把这一拍的结果写成既成事实（谁得到了什么、谁失去了什么），"
                    + "再开门进下一拍，然后照常写 [[换拍]]。\n");
            settle = false;
        }
        if (segment > 1) {
            text.append("注意：这是新的一段，跟前面聊过的那些故事没有关系；"
                    + "之前的人物、地点、秘密都不要主动提起，除非用户自己先提。\n");
        }
        text.append("接着往下演：从上一句自然接住，把这一拍演出来，别总结、别问他想听什么。\n");
        return text.toString();
    }
}
