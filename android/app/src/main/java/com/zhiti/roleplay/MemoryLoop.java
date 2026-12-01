package com.zhiti.roleplay;

import java.util.ArrayList;
import java.util.List;

/**
 * The memory axis for role-play: a rolling summary plus a handful of durable
 * facts, distilled by the model itself every few exchanges.
 *
 * <p>Why a rolling summary instead of a vector store: the window is 24
 * messages, so the only thing that has to survive is "what happened and what
 * was promised". One paragraph plus three facts fits in 200 tokens, and a
 * 200-token tail is cheap enough to send every turn.</p>
 */
final class MemoryLoop {

    /** How many new messages pile up before we ask for a new summary. */
    private static final int STEP = 8;

    /** 事实注入的三层预算（字）。长期是骨架，本次是这一局的进展，临时只在最近。 */
    private static final int MAX_TOTAL = 320;
    private static final int CAP_LONG = 150;
    private static final int CAP_SESSION = 120;
    private static final int CAP_SHORT = 60;
    private static final int MAX_LONG = 6;
    private static final int MAX_SESSION = 6;
    private static final int MAX_SHORT = 2;
    /** 单条事实超过这个长度就截断：一条长事实不该吃掉整层预算。 */
    private static final int FACT_LIMIT = 40;
    /** 临时事实超过这么多条消息就算过期，不再注入。 */
    private static final int SHORT_TTL = 10;

    private MemoryLoop() {
    }

    /** Hidden tail injected after the character card, every turn. */
    /** 卡片（或开场设定）里已经有的字段，不要再从记忆里重复一遍。 */
    private static boolean cardLevel(String attr) {
        String a = attr.replace("Anna", "").replace("anna", "").trim();
        // 「Anna偏好」「Anna的状态」这种拿名字当属性名的旧数据，别再喂给模型
        if (attr.matches("^[A-Za-z]{2,}[ \\u4e00-\\u9fff].*")) {
            return true;
        }
        return a.contains("称呼") || a.contains("身份") || a.contains("名字") || a.contains("姓名")
                || a.equals("品种") || a.contains("性别") || a.contains("特长")
                || a.contains("爱好") || a.contains("装扮") || a.contains("外貌");
    }

    static String block(Store.Conversation conversation) {
        if (conversation == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        String summary = conversation.summary == null ? "" : conversation.summary.trim();
        if (!summary.isEmpty()) {
            builder.append("【前情】\n").append(clip(summary, 360)).append('\n');
        }
        // 找出这一局的主演名字：用名字当属性名的旧事实，一律不再喂给模型
        String who = "";
        if (conversation.characterId != null && !conversation.characterId.isEmpty()) {
            CharacterCard star = CharacterStore.get(conversation.characterId);
            if (star != null && star.name != null) {
                who = star.name.trim();
            }
        }
        // 事实按 durability 分三层：长期（骨架）/ 本次（这一局）/ 临时（此刻）
        List<Store.Fact> longs = new ArrayList<>();
        List<Store.Fact> sessions = new ArrayList<>();
        List<Store.Fact> shorts = new ArrayList<>();
        int size = conversation.messages == null ? 0 : conversation.messages.size();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        java.util.List<String> values = new java.util.ArrayList<String>();
        for (Store.Fact fact : Store.liveFacts(conversation)) {
            String attr = fact.attr == null ? "" : fact.attr.trim();
            String value = fact.value == null ? "" : fact.value.trim();
            if (attr.isEmpty() && value.isEmpty()) {
                continue;
            }
            // 卡片上已经有的（名字、品种、称呼…）不再重复进提示词
            if (cardLevel(attr)) {
                continue;
            }
            if (!who.isEmpty() && attr.toLowerCase(java.util.Locale.ROOT)
                    .startsWith(who.toLowerCase(java.util.Locale.ROOT))) {
                continue;
            }
            // 同一条信息只留一条：先按属性去重，再按值去重
            String key = attr.replace("Anna", "").replace("anna", "").trim();
            if (!key.isEmpty() && !seen.add("a:" + key)) {
                continue;
            }
            String norm = value.replaceAll("[\\s，。、,.！？!?]", "");
            if (!norm.isEmpty()) {
                boolean dup = false;
                for (String had : values) {
                    if (had.contains(norm) || norm.contains(had)) {
                        dup = true;
                        break;
                    }
                }
                if (dup) {
                    continue;
                }
                values.add(norm);
            }
            String tier = tierOf(attr, fact.stability);
            if (Store.DUR_LONG.equals(tier)) {
                longs.add(fact);
            } else if (Store.DUR_SHORT.equals(tier)) {
                // 临时事实过了十来条消息就不再算「此刻」
                if (fact.msgIndex >= 0 && size - fact.msgIndex > SHORT_TTL) {
                    continue;
                }
                shorts.add(fact);
            } else {
                sessions.add(fact);
            }
        }
        // 长期按属性优先级（关系/约定/承诺…在前）；本次与临时按新到旧
        longs.sort((a, b) -> Integer.compare(priority(a.attr), priority(b.attr)));
        sessions.sort((a, b) -> Integer.compare(b.msgIndex, a.msgIndex));
        shorts.sort((a, b) -> Integer.compare(b.msgIndex, a.msgIndex));

        StringBuilder facts = new StringBuilder();
        // 只有真的分成两层以上才加小标题，否则白占 token
        int tiers = (longs.isEmpty() ? 0 : 1) + (sessions.isEmpty() ? 0 : 1) + (shorts.isEmpty() ? 0 : 1);
        boolean label = tiers > 1;
        int used = appendTier(facts, longs, MAX_LONG, CAP_LONG, 0, label ? "（长期）" : "");
        used += appendTier(facts, sessions, MAX_SESSION, CAP_SESSION, used, label ? "（这一局）" : "");
        appendTier(facts, shorts, MAX_SHORT, CAP_SHORT, used, label ? "（此刻）" : "");
        if (facts.length() > 0) {
            builder.append("【她记着的】\n").append(facts);
        }
        return builder.toString();
    }

    /** 拼一层事实，返回这层用掉的字数。cap 是本层的上限，total 是前面各层已用。 */
    private static int appendTier(StringBuilder out, List<Store.Fact> facts, int max, int cap,
                                  int total, String header) {
        if (facts == null || facts.isEmpty()) {
            return 0;
        }
        int used = 0;
        int count = 0;
        boolean headed = false;
        for (Store.Fact fact : facts) {
            if (count >= max || used >= cap || total + used >= MAX_TOTAL) {
                break;
            }
            String attr = fact.attr == null ? "" : fact.attr.trim();
            String value = fact.value == null ? "" : fact.value.trim();
            String line = "- " + (attr.isEmpty() ? "记事" : attr) + "：" + clip(value, FACT_LIMIT);
            if (!headed) {
                if (!header.isEmpty()) {
                    out.append(header).append('\n');
                }
                headed = true;
            }
            out.append(line).append('\n');
            used += line.length() + 1;
            count++;
        }
        return used;
    }

    /** 长期事实的出场顺序：越靠前的越该一直记着。 */
    private static int priority(String attr) {
        String value = attr == null ? "" : attr.trim();
        String[] order = {"关系", "约定", "承诺", "身份", "信物", "称呼", "住所", "边界", "禁忌", "经历"};
        for (int i = 0; i < order.length; i++) {
            if (value.contains(order[i])) {
                return i;
            }
        }
        return order.length;
    }

    /**
     * 模型没明确写层级时，按属性名兜底。
     *
     * <p>为什么这么做：模型经常不写后缀，全落成「本次」；而「住所」「经历」这类本来就会过时，
     * 让它们进长期层等于把旧地址永久钉在提示词里（ace 已经在酒馆三楼住了很久，
     * 长期层还写着「后街合租旧楼」）。真正算骨架的只有身份、关系基调、信物、禁忌、称呼。</p>
     */
    private static String tierOf(String attr, String declared) {
        if (declared != null && !Store.DUR_SESSION.equals(declared)) {
            return declared;
        }
        String value = attr == null ? "" : attr.trim();
        String[] longTerms = {"关系", "身份", "称呼", "禁忌", "信物", "设定", "性格", "真名"};
        for (String key : longTerms) {
            if (value.contains(key)) {
                return Store.DUR_LONG;
            }
        }
        String[] shortTerms = {"此刻", "心情", "位置", "天气", "正在", "当口"};
        for (String key : shortTerms) {
            if (value.contains(key)) {
                return Store.DUR_SHORT;
            }
        }
        // 约定 / 住所 / 边界 / 经历 / 进度：都是会变的，只作为「这一局」注入
        return Store.DUR_SESSION;
    }

    /** 提示词页展示的默认蒸馏指令；也是 maybeDistill 的缺省值。 */
    static String defaultDistill() {
        return "你在整理一段角色扮演对话的记忆，供角色之后回忆。只输出三行，不要别的内容：\n"
                + "摘要：把已有前情和这段新对话合成一段不超过120字的叙述，写发生了什么、关系有什么变化。\n"
                + "事实：0到3条，每条写成「属性=内容」，用中文顿号「、」分隔；只记长期有用的事，比如约定、承诺、发生过的关键事件、她新知道的事。\n"
                + "不要记卡片上已有的东西（名字、品种、性别、年龄、外貌、称呼、性格、擅长的事、禁忌），也不要重复上一轮已经记过的事实。\n"
                + "属性名要写成「关系」「约定」「经历」「信物」这种类别词，不要直接用她的名字当属性名。\n"
                + "每条事实后面可以带一个层级后缀：「（长期）」写不会轻易变的事——关系、约定、承诺、身份、住址、信物、禁忌；"
                + "「（临时）」写只在此刻成立的事——心情、位置、天气、正在做的事；拿不准就不写后缀，按这一局算。\n"
                + "例如：约定=不再独自夜里出门（长期）、此刻=她在生闷气（临时）。\n"
                + "如果这段新对话让旧事实不再成立（搬了家、关系变了、约定被兑现或推翻），"
                + "用同一个属性名写一条新的覆盖它；旧事实不成立又没有新值的，写「属性=作废」。\n"
                + "进度：不超过20字，写故事此刻进行到哪里。\n"
                + "数值：0到2条增减，写成「好感+2、信任-1」这种；没有变化就写「数值：无」。";
    }

    /**
     * Called after a reply lands. Cheap when nothing is due: one integer check.
     */
    static void maybeDistill(String conversationId) {
        maybeDistill(conversationId, null);
    }

    static void maybeDistill(String conversationId, Runnable after) {
        if (conversationId == null || conversationId.isEmpty()) {
            return;
        }
        Store.Conversation conversation = Store.get().current();
        if (conversation == null || !conversationId.equals(conversation.id)) {
            return;
        }
        int fresh = conversation.messages.size() - conversation.summaryCount;
        if (fresh < STEP) {
            return;
        }
        final Store.Conversation target = conversation;
        final int upTo = conversation.messages.size();
        StringBuilder transcript = new StringBuilder();
        for (int i = conversation.summaryCount; i < upTo; i++) {
            Store.Msg message = conversation.messages.get(i);
            String who = "assistant".equals(message.role) ? "她" : "我";
            transcript.append(who).append("：").append(clip(message.content, 220)).append('\n');
            if (transcript.length() > 1800) {
                break;
            }
        }
        String previous = conversation.summary == null ? "" : conversation.summary.trim();

        String system = PromptStore.get(PromptStore.DISTILL);
        if (system == null) {
            // 只有一份默认值，别再抄第二份：抄了两处迟早改一处忘一处
            system = defaultDistill();
        }
        if (!target.story && !"tale".equals(target.kind) && !"bare".equals(target.kind)) {
            system = system + "\n最后另起一行写「副角色：」，只列这段对话里出现过、有名字的其他角色，"
                    + "格式「名字（关系）：不超过30字的设定」，多条用「；」分隔；没有就写「副角色：无」。"
                    + "不要列主角，不要编造没出现过的角色。"
                    + "名字只写这个角色的称呼（「警长」「李警长」），关系放括号里，别把身份写进名字。"
                    + "同一个角色只写一条：只知道称谓就写称谓，后来知道姓了就写「姓+称谓」，不要两条都列。"
                    + knownNames(target);
        }

        // 把已经记着的事实喂回去：不告诉模型旧值长什么样，它就无从「覆盖」，
        // 结果就是旧地址、旧约定一直挂在提示词里（ace 早搬到酒馆三楼，还记着后街旧楼）。
        String existing = existingFacts(target);
        if (!existing.isEmpty()) {
            system = system + "\n已经记着的事实（还没作废）：\n" + existing
                    + "这段新对话如果改变了其中某一条——搬家、关系变化、约定兑现或被推翻——"
                    + "必须用同一个属性名重新写一条，新值会覆盖旧的；"
                    + "如果某条已经不成立又没有新值，就写「属性=作废」。没变化的事实不要重复写。\n";
        }
        String user = (previous.isEmpty() ? "" : "已有前情：" + previous + "\n\n")
                + "这段新对话：\n" + transcript;

        List<Store.Msg> wire = new ArrayList<>();
        wire.add(new Store.Msg("user", user));

        ChatClient client = new ChatClient(true);
        client.send(wire, system, 260, new ChatClient.Stream() {
            @Override
            public void onDelta(String value) {
            }

            @Override
            public void onError(String message) {
            }

            @Override
            public void onDone(String full, double rate) {
                if (full == null) {
                    return;
                }
                String body = full.replace("*", "").replace("#", "");
                String summary = "";
                String facts = "";
                String progress = "";
                String statsLine = "";
                String sideLine = "";
                for (String raw : body.split("\n")) {
                    String line = raw.trim();
                    if (line.isEmpty()) {
                        continue;
                    }
                    if (line.contains("副角色")) {
                        if (sideLine.isEmpty()) {
                            sideLine = label(line, "副角色");
                        }
                        continue;
                    }
                    if (line.contains("进度")) {
                        if (progress.isEmpty()) {
                            progress = label(line, "进度");
                        }
                        continue;
                    }
                    if (line.contains("数值")) {
                        if (statsLine.isEmpty()) {
                            statsLine = label(line, "数值");
                        }
                        continue;
                    }
                    boolean looksFacts = line.contains("=")
                            && (line.contains("、") || line.startsWith("关系") || line.startsWith("身份")
                                    || line.startsWith("偏好") || line.startsWith("事实"));
                    if (looksFacts) {
                        if (facts.isEmpty()) {
                            facts = line;
                        }
                        continue;
                    }
                    if (summary.isEmpty()) {
                        summary = label(line, "摘要");
                    }
                }
                try {
                    App.write(new java.io.File(App.baseDir(), "last_distill.txt"), full);
                } catch (Throwable ignored) {
                }
                if (summary.isEmpty()) {
                    // A failed or empty answer must not swallow the range: leave
                    // summaryCount alone so the next reply retries this stretch.
                    return;
                }
                synchronized (Store.get()) {
                    if (!summary.isEmpty()) {
                        StringBuilder merged = new StringBuilder(summary);
                        if (!progress.isEmpty()) {
                            merged.append("\n（此刻：").append(progress).append("）");
                        }
                        target.summary = merged.toString();
                    }
                    if (!facts.isEmpty()) {
                        for (String piece : facts.split("[、；;\\n]")) {
                            String one = piece.trim();
                            if (one.isEmpty()) {
                                continue;
                            }
                            int cut = one.indexOf('=');
                            if (cut <= 0) {
                                continue;
                            }
                            String attr = one.substring(0, cut).trim();
                            // 模型会把提示里的标签一起抄下来（「事实：称呼」），
                            // 标签进召回就打不中「称呼」这个词了。
                            attr = attr.replaceFirst("^(事实|关系|身份|偏好|约定)\\s*[:：]\\s*", "").trim();
                            String value = one.substring(cut + 1).trim();
                            // 值尾可以带层级后缀：（长期）/（临时）；取走它，别留在正文里
                            String durability = null;
                            int mark = Math.max(value.lastIndexOf('（'), value.lastIndexOf('('));
                            if (mark > 0) {
                                String tail = value.substring(mark).trim();
                                if (tail.length() <= 8) {
                                    if (tail.contains("长期") || tail.contains("永久") || tail.contains("一直")) {
                                        durability = Store.DUR_LONG;
                                    } else if (tail.contains("临时") || tail.contains("此刻")
                                            || tail.contains("一时")) {
                                        durability = Store.DUR_SHORT;
                                    } else if (tail.contains("本次") || tail.contains("这一局")
                                            || tail.contains("本局")) {
                                        durability = Store.DUR_SESSION;
                                    }
                                    if (durability != null) {
                                        value = value.substring(0, mark).trim();
                                    }
                                }
                            }
                            if (attr.isEmpty() || value.isEmpty()) {
                                continue;
                            }
                            // 「某属性=作废」：把这条属性的现有值作废，别再注入
                            if (value.replace("（", "").replace("）", "").trim().equals("作废")) {
                                Store.get().deleteFactFor(target, "story", attr);
                                continue;
                            }
                            Store.get().putFact(target, "story", attr, value,
                                    Math.max(0, target.messages.size() - 1), "", durability);
                        }
                    }
                    if (!statsLine.isEmpty() && !statsLine.contains("无")) {
                        Stats stats = Stats.of(target);
                        stats.applyLine(statsLine);
                        stats.save(target);
                    }
                    if (!sideLine.isEmpty()) {
                        Side.mergeLine(target, sideLine);
                    }
                    target.summaryCount = Math.min(upTo, target.messages.size());
                    Store.get().save();
                }
                if (after != null) {
                    after.run();
                }
            }
        });
    }

    /**
     * 名单里已有的副角色名：让模型沿用旧写法。
     * 这是「同一个警长被写成三条」的根因之一——模型每轮都在重新起名。
     */
    private static String knownNames(Store.Conversation conversation) {
        try {
            Side side = Side.of(conversation);
            if (side == null || side.members.isEmpty()) {
                return "";
            }
            StringBuilder names = new StringBuilder();
            for (Side.Member member : side.members) {
                if (member.name == null || member.name.trim().isEmpty()) {
                    continue;
                }
                if (names.length() > 0) {
                    names.append("、");
                }
                names.append(member.name.trim());
                if (names.length() > 160) {
                    break;
                }
            }
            if (names.length() == 0) {
                return "";
            }
            return "名单里已经有这些角色，提到他们时必须沿用同样的名字：" + names + "。";
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** 还没作废的事实，按写入顺序取最近十条，喂回蒸馏让模型能「覆盖」。 */
    private static String existingFacts(Store.Conversation conversation) {
        StringBuilder out = new StringBuilder();
        if (conversation == null) {
            return "";
        }
        List<Store.Fact> live = Store.liveFacts(conversation);
        int from = Math.max(0, live.size() - 10);
        for (int i = from; i < live.size(); i++) {
            Store.Fact fact = live.get(i);
            String attr = fact.attr == null ? "" : fact.attr.trim();
            String value = fact.value == null ? "" : fact.value.trim();
            if (attr.isEmpty() || value.isEmpty()) {
                continue;
            }
            out.append("- ").append(attr).append('=').append(clip(value, 40)).append('\n');
        }
        return out.toString();
    }

    /** Drops a leading label such as 摘要/事实/进度 and its separator. */
    private static String label(String text, String key) {
        String one = text == null ? "" : text.trim();
        int at = one.indexOf(key);
        if (at >= 0 && at <= 2) {
            one = one.substring(at + key.length()).trim();
        }
        while (!one.isEmpty() && "：:，,、。；;= \n".indexOf(one.charAt(0)) >= 0) {
            one = one.substring(1).trim();
        }
        return one;
    }

    private static String clip(String text, int limit) {
        String one = text == null ? "" : text.replace('\r', ' ').replace('\n', ' ').trim();
        return one.length() <= limit ? one : one.substring(0, limit) + "…";
    }
}
