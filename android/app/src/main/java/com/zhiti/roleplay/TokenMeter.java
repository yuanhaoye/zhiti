package com.zhiti.roleplay;

/**
 * 云端 token 账本：只记账号和自定义接口的用量，本地模型不计。
 *
 * <p>账本只做三件事：今天用了多少、一共用了多少、上一次一轮的输入/输出。
 * 数字来自服务端返回的 usage；自定义接口不报 usage 时退化成按字数估算
 * （{@link Tokens#estimate}），界面会标「估算」。
 */
final class TokenMeter {

    private static final String DAY = "tok_day";
    private static final String DAY_IN = "tok_in_day";
    private static final String DAY_OUT = "tok_out_day";
    private static final String ALL_IN = "tok_in_all";
    private static final String ALL_OUT = "tok_out_all";
    private static final String LAST = "tok_last";

    private TokenMeter() {
    }

    /** 一次请求的账：输入、输出、是不是服务端报的准确值。 */
    static synchronized void add(int input, int output, boolean exact) {
        if (input <= 0 && output <= 0) {
            return;
        }
        String today = today();
        boolean newDay = !today.equals(App.prefs().getString(DAY, ""));
        long dayIn = newDay ? 0 : App.prefs().getLong(DAY_IN, 0);
        long dayOut = newDay ? 0 : App.prefs().getLong(DAY_OUT, 0);
        long allIn = App.prefs().getLong(ALL_IN, 0);
        long allOut = App.prefs().getLong(ALL_OUT, 0);
        App.prefs().edit()
                .putString(DAY, today)
                .putLong(DAY_IN, dayIn + Math.max(0, input))
                .putLong(DAY_OUT, dayOut + Math.max(0, output))
                .putLong(ALL_IN, allIn + Math.max(0, input))
                .putLong(ALL_OUT, allOut + Math.max(0, output))
                .putLong(LAST, System.currentTimeMillis())
                .putBoolean("tok_last_exact", exact)
                .putInt("tok_last_in", input)
                .putInt("tok_last_out", output)
                .apply();
    }

    /** 「今日 输入 12.3k · 输出 4.5k」这种一行。 */
    static String dayLine() {
        if (!today().equals(App.prefs().getString(DAY, ""))) {
            return "今日 输入 0 · 输出 0";
        }
        return "今日 输入 " + human(App.prefs().getLong(DAY_IN, 0))
                + " · 输出 " + human(App.prefs().getLong(DAY_OUT, 0));
    }

    static String totalLine() {
        return "累计 输入 " + human(App.prefs().getLong(ALL_IN, 0))
                + " · 输出 " + human(App.prefs().getLong(ALL_OUT, 0));
    }

    static String lastLine() {
        long at = App.prefs().getLong(LAST, 0);
        if (at <= 0) {
            return "还没有云端对话";
        }
        int in = App.prefs().getInt("tok_last_in", 0);
        int out = App.prefs().getInt("tok_last_out", 0);
        boolean exact = App.prefs().getBoolean("tok_last_exact", true);
        return "上一次 " + human(in) + " → " + human(out) + (exact ? "" : "（估算）");
    }

    static String json() {
        return "{\"dayIn\":" + dayIn() + ",\"dayOut\":" + dayOut()
                + ",\"allIn\":" + App.prefs().getLong(ALL_IN, 0)
                + ",\"allOut\":" + App.prefs().getLong(ALL_OUT, 0) + "}";
    }

    private static long dayIn() {
        return today().equals(App.prefs().getString(DAY, "")) ? App.prefs().getLong(DAY_IN, 0) : 0;
    }

    private static long dayOut() {
        return today().equals(App.prefs().getString(DAY, "")) ? App.prefs().getLong(DAY_OUT, 0) : 0;
    }

    private static String today() {
        return new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ROOT)
                .format(new java.util.Date());
    }

    /** 12345 → 12.3k，省得设置页一行放不下。 */
    private static String human(long value) {
        if (value < 1000) {
            return String.valueOf(value);
        }
        if (value < 1_000_000) {
            return String.format(java.util.Locale.ROOT, "%.1fk", value / 1000.0);
        }
        return String.format(java.util.Locale.ROOT, "%.2fM", value / 1_000_000.0);
    }
}
