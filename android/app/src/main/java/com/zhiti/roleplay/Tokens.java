package com.zhiti.roleplay;

/** Rough token estimate, good enough to keep the prompt inside a budget. */
final class Tokens {

    private Tokens() {
    }

    /**
     * CJK characters cost about one token each, ASCII about a quarter. The
     * estimate errs high on purpose: exceeding the window is worse than
     * dropping one exchange earlier.
     */
    static int estimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int ascii = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x2E80) {
                cjk++;
            } else if (!java.lang.Character.isWhitespace(c)) {
                ascii++;
            }
        }
        return cjk + (ascii + 3) / 4;
    }

    static int estimate(Store.Msg message) {
        return estimate(message.content) + estimate(message.memory) + 4;
    }

    /** Tokens the request will cost for the given slice of history. */
    static int estimate(java.util.List<Store.Msg> messages, int from) {
        int total = 0;
        for (int i = Math.max(0, from); i < messages.size(); i++) {
            total += estimate(messages.get(i));
        }
        return total;
    }
}
