package com.zhiti.roleplay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 这一局的世界与她的来历。
 *
 * 卡只写「她是谁」，世界观与背景属于一段对话：同一张卡可以在不同世界里开新故事。
 * 背景一旦确认就冻结，避免模型在后续剧情里跟自己的设定打架。
 */
final class Lore {

    static final String[] PRESETS = {"现实世界", "魔法世界", "古代", "架空世界", "赛博都市"};
    static final int RULE_MAX = 3;

    String world = "";
    final List<String> rules = new ArrayList<String>();
    String origin = "";
    String now = "";
    String bond = "";
    String secret = "";
    boolean locked = false;
    /** 这一局的世界和背景是否已经固定（第一次开口之后就不能再改）。 */
    boolean frozen = false;

    static File dir() {
        return App.dir("lore");
    }

    static File file(String conversationId) {
        return new File(dir(), conversationId + ".json");
    }

    static Lore of(Store.Conversation conversation) {
        Lore lore = new Lore();
        if (conversation == null || conversation.id == null) {
            return lore;
        }
        File source = file(conversation.id);
        if (!source.exists()) {
            return lore;
        }
        try {
            JSONObject json = new JSONObject(read(source));
            lore.world = json.optString("world", "");
            JSONArray array = json.optJSONArray("rules");
            if (array != null) {
                for (int i = 0; i < array.length() && i < RULE_MAX; i++) {
                    String rule = array.optString(i, "").trim();
                    if (!rule.isEmpty()) {
                        lore.rules.add(rule);
                    }
                }
            }
            lore.origin = json.optString("origin", "");
            lore.now = json.optString("now", "");
            lore.bond = json.optString("bond", "");
            lore.secret = json.optString("secret", "");
            lore.locked = json.optBoolean("locked", false);
        lore.frozen = json.optBoolean("frozen", false);
        } catch (Throwable ignored) {
        }
        return lore;
    }

    void save(Store.Conversation conversation) {
        if (conversation == null || conversation.id == null) {
            return;
        }
        try {
            JSONObject json = new JSONObject();
            json.put("world", world);
            JSONArray array = new JSONArray();
            for (String rule : rules) {
                array.put(rule);
            }
            json.put("rules", array);
            json.put("origin", origin);
            json.put("now", now);
            json.put("bond", bond);
            json.put("secret", secret);
            json.put("locked", locked);
        json.put("frozen", frozen);
            App.write(file(conversation.id), json.toString());
        } catch (Throwable ignored) {
        }
    }

    /** 已确认 or 至少写了世界观。 */
    boolean ready() {
        return !world.trim().isEmpty();
    }

    /** 世界观与背景是否都齐：齐了才注入 prompt。 */
    boolean complete() {
        return ready() && !origin.trim().isEmpty() && !now.trim().isEmpty();
    }

    /** 隐藏段：世界观三条规则 + 她的来历。每轮只带一次，和静态 system 一起。 */
    String block() {
        if (!complete()) {
            return "";
        }
        StringBuilder builder = new StringBuilder("【世界观】").append(world.trim()).append('\n');
        if (!rules.isEmpty()) {
            builder.append("规则：");
            for (int i = 0; i < rules.size(); i++) {
                if (i > 0) {
                    builder.append("；");
                }
                builder.append(rules.get(i));
            }
            builder.append('\n');
        }
        builder.append("【她的来历】出身：").append(origin.trim())
                .append(" 现在：").append(now.trim());
        if (!bond.trim().isEmpty()) {
            builder.append(" 你和她的关系：").append(bond.trim());
        }
        if (!secret.trim().isEmpty()) {
            String hidden = secret.trim();
            while (hidden.endsWith("。") || hidden.endsWith(".")) {
                hidden = hidden.substring(0, hidden.length() - 1);
            }
            builder.append("\n（她心里藏着：").append(hidden)
                    .append("。剧情没走到之前不要主动说出。）");
        }
        return builder.append('\n').toString();
    }

    /** 状态条上的一行：世界观 · 背景是否定死。 */
    String line() {
        if (!ready()) {
            return "世界观待定";
        }
        return world.trim() + (locked ? " · 已定" : " · 待确认");
    }

    private static String read(File file) throws java.io.IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(file);
        try {
            byte[] buffer = new byte[(int) file.length()];
            int read = in.read(buffer);
            return new String(buffer, 0, Math.max(0, read), "UTF-8");
        } finally {
            in.close();
        }
    }
}
