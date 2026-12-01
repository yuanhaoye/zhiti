package com.zhiti.roleplay;

import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;

import java.io.File;

/**
 * 背景音乐。
 *
 * 八首随包的曲子在 assets/bgm/&lt;tag&gt;.mp3，用户在 App 目录 files/bgm/&lt;tag&gt;.mp3
 * 放同名文件就能覆盖内置的那首（自定义入口）。全部循环播放，音量压得很低，
 * 只当空气，不当主角。
 */
final class Bgm {

    static final String[] TAGS = {"calm", "night", "mystery", "chase",
            "sorrow", "epic", "wasteland", "oriental"};
    static final String[] NAMES = {"日常", "夜聊", "悬疑", "追逐",
            "悲伤", "史诗", "废土", "东方"};

    /** 平时 30%，以后朗读开口时压到 8%。 */
    private static final float BASE = 0.30f;
    private static final float DUCKED = 0.08f;

    private static MediaPlayer player;
    private static String current;
    private static String lastAuto = "calm";
    private static boolean ducked;
    private static boolean paused;

    private Bgm() {
    }

    static String mode() {
        return App.prefs().getString("bgm_mode", "auto");
    }

    /** 聊天页右上角那个一键静音：只压住声音，不改用户选的曲子。 */
    static boolean muted() {
        return App.prefs().getBoolean("bgm_muted", false);
    }

    static void setMuted(boolean on) {
        App.prefs().edit().putBoolean("bgm_muted", on).apply();
        if (on) {
            stop();
        } else {
            reapply();
        }
    }

    static void setMode(String value) {
        App.prefs().edit().putString("bgm_mode",
                value == null || value.isEmpty() ? "auto" : value).apply();
    }

    static String autoTag() {
        return lastAuto;
    }

    /** 用「这一轮该放的那首」推一次；mode 决定是真放、还是关掉。 */
    static void apply(String autoTag) {
        if (autoTag != null && !autoTag.isEmpty()) {
            lastAuto = autoTag;
        }
        if (muted()) {
            stop();
            return;
        }
        String mode = mode();
        if ("off".equals(mode)) {
            stop();
            return;
        }
        play("auto".equals(mode) ? lastAuto : mode);
    }

    /** 手动切换或设置改完以后调一次。 */
    static void reapply() {
        apply(lastAuto);
    }

    /** 本地音乐：files/bgm 下的自定义文件，mode 形如 file:custom-1712…。 */
    static java.util.List<File> customs() {
        java.util.List<File> out = new java.util.ArrayList<>();
        File[] files = App.dir("bgm").listFiles();
        if (files == null) {
            return out;
        }
        java.util.Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File file : files) {
            if (file.isFile() && file.getName().startsWith("custom-")) {
                out.add(file);
            }
        }
        return out;
    }

    static String fileMode(File file) {
        return "file:" + file.getName();
    }

    static String customTitle(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static void play(String tag) {
        if (tag == null || tag.isEmpty()) {
            return;
        }
        if (tag.startsWith("file:")) {
            playFile(tag);
            return;
        }
        if (tag.equals(current) && player != null && !paused) {
            return;
        }
        stop();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            File custom = new File(App.baseDir(), "bgm/" + tag + ".mp3");
            if (custom.isFile()) {
                mp.setDataSource(custom.getAbsolutePath());
            } else {
                mp.setDataSource(unpack(tag).getAbsolutePath());
            }
            mp.setLooping(true);
            mp.setVolume(ducked ? DUCKED : BASE, ducked ? DUCKED : BASE);
            mp.prepare();
            mp.start();
            player = mp;
            current = tag;
            paused = false;
        } catch (Throwable error) {
            Logs.add("bgm: play " + tag + " failed: " + error);
            stop();
        }
    }

        /** 播本地音乐文件（files/bgm/custom-…）。 */
    private static void playFile(String mode) {
        if (mode.equals(current) && player != null && !paused) {
            return;
        }
        String name = mode.substring("file:".length());
        File file = new File(App.dir("bgm"), name);
        if (!file.isFile()) {
            Logs.add("bgm: missing custom file " + name);
            stop();
            return;
        }
        stop();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setDataSource(file.getAbsolutePath());
            mp.setLooping(true);
            mp.setVolume(ducked ? DUCKED : BASE, ducked ? DUCKED : BASE);
            mp.prepare();
            mp.start();
            player = mp;
            current = mode;
            paused = false;
        } catch (Throwable error) {
            Logs.add("bgm: play file " + name + " failed: " + error);
            stop();
        }
    }
/**
     * 随包的 mp3 在 APK 里会被压过，不能直接当 file descriptor 播；
     * 第一次用时把它解到 files/bgm_pack/ 下，之后就用那个文件。
     */
    private static File unpack(String tag) throws java.io.IOException {
        // 换过一批曲子就换目录：老版本解出来的缓存文件不能混用
        File dir = App.dir("bgm_pack_v2");
        File out = new File(dir, tag + ".mp3");
        if (out.isFile() && out.length() > 0) {
            return out;
        }
        java.io.InputStream in = App.context().getAssets().open("bgm/" + tag + ".mp3");
        try {
            java.io.FileOutputStream stream = new java.io.FileOutputStream(out);
            try {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    stream.write(buffer, 0, read);
                }
                stream.getFD().sync();
            } finally {
                stream.close();
            }
        } finally {
            in.close();
        }
        return out;
    }

    static void stop() {
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignored) {
            }
            try {
                player.release();
            } catch (Throwable ignored) {
            }
            player = null;
        }
        current = null;
        paused = false;
    }

    /** 切到设置页、App 进后台时停一下，回来接着放同一首。 */
    static void pause() {
        if (player != null && player.isPlaying()) {
            try {
                player.pause();
            } catch (Throwable ignored) {
            }
        }
        paused = true;
    }

    static void resume() {
        if (muted()) {
            return;
        }
        if (!paused) {
            if (player == null) {
                reapply();
            }
            return;
        }
        paused = false;
        if (player != null) {
            try {
                player.start();
                return;
            } catch (Throwable ignored) {
            }
        }
        String tag = current;
        current = null;
        if (tag != null) {
            play(tag);
        } else {
            reapply();
        }
    }

    /** 以后接朗读：说话时压低，说完抬回来。 */
    static void duck(boolean on) {
        if (ducked == on) {
            return;
        }
        ducked = on;
        if (player != null) {
            try {
                float level = on ? DUCKED : BASE;
                player.setVolume(level, level);
            } catch (Throwable ignored) {
            }
        }
    }
}
