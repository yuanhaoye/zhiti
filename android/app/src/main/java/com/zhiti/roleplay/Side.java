package com.zhiti.roleplay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * 普通模式的副角色：按对话存一份小名单，每轮都塞进 system。
 * 不写进主角色卡，避免同一张卡在不同局里共用一套配角。
 *
 * <p>rp.114：模型每次蒸馏都会自己重新起名，同一个「警长」可能被写成
 * 「警长 / 李警长 / 警长（镇上）」三条。归纳分三层：
 * ① 名字先归一化再比（括号补充说明、空白、称谓、老/小/阿 都不算不同人）；
 * ② 只知道称谓（纯「警长」）的条目当占位，等真名出现时原地升级，不新建；
 * ③ 老数据在读取时自动合并一遍，界面上还能手动合并任意两条。</p>
 */
final class Side {

    static final class Member {
        String name = "";
        String relation = "";
        String brief = "";
        /** 曾经用过的名字：合并/升级后留着，仍然算「被提及」。 */
        final List<String> aliases = new ArrayList<>();
        /** 最近一次被提及时的用户回合数；0 表示旧数据，先给一轮宽限。 */
        int lastMentionTurn;
        boolean archived;
        /** 常驻：永不归档，永远占一个注入位（长按菜单里设）。 */
        boolean pinned;
    }

    final List<Member> members = new ArrayList<>();

    private static final HashMap<String, Side> CACHE = new HashMap<>();

    /** 名单最多记几个曾用名，防止越滚越长。 */
    private static final int ALIAS_LIMIT = 6;

    /** 副角色设定在提示词里的软上限（按最近提及排序后拼接）。 */
    private static final int PROMPT_LIMIT = 1200;

    /** 称谓/头衔：纯称呼，不影响「是不是同一个人」。长的排前面，先删长的。 */
    private static final String[] TITLES = {
            "警长", "警官", "警察", "局长", "所长", "队长", "组长", "校长", "院长", "科长", "处长",
            "部长", "署长", "市长", "县长", "镇长", "村长", "会长", "店长", "船长", "车长", "站长",
            "厂长", "主任", "经理", "董事", "总裁", "老板", "掌柜", "小二", "伙计",
            "先生", "小姐", "女士", "太太", "夫人", "老头", "老太", "大爷", "大妈", "大叔", "阿姨",
            "大人", "殿下", "陛下", "公子", "少爷", "姑娘", "老师", "教授", "博士", "师傅", "师父",
            "师兄", "师姐", "师弟", "师妹", "前辈", "大夫", "医生", "护士", "将军", "大侠",
            "叔", "婶", "爷", "哥", "姐", "弟", "妹", "伯", "婆"
    };

    static Side of(Store.Conversation conversation) {
        if (conversation == null || conversation.id == null
                || conversation.id.isEmpty() || conversation.story
                || "tale".equals(conversation.kind) || "bare".equals(conversation.kind)) {
            return null;
        }
        Side cached = CACHE.get(conversation.id);
        if (cached != null) {
            return cached;
        }
        Side side = read(conversation.id);
        // 老数据里的重名在读取时收一遍，避免用户开一次面板就看见三条同名
        if (side.collapseLocal() > 0) {
            side.save(conversation.id);
        }
        CACHE.put(conversation.id, side);
        return side;
    }

    /** 每轮拼接用；没有活跃副角色就是空串。 */
    static String block(Store.Conversation conversation) {
        Side side = of(conversation);
        if (side == null) {
            return "";
        }
        side.refresh(conversation);
        StringBuilder out = new StringBuilder();
        int used = 0;
        for (Member member : side.activeByRecent()) {
            String line = "- " + member.name
                    + (member.relation == null || member.relation.trim().isEmpty()
                            ? "" : "（" + member.relation.trim() + "）")
                    + "：" + (member.brief == null ? "" : member.brief.trim());
            // 名单不限量；prompt 里留 1200 字软上限，按最近提及排序。
            if (used + line.length() > PROMPT_LIMIT) {
                break;
            }
            if (used == 0) {
                out.append("\n【副角色 · 必须记住】\n");
            }
            out.append(line).append("\n");
            used += line.length() + 1;
        }
        if (out.length() == 0) {
            return "";
        }
        out.append("这些角色已经存在，必须在后续对话里记住：不要改名、不要遗忘、不要和主角混成同一个人。");
        out.append("需要的时候可以由他们开口：单独一行以「【名字】」开头写他/她说了什么，")
                .append("后面接台词或动作；不需要就别硬塞，大多数轮次只有主角在说话。");
        out.append("主角说话不加任何前缀；不要主动替玩家说话。");
        return out.toString();
    }

    /** 这一局里可以「用名字开口」的人：活跃副角色的名字与曾用名。 */
    static java.util.Set<String> names(Store.Conversation conversation) {
        java.util.Set<String> set = new java.util.LinkedHashSet<>();
        Side side = of(conversation);
        if (side == null) {
            return set;
        }
        side.refresh(conversation);
        for (Member member : side.activeByRecent()) {
            if (member.name != null && !member.name.trim().isEmpty()) {
                set.add(member.name.trim());
            }
            for (String alias : member.aliases) {
                if (alias != null && alias.trim().length() >= 2) {
                    set.add(alias.trim());
                }
            }
        }
        return set;
    }

    /** 长按菜单：设/取消常驻。常驻的永不归档，且排在最前面。 */
    static void setPinned(String convId, Member member, boolean pinned) {
        if (convId == null || member == null) {
            return;
        }
        Side side = CACHE.get(convId);
        if (side == null) {
            side = read(convId);
            CACHE.put(convId, side);
        }
        member.pinned = pinned;
        if (pinned) {
            member.archived = false;
        }
        side.save(convId);
    }

    // ---------------------------------------------------------------- 归纳：名字归一化

    /** 名字里的括号：全角/半角/方括号都算补充说明。 */
    private static final String OPEN = "（([【";
    private static final String CLOSE = "）)]】";

    /** 去掉括号里的补充说明、空白和标点，用来比「是不是同一个名字」。 */
    static String clean(String name) {
        String value = name == null ? "" : name;
        value = value.replaceAll("[（(\\[【][^）)\\]】]*[）)\\]】]", "");
        // 括号没闭合的（模型写残的「警长（关系」）从开括号处截断，别当成另一个人
        int cut = firstIndex(value, OPEN);
        if (cut > 0) {
            value = value.substring(0, cut);
        } else if (cut == 0) {
            value = "";
        }
        value = value.replaceAll("[\\s\\u00A0\\u3000]", "");
        value = value.replaceAll("[·•・.,，。、~～\\-—_*'\"「」『』（）()\\[\\]【】]", "");
        return value.trim();
    }

    /** 名字去掉称谓和「老/小/阿」前缀后剩下的部分；纯称谓返回空串。 */
    static String core(String name) {
        String value = clean(name);
        for (String title : TITLES) {
            value = value.replace(title, "");
        }
        value = value.replaceAll("^[老小阿]", "");
        return value.trim();
    }

    /** 名字里出现了哪些称谓；多个称谓连成一个键，用于判断「称谓对得上」。 */
    static String titleKey(String name) {
        String value = clean(name);
        StringBuilder out = new StringBuilder();
        for (String title : TITLES) {
            if (value.contains(title)) {
                out.append(title).append('|');
            }
        }
        return out.toString();
    }

    /**
     * 能不能确认是同一个人。
     * 只认两种：归一化后完全一样；或者「同姓 + 同一个称谓」（李警长 = 李警长）。
     * 「李警长」和「李医生」不算——宁可少合，交给手动合并。
     */
    static boolean samePerson(String a, String b) {
        String left = clean(a);
        String right = clean(b);
        if (left.isEmpty() || right.isEmpty()) {
            return false;
        }
        if (left.equals(right)) {
            return true;
        }
        String coreLeft = core(left);
        String coreRight = core(right);
        if (coreLeft.isEmpty() || coreRight.isEmpty() || !coreLeft.equals(coreRight)) {
            return false;
        }
        String titleLeft = titleKey(left);
        return !titleLeft.isEmpty() && titleLeft.equals(titleKey(right));
    }

    /**
     * 纯称谓（只知道叫「警长」）去找有名有姓的那一个。
     * 名单里同称谓的候选必须唯一，否则宁可不认。
     */
    private static Member uniqueTitleMatch(Side side, String name) {
        String key = titleKey(name);
        if (key.isEmpty()) {
            return null;
        }
        Member named = null;
        for (Member member : side.members) {
            if (member.name == null || !titleKey(member.name).equals(key)) {
                continue;
            }
            if (core(member.name).isEmpty()) {
                continue;
            }
            if (named != null) {
                return null;
            }
            named = member;
        }
        return named;
    }

    /**
     * 宽松一档：核心相同、且不是「同姓但称谓各不相同」（李警长 ≠ 李医生）。
     * 只用在「候选唯一」的场合——老陈 / 陈叔 / 老李 这种名字漂移靠它认回来。
     */
    static boolean looseMatch(String a, String b) {
        String left = clean(a);
        String right = clean(b);
        if (left.isEmpty() || right.isEmpty()) {
            return false;
        }
        if (left.equals(right)) {
            return true;
        }
        String coreLeft = core(left);
        String coreRight = core(right);
        if (coreLeft.isEmpty() || !coreLeft.equals(coreRight)) {
            return false;
        }
        String titleLeft = titleKey(left);
        String titleRight = titleKey(right);
        return titleLeft.isEmpty() || titleRight.isEmpty() || titleLeft.equals(titleRight);
    }

    /** 宽松匹配且名单里只有一个候选时才认。 */
    private static Member uniqueLooseMatch(Side side, String name) {
        return uniqueLooseMatch(side, null, name);
    }

    /** 同上，但跳过 skip 自己（«自己当然像自己»，不排除就永远两个候选）。 */
    private static Member uniqueLooseMatch(Side side, Member skip, String name) {
        Member only = null;
        for (Member member : side.members) {
            if (member == skip || member.name == null || !looseMatch(member.name, name)) {
                continue;
            }
            if (only != null) {
                return null;
            }
            only = member;
        }
        return only;
    }

    /** 提取时按名字找条目：先全等，再同一人，最后在候选唯一时放宽到老陈/陈叔。 */
    private static Member find(Side side, String head) {
        for (Member member : side.members) {
            if (clean(member.name).equals(clean(head))) {
                return member;
            }
        }
        Member fuzzy = null;
        int hits = 0;
        for (Member member : side.members) {
            if (samePerson(member.name, head)) {
                if (fuzzy == null) {
                    fuzzy = member;
                }
                hits++;
            }
        }
        if (hits == 1) {
            return fuzzy;
        }
        if (hits > 1) {
            return null;
        }
        Member title = uniqueTitleMatch(side, head);
        if (title != null) {
            return title;
        }
        return uniqueLooseMatch(side, head);
    }

    /** 记一个曾用名（手动改名、纯称谓升级时用）。 */
    static void addAlias(Member member, String alias) {
        String value = alias == null ? "" : alias.trim();
        if (value.isEmpty() || member.aliases.size() >= ALIAS_LIMIT) {
            return;
        }
        String key = clean(value);
        if (key.isEmpty() || key.equals(clean(member.name))) {
            return;
        }
        for (String had : member.aliases) {
            if (clean(had).equals(key)) {
                return;
            }
        }
        member.aliases.add(value);
    }

    /** 把 from 并进 to（不落盘，由调用方决定）。 */
    private static void fold(Side side, Member from, Member to) {
        if (side == null || from == null || to == null || from == to) {
            return;
        }
        addAlias(to, from.name);
        for (String alias : from.aliases) {
            addAlias(to, alias);
        }
        if (to.relation == null || to.relation.trim().isEmpty()) {
            to.relation = from.relation == null ? "" : from.relation;
        }
        to.brief = combine(to.brief, from.brief);
        to.lastMentionTurn = Math.max(to.lastMentionTurn, from.lastMentionTurn);
        // 「有人在戏里提到他」优先于「归档遗忘」：只要有一条还活跃，合并后就是活跃。
        // 这和 rp.112「同一条归档记录再次被提及也保持归档」不冲突——那条说的是单条记录。
        if (!from.archived) {
            to.archived = false;
        }
        side.members.remove(from);
    }

    private static String combine(String a, String b) {
        String left = a == null ? "" : a.trim();
        String right = b == null ? "" : b.trim();
        if (left.isEmpty()) {
            return limit(right, 220);
        }
        if (right.isEmpty() || left.contains(right)) {
            return limit(left, 220);
        }
        if (right.contains(left)) {
            return limit(right, 220);
        }
        return limit(left + "；" + right, 220);
    }

    private static String limit(String text, int max) {
        String value = text == null ? "" : text;
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    /**
     * 把名单里能确定是同一个人的条目收成一条；返回合并掉的条数。
     * 两轮：先并同名/同姓同称谓，再让纯称谓认领唯一的有名角色。
     */
    int collapseLocal() {
        int merged = 0;
        boolean again = true;
        while (again) {
            again = false;
            for (int i = 0; i < members.size(); i++) {
                for (int j = i + 1; j < members.size(); j++) {
                    if (samePerson(members.get(i).name, members.get(j).name)) {
                        fold(this, members.get(j), members.get(i));
                        merged++;
                        again = true;
                        break;
                    }
                }
                if (again) {
                    break;
                }
            }
        }
        again = true;
        while (again) {
            again = false;
            for (int i = 0; i < members.size(); i++) {
                Member title = members.get(i);
                if (!core(title.name).isEmpty()) {
                    continue;
                }
                Member named = uniqueTitleMatch(this, title.name);
                if (named == null || named == title) {
                    continue;
                }
                fold(this, title, named);
                merged++;
                again = true;
                break;
            }
        }
        // 最后一档：老陈 / 陈叔 这种，双方都只有对方一个候选时才合
        again = true;
        while (again) {
            again = false;
            for (int i = 0; i < members.size(); i++) {
                Member one = members.get(i);
                Member other = uniqueLooseMatch(this, one, one.name);
                if (other == null || other == one) {
                    continue;
                }
                if (uniqueLooseMatch(this, other, other.name) != one) {
                    continue;
                }
                fold(this, other, one);
                merged++;
                again = true;
                break;
            }
        }
        return merged;
    }


    /**
     * 自动合并拿不准、值得让人看一眼的组合：姓氏相同但称谓不同（李警长 / 李医生）。
     * 这类可能真是两个人，所以只提示，不自动动数据。
     */
    static List<Member[]> suspects(Side side) {
        List<Member[]> pairs = new ArrayList<>();
        if (side == null || side.members.size() < 2) {
            return pairs;
        }
        for (int i = 0; i < side.members.size(); i++) {
            for (int j = i + 1; j < side.members.size(); j++) {
                Member left = side.members.get(i);
                Member right = side.members.get(j);
                if (samePerson(left.name, right.name) || looseMatch(left.name, right.name)) {
                    continue;
                }
                String coreLeft = core(left.name);
                if (coreLeft.isEmpty() || !coreLeft.equals(core(right.name))) {
                    continue;
                }
                pairs.add(new Member[]{left, right});
            }
        }
        return pairs;
    }

    /** 手动合并两条：保留 to 的名字，from 的设定并进去。 */
    static void merge(String convId, Member from, Member to) {
        if (convId == null || from == null || to == null || from == to) {
            return;
        }
        Side side = CACHE.get(convId);
        if (side == null) {
            side = read(convId);
            CACHE.put(convId, side);
        }
        if (!side.members.contains(from) || !side.members.contains(to)) {
            return;
        }
        fold(side, from, to);
        side.save(convId);
    }

    // ---------------------------------------------------------------- 当归档

    /** 30 个用户回合未提及就归档；归档不删数据，也不再注入。 */
    private void refresh(Store.Conversation conversation) {
        int turns = userTurns(conversation);
        boolean changed = false;
        for (Member member : members) {
            if (member.archived) {
                continue;
            }
            if (member.lastMentionTurn <= 0) {
                member.lastMentionTurn = turns;
                changed = true;
            }
            int latest = latestMention(conversation, member, turns);
            if (latest > member.lastMentionTurn) {
                member.lastMentionTurn = latest;
                changed = true;
            }
            if (turns - member.lastMentionTurn >= 30 && !member.pinned) {
                member.archived = true;
                changed = true;
            }
        }
        if (changed) {
            save(conversation.id);
        }
    }

    private static int userTurns(Store.Conversation conversation) {
        int turns = 0;
        if (conversation != null && conversation.messages != null) {
            for (Store.Msg message : conversation.messages) {
                if ("user".equals(message.role)) {
                    turns++;
                }
            }
        }
        return turns;
    }

    /** 名字或曾用名出现在正文里，都算这个角色被提到过。 */
    private static int latestMention(Store.Conversation conversation, Member member, int turns) {
        if (member == null || conversation == null || conversation.messages == null) {
            return 0;
        }
        List<String> needles = new ArrayList<>();
        if (member.name != null && !member.name.trim().isEmpty()) {
            needles.add(member.name.trim());
        }
        for (String alias : member.aliases) {
            if (alias != null && alias.trim().length() >= 2) {
                needles.add(alias.trim());
            }
        }
        if (needles.isEmpty()) {
            return 0;
        }
        int latest = 0;
        int turn = 0;
        for (Store.Msg message : conversation.messages) {
            if ("user".equals(message.role)) {
                turn++;
            }
            String content = message.content;
            if (content == null) {
                continue;
            }
            for (String needle : needles) {
                if (content.contains(needle)) {
                    latest = Math.max(latest, turn);
                    break;
                }
            }
        }
        return latest;
    }

    private List<Member> activeByRecent() {
        List<Member> active = new ArrayList<>();
        for (Member member : members) {
            if (!member.archived) {
                active.add(member);
            }
        }
        // 常驻的排最前：1200 字截断时它们永远进得去
        active.sort((a, b) -> {
            if (a.pinned != b.pinned) {
                return a.pinned ? -1 : 1;
            }
            return Integer.compare(b.lastMentionTurn, a.lastMentionTurn);
        });
        return active;
    }

    /** 手动恢复：从当前回合重新计时，30 回合未提及会再次归档。 */
    static void restore(String convId, Member member) {
        if (convId == null || member == null) {
            return;
        }
        Side side = CACHE.get(convId);
        if (side == null) {
            side = read(convId);
            CACHE.put(convId, side);
        }
        member.archived = false;
        member.lastMentionTurn = 0;
        side.save(convId);
    }

    private static Side read(String convId) {
        Side side = new Side();
        try {
            File file = file(convId);
            if (!file.isFile()) {
                return side;
            }
            String text = new String(java.nio.file.Files.readAllBytes(file.toPath()), "UTF-8");
            JSONObject json = new JSONObject(text);
            JSONArray array = json.optJSONArray("members");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject raw = array.optJSONObject(i);
                    if (raw == null) {
                        continue;
                    }
                    Member member = new Member();
                    member.name = raw.optString("name", "");
                    member.relation = raw.optString("relation", "");
                    member.brief = raw.optString("brief", "");
                    member.lastMentionTurn = raw.optInt("lastMentionTurn", 0);
                    member.archived = raw.optBoolean("archived", false);
                    member.pinned = raw.optBoolean("pinned", false);
                    if (member.pinned) {
                        member.archived = false;
                    }
                    JSONArray aliases = raw.optJSONArray("aliases");
                    if (aliases != null) {
                        for (int k = 0; k < aliases.length(); k++) {
                            String alias = aliases.optString(k, "");
                            if (!alias.trim().isEmpty()) {
                                member.aliases.add(alias.trim());
                            }
                        }
                    }
                    if (!member.name.trim().isEmpty()) {
                        side.members.add(member);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return side;
    }

    void save(String convId) {
        if (convId == null || convId.isEmpty()) {
            return;
        }
        try {
            JSONObject json = new JSONObject();
            JSONArray array = new JSONArray();
            for (Member member : members) {
                JSONObject raw = new JSONObject();
                raw.put("name", member.name);
                raw.put("relation", member.relation);
                raw.put("brief", member.brief);
                raw.put("lastMentionTurn", member.lastMentionTurn);
                raw.put("archived", member.archived);
                raw.put("pinned", member.pinned);
                JSONArray aliases = new JSONArray();
                for (String alias : member.aliases) {
                    aliases.put(alias);
                }
                raw.put("aliases", aliases);
                array.put(raw);
            }
            json.put("members", array);
            App.write(file(convId), json.toString());
            CACHE.put(convId, this);
        } catch (Throwable ignored) {
        }
    }

    static void delete(String convId) {
        CACHE.remove(convId);
        try {
            //noinspection ResultOfMethodCallIgnored
            file(convId).delete();
        } catch (Throwable ignored) {
        }
    }

    /** 把蒸馏模型返回的「副角色：A（关系）：设定；B：设定」合并进名单。 */
    static void mergeLine(Store.Conversation conversation, String line) {
        if (conversation == null || conversation.id == null || line == null) {
            return;
        }
        String convId = conversation.id;
        Side side = CACHE.get(convId);
        if (side == null) {
            side = read(convId);
            CACHE.put(convId, side);
        }
        int turns = userTurns(conversation);
        for (String raw : line.split("[；;]")) {
            String one = raw.trim();
            if (one.isEmpty() || "无".equals(one)) {
                continue;
            }
            int colon = colonOutside(one);
            if (colon <= 0) {
                continue;
            }
            String head = one.substring(0, colon).trim();
            String brief = one.substring(colon + 1).trim();
            String relation = "";
            // 全角括号、半角括号、方括号都要能拆开，否则「警长（镇上）」会整条变成名字
            int open = firstIndex(head, OPEN);
            int close = open < 0 ? -1 : firstIndex(head, CLOSE, open + 1);
            if (open >= 0 && close > open) {
                relation = bracketValue(head.substring(open + 1, close));
                head = (head.substring(0, open) + head.substring(close + 1)).trim();
            }
            if (head.isEmpty() || head.length() > 20) {
                continue;
            }
            Member found = find(side, head);
            if (found == null) {
                found = new Member();
                found.name = head;
                found.lastMentionTurn = turns;
                side.members.add(found);
            } else {
                if (!found.archived) {
                    found.lastMentionTurn = Math.max(found.lastMentionTurn, turns);
                }
                // 之前只记了称谓（「警长」），这次带了姓氏：原地升级，并把旧名留作曾用名
                if (core(found.name).isEmpty() && !core(head).isEmpty()) {
                    addAlias(found, found.name);
                    found.name = head;
                }
            }
            if (!relation.isEmpty()) {
                found.relation = relation;
            }
            if (!brief.isEmpty()) {
                found.brief = brief;
            }
        }
        // 这一轮又写进来一条同名的：顺手收掉，别等下次打开面板
        side.collapseLocal();
        side.save(convId);
    }

    /**
     * 第一个「不在括号里」的冒号。
     * 「警长（关系：可求助的执法者）：她曾联系…」如果取第一个冒号，名字就会被切成「警长（关系」。
     */
    private static int colonOutside(String text) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (OPEN.indexOf(ch) >= 0) {
                depth++;
            } else if (CLOSE.indexOf(ch) >= 0) {
                if (depth > 0) {
                    depth--;
                }
            } else if ((ch == '：' || ch == ':') && depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** 括号里的内容：模型有时写成「关系：值」，把标签去掉只留值。 */
    private static String bracketValue(String inner) {
        String value = inner == null ? "" : inner.trim();
        int colon = firstIndex(value, "：:");
        if (colon >= 0) {
            value = value.substring(colon + 1).trim();
        }
        for (String label : new String[]{"关系", "身份", "称呼", "职业"}) {
            if (value.startsWith(label)) {
                value = value.substring(label.length()).trim();
                break;
            }
        }
        return value;
    }

    private static int firstIndex(String text, String chars) {
        return firstIndex(text, chars, 0);
    }

    private static int firstIndex(String text, String chars, int from) {
        for (int i = Math.max(0, from); i < text.length(); i++) {
            if (chars.indexOf(text.charAt(i)) >= 0) {
                return i;
            }
        }
        return -1;
    }

    private static File file(String convId) {
        return new File(App.dir("side"), convId + ".json");
    }
}
