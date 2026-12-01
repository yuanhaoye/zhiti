package com.zhiti.roleplay;

import android.app.Activity;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 剧本包：一个 JSON 文件，里面装着这一部戏的分幕脚本、出场人物（连角色卡和立绘），
 * 导入之后直接就能接着玩，不是一个只能看的 txt。
 */
final class ScriptPack {

    static final String FORMAT = "zhiti-script";
    static final int VERSION = 1;

    private ScriptPack() {
    }

    // ---------- 导出 ----------

    /** 把一局剧情/故事导出成一个剧本包字符串。失败返回 null。 */
    static String export(Store.Conversation c) {
        if (c == null) {
            return null;
        }
        boolean story = c.story;
        boolean tale = !story && "tale".equals(c.kind);
        if (!story && !tale) {
            return "ERR_NOT_SCRIPT";
        }
        try {
            JSONObject pack = new JSONObject();
            pack.put("format", FORMAT);
            pack.put("version", VERSION);
            pack.put("kind", story ? "story" : "tale");
            pack.put("title", c.title == null ? "" : c.title);
            pack.put("exportedAt", System.currentTimeMillis());

            JSONObject script = readJson(scriptFile(story, c.id));
            if (script == null) {
                return "ERR_NO_SCRIPT";
            }
            pack.put("script", script);

            JSONArray cards = new JSONArray();
            if (story) {
                for (Object one : cardsOf(script)) {
                    JSONObject member = (JSONObject) one;
                    String id = member.optString("cardId", "");
                    CharacterCard card = id.isEmpty() ? null : CharacterStore.get(id);
                    if (card == null) {
                        continue;
                    }
                    JSONObject entry = new JSONObject();
                    entry.put("card", card.json());
                    entry.put("cover", coverBase64(card));
                    cards.put(entry);
                }
            }
            pack.put("cards", cards);
            return pack.toString();
        } catch (Throwable error) {
            Logs.add("pack: export failed: " + error);
            return null;
        }
    }

    static String suggestedName(Store.Conversation c) {
        String title = c == null || c.title == null || c.title.isEmpty() ? "剧本" : c.title;
        StringBuilder safe = new StringBuilder();
        for (int i = 0; i < title.length(); i++) {
            char ch = title.charAt(i);
            safe.append("\\/:*?\"<>|".indexOf(ch) >= 0 ? '_' : ch);
        }
        return safe + ".rpstory.json";
    }

    // ---------- 导入 ----------

    /** 导入结果：新对话 + 主演卡（故事模式没有卡，返回 null 卡）。 */
    static final class Result {
        Store.Conversation conversation;
        CharacterCard star;
        String kind = "";
        String title = "";
    }

    static Result importFrom(String text) {
        try {
            JSONObject pack = new JSONObject(text);
            if (!FORMAT.equals(pack.optString("format"))) {
                return null;
            }
            String kind = pack.optString("kind", "story");
            JSONObject script = pack.optJSONObject("script");
            if (script == null) {
                return null;
            }

            Store store = Store.get();
            store.newConversation();
            Store.Conversation c = store.current();
            if (c == null) {
                return null;
            }

            CharacterCard star = null;
            if ("story".equals(kind)) {
                // 人物卡全部重新建一份，脚本里的 cardId 换成新 id
                java.util.Map<String, String> idMap = new java.util.HashMap<>();
                java.util.Map<String, JSONObject> byOldId = new java.util.HashMap<>();
                JSONArray saved = pack.optJSONArray("cards");
                for (int i = 0; saved != null && i < saved.length(); i++) {
                    JSONObject entry = saved.optJSONObject(i);
                    JSONObject body = entry == null ? null : entry.optJSONObject("card");
                    if (body == null) {
                        continue;
                    }
                    String oldId = body.optString("id", "");
                    CharacterCard card = CharacterCard.from(body);
                    card.id = "c" + (System.currentTimeMillis() + i * 17);
                    card.storyId = c.id;
                    card.storyTitle = pack.optString("title", "");
                    card.origin = "story";
                    card.conversationId = "";
                    CharacterStore.save(card);
                    writeCover(card, entry.optString("cover", ""));
                    byOldId.put(oldId, body);
                    idMap.put(oldId, card.id);
                    if (star == null) {
                        star = card;
                    }
                }
                // 主演优先
                JSONArray cast = script.optJSONArray("cast");
                for (int i = 0; cast != null && i < cast.length(); i++) {
                    JSONObject member = cast.optJSONObject(i);
                    if (member == null) {
                        continue;
                    }
                    String oldId = member.optString("cardId", "");
                    String mapped = idMap.get(oldId);
                    member.put("cardId", mapped == null ? "" : mapped);
                    if (mapped != null && "主演".equals(member.optString("role", ""))) {
                        CharacterCard one = CharacterStore.get(mapped);
                        if (one != null) {
                            star = one;
                        }
                    }
                }
            }

            c.story = "story".equals(kind);
            c.kind = "tale".equals(kind) ? "tale" : "";
            c.kindLocked = !c.kind.isEmpty();
            if (star != null) {
                c.characterId = star.id;
                Stats.seed(star, c);
                star.conversationId = c.id;
                CharacterStore.save(star);
            }
            String title = pack.optString("title", "");
            if (!title.isEmpty()) {
                c.title = title;
            }
            writeJson(scriptFile(c.story, c.id), script);
            store.save();

            Result result = new Result();
            result.conversation = c;
            result.star = star;
            result.kind = kind;
            result.title = c.title;
            return result;
        } catch (Throwable error) {
            Logs.add("pack: import failed: " + error);
            return null;
        }
    }

    // ---------- 细节 ----------

    private static File scriptFile(boolean story, String convId) {
        return new File(App.dir(story ? "story" : "tale"), convId + ".json");
    }

    private static Iterable<Object> cardsOf(JSONObject script) {
        java.util.List<Object> list = new java.util.ArrayList<>();
        JSONArray cast = script.optJSONArray("cast");
        for (int i = 0; cast != null && i < cast.length(); i++) {
            JSONObject one = cast.optJSONObject(i);
            if (one != null) {
                list.add(one);
            }
        }
        return list;
    }

    private static String coverBase64(CharacterCard card) {
        if (card == null || card.cover == null || card.cover.isEmpty()) {
            return "";
        }
        try {
            File file = new File(App.coversDir(), card.cover);
            if (!file.exists()) {
                return "";
            }
            return Base64.encodeToString(readBytes(file), Base64.NO_WRAP);
        } catch (Throwable error) {
            return "";
        }
    }

    private static void writeCover(CharacterCard card, String base64) {
        if (base64 == null || base64.isEmpty()) {
            return;
        }
        try {
            byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
            if (bytes.length == 0) {
                return;
            }
            File dir = App.coversDir();
            if (!dir.exists()) {
                dir.mkdirs();
            }
            String name = card.id + ".png";
            FileOutputStream out = new FileOutputStream(new File(dir, name));
            out.write(bytes);
            out.close();
            card.cover = name;
            CharacterStore.save(card);
        } catch (Throwable error) {
            Logs.add("pack: cover failed: " + error);
        }
    }

    private static JSONObject readJson(File file) {
        try {
            if (!file.exists()) {
                return null;
            }
            return new JSONObject(readText(file));
        } catch (Throwable error) {
            return null;
        }
    }

    private static void writeJson(File file, JSONObject json) throws Exception {
        File dir = file.getParentFile();
        if (dir != null && !dir.exists()) {
            dir.mkdirs();
        }
        FileOutputStream out = new FileOutputStream(file);
        out.write(json.toString().getBytes(StandardCharsets.UTF_8));
        out.close();
    }

    private static String readText(File file) throws Exception {
        return new String(readBytes(file), StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(File file) throws Exception {
        FileInputStream in = new FileInputStream(file);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[65536];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
        }
        in.close();
        return out.toByteArray();
    }

    /** 给用户看一眼：这一部有几幕、几个人。 */
    static String describe(JSONObject script) {
        if (script == null) {
            return "";
        }
        int acts = 0;
        JSONArray chapters = script.optJSONArray("chapters");
        if (chapters != null) {
            acts = chapters.length();
        }
        JSONArray cast = script.optJSONArray("cast");
        int people = cast == null ? 0 : cast.length();
        return acts + " 幕 / " + people + " 人";
    }

    static void toast(Activity host, String text) {
        android.widget.Toast.makeText(host, text, android.widget.Toast.LENGTH_SHORT).show();
    }
}
