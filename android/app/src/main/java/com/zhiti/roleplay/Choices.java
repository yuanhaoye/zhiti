package com.zhiti.roleplay;

import java.util.ArrayList;
import java.util.List;

/**
 * 剧情模式的「做选择题」：模型在回复末尾附一行
 * <pre>[[选项]]去后院看一眼｜问沈雾旧案卷宗｜装作没事回房</pre>
 * 客户端把这一行从正文里剥掉，变成输入框上方的 2–3 个 chip；点一下就把这句话发出去。
 *
 * <p>为什么放在同一次回复里：不额外请求、不额外延迟，模型也最清楚这一拍能做什么。</p>
 */
final class Choices {

    static final String MARK = "[[选项]]";

    final List<String> options = new ArrayList<>();
    String text = "";

    private Choices() {
    }

    /** 切开正文与选项；顺手清掉流式过程中可能出现的半截标记。 */
    static Choices parse(String raw) {
        Choices out = new Choices();
        String value = raw == null ? "" : raw;
        int at = value.indexOf(MARK);
        if (at < 0) {
            out.text = value;
            return out;
        }
        out.text = value.substring(0, at);
        String tail = value.substring(at + MARK.length());
        // 只取标记后的第一行：后面若还有内容，算正文
        int breakAt = tail.indexOf('\n');
        String line = breakAt < 0 ? tail : tail.substring(0, breakAt);
        if (breakAt >= 0) {
            out.text = out.text + tail.substring(breakAt);
        }
        for (String piece : line.split("[｜|/]")) {
            String one = piece.trim();
            if (one.isEmpty()) {
                continue;
            }
            if (one.length() > 40) {
                one = one.substring(0, 40);
            }
            out.options.add(one);
            if (out.options.size() >= 3) {
                break;
            }
        }
        out.text = out.text.trim();
        return out;
    }

    /** 流式显示用：还没收完时，把标记和它后面的东西藏起来。 */
    static String stripForDisplay(String raw) {
        String value = raw == null ? "" : raw;
        int at = value.indexOf(MARK);
        if (at >= 0) {
            return value.substring(0, at).trim();
        }
        // 半截标记（[[选、[[选项）先切掉，别让它闪出来
        int cut = value.lastIndexOf("[[");
        if (cut >= 0 && !value.substring(cut).contains("]]")) {
            String tail = value.substring(cut);
            if (MARK.startsWith(tail) || "[".startsWith(tail.substring(0, Math.min(1, tail.length())))) {
                return value.substring(0, cut).trim();
            }
        }
        return value;
    }
}
