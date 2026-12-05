package com.zhiti.roleplay;

import org.json.JSONObject;

import java.io.File;
import java.util.HashMap;

/**
 * 玩家自己的角色：名字 / 身份 / 设定，和「这一局」绑定。
 *
 * <p>普通模式和剧情模式各有一份；故事模式（你是配角）和无角色模式不需要。
 * 删对话时一起删（Store.delete → PlayerRole.delete）。</p>
 *
 * <p>她怎么称呼你，就看这里的名字——角色卡上不再有「称呼」字段。</p>
 */
final class PlayerRole {

    static final class Data {
        String name = "";
        String identity = "";
        String brief = "";

        boolean empty() {
            return name.trim().isEmpty() && identity.trim().isEmpty() && brief.trim().isEmpty();
        }
    }

    private static final HashMap<String, Data> CACHE = new HashMap<>();

    private PlayerRole() {
    }

    /** 只有普通 / 剧情两种模式有玩家角色。 */
    static boolean applies(Store.Conversation conversation) {
        if (conversation == null || conversation.id == null || conversation.id.isEmpty()) {
            return false;
        }
        return !conversation.story ? !"tale".equals(conversation.kind) && !"bare".equals(conversation.kind) : true;
    }

    static Data of(Store.Conversation conversation) {
        if (!applies(conversation)) {
            return null;
        }
        Data cached = CACHE.get(conversation.id);
        if (cached != null) {
            return cached;
        }
        Data data = read(conversation.id);
        CACHE.put(conversation.id, data);
        return data;
    }

    /** 她怎么叫你：玩家角色名 > 旧数据的 conversation.address > 「你」。 */
    static String callName(Store.Conversation conversation) {
        Data data = of(conversation);
        if (data != null && data.name != null && !data.name.trim().isEmpty()) {
            return data.name.trim();
        }
        String legacy = conversation == null || conversation.address == null ? "" : conversation.address.trim();
        return legacy.isEmpty() ? "你" : legacy;
    }

    /** 拼进 system 的一段；没有填就返回空串。 */
    static String block(Store.Conversation conversation) {
        Data data = of(conversation);
        if (data == null || data.empty()) {
            return "";
        }
        StringBuilder out = new StringBuilder("\n【玩家角色 · 你就是对面这个人】\n");
        if (!data.name.trim().isEmpty()) {
            out.append("名字：").append(data.name.trim()).append("（她这样称呼他/她）\n");
        }
        if (!data.identity.trim().isEmpty()) {
            out.append("身份：").append(data.identity.trim()).append('\n');
        }
        if (!data.brief.trim().isEmpty()) {
            out.append("设定：").append(clip(data.brief, 300)).append('\n');
        }
        out.append("这是玩家本人的设定，不是你要演的角色：不要替他/她说话，不要改他/她的名字。\n");
        return out.toString();
    }

    static void save(String convId, Data data) {
        if (convId == null || convId.isEmpty() || data == null) {
            return;
        }
        try {
            JSONObject json = new JSONObject();
            json.put("name", data.name == null ? "" : data.name.trim());
            json.put("identity", data.identity == null ? "" : data.identity.trim());
            json.put("brief", data.brief == null ? "" : data.brief.trim());
            App.write(file(convId), json.toString());
            CACHE.put(convId, data);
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

    private static Data read(String convId) {
        Data data = new Data();
        try {
            File file = file(convId);
            if (!file.isFile()) {
                return data;
            }
            String text = new String(java.nio.file.Files.readAllBytes(file.toPath()), "UTF-8");
            JSONObject json = new JSONObject(text);
            data.name = json.optString("name", "");
            data.identity = json.optString("identity", "");
            data.brief = json.optString("brief", "");
        } catch (Throwable ignored) {
        }
        return data;
    }

    private static String clip(String text, int max) {
        String value = text == null ? "" : text.replace('\n', ' ').trim();
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    private static File file(String convId) {
        return new File(App.dir("user"), convId + ".json");
    }
}
