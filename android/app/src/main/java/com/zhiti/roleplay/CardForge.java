package com.zhiti.roleplay;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a plain-language idea into a filled card with one cloud call.
 *
 * The model only writes the words (description, personality, talking style,
 * length, how she addresses the player, what she never does). The art style is
 * picked locally, so the image prompt never depends on the model guessing.
 */
final class CardForge {

    static final String[] ARTS = {"二次元", "写实", "3D", "水彩", "国风", "像素"};

    private static final String[] ART_TAGS = {
            "anime style, clean line art, soft cel shading, detailed eyes",
            "photorealistic, natural light, 85mm lens, shallow depth of field",
            "3d render, stylized character, soft studio light, subsurface skin",
            "watercolor illustration, soft washes, paper texture, loose edges",
            "chinese guofeng ink painting, elegant brush strokes, muted colors",
            "pixel art, 32-bit, limited palette, crisp pixels"
    };

    private static final String SYSTEM =
            "你是角色卡设计师。根据用户的一段描述，设计一个可以扮演的角色。\n"
                    + "只输出一个 JSON 对象，不要解释，不要 markdown 代码块。格式：\n"
                    + "{\"desc\":{\"品种\":\"\",\"性别\":\"\",\"特长\":\"\",\"爱好\":\"\",\"装扮\":\"\"},"
                    + "\"persona\":\"性格，40字内\","
                    + "\"style\":\"说话风格，20字内\","
                    + "\"length\":\"1-2句\","

                    + "\"taboo\":\"她不会做的事，30字内\"}\n"
                    + "品种填她的物种或身份（人、猫娘、机器人……），装扮填衣着与外观。"
                    + "全部用中文短句，每一项都要填，不要空字符串。";

    private CardForge() {
    }

    interface Callback {
        void onCard(CharacterCard card, String imagePrompt);

        void onError(String message);
    }

    /** Calls the cloud model; the callback always runs on the calling thread. */
    static void forge(String name, String idea, final String art, final Callback callback) {
        String problem = Backend.problem(true);
        if (problem != null && !problem.isEmpty()) {
            callback.onError(problem);
            return;
        }
        List<Store.Msg> messages = new ArrayList<>();
        messages.add(new Store.Msg("user", idea));
        new ChatClient(true).send(messages, SYSTEM, 700, new ChatClient.Stream() {
            private final StringBuilder text = new StringBuilder();

            @Override
            public void onDelta(String value) {
                text.append(value);
            }

            @Override
            public void onDone(String full, double rate) {
                String raw = full == null ? "" : full;
                try {
                    java.io.FileOutputStream out = new java.io.FileOutputStream(
                            new java.io.File(App.dir("store"), "last_forge.txt"));
                    out.write(raw.getBytes("utf-8"));
                    out.close();
                } catch (Exception ignored) {
                }
                CharacterCard card = parse(name, raw);
                if (card == null) {
                    callback.onError("模型没按格式回答，换个说法再试一次。");
                    return;
                }
                callback.onCard(card, imagePrompt(card, art));
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        });
    }

    /** Null when the reply carries no usable JSON object. */
    static CharacterCard parse(String name, String raw) {
        if (raw == null) {
            return null;
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JSONObject body = new JSONObject(raw.substring(start, end + 1));
            CharacterCard card = new CharacterCard();
            card.name = name == null || name.trim().isEmpty() ? "新角色" : name.trim();
            JSONObject desc = body.optJSONObject("desc");
            if (desc != null) {
                for (String key : CharacterCard.DESC_KEYS) {
                    String value = desc.optString(key, "").trim();
                    if (!value.isEmpty()) {
                        card.desc.put(key, value);
                    }
                }
            }
            card.persona = cut(body.optString("persona", ""), 120);
            card.style = cut(body.optString("style", ""), 60);
            card.length = cut(body.optString("length", ""), 20);

            card.taboo = cut(body.optString("taboo", ""), 80);
            if (card.length.isEmpty()) {
                card.length = "1-2句";
            }

            if (card.desc.isEmpty() && card.persona.isEmpty()) {
                return null;
            }
            card.createdAt = System.currentTimeMillis();
            card.updatedAt = card.createdAt;
            return card;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String cut(String text, int limit) {
        String value = text == null ? "" : text.trim();
        return value.length() > limit ? value.substring(0, limit) : value;
    }

    static int artIndex(String art) {
        for (int i = 0; i < ARTS.length; i++) {
            if (ARTS[i].equals(art)) {
                return i;
            }
        }
        return 0;
    }

    /** A prompt the user can paste into any image tool, Chinese brief + English tags. */
    static String imagePrompt(CharacterCard card, String art) {
        int index = artIndex(art == null || art.isEmpty() ? "二次元" : art);
        StringBuilder text = new StringBuilder();
        text.append("【画风】").append(ARTS[index]).append("（").append(ART_TAGS[index]).append("）\n");
        text.append("【角色】").append(card.name).append("\n");
        for (String key : CharacterCard.DESC_KEYS) {
            String value = card.desc.get(key);
            if (value != null && !value.trim().isEmpty()) {
                text.append("【").append(key).append("】").append(value.trim()).append("\n");
            }
        }
        if (card.persona != null && !card.persona.trim().isEmpty()) {
            text.append("【气质】").append(card.persona.trim()).append("\n");
        }
        text.append("【画面要求】全身、正面站姿、白色或透明背景、五官清晰、眼睛有高光，"
                + "不要文字、水印、边框，不要多人。");
        return text.toString();
    }
}
