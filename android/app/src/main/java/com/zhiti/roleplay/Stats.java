package com.zhiti.roleplay;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The numbers that make a long story feel continuous: affinity and trust, plus
 * up to three card-defined values (体力, 心情…).
 *
 * <p>They live on the conversation, not the card: the same card in a fresh
 * story starts from 50 again, and deleting a story deletes its numbers. The
 * card only carries the definitions (names + starting values).</p>
 */
final class Stats {

    static final int MIN = 0;
    static final int MAX = 100;
    static final int DEFAULT = 50;

    int affinity = DEFAULT;
    int trust = DEFAULT;
    /** 新建卡时可以自定义；空串则按好感度自动推导。 */
    String relationship = "";

    static final class Value {
        String name;
        int value;

        Value(String name, int value) {
            this.name = name;
            this.value = clamp(value);
        }
    }

    final List<Value> custom = new ArrayList<>();

    private Stats() {
    }

    static File file(String conversationId) {
        return new File(App.dir("stats"), conversationId + ".json");
    }

    static Stats of(Store.Conversation conversation) {
        Stats stats = new Stats();
        if (conversation == null) {
            return stats;
        }
        File file = file(conversation.id);
        if (!file.exists()) {
            return stats;
        }
        try {
            JSONObject json = new JSONObject(
                    new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            stats.affinity = clamp(json.optInt("affinity", DEFAULT));
            stats.trust = clamp(json.optInt("trust", DEFAULT));
            stats.relationship = json.optString("relationship", "");
            JSONArray array = json.optJSONArray("custom");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject one = array.optJSONObject(i);
                    if (one == null) {
                        continue;
                    }
                    String name = one.optString("name", "").trim();
                    if (!name.isEmpty()) {
                        stats.custom.add(new Value(name, one.optInt("value", DEFAULT)));
                    }
                }
            }
        } catch (Throwable error) {
            Log.w("roleplay", "stats read " + error);
        }
        return stats;
    }

    /** Writes the starting numbers from a card, never overwriting an existing story. */
    static void seed(CharacterCard card, Store.Conversation conversation) {
        if (card == null || conversation == null) {
            return;
        }
        Stats stats = of(conversation);
        boolean dirty = !file(conversation.id).exists();
        if (dirty) {
            stats.affinity = clamp(card.affinity);
            stats.trust = clamp(card.trust);
            stats.relationship = card.relationship == null ? "" : card.relationship.trim();
        }
        for (CharacterCard.Stat definition : card.stats) {
            String name = definition.name == null ? "" : definition.name.trim();
            if (name.isEmpty() || stats.custom.size() >= CharacterCard.STAT_MAX) {
                continue;
            }
            boolean known = false;
            for (Value one : stats.custom) {
                if (one.name.equals(name)) {
                    known = true;
                    break;
                }
            }
            if (!known) {
                stats.custom.add(new Value(name, definition.value));
                dirty = true;
            }
        }
        if (dirty) {
            stats.save(conversation);
        }
    }

    void save(Store.Conversation conversation) {
        if (conversation == null) {
            return;
        }
        try {
            JSONObject json = new JSONObject();
            json.put("affinity", affinity);
            json.put("trust", trust);
            json.put("relationship", relationship == null ? "" : relationship);
            JSONArray array = new JSONArray();
            for (Value one : custom) {
                JSONObject item = new JSONObject();
                item.put("name", one.name);
                item.put("value", one.value);
                array.put(item);
            }
            json.put("custom", array);
            App.write(file(conversation.id), json.toString());
        } catch (Throwable error) {
            Log.w("roleplay", "stats write " + error);
        }
    }

    /** Where the two of you stand, in words. Derived, so it can never drift from the numbers. */
    String stage() {
        if (relationship != null && !relationship.trim().isEmpty()) {
            return relationship.trim();
        }
        if (affinity < 30) {
            return "陌生人";
        }
        if (affinity < 60) {
            return "熟人";
        }
        if (affinity < 85) {
            return "亲近";
        }
        return "离不开";
    }

    /** What it takes to reach the next stage, phrased for the sheet. */
    String nextStage() {
        if (relationship != null && !relationship.trim().isEmpty()) {
            return "关系由你设定，好感/信任继续影响她的语气";
        }
        if (affinity < 30) {
            return "好感到 30，才算熟人";
        }
        if (affinity < 60) {
            return "好感到 60，才算亲近";
        }
        if (affinity < 85) {
            return "好感到 85，就离不开了";
        }
        return "已经离不开你了";
    }

    /** Hidden tail: numbers plus what they mean, so she acts them out instead of reading them. */
    String block() {
        StringBuilder builder = new StringBuilder("【此刻的状态】关系：").append(stage())
                .append("。好感 ").append(affinity)
                .append('（').append(warmth()).append('）')
                .append(" · 信任 ").append(trust)
                .append('（').append(openness()).append('）');
        for (Value one : custom) {
            builder.append(" · ").append(one.name).append(' ').append(one.value);
            String note = meterNote(one.name, one.value);
            if (!note.isEmpty()) {
                builder.append('（').append(note).append('）');
            }
        }
        return builder.append("\n").toString();
    }

    /** How she acts at this affinity: the number alone never changed a sentence. */
    private String warmth() {
        if (affinity < 30) {
            return "还很客气，有距离感，不会撒娇";
        }
        if (affinity < 60) {
            return "熟了，说话随意，会搭话但不黏";
        }
        if (affinity < 85) {
            return "亲近，会主动关心你、提起两个人的事";
        }
        return "很依赖你，会惦记、会撒娇、舍不得你走";
    }

    /** Whether she tells you her own things. */
    private String openness() {
        if (trust < 40) {
            return "不太交心，只说眼前的事";
        }
        if (trust < 70) {
            return "愿意聊一些自己的事";
        }
        return "信你，会讲心事和秘密";
    }

    /** Custom meters (体力/心情/…) get a plain-language reading when they run low. */
    private String meterNote(String name, int value) {
        if (value >= 70) {
            return name + "很足";
        }
        if (value < 30) {
            return name + "偏低，说话短、提不起劲";
        }
        return "";
    }

    String line() {
        StringBuilder builder = new StringBuilder(stage()).append(" · 好感 ").append(affinity)
                .append(" · 信任 ").append(trust);
        for (Value one : custom) {
            builder.append(" · ").append(one.name).append(' ').append(one.value);
        }
        return builder.toString();
    }

    /**
     * Applies a distilled delta line such as "好感+2、信任-1、体力+3".
     * Unknown names are ignored, so the model cannot invent new meters.
     */
    void applyLine(String line) {
        if (line == null || line.trim().isEmpty() || line.contains("无")) {
            return;
        }
        for (String piece : line.split("[、，,;；\\s]+")) {
            String one = piece.trim();
            if (one.isEmpty()) {
                continue;
            }
            int cut = -1;
            for (int i = 0; i < one.length(); i++) {
                char c = one.charAt(i);
                if (c == '+' || c == '-' || c == '＋' || c == '－') {
                    cut = i;
                    break;
                }
                if (c >= '0' && c <= '9') {
                    cut = i;
                    break;
                }
            }
            if (cut <= 0) {
                continue;
            }
            String name = one.substring(0, cut).trim();
            String delta = one.substring(cut).replace("＋", "+").replace("－", "-")
                    .replace("+", "").replaceAll("[^0-9-]", "");
            int amount;
            try {
                amount = Integer.parseInt(delta);
            } catch (Throwable error) {
                continue;
            }
            if (one.charAt(cut) == '-' || one.charAt(cut) == '－') {
                amount = -Math.abs(amount);
            } else if (one.charAt(cut) != '+' && one.charAt(cut) != '＋') {
                // "好感2" without a sign: treat as a rise.
                amount = Math.abs(amount);
            }
            if (name.equals("好感") || name.equals("affinity")) {
                affinity = clamp(affinity + amount);
            } else if (name.equals("信任") || name.equals("trust")) {
                trust = clamp(trust + amount);
            } else {
                for (Value meter : custom) {
                    if (meter.name.equals(name)) {
                        meter.value = clamp(meter.value + amount);
                    }
                }
            }
        }
    }

    static int clamp(int value) {
        return Math.max(MIN, Math.min(MAX, value));
    }
}
