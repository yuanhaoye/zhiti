package com.zhiti.roleplay;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 用户可改的提示词。只存「覆盖值」，默认值留在各自的代码里——
 * 这样升级 App 时，没动过的提示词会跟着新默认走。
 */
final class PromptStore {

    static final String DISTILL = "distill";
    static final String TALE_OUTLINE = "tale_outline";
    static final String STORY_OUTLINE = "story_outline";
    static final String EXTRA_NORMAL = "extra_normal";
    static final String EXTRA_STORY = "extra_story";
    static final String EXTRA_TALE = "extra_tale";
    static final String EXTRA_BARE = "extra_bare";

    static final String[] KEYS = {DISTILL, TALE_OUTLINE, STORY_OUTLINE,
            EXTRA_NORMAL, EXTRA_STORY, EXTRA_TALE, EXTRA_BARE};
    static final String[] NAMES = {"记忆蒸馏", "故事模式 · 编剧", "剧情模式 · 编剧",
            "普通模式 · 附加指令", "剧情模式 · 附加指令", "故事模式 · 附加指令", "无角色模式 · 附加指令"};

    private static JSONObject data;

    private PromptStore() {
    }

    private static File file() {
        return new File(App.dir("prompt"), "prompts.json");
    }

    private static JSONObject load() {
        if (data != null) {
            return data;
        }
        data = new JSONObject();
        try {
            File f = file();
            if (f.isFile() && f.length() > 0) {
                byte[] buffer = new byte[(int) f.length()];
                FileInputStream in = new FileInputStream(f);
                int read = in.read(buffer);
                in.close();
                data = new JSONObject(new String(buffer, 0, Math.max(0, read), StandardCharsets.UTF_8));
            }
        } catch (Throwable error) {
            Logs.add("prompt: load failed " + error);
        }
        return data;
    }

    /** 有覆盖值就返回它，否则返回 null（调用方用自己的默认）。 */
    static String get(String key) {
        try {
            String value = load().optString(key, "");
            return value == null || value.trim().isEmpty() ? null : value;
        } catch (Throwable error) {
            return null;
        }
    }

    static void put(String key, String text) {
        try {
            JSONObject json = load();
            if (text == null || text.trim().isEmpty()) {
                json.remove(key);
            } else {
                json.put(key, text);
            }
            File f = file();
            FileOutputStream out = new FileOutputStream(f);
            try {
                out.write(json.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            } finally {
                out.close();
            }
        } catch (Throwable error) {
            Logs.add("prompt: save failed " + error);
        }
    }

    static boolean isDefault(String key) {
        return get(key) == null;
    }

    /** 提示词页用：默认值本身，供用户查看和在此基础上修改。 */
    static String defaultText(String key) {
        if (DISTILL.equals(key)) {
            return MemoryLoop.defaultDistill();
        }
        if (TALE_OUTLINE.equals(key)) {
            return TaleWizard.OUTLINE;
        }
        if (STORY_OUTLINE.equals(key)) {
            return StoryWizard.OUTLINE;
        }
        return "";
    }

    static int length(String key) {
        String value = get(key);
        return value == null ? 0 : value.length();
    }
}
