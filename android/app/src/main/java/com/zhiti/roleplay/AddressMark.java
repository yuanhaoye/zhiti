package com.zhiti.roleplay;

/**
 * 她在戏里定下「怎么称呼你」时，会在消息末尾单独写一行 [[称呼:大哥]]。
 * 这一行是给系统看的：不进气泡、不进记忆、不朗读。这里负责取出来、擦干净。
 */
final class AddressMark {

    private static final String OPEN = "[[称呼:";
    private static final String OPEN_WIDE = "[[稱呼:";
    private static final String CLOSE = "]]";

    private AddressMark() {
    }

    /** 取最后一条标记里的称呼；没有就返回空串。 */
    static String pick(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String open = text.contains(OPEN) ? OPEN : (text.contains(OPEN_WIDE) ? OPEN_WIDE : "");
        if (open.isEmpty()) {
            return "";
        }
        int at = text.lastIndexOf(open);
        int end = text.indexOf(CLOSE, at + open.length());
        if (end < 0) {
            return "";
        }
        return text.substring(at + open.length(), end).trim();
    }

    /** 把所有标记（独占的那一行一起）擦掉，剩下的才是给她看的正文。 */
    static String strip(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = text;
        for (String open : new String[]{OPEN, OPEN_WIDE}) {
            int at;
            while ((at = out.indexOf(open)) >= 0) {
                int end = out.indexOf(CLOSE, at + open.length());
                if (end < 0) {
                    out = out.substring(0, at);
                    break;
                }
                int lineStart = out.lastIndexOf('\n', at) + 1;
                int lineEnd = out.indexOf('\n', end);
                boolean alone = out.substring(lineStart, at).trim().isEmpty()
                        && (lineEnd < 0 || out.substring(end + CLOSE.length(), lineEnd).trim().isEmpty());
                if (alone) {
                    out = out.substring(0, lineStart) + (lineEnd < 0 ? "" : out.substring(lineEnd + 1));
                } else {
                    out = out.substring(0, at) + out.substring(end + CLOSE.length());
                }
            }
        }
        while (out.endsWith("\n\n")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }
}