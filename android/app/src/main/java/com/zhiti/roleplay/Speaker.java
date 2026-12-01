package com.zhiti.roleplay;

import java.util.LinkedList;

/**
 * 朗读队列：文字按句进来，后台一条一条合成、播放。
 *
 * <p>合成比播放快（实测 RTF≈0.4），所以一句话在放的时候下一句已经在算了，听起来是连着说的。
 * 新的一轮开始、点停止、切走对话都要 {@link #stop()}——它会让正在放的那句立刻闭嘴。
 */
final class Speaker {

    private static final LinkedList<String> QUEUE = new LinkedList<>();
    private static Thread worker;
    private static volatile int generation;
    private static volatile boolean speaking;

    private Speaker() {
    }

    /** 说话队列清空时通知一声，界面好把「停止」图标换回「播放」。 */
    interface Idle {
        void onIdle();
    }

    private static volatile Idle idle;

    static void setIdle(Idle callback) {
        idle = callback;
    }

    static boolean speaking() {
        return speaking;
    }

    /** 要不要朗读这一轮（设置里开着、而且模型在）。 */
    static boolean enabled() {
        return App.prefs().getBoolean("tts_speak", false) && Tts.hasModel();
    }

    static float speed() {
        return App.prefs().getFloat("tts_speed", 1.0f);
    }

    static void say(String sentence) {
        if (!enabled()) {
            return;
        }
        String text = clean(sentence);
        if (text.isEmpty()) {
            return;
        }
        synchronized (QUEUE) {
            QUEUE.add(text);
        }
        start();
    }

    private static void start() {
        if (worker != null && worker.isAlive()) {
            return;
        }
        worker = new Thread(Speaker::loop, "tts-speaker");
        worker.start();
    }

    private static void loop() {
        int mine = generation;
        speaking = true;
        Bgm.duck(true);
        try {
            while (mine == generation) {
                String next;
                synchronized (QUEUE) {
                    next = QUEUE.poll();
                }
                if (next == null) {
                    break;
                }
                int[] rate = new int[1];
                float[] samples = Tts.speak(next, 0, speed(), rate);
                if (samples == null) {
                    continue;
                }
                if (mine != generation) {
                    // 停止或新一轮开始时，正在合成的那句直接丢掉，不发声
                    Logs.add("tts: dropped (cancelled) " + next.length() + " chars");
                    continue;
                }
                Tts.play(samples, rate[0], () -> mine != generation);
            }
        } finally {
            boolean more;
            synchronized (QUEUE) {
                more = !QUEUE.isEmpty();
            }
            if (mine == generation && more) {
                // 队列里又来了一句：交给下一次线程
                speaking = false;
                Bgm.duck(false);
                start();
            } else {
                speaking = false;
                Bgm.duck(false);
                Idle callback = idle;
                if (callback != null) {
                    callback.onIdle();
                }
            }
        }
    }

    /** 立刻停：清队列、让当前这句闭嘴。 */
    static void stop() {
        generation++;
        synchronized (QUEUE) {
            QUEUE.clear();
        }
        speaking = false;
        Bgm.duck(false);
    }

    /** 试听 / 手动念某一条：不看设置，按句拆开排队，第一句很快就出声。 */
    static void preview(String text) {
        java.util.List<String> pieces = split(text);
        if (pieces.isEmpty()) {
            return;
        }
        stop();
        synchronized (QUEUE) {
            QUEUE.addAll(pieces);
        }
        worker = new Thread(Speaker::loop, "tts-preview");
        worker.start();
    }

    /**
     * 朗读前的清洗：代码块、markdown 符号、html 标签都不念。
     */
    static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw;
        text = text.replaceAll("(?s)```.*?```", " ");
        text = text.replaceAll("<[^>]+>", " ");
        text = text.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        text = text.replaceAll("[*_`#>]+", "");
        text = text.replaceAll("[~\\[\\]{}|]+", "");
        text = text.replaceAll("\\s+", " ");
        return text.trim();
    }

    /** 一轮回答结束时，把还没念的尾巴送进来。 */
    static void flush(String rest) {
        if (rest == null || rest.trim().isEmpty()) {
            return;
        }
        for (String piece : split(rest)) {
            say(piece);
        }
    }

    /** 从一段文字里挑出完整的句子，返回最后一句的结束位置（没找到返回 -1）。 */
    static int lastSentenceEnd(String text) {
        int end = -1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '!' || c == '?'
                    || c == '；' || c == ';' || c == '\n' || c == '…') {
                end = i + 1;
            }
        }
        return end;
    }

    static java.util.List<String> split(String text) {
        java.util.List<String> out = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            current.append(c);
            if (c == '。' || c == '！' || c == '？' || c == '!' || c == '?'
                    || c == '；' || c == ';' || c == '\n' || c == '…') {
                String piece = current.toString().trim();
                current.setLength(0);
                if (clean(piece).length() >= 2) {
                    out.add(piece);
                }
            }
        }
        String tail = current.toString().trim();
        if (clean(tail).length() >= 2) {
            out.add(tail);
        }
        return out;
    }
}
