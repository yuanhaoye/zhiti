package com.zhiti.roleplay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 剧情模式的大纲与进度：分章、每章节拍、当前场景。
 *
 * <p>一位话一个文件（files/story/<对话id>.json），删对话时一起删。
 * 章节和节拍是「导演」用来把玩家拉回主线的依据，也是任务条显示的内容。
 */
final class Story {

    static final class Beat {
        int no;
        String text = "";
        boolean done;
    }

    static final class Chapter {
        int no;
        String title = "";
        String summary = "";
        String goal = "";
        String reveal = "";
        final List<Beat> beats = new ArrayList<>();
    }

    /** 这一本要的人：主演是玩家对话的那位，配角由导演代演。 */
    static final class Cast {
        String name = "";
        String role = "";
        String brief = "";
        String cardId = "";
        String species = "";
        String gender = "";
        String talent = "";
        String hobby = "";
        String look = "";
        String persona = "";
        String style = "";
        String address = "你";
        String taboo = "";
    }

    String title = "";
    String tone = "";
    String logline = "";
    /** 这一局她怎么称呼用户（= 玩家的角色名） */
    String address = "";
    /** 玩家的角色：名字 / 身份 / 设定（点单时填，开局后存进 PlayerRole） */
    String playerName = "";
    String playerIdentity = "";
    String playerBrief = "";
    /** 玩家是否也可以替剧中其他人物说话（点单时选）。 */
    boolean playerCast = false;
    /** 这一部戏的世界观：确认后定死，不再改 */
    String world = "";
    final java.util.List<String> rules = new java.util.ArrayList<>();
    /** 本幕开头在 messages 里的下标，用于「退回本幕开头」 */
    int actStart;
    final List<Chapter> chapters = new ArrayList<>();
    final List<Cast> cast = new ArrayList<>();
    /** 1-based 当前章。 */
    int chapter = 1;
    /** 0-based 当前节拍。 */
    int beat;

    private static final java.util.HashMap<String, Story> CACHE = new java.util.HashMap<>();

    // ---------------------------------------------------------------- 读 / 写

    static Story of(Store.Conversation conversation) {
        if (conversation == null || conversation.id == null || !conversation.story) {
            return null;
        }
        Story cached = CACHE.get(conversation.id);
        if (cached != null) {
            return cached;
        }
        Story story = read(conversation.id);
        CACHE.put(conversation.id, story);
        return story;
    }

    static Story read(String convId) {
        if (convId == null || convId.isEmpty()) {
            return null;
        }
        try {
            File file = file(convId);
            if (!file.isFile()) {
                return null;
            }
            String text = new String(java.nio.file.Files.readAllBytes(file.toPath()), "UTF-8");
            JSONObject json = new JSONObject(text);
            Story story = new Story();
            story.title = json.optString("title", "");
            story.tone = json.optString("tone", "");
            story.logline = json.optString("logline", "");
            story.world = json.optString("world", "");
            story.actStart = Math.max(0, json.optInt("actStart", 0));
            story.playerCast = json.optBoolean("playerCast", false);
            story.playerName = json.optString("playerName", "");
            story.playerIdentity = json.optString("playerIdentity", "");
            story.playerBrief = json.optString("playerBrief", "");
            JSONArray worldRules = json.optJSONArray("rules");
            if (worldRules != null) {
                for (int i = 0; i < worldRules.length(); i++) {
                    String rule = worldRules.optString(i, "");
                    if (!rule.isEmpty()) {
                        story.rules.add(rule);
                    }
                }
            }
            story.chapter = Math.max(1, json.optInt("chapter", 1));
            story.beat = Math.max(0, json.optInt("beat", 0));
            JSONArray crew = json.optJSONArray("cast");
            if (crew != null) {
                for (int i = 0; i < crew.length(); i++) {
                    JSONObject raw = crew.optJSONObject(i);
                    if (raw == null) {
                        continue;
                    }
                    Cast member = new Cast();
                    member.name = raw.optString("name", "");
                    member.role = raw.optString("role", "");
                    member.brief = raw.optString("brief", "");
                    member.cardId = raw.optString("cardId", "");
                    member.species = raw.optString("species", "");
                    member.gender = raw.optString("gender", "");
                    member.talent = raw.optString("talent", "");
                    member.hobby = raw.optString("hobby", "");
                    member.look = raw.optString("look", "");
                    member.persona = raw.optString("persona", "");
                    member.style = raw.optString("style", "");
                    member.address = raw.optString("address", "你");
                    member.taboo = raw.optString("taboo", "");
                    if (!member.name.isEmpty()) {
                        story.cast.add(member);
                    }
                }
            }
            JSONArray list = json.optJSONArray("chapters");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject raw = list.getJSONObject(i);
                    Chapter chapter = new Chapter();
                    chapter.no = raw.optInt("no", i + 1);
                    chapter.title = raw.optString("title", "");
                    chapter.summary = raw.optString("summary", "");
                    chapter.goal = raw.optString("goal", "");
                    chapter.reveal = raw.optString("reveal", "");
                    JSONArray beats = raw.optJSONArray("beats");
                    if (beats != null) {
                        for (int b = 0; b < beats.length(); b++) {
                            Beat beat = new Beat();
                            beat.no = b + 1;
                            beat.text = beats.optString(b, "");
                            beat.done = false;
                            chapter.beats.add(beat);
                        }
                    }
                    story.chapters.add(chapter);
                }
            }
            return story;
        } catch (Throwable error) {
            return null;
        }
    }

    void save(String convId) {
        if (convId == null || convId.isEmpty()) {
            return;
        }
        try {
            JSONObject json = new JSONObject();
            json.put("title", title);
            json.put("tone", tone);
            json.put("logline", logline);
            json.put("world", world);
            json.put("actStart", actStart);
            json.put("playerCast", playerCast);
            json.put("playerName", playerName);
            json.put("playerIdentity", playerIdentity);
            json.put("playerBrief", playerBrief);
            JSONArray worldRules = new JSONArray();
            for (String rule : rules) {
                worldRules.put(rule);
            }
            json.put("rules", worldRules);
            json.put("chapter", chapter);
            json.put("beat", beat);
            JSONArray crew = new JSONArray();
            for (Cast member : cast) {
                JSONObject raw = new JSONObject();
                raw.put("name", member.name);
                raw.put("role", member.role);
                raw.put("brief", member.brief);
                raw.put("cardId", member.cardId);
                raw.put("species", member.species);
                raw.put("gender", member.gender);
                raw.put("talent", member.talent);
                raw.put("hobby", member.hobby);
                raw.put("look", member.look);
                raw.put("persona", member.persona);
                raw.put("style", member.style);
                raw.put("address", member.address);
                raw.put("taboo", member.taboo);
                crew.put(raw);
            }
            json.put("cast", crew);
            JSONArray list = new JSONArray();
            for (Chapter chapter : chapters) {
                JSONObject raw = new JSONObject();
                raw.put("no", chapter.no);
                raw.put("title", chapter.title);
                raw.put("summary", chapter.summary);
                raw.put("goal", chapter.goal);
                raw.put("reveal", chapter.reveal);
                JSONArray beats = new JSONArray();
                for (Beat beat : chapter.beats) {
                    beats.put(beat.text);
                }
                raw.put("beats", beats);
                list.put(raw);
            }
            json.put("chapters", list);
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

    private static File file(String convId) {
        return new File(App.dir("story"), convId + ".json");
    }

    /**
     * cardId → {conversationId, storyTitle} for every story on disk. Used once to
     * put cards built before rp.26 (no origin field) back into their story group.
     */
    static java.util.HashMap<String, String[]> castIndex() {
        java.util.HashMap<String, String[]> index = new java.util.HashMap<>();
        File[] files = App.dir("story").listFiles();
        if (files == null) {
            return index;
        }
        for (File one : files) {
            if (!one.getName().endsWith(".json")) {
                continue;
            }
            String convId = one.getName().substring(0, one.getName().length() - 5);
            Story story = read(convId);
            if (story == null) {
                continue;
            }
            String title = story.title == null || story.title.trim().isEmpty()
                    ? "未命名剧情" : story.title.trim();
            for (Cast member : story.cast) {
                if (member.cardId != null && !member.cardId.isEmpty()) {
                    index.put(member.cardId, new String[]{convId, title});
                }
            }
        }
        return index;
    }

    // ---------------------------------------------------------------- 进度

    Chapter currentChapter() {
        if (chapters.isEmpty()) {
            return null;
        }
        int index = Math.max(0, Math.min(chapters.size() - 1, chapter - 1));
        return chapters.get(index);
    }

    Beat currentBeat() {
        Chapter now = currentChapter();
        if (now == null || now.beats.isEmpty()) {
            return null;
        }
        return now.beats.get(Math.max(0, Math.min(now.beats.size() - 1, beat)));
    }

    boolean finished() {
        return !chapters.isEmpty() && chapter >= chapters.size()
                && beat >= lastBeatCount();
    }

    private int lastBeatCount() {
        Chapter now = currentChapter();
        return now == null ? 0 : now.beats.size();
    }

    /** 完成当前节拍，没有下一个就进下一章；最后一章走完就停在原地。 */
    void advance() {
        Chapter now = currentChapter();
        if (now == null) {
            return;
        }
        if (beat + 1 < now.beats.size()) {
            now.beats.get(beat).done = true;
            beat++;
            return;
        }
        if (chapter < chapters.size()) {
            now.beats.get(beat).done = true;
            chapter++;
            beat = 0;
        }
    }

    /** 「第 2/5 章 · 潜入档案室」 */
    String taskLine() {
        Chapter now = currentChapter();
        if (now == null) {
            return "剧情";
        }
        String name = now.title == null || now.title.isEmpty() ? "第 " + chapter + " 章" : now.title;
        return "第 " + (chapter < 1 ? 1 : Math.min(chapter, chapters.size()))
                + "/" + Math.max(1, chapters.size()) + " 章 · " + name;
    }

    String goalLine() {
        Chapter now = currentChapter();
        if (now == null) {
            return "";
        }
        if (now.goal == null || now.goal.isEmpty()) {
            return now.summary == null ? "" : now.summary;
        }
        return now.goal;
    }

    String beatLine() {
        Beat now = currentBeat();
        return now == null ? "" : (now.text == null ? "" : now.text);
    }

    /** 这本书该放哪首背景音乐：先看基调，看不出来再看标题和梗概。 */
    String toneTag() {
        String text = (tone == null ? "" : tone) + " " + (title == null ? "" : title)
                + " " + (logline == null ? "" : logline);
        if (contains(text, "追逐", "逃亡", "战斗", "打斗", "战斗", "危机", "冲突", "追捕", "决斗")) {
            return "chase";
        }
        if (contains(text, "悲伤", "失去", "告别", "离别", "哀", "死亡", "遗憾", "虐")) {
            return "sorrow";
        }
        if (contains(text, "史诗", "热血", "燃", "决战", "传说", "英雄", "宿命")) {
            return "epic";
        }
        if (contains(text, "废土", "末世", "荒芜", "求生", "辐射", "末日")) {
            return "wasteland";
        }
        if (contains(text, "古风", "仙侠", "宗门", "武侠", "江湖", "宫廷", "东方", "修仙")) {
            return "oriental";
        }
        if (contains(text, "温情", "日常", "治愈", "甜", "轻松", "校园", "都市", "生活")) {
            return "calm";
        }
        if (contains(text, "悬疑", "推理", "恐怖", "诡异", "惊悚", "犯罪", "谜")) {
            return "mystery";
        }
        return "mystery";
    }

    private static boolean contains(String text, String... words) {
        if (text == null) {
            return false;
        }
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- 导演注入

    /** 每轮进 system 的导演段落：强约束 + 当前章 + 当前节拍。 */
    String block() {
        Chapter now = currentChapter();
        if (now == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        out.append("\n【本剧世界观（已经定死，不能改）】\n");
        if (world != null && !world.isEmpty()) {
            out.append(world).append('\n');
        }
        for (String rule : rules) {
            out.append("· ").append(rule).append('\n');
        }
        out.append("\n【玩家的两种内容】\n")
                .append("他发来的每一句只有两种：对话，和描述。\n")
                .append("- 对话＝他说出口的话；\n")
                .append("- 描述＝其余一切：场景、动作、神态、心理、旁白、说明，都算描述。\n")
                .append("- 他可能把描述用（）括起来，括号里的是描述、括号外的是对话；没有括号时按意思判断。\n")
                .append("- 不要把描述当成他说的话，也不要用描述去覆盖他真正的台词。\n");
        out.append("\n【剧情模式 · 导演】\n")
                .append("你既是角色，也是这场戏的导演。\n")
                .append("- 玩家可以自由行动，但你的回答必须服务于本章目标；玩家跑题时，用你自己的语气把他带回主线，别说教、别跳出角色。\n")
                .append("- 一次只推进一小步，留出玩家做决定的空间；不要一口气把本章演完。\n")
                .append("- 不要剧透后面章节，隐藏转折只有你知道。\n");
        out.append("\n【这一轮谁在说话】\n")
                .append(playerCast
                        ? "- 玩家通常演他自己；但他也可以用【人物名】开头，那一句就是那个人物说的，没标注就是他自己。\n"
                        : "- 玩家只演他自己，不会替你剧里的人说话；戏里的每个人物都由你来演。\n")
                .append("- 一场戏里可以让两三个人轮着说：换人说话时，单独起一行写【人物名】，后面接他的话。\n")
                .append("- 没有【人物名】开头的部分算主演（用第一人称「我」）在说。\n")
                .append("- 一轮最多三个人开口，没点到的人别硬塞进来；他不在场就别说话。\n");
        out.append("本剧人物（按下面的身份说话，别张冠李戴）：\n");
        out.append("- 你（玩家自己扮演");
        if (playerName != null && !playerName.trim().isEmpty()) {
            out.append("，名字叫「").append(playerName.trim()).append("」");
        }
        if (playerIdentity != null && !playerIdentity.trim().isEmpty()) {
            out.append("，身份：").append(playerIdentity.trim());
        }
        out.append("）← 不要说你的台词，不要替你行动\n");
        if (!cast.isEmpty()) {
            for (Cast member : cast) {
                out.append("- ").append(member.name);
                if (!member.role.isEmpty()) {
                    out.append("（").append(member.role);
                    if (!member.brief.isEmpty()) {
                        out.append("：").append(member.brief);
                    }
                    out.append("）");
                } else if (!member.brief.isEmpty()) {
                    out.append("（").append(member.brief).append("）");
                }
                if ("主演".equals(member.role)) {
                    out.append(" ← 玩家对话的就是她，用第一人称演她");
                }
                out.append('\n');
            }
        }
        out.append("当前：").append(taskLine()).append('\n')
                .append("本章目标：").append(goalLine()).append('\n');
        String beat = beatLine();
        if (!beat.isEmpty()) {
            out.append("当前节拍：").append(beat).append("（进行中，做到就顺势往下走）\n");
        }
        if (now.summary != null && !now.summary.isEmpty()) {
            out.append("本章梗概：").append(now.summary).append('\n');
        }
        if (now.reveal != null && !now.reveal.isEmpty()) {
            out.append("（导演须知，不要直接说出来：").append(now.reveal).append("）\n");
        }
        return out.toString();
    }
}
