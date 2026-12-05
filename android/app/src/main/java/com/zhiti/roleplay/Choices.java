package com.zhiti.roleplay;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 剧情模式的「做选择题」：模型在回复末尾附一行
 * <pre>[[选项]]去后院看一眼｜问沈雾旧案卷宗｜装作没事回房</pre>
 * 客户端把这一行从正文里剥掉，变成 AI 气泡下方的 2–3 个小气泡。
 *
 * <p>现实里模型经常不守格式：漏掉标记、用全角括号、或者干脆只写「甲｜乙｜丙」。
 * 所以解析分三层：标准标记 → 标记变体 → 末行兜底（≥2 个分隔符且每段都短）。</p>
 */
final class Choices {

    static final String MARK = "[[选项]]";

    /** 标记的几种写法：[[选项]]、［［选项］］、【选项】、（选项）。 */
    private static final Pattern MARK_PATTERN = Pattern.compile(
            "\\[\\[\\s*选项\\s*\\]\\]|［［\\s*选项\\s*］］|【选项】|（选项）|\\(选项\\)");

    final List<String> options = new ArrayList<>();
    String text = "";

    private Choices() {
    }

    /** 切开正文与选项；顺手清掉流式过程中可能出现的半截标记。 */
    static Choices parse(String raw) {
        Choices out = new Choices();
        String value = raw == null ? "" : raw;

        Matcher matcher = MARK_PATTERN.matcher(value);
        if (matcher.find()) {
            out.text = value.substring(0, matcher.start());
            String tail = value.substring(matcher.end());
            int breakAt = tail.indexOf('\n');
            String line = breakAt < 0 ? tail : tail.substring(0, breakAt);
            if (breakAt >= 0) {
                out.text = out.text + tail.substring(breakAt);
            }
            collect(out, line);
            out.text = out.text.trim();
            if (!out.options.isEmpty()) {
                return out;
            }
        }

        // 兜底：模型没写标记，但把选项当正文最后一行写了
        String guessed = guessLastLine(value, out);
        if (guessed != null) {
            return out;
        }
        out.text = value;
        return out;
    }

    /** 流式显示用：还没收完时，把标记和它后面的东西藏起来。 */
    static String stripForDisplay(String raw) {
        String value = raw == null ? "" : raw;
        Matcher matcher = MARK_PATTERN.matcher(value);
        if (matcher.find()) {
            return value.substring(0, matcher.start()).trim();
        }
        // 半截标记（[[选、［［选、[[选项）先切掉，别让它闪出来
        int cut = value.lastIndexOf("[[");
        if (cut < 0) {
            cut = value.lastIndexOf("［［");
        }
        if (cut >= 0) {
            String tail = value.substring(cut);
            if (!tail.contains("]]") && !tail.contains("］］") && tail.length() <= 8
                    && (MARK.startsWith(tail) || "[[选项]]".startsWith(tail)
                    || "［［选项］］".startsWith(tail))) {
                return value.substring(0, cut).trim();
            }
        }
        return value;
    }

    /** 末行兜底：最后一段非空行像不像「甲｜乙｜丙」。 */
    private static String guessLastLine(String value, Choices out) {
        String[] lines = value.split("\n");
        int last = -1;
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!lines[i].trim().isEmpty()) {
                last = i;
                break;
            }
        }
        if (last < 0) {
            return null;
        }
        String line = lines[last].trim();
        if (line.length() > 90) {
            return null;
        }
        int bars = 0;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '｜' || ch == '|' || ch == '/') {
                bars++;
            }
        }
        if (bars < 2) {
            return null;
        }
        List<String> pieces = split(line);
        if (pieces.size() < 3 || pieces.size() > 4) {
            return null;
        }
        for (String one : pieces) {
            if (one.isEmpty() || one.length() > 20) {
                return null;
            }
        }
        // 用得上：把这行从正文里去掉
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < last; i++) {
            body.append(lines[i]).append('\n');
        }
        out.text = body.toString().trim();
        out.options.addAll(pieces);
        if (out.options.size() > 3) {
            out.options.subList(3, out.options.size()).clear();
        }
        return line;
    }

    /** 原样切分（不截断）：兜底判断要看真实长度，截了就会把长句误当成选项。 */
    private static List<String> split(String line) {
        List<String> list = new ArrayList<>();
        for (String piece : line.split("[｜|/]")) {
            String one = piece.trim();
            if (!one.isEmpty()) {
                list.add(one);
            }
        }
        return list;
    }

    private static void collect(Choices out, String line) {
        for (String one : split(line)) {
            out.options.add(one.length() > 20 ? one.substring(0, 20) : one);
            if (out.options.size() >= 3) {
                break;
            }
        }
    }
}
