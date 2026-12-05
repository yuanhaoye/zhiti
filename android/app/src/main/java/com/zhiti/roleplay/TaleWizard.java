package com.zhiti.roleplay;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 故事模式开场：点一个题材，选今天扮谁，幕后编剧把三幕写好，然后开演。
 *
 * <p>用户只在这里有决策权；幕一拉开，世界归她。
 */
final class TaleWizard {

    interface Done {
        void ready(Tale tale);
    }

    static final String OUTLINE = "你既是编剧，也是这出戏的主角。"
            + "按用户点单的题材，写一出五幕的连续剧（第一季），用户是戏里的配角，走进你已经搭好的场子。\n"
            + "硬要求：\n"
            + "1. 五幕，每幕 3–4 拍；每一拍写成「一个局面 + 这一拍要完成什么」，一句话，能被演员直接演出来（不要写成赶场的事件清单）。整套戏要有起承转合，"
            + "不是把三幕拆碎——第一幕把人立起来，第二幕起疑，第三幕逼到墙角，第四幕翻底，第五幕收场。\n"
            + "2. 世界有它的硬规矩（时辰、银钱、门禁、谁拳头大），配角改不了。\n"
            + "3. 最后一幕的高潮里要留一个只有那个配角能做的小动作（比如他能碰到、能递出、能按下的东西），"
            + "无论他做不做，这个动作都会成真。\n"
            + "4. 主角要有自己的目的和秘密，别一上来就交底；秘密可以留到第四幕才露。\n"
            + "5. 健康、合法，不含色情、未成年人相关或过度血腥。\n"
            + "6. 每一幕的 summary 写成**戏里发生的事**（谁在哪里做了什么），不要写「触发某个动作」"
            + "「完成某个任务」这种机制话——用户会看到这段梗概。\n"
            + "只输出 JSON，不要解释：\n"
            + "{\"title\":\"剧名 2-6 字\",\"genre\":\"题材\",\"herGoal\":\"她的秘密目的，30 字内\","
            + "\"userRole\":\"用户在这出戏里的身份，2-6 字\","
            + "\"acts\":[{\"title\":\"幕名\",\"summary\":\"这一幕发生什么，30 字内\","
            + "\"beats\":[\"第一拍\",\"第二拍\",\"第三拍\",\"第四拍\"]}]}";
    private final Activity host;
    private final CharacterCard card;
    private final Tale previous;
    private final Done done;
    private final Dialog dialog;
    private LinearLayout messages;
    private ScrollView scroller;
    private LinearLayout actions;
    private EditText input;
    private TextView send;

    private final ChatClient client = new ChatClient(true);
    private boolean busy;
    private boolean retried;
    private String theme = "";
    private String role = "";
    private int phase;

    private TaleWizard(Activity host, CharacterCard card, Tale previous, Done done) {
        this.host = host;
        this.card = card;
        this.previous = previous;
        this.done = done;
        dialog = new Dialog(host, Theme.fullScreenTheme());
        dialog.setContentView(build());
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    static void open(Activity host, CharacterCard card, Done done) {
        new TaleWizard(host, card, null, done).show();
    }

    /** 续写：同一个说书人、同一张卡，但下一段是全新的故事。 */
    static void open(Activity host, CharacterCard card, Tale previous, Done done) {
        new TaleWizard(host, card, previous, done).show();
    }

    // ---------------------------------------------------------------- 布局

    private View build() {
        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.BG);

        root.addView(header());

        messages = new LinearLayout(host);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(Theme.dp(host, 16), Theme.dp(host, 4),
                Theme.dp(host, 16), Theme.dp(host, 12));
        scroller = new ScrollView(host);
        scroller.setFillViewport(true);
        scroller.addView(messages);
        root.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setPadding(Theme.dp(host, 16), 0, Theme.dp(host, 16), 0);
        root.addView(actions);

        LinearLayout composer = new LinearLayout(host);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(Theme.dp(host, 14), Theme.dp(host, 8),
                Theme.dp(host, 14), Theme.dp(host, 14));

        input = new Field(host);
        input.setHint("一句话就行，比如「雨夜的末班车」");
        input.setHintTextColor(Theme.SUB);
        input.setTextSize(15);
        input.setTextColor(Theme.FG);
        input.setBackground(Theme.rounded(host, Theme.CARD, 18));
        input.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMaxLines(4);
        composer.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        send = new TextView(host);
        send.setText("↑");
        send.setTextSize(18);
        send.setTextColor(0xFFFFFFFF);
        send.setGravity(Gravity.CENTER);
        send.setBackground(Theme.rounded(host, Theme.PRIMARY, 22));
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                Theme.dp(host, 44), Theme.dp(host, 44));
        sendLp.leftMargin = Theme.dp(host, 10);
        send.setOnClickListener(v -> submit());
        Theme.pressable(send);
        composer.addView(send, sendLp);

        root.addView(composer);
        return root;
    }

    private View header() {
        LinearLayout bar = new LinearLayout(host);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(Theme.dp(host, 16), Theme.dp(host, 16),
                Theme.dp(host, 16), Theme.dp(host, 8));

        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(host);
        back.setText("取消");
        back.setTextSize(14);
        back.setTextColor(Theme.SUB);
        back.setPadding(0, Theme.dp(host, 4), Theme.dp(host, 12), Theme.dp(host, 4));
        back.setOnClickListener(v -> dialog.dismiss());
        Theme.pressable(back);
        row.addView(back);

        TextView title = new TextView(host);
        title.setText("故事模式 · 她来讲");
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextColor(Theme.FG);
        row.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(row);

        TextView sub = new TextView(host);
        sub.setText("说书人：" + (card == null ? "她" : card.name)
                + "。你先点单、选一个身份；幕一拉开，世界归她。");
        sub.setTextSize(12);
        sub.setTextColor(Theme.SUB);
        sub.setPadding(0, Theme.dp(host, 2), 0, 0);
        bar.addView(sub);
        return bar;
    }

    void show() {
        dialog.show();
        if (dialog.getWindow() != null) {
            final android.view.View root = dialog.getWindow().getDecorView();
            UiProbe.register(root);
            dialog.setOnDismissListener(d -> UiProbe.unregister(root));
        }
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
        if (previous != null) {
            theme = previous.genre;
            phase = 1;
            say("上一段到这儿收场了。这一段换一个新的故事，还是《" + previous.title + "》那个调子——"
                    + "但人和事都是新的，不接着上一段讲。今天你想扮谁？");
            roleChips();
        } else {
            say("想听一个什么样的故事？一句话，或者点下面一个题材。");
            genreChips();
        }
    }

    // ---------------------------------------------------------------- 气泡

    private void say(String text) {
        bubble(text, false);
    }

    private void me(String text) {
        bubble(text, true);
    }

    private void bubble(String text, boolean mine) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(Theme.TEXT_BODY - 1);
        view.setTextColor(Theme.FG);
        view.setLineSpacing(Theme.dp(host, 3), 1f);
        view.setBackground(Theme.rounded(host, mine ? Theme.USER_BUBBLE : Theme.CARD, 14));
        view.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        view.setMaxWidth((int) (host.getResources().getDisplayMetrics().widthPixels * 0.82f));

        LinearLayout row = new LinearLayout(host);
        row.setGravity(mine ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 8);
        row.addView(view, lp);
        messages.addView(row);
        scroller.post(() -> scroller.fullScroll(View.FOCUS_DOWN));
    }

    private void thinking(String text) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(Theme.TEXT_BODY - 2);
        view.setTextColor(Theme.SUB);
        view.setPadding(Theme.dp(host, 4), Theme.dp(host, 6), 0, 0);
        view.setTag("thinking");
        messages.addView(view);
        scroller.post(() -> scroller.fullScroll(View.FOCUS_DOWN));
    }

    private void clearThinking() {
        for (int i = messages.getChildCount() - 1; i >= 0; i--) {
            View child = messages.getChildAt(i);
            if (child instanceof TextView && "thinking".equals(child.getTag())) {
                messages.removeViewAt(i);
                return;
            }
        }
    }

    // ---------------------------------------------------------------- 交互

    private void genreChips() {
        actions.removeAllViews();
        String[] genres = {"废土", "悬疑", "宗门", "都市", "校园", "江湖", "恐怖"};
        actions.addView(chipRow(genres, text -> {
            input.setText(text + "题材，你来编。");
            input.setSelection(input.getText().length());
        }));
    }

    private void roleChips() {
        actions.removeAllViews();
        String[] roles = {"小跟班", "过路的客人", "新来的学徒", "被救的人", "对头那边的人"};
        TextView tip = new TextView(host);
        tip.setText("今天你想扮谁？定了就封盘，戏里换不了。");
        tip.setTextSize(12);
        tip.setTextColor(Theme.SUB);
        tip.setPadding(0, Theme.dp(host, 4), 0, Theme.dp(host, 6));
        actions.addView(tip);
        actions.addView(chipRow(roles, text -> {
            input.setText(text);
            input.setSelection(input.getText().length());
        }));
    }

    /** 题材/身份 chips：放不下就自动换行，别让最后一枚被屏幕边切掉。 */
    private View chipRow(String[] values, final OnChip pick) {
        LinearLayout column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);

        int max = host.getResources().getDisplayMetrics().widthPixels - Theme.dp(host, 56);
        LinearLayout row = newRow();
        int used = 0;
        for (final String value : values) {
            TextView chip = new TextView(host);
            chip.setText(value);
            chip.setTextSize(12);
            chip.setTextColor(Theme.PRIMARY);
            chip.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 14));
            chip.setPadding(Theme.dp(host, 12), Theme.dp(host, 6),
                    Theme.dp(host, 12), Theme.dp(host, 6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Theme.dp(host, 6);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> pick.onPick(value));
            Theme.pressable(chip);

            chip.measure(android.view.View.MeasureSpec.makeMeasureSpec(0,
                            android.view.View.MeasureSpec.UNSPECIFIED),
                    android.view.View.MeasureSpec.makeMeasureSpec(0,
                            android.view.View.MeasureSpec.UNSPECIFIED));
            int width = chip.getMeasuredWidth() + lp.rightMargin;
            if (used + width > max && used > 0) {
                column.addView(row);
                row = newRow();
                used = 0;
            }
            row.addView(chip);
            used += width;
        }
        column.addView(row);
        return column;
    }

    private LinearLayout newRow() {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, 0, 0, Theme.dp(host, 6));
        return row;
    }
    private interface OnChip {
        void onPick(String value);
    }

    private void submit() {
        if (busy) {
            return;
        }
        String text = input.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        input.setText("");
        if (phase == 0) {
            theme = text;
            me(text);
            phase = 1;
            say("记下了。那今天你想扮谁？随便点一个，或者自己说。");
            roleChips();
        } else if (phase == 1) {
            role = text;
            me(text);
            phase = 2;
            askOutline();
        } else if (phase == 2) {
            // 不满意就再说一句，让编剧重编
            me(text);
            theme = theme + "\n补充：" + text;
            askOutline();
        }
    }

    private void askOutline() {
        busy = true;
        actions.removeAllViews();
        thinking("编剧在幕后搭台子…");
        List<Store.Msg> wire = new ArrayList<>();
        StringBuilder ask = new StringBuilder();
        ask.append("题材：").append(theme).append("\n");
        ask.append("用户想扮：").append(role.isEmpty() ? "随便" : role).append("\n");
        if (card != null) {
            ask.append("主角是「").append(card.name).append("」");
            if (!card.summary().isEmpty()) {
                ask.append("：").append(card.summary());
            }
            ask.append("\n她的语气：").append(card.style).append("\n");
        }
        wire.add(new Store.Msg("user", ask.toString()));

        String outlinePrompt = PromptStore.get(PromptStore.TALE_OUTLINE);
        if (outlinePrompt == null) {
            outlinePrompt = OUTLINE;
        }
        client.send(wire, outlinePrompt, 2400, new ChatClient.Stream() {
            @Override
            public void onDelta(String value) {
            }

            @Override
            public void onDone(String full, double rate) {
                clearThinking();
                busy = false;
                Tale tale = build(full);
                if (tale == null) {
                    tale = buildLoose(full);
                }
                if (tale == null) {
                    // 多半是写到一半被 max_tokens 截断：记一笔，再让她重写一次完整的
                    Logs.add("tale: outline unparsable, " + (full == null ? 0 : full.length()) + " chars");
                    if (full != null) {
                        Logs.add("tale: raw=" + full.replace("\n", " "));
                        String head = full.substring(0, Math.min(120, full.length()));
                        String tail = full.substring(Math.max(0, full.length() - 160));
                        Logs.add("tale: head=" + head.replace("\n", " ") + " | tail=" + tail.replace("\n", " "));
                    }
                    if (!retried) {
                        retried = true;
                        say("刚才那一版没写完，我重写一遍。");
                        askOutline();
                        return;
                    }
                    say("编剧卡住了，再给我一句更具体的？");
                    phase = 0;
                    genreChips();
                    return;
                }
                showOutline(tale);
            }

            @Override
            public void onError(String message) {
                clearThinking();
                busy = false;
                say(message);
                phase = 0;
                genreChips();
            }
        });
    }

    /** JSON 解析失败时，按结构用正则硬抠：字段都在，只是格式有点脏。 */
    private Tale buildLoose(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replace("\r", " ").replace("\n", " ");
        java.util.regex.Pattern actPattern = java.util.regex.Pattern.compile(
                "\\{\\s*\"title\"\\s*:\\s*\"([^\"]*)\"\\s*,\\s*\"summary\"\\s*:\\s*\"([^\"]*)\""
                        + "\\s*,\\s*\"beats\"\\s*:\\s*\\[(.*?)\\]\\s*\\}");
        java.util.regex.Matcher matcher = actPattern.matcher(s);
        Tale tale = new Tale();
        tale.title = pick(s, "title");
        tale.genre = pick(s, "genre");
        tale.herGoal = pick(s, "herGoal");
        tale.userRole = pick(s, "userRole");
        while (matcher.find()) {
            Tale.Act act = new Tale.Act();
            act.title = matcher.group(1).trim();
            act.summary = matcher.group(2).trim();
            for (String beat : matcher.group(3).split("\",\"")) {
                String one = beat.replace("\"", "").replace("[", "").replace("]", "").trim();
                if (!one.isEmpty()) {
                    act.beats.add(one);
                }
            }
            if (!act.title.isEmpty() && !act.beats.isEmpty()) {
                tale.acts.add(act);
            }
        }
        if (tale.acts.size() < 3) {
            return null;
        }
        return tale;
    }

    private static String pick(String s, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").matcher(s);
        return m.find() ? m.group(1).trim() : "";
    }

    /** 从云端回复里截出 JSON，转成剧本。 */
    private Tale build(String raw) {
        JSONObject json = object(raw);
        if (json == null) {
            return null;
        }
        Tale tale = new Tale();
        tale.title = json.optString("title", "无题");
        tale.genre = json.optString("genre", theme);
        tale.herGoal = json.optString("herGoal", "");
        tale.userRole = json.optString("userRole", role);
        JSONArray acts = json.optJSONArray("acts");
        for (int i = 0; acts != null && i < acts.length(); i++) {
            JSONObject item = acts.optJSONObject(i);
            if (item == null) {
                continue;
            }
            Tale.Act act = new Tale.Act();
            act.title = item.optString("title", "第" + (i + 1) + "幕");
            act.summary = item.optString("summary", "");
            JSONArray beats = item.optJSONArray("beats");
            for (int j = 0; beats != null && j < beats.length(); j++) {
                String beat = beats.optString(j, "").trim();
                if (!beat.isEmpty()) {
                    act.beats.add(beat);
                }
            }
            if (act.beats.isEmpty()) {
                act.beats.add(act.summary);
            }
            tale.acts.add(act);
        }
        return tale.acts.isEmpty() ? null : tale;
    }

    private static JSONObject object(String raw) {
        if (raw == null) {
            return null;
        }
        int start = raw.indexOf('{');
        if (start < 0) {
            return null;
        }
        // 模型常在字符串里直接换行，org.json 会因此报错；JSON 里换行本来就没有意义，统一换掉
        String body = raw.substring(start).replace("\r", " ").replace("\n", " ");
        int end = body.lastIndexOf('}');
        if (end > 0) {
            try {
                return new JSONObject(body.substring(0, end + 1));
            } catch (Throwable ignored) {
                // 落到下面补齐括号再试
            }
        }
        try {
            return new JSONObject(balance(body));
        } catch (Throwable error) {
            return null;
        }
    }

    /** 模型写到一半被 max_tokens 掐断时，把没闭合的 {} [] 补上。 */
    private static String balance(String body) {
        StringBuilder out = new StringBuilder();
        int braces = 0;
        int brackets = 0;
        boolean inString = false;
        boolean escape = false;
        for (int i = 0; i < body.length(); i++) {
            char ch = body.charAt(i);
            out.append(ch);
            if (inString) {
                if (escape) {
                    escape = false;
                } else if (ch == '\\') {
                    escape = true;
                } else if (ch == '"') {
                    inString = false;
                }
                continue;
            }
            if (ch == '"') {
                inString = true;
            } else if (ch == '{') {
                braces++;
            } else if (ch == '}') {
                braces--;
            } else if (ch == '[') {
                brackets++;
            } else if (ch == ']') {
                brackets--;
            }
        }
        if (inString) {
            out.append('"');
        }
        for (int i = 0; i < brackets; i++) {
            out.append(']');
        }
        for (int i = 0; i < braces; i++) {
            out.append('}');
        }
        return out.toString();
    }

    private void showOutline(final Tale tale) {
        actions.removeAllViews();
        say("《" + tale.title + "》　" + tale.genre + "\n你扮：" + tale.userRole
                + "\n\n" + tale.recap());

        final EditText call = new Field(host);
        call.setSingleLine(true);
        call.setTextSize(13);
        call.setHint("她这一局怎么称呼你（可留空，默认用角色卡上的）");
        call.setText(tale.address == null ? "" : tale.address);
        LinearLayout.LayoutParams callLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        callLp.topMargin = Theme.dp(host, 4);
        callLp.bottomMargin = Theme.dp(host, 2);
        actions.addView(call, callLp);

        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Theme.dp(host, 2), 0, Theme.dp(host, 6));

        TextView start = new TextView(host);
        start.setText("开演");
        start.setTextSize(14);
        start.setTextColor(0xFFFFFFFF);
        start.setGravity(Gravity.CENTER);
        start.setBackground(Theme.rounded(host, Theme.PRIMARY, 18));
        start.setPadding(Theme.dp(host, 22), Theme.dp(host, 9),
                Theme.dp(host, 22), Theme.dp(host, 9));
        start.setOnClickListener(v -> {
            tale.address = call.getText().toString().trim();
            dialog.dismiss();
            done.ready(tale);
        });
        Theme.pressable(start);
        row.addView(start);

        TextView again = new TextView(host);
        again.setText("重编一版");
        again.setTextSize(14);
        again.setTextColor(Theme.SUB);
        again.setPadding(Theme.dp(host, 18), Theme.dp(host, 9),
                Theme.dp(host, 10), Theme.dp(host, 9));
        again.setOnClickListener(v -> {
            phase = 2;
            say("行，再编一版。");
            askOutline();
        });
        Theme.pressable(again);
        row.addView(again);

        actions.addView(row);
        input.setHint("不满意就再说一句，比如「换个更狠的开头」");
    }
}
