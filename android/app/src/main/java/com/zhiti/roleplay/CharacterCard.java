package com.zhiti.roleplay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One character card: who she is, how she looks, and where the story is going.
 *
 * A card is pure text. It never carries tools or device permissions — those
 * belong to the harness's AI persona, not to a roleplay character.
 */
public final class CharacterCard {

    public static final String[] DESC_KEYS = {"品种", "性别", "特长", "爱好", "装扮"};
    public static final int STAT_MAX = 3;

    public String id = "";
    public String name = "新角色";
    /** 品种 / 性别 / 特长 / 爱好 / 装扮, free text, empty entries are hidden. */
    public final Map<String, String> desc = new LinkedHashMap<>();
    /** 剧情大纲: a direction, not a script. */
    public String outline = "";
    /** 设定: who she is beyond the five description fields. */
    public String persona = "";
    /** 说话风格, e.g. 温柔但话少. */
    public String style = "";
    /** 每次回复的长度, e.g. 1-2句 / 3-5句 / 长段. */
    public String length = "1-2句";

    /** 她不会做的事. */
    public String taboo = "";

    /** 自定义设定：名字 → 内容，按添加顺序显示，并原样拼进提示词。 */
    public final java.util.LinkedHashMap<String, String> extra = new java.util.LinkedHashMap<>();
    /** 新建时设定的关系名；空串则按好感度自动推导。 */
    public String relationship = "";
    /** 新对话开局的好感 / 信任，之后由对话自己的 stats 文件接管。 */
    public int affinity = 50;
    public int trust = 50;
    /** 关系/好感/信任只在初设阶段可改一次；老卡没有这个字段时默认锁定。 */
    public boolean relationshipLocked = true;
    /** 立绘提示词的画风. */
    public String art = "二次元";
    /** Up to {@link #STAT_MAX} custom numbers, e.g. 体力 / 心情. */
    public final List<Stat> stats = new ArrayList<>();
    /** Cover file name under files/covers, empty means the letter avatar. */
    public String cover = "";
    /** 图集：所有立绘路径，cover 是当前选中的那一张。 */
    public final List<String> gallery = new ArrayList<>();
    /** 头像裁切：中心点（相对立绘的 0–1）与缩放（1 = 铺满正方形）。 */
    public float avatarX = 0.5f;
    public float avatarY = 0.5f;
    public float avatarZoom = 1f;
    /** The one conversation this card belongs to, empty when unbound. */
    public String conversationId = "";
    /** Empty for cards the user made; "story" for cards the story wizard wrote. */
    public String origin = "";
    /** Which story (conversation id) a story card belongs to. */
    public String storyId = "";
    public String storyTitle = "";
    /** 她会不会在空闲时自己开口（这张卡专属，不再是一个全局开关）. */
    /** 默认关：她不会自己突然找上门，得用户去开。 */
    public boolean proactive = false;
    public long createdAt;
    public long updatedAt;

    public static final class Stat {
        public String name = "";
        public int value = 50;

        public Stat() {
        }

        public Stat(String name, int value) {
            this.name = name == null ? "" : name.trim();
            this.value = clamp(value);
        }
    }

    public static int clamp(int value) {
        return Math.max(0, Math.min(100, value));
    }

    /** The line a card list shows under the name. */
    /** One description field, empty when unset. */
    public String descOf(String key) {
        String value = desc.get(key);
        return value == null ? "" : value;
    }

    public String summary() {
        StringBuilder out = new StringBuilder();
        for (String key : new String[]{"品种", "特长", "爱好"}) {
            String value = desc.get(key);
            if (value != null && !value.trim().isEmpty()) {
                if (out.length() > 0) {
                    out.append(" · ");
                }
                out.append(value.trim());
            }
        }
        if (out.length() == 0 && !outline.trim().isEmpty()) {
            out.append(outline.trim());
        }
        return out.toString();
    }

    /** 让 cover 与 gallery 保持一致：旧卡只有 cover 时补进图集第一张。 */
    public void syncGallery() {
        if (cover == null) {
            cover = "";
        }
        if (!cover.trim().isEmpty() && !gallery.contains(cover)) {
            gallery.add(0, cover);
        }
        if (cover.trim().isEmpty() && !gallery.isEmpty()) {
            cover = gallery.get(0);
        }
    }

    /** 当前这张在图集里的位置，找不到就第一张。 */
    public int coverIndex() {
        syncGallery();
        int index = gallery.indexOf(cover);
        return index < 0 ? 0 : index;
    }

    public JSONObject json() {
        JSONObject body = new JSONObject();
        try {
            syncGallery();
            body.put("id", id);
            body.put("name", name);
            JSONObject description = new JSONObject();
            for (Map.Entry<String, String> entry : desc.entrySet()) {
                String value = entry.getValue();
                if (value != null && !value.trim().isEmpty()) {
                    description.put(entry.getKey(), value.trim());
                }
            }
            body.put("desc", description);
            body.put("outline", outline);
            body.put("persona", persona);
            body.put("style", style);
            body.put("length", length);

            body.put("taboo", taboo);
            org.json.JSONObject extraBody = new org.json.JSONObject();
            for (java.util.Map.Entry<String, String> one : extra.entrySet()) {
                if (one.getKey() == null || one.getKey().trim().isEmpty()) {
                    continue;
                }
                extraBody.put(one.getKey().trim(), one.getValue() == null ? "" : one.getValue());
            }
            body.put("extra", extraBody);
            body.put("relationship", relationship);
            body.put("affinity", affinity);
            body.put("trust", trust);
            body.put("relationship_locked", relationshipLocked);
            body.put("art", art);
            JSONArray numbers = new JSONArray();
            for (Stat stat : stats) {
                if (stat.name.isEmpty()) {
                    continue;
                }
                JSONObject one = new JSONObject();
                one.put("name", stat.name);
                one.put("value", stat.value);
                numbers.put(one);
            }
            body.put("stats", numbers);
            body.put("cover", cover);
            JSONArray shots = new JSONArray();
            for (String shot : gallery) {
                if (shot != null && !shot.trim().isEmpty()) {
                    shots.put(shot);
                }
            }
            body.put("gallery", shots);
            body.put("avatarX", avatarX);
            body.put("avatarY", avatarY);
            body.put("avatarZoom", avatarZoom);
            body.put("conversationId", conversationId);
            body.put("origin", origin);
            body.put("storyId", storyId);
            body.put("storyTitle", storyTitle);
            body.put("proactive", proactive);
            body.put("createdAt", createdAt);
            body.put("updatedAt", updatedAt);
        } catch (Exception ignored) {
        }
        return body;
    }

    /** Fills from disk. Unknown or missing keys keep their defaults. */
    public static CharacterCard from(JSONObject body) {
        CharacterCard card = new CharacterCard();
        card.id = body.optString("id", "");
        card.name = body.optString("name", "新角色");
        JSONObject description = body.optJSONObject("desc");
        if (description != null) {
            for (String key : DESC_KEYS) {
                String value = description.optString(key, "").trim();
                if (!value.isEmpty()) {
                    card.desc.put(key, value);
                }
            }
        }
        card.outline = body.optString("outline", "");
        card.persona = body.optString("persona", "");
        card.style = body.optString("style", "");
        String length = body.optString("length", "");
        card.length = length.trim().isEmpty() ? "1-2句" : length;

        card.taboo = body.optString("taboo", "");
        card.relationship = body.optString("relationship", "");
        card.affinity = clamp(body.optInt("affinity", 50));
        card.trust = clamp(body.optInt("trust", 50));
        card.relationshipLocked = body.optBoolean("relationship_locked", true);
        org.json.JSONObject extraBody = body.optJSONObject("extra");
        if (extraBody != null) {
            java.util.Iterator<String> names = extraBody.keys();
            while (names.hasNext()) {
                String name = names.next();
                String value = extraBody.optString(name, "");
                if (!name.trim().isEmpty() && !value.trim().isEmpty()) {
                    card.extra.put(name.trim(), value);
                }
            }
        }
        card.avatarX = (float) body.optDouble("avatarX", 0.5);
        card.avatarY = (float) body.optDouble("avatarY", 0.5);
        card.avatarZoom = (float) Math.max(1.0, body.optDouble("avatarZoom", 1.0));
        String art = body.optString("art", "");
        card.art = art.trim().isEmpty() ? "二次元" : art;
        JSONArray numbers = body.optJSONArray("stats");
        if (numbers != null) {
            for (int i = 0; i < numbers.length() && card.stats.size() < STAT_MAX; i++) {
                JSONObject one = numbers.optJSONObject(i);
                if (one == null || one.optString("name", "").trim().isEmpty()) {
                    continue;
                }
                card.stats.add(new Stat(one.optString("name"), one.optInt("value", 50)));
            }
        }
        card.cover = body.optString("cover", "");
        JSONArray shots = body.optJSONArray("gallery");
        if (shots != null) {
            for (int i = 0; i < shots.length(); i++) {
                String shot = shots.optString(i, "").trim();
                if (!shot.isEmpty() && !card.gallery.contains(shot)) {
                    card.gallery.add(shot);
                }
            }
        }
        card.syncGallery();
        card.conversationId = body.optString("conversationId", "");
        card.origin = body.optString("origin", "");
        card.storyId = body.optString("storyId", "");
        card.storyTitle = body.optString("storyTitle", "");
        card.proactive = body.optBoolean("proactive", false);
        card.createdAt = body.optLong("createdAt", 0);
        card.updatedAt = body.optLong("updatedAt", 0);
        return card;
    }
}
