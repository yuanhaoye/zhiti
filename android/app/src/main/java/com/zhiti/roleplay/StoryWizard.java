package com.zhiti.roleplay;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 剧情模式的向导：云端编剧带着用户把故事定下来。
 *
 * <p>三步：说题材 → 三个方向里挑一个 → 看分章大纲、确认开局。
 * 内容边界写在系统提示里，界面上不出现任何限制字样。
 */
final class StoryWizard {

    interface Done {
        void ready(CharacterCard star, Story story);
    }

    private static final String DIRECTIONS = "你是「智体.AI工坊」的编剧，正在和用户一起定一部角色扮演剧情。\n"
            + "用户会给一个题材或一句话，你给出三个明显不同的故事方向供他挑。\n"
            + "只输出 JSON，不要任何解释、不要代码块标记：\n"
            + "{\"directions\":[{\"title\":\"不超过 12 字\",\"logline\":\"一句话讲清开局和悬念，不超过 45 字\","
            + "\"tone\":\"基调，四五个字\",\"chapters\":5}]}\n"
            + "要求：三个方向要真的不一样（比如一个悬疑、一个温情、一个冒险）；章节数取 4 到 6；"
            + "故事必须健康、合法，不含色情、未成年人相关或过度血腥的内容；用户的要求涉及这些就换一个安全的方向。";

    static final String OUTLINE = "你是「智体.AI工坊」的编剧。根据用户给的题材和方向，写一份分章大纲。\n"
            + "只输出 JSON，不要任何解释、不要代码块标记：\n"
            + "{\"title\":\"故事名\",\"tone\":\"基调\",\"logline\":\"一句话梗概\","
            + "\"world\":\"这个世界的时代、地方、规矩，2 到 3 句，只写世界不写某个人的私事\","
            + "\"rules\":[\"这个世界的一条硬规则\",\"第二条\",\"第三条\"],"
            + "\"cast\":[{\"name\":\"角色名\",\"role\":\"主演或配角\",\"brief\":\"身份与定位，不超过 25 字\","
            + "\"species\":\"种族/身份，比如人类、猫娘、幽灵\",\"gender\":\"性别\","
            + "\"talent\":\"特长\",\"hobby\":\"爱好\",\"look\":\"外貌一两句\","
            + "\"persona\":\"性格，一两句\",\"style\":\"说话风格，一两句\","
            + "\"address\":\"她怎么称呼玩家\",\"taboo\":\"她绝不会做的事\"}],"
            + "\"chapters\":[{\"title\":\"章节名，不超过 10 字\",\"summary\":\"本章梗概，不超过 80 字\","
            + "\"goal\":\"本章阶段目标，不超过 30 字，要具体可执行\","
            + "\"reveal\":\"只有导演知道的隐藏信息，不超过 40 字\","
            + "\"beats\":[\"节拍一，不超过 20 字\",\"节拍二\",\"节拍三\"]}]}\n"
            + "要求：world 是这部戏的世界观，只写时代、地点、社会与硬规矩，2 到 3 句；rules 给 2 到 3 条"
            + "玩家必须遵守的硬规则（比如\"没有电\"、\"魔法有代价\"）；world 与 rules 一旦确认就不能再改，"
            + "所以只写不会随剧情变动的东西；4 到 6 章，逐章递进、最后一章收束；每章 2 到 3 个节拍；"
            + "cast 必须给 1 位「主演」（玩家主要对话、跟玩家有情感张力的那位）和 1 到 3 位「配角」，"
            + "每个角色都要能在剧情里派上用场，名字要符合题材；"
            + "故事必须健康、合法，不含色情、未成年人相关或过度血腥的内容。";

    private final Activity host;
    private final Done done;
    private final Dialog dialog;
    private final LinearLayout messages;
    private final ScrollView scroller;
    private final EditText input;
    private final LinearLayout actions;
    private final ChatClient client = new ChatClient(true);

    private boolean busy;
    private int phase; // 0 题材 / 1 方向 / 2 大纲
    private String theme = "";
    private String directionTitle = "";
    private String directionLogline = "";
    private String directionTone = "";
    private int directionChapters = 5;
    private Story preview;

    static void open(Activity host, Done done) {
        new StoryWizard(host, done).show();
    }

    private StoryWizard(Activity host, Done done) {
        this.host = host;
        this.done = done;
        this.dialog = new Dialog(host, Theme.fullScreenTheme());

        LinearLayout page = new LinearLayout(host);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Theme.BG);

        page.addView(header());

        scroller = new ScrollView(host);
        scroller.setFillViewport(true);
        messages = new LinearLayout(host);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(Theme.dp(host, 16), Theme.dp(host, 6),
                Theme.dp(host, 16), Theme.dp(host, 12));
        scroller.addView(messages);
        page.addView(scroller, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setPadding(Theme.dp(host, 16), 0, Theme.dp(host, 16), Theme.dp(host, 4));
        page.addView(actions, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout composer = new LinearLayout(host);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(Theme.dp(host, 12), Theme.dp(host, 6),
                Theme.dp(host, 12), Theme.dp(host, 12));
        input = new Field(host);
        input.setHint("说说你想演的故事…");
        input.setHintTextColor(Theme.SUB);
        input.setTextColor(Theme.FG);
        input.setTextSize(Theme.TEXT_BODY);
        input.setBackground(Theme.rounded(host, Theme.INPUT, 22));
        input.setPadding(Theme.dp(host, 18), Theme.dp(host, 10),
                Theme.dp(host, 18), Theme.dp(host, 10));
        input.setMaxLines(4);
        composer.addView(input, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView send = new TextView(host);
        send.setText("↑");
        send.setTextSize(18f);
        send.setTextColor(0xFFFFFFFF);
        send.setGravity(Gravity.CENTER);
        send.setBackground(Theme.rounded(host, Theme.PRIMARY, 22));
        send.setOnClickListener(v -> submit());
        Theme.pressable(send);
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                Theme.dp(host, 44), Theme.dp(host, 44));
        sendLp.leftMargin = Theme.dp(host, 8);
        composer.addView(send, sendLp);
        page.addView(composer);

        Window window = dialog.getWindow();
        if (window != null) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0f);
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Theme.BG));
            window.setGravity(Gravity.FILL);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.setContentView(page);
        dialog.setOnDismissListener(d -> client.cancel());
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
        say("想演一个什么样的故事？一句话就行——"
                + "比如「废土里捡到一艘船」「公司里没人知道我其实是卧底」。");
        genreChips();
    }

    // ---------------------------------------------------------------- 头部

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
        title.setText("剧情模式 · 和编剧聊故事");
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextColor(Theme.FG);
        row.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(row);

        TextView sub = new TextView(host);
        sub.setText("先定故事，编剧会连这一本需要的角色一起定下来");
        sub.setTextSize(12);
        sub.setTextColor(Theme.SUB);
        sub.setPadding(0, Theme.dp(host, 2), 0, 0);
        bar.addView(sub);
        return bar;
    }

    // ---------------------------------------------------------------- 消息气泡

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
        if (mine) {
            view.setBackground(Theme.rounded(host, Theme.USER_BUBBLE, 14));
            view.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                    Theme.dp(host, 14), Theme.dp(host, 10));
        } else {
            view.setBackground(Theme.rounded(host, Theme.CARD, 14));
            view.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                    Theme.dp(host, 14), Theme.dp(host, 10));
        }
        view.setMaxWidth((int) (host.getResources().getDisplayMetrics().widthPixels * 0.82f));

        LinearLayout row = new LinearLayout(host);
        row.setGravity(mine ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 8);
        row.addView(view, lp);
        messages.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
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
        String[] genres = {"废土", "悬疑", "宗门", "都市", "校园", "求生"};
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, 0, 0, Theme.dp(host, 6));
        for (String genre : genres) {
            TextView chip = new TextView(host);
            chip.setText(genre);
            chip.setTextSize(12);
            chip.setTextColor(Theme.PRIMARY);
            chip.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 14));
            chip.setPadding(Theme.dp(host, 12), Theme.dp(host, 6),
                    Theme.dp(host, 12), Theme.dp(host, 6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Theme.dp(host, 6);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                input.setText(genre + "题材，你来编。");
                input.setSelection(input.getText().length());
            });
            Theme.pressable(chip);
            row.addView(chip);
        }
        ScrollView horizontal = new ScrollView(host);
        horizontal.setHorizontalScrollBarEnabled(false);
        horizontal.addView(row);
        actions.addView(horizontal);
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
            askDirections();
        } else if (phase == 2) {
            // 大纲阶段用户还想改：交给编剧重写一版
            me(text);
            theme = theme + "\n补充：" + text;
            askOutline();
        }
    }

    private void askDirections() {
        busy = true;
        actions.removeAllViews();
        thinking("编剧在想三个方向…");
        List<Store.Msg> wire = new ArrayList<>();
        wire.add(new Store.Msg("user", "题材：" + theme));
        client.send(wire, DIRECTIONS, 700, new ChatClient.Stream() {
            @Override
            public void onDelta(String value) {
            }

            @Override
            public void onDone(String full, double rate) {
                clearThinking();
                busy = false;
                JSONObject json = object(full);
                JSONArray list = json == null ? null : json.optJSONArray("directions");
                if (list == null || list.length() == 0) {
                    say("我没想出来，再给我一句更具体的？");
                    return;
                }
                showDirections(list);
            }

            @Override
            public void onError(String message) {
                clearThinking();
                busy = false;
                say("编剧那边出了点问题：" + message);
            }
        });
    }

    private void showDirections(JSONArray list) {
        phase = 1;
        actions.removeAllViews();
        for (int i = 0; i < list.length(); i++) {
            JSONObject dir = list.optJSONObject(i);
            if (dir == null) {
                continue;
            }
            final String title = dir.optString("title", "");
            final String logline = dir.optString("logline", "");
            final String tone = dir.optString("tone", "");
            final int chapters = dir.optInt("chapters", 5);

            LinearLayout card = new LinearLayout(host);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Theme.rounded(host, Theme.CARD, 14));
            card.setPadding(Theme.dp(host, 14), Theme.dp(host, 12),
                    Theme.dp(host, 14), Theme.dp(host, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Theme.dp(host, 8);
            card.setLayoutParams(lp);

            TextView name = new TextView(host);
            name.setText((i + 1) + ". " + title);
            name.setTextSize(15);
            name.setTextColor(Theme.FG);
            name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            card.addView(name);

            TextView line = new TextView(host);
            line.setText(logline);
            line.setTextSize(12);
            line.setTextColor(Theme.SUB);
            line.setLineSpacing(Theme.dp(host, 2), 1f);
            line.setPadding(0, Theme.dp(host, 4), 0, 0);
            card.addView(line);

            TextView meta = new TextView(host);
            meta.setText((tone.isEmpty() ? "" : tone + " · ") + chapters + " 章");
            meta.setTextSize(11);
            meta.setTextColor(Theme.PRIMARY);
            meta.setPadding(0, Theme.dp(host, 4), 0, 0);
            card.addView(meta);

            card.setOnClickListener(v -> pickDirection(title, logline, tone, chapters));
            Theme.pressable(card);
            actions.addView(card);
        }
        say("挑一个方向，我就把它编成大纲。");
    }

    private void pickDirection(String title, String logline, String tone, int chapters) {
        if (busy) {
            return;
        }
        directionTitle = title;
        directionLogline = logline;
        directionTone = tone;
        directionChapters = chapters;
        me("就这个：" + title);
        askOutline();
    }

    private void askOutline() {
        busy = true;
        actions.removeAllViews();
        thinking("编剧在写分章大纲…");
        List<Store.Msg> wire = new ArrayList<>();
        String brief = "题材：" + theme
                + (directionTitle.isEmpty() ? "" : "\n方向：" + directionTitle + " · " + directionLogline)
                + (directionTone.isEmpty() ? "" : "\n基调：" + directionTone)
                + (directionTitle.isEmpty() ? "" : "\n章节数：" + directionChapters);
        wire.add(new Store.Msg("user", brief));
        String outlinePrompt = PromptStore.get(PromptStore.STORY_OUTLINE);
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
                JSONObject json = object(full);
                Story story = json == null ? null : build(json);
                if (story == null || story.chapters.isEmpty()) {
                    say("大纲没写成功，我再试一次？");
                    askOutline();
                    return;
                }
                preview = story;
                showOutline(story);
            }

            @Override
            public void onError(String message) {
                clearThinking();
                busy = false;
                say("大纲那边出了点问题：" + message);
            }
        });
    }

    private LinearLayout.LayoutParams barLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, topDp);
        return lp;
    }

    private void showOutline(Story story) {
        phase = 2;
        actions.removeAllViews();
        StringBuilder text = new StringBuilder();
        if (story.world != null && !story.world.isEmpty()) {
            text.append("【世界观 · 定死】\n").append(story.world).append('\n');
            for (String rule : story.rules) {
                text.append("· ").append(rule).append('\n');
            }
            text.append("\n");
        }
        text.append("《").append(story.title.isEmpty() ? "无题" : story.title).append("》");
        if (!story.tone.isEmpty()) {
            text.append(" · ").append(story.tone);
        }
        text.append('\n');
        for (int i = 0; i < story.chapters.size(); i++) {
            Story.Chapter chapter = story.chapters.get(i);
            text.append("\n第 ").append(i + 1).append(" 章 · ").append(chapter.title).append('\n');
            if (!chapter.goal.isEmpty()) {
                text.append("目标：").append(chapter.goal).append('\n');
            }
        }
        text.append("\n本剧人物：\n");
        text.append("· 主角｜你 —— 玩家自己扮演，下面可以补一点设定\n");
        if (!story.cast.isEmpty()) {
            for (Story.Cast member : story.cast) {
                text.append("· ").append(member.role.isEmpty() ? "配角" : member.role)
                        .append("｜").append(member.name);
                if (!member.brief.isEmpty()) {
                    text.append(" —— ").append(member.brief);
                }
                text.append('\n');
            }
        }
        say(text.toString());

        final android.widget.Switch multi = new android.widget.Switch(host);
        multi.setText("我也可以替剧中其他人物说话");
        multi.setTextSize(12);
        multi.setChecked(story.playerCast);
        Theme.tintSwitch(multi);
        LinearLayout.LayoutParams multiLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        multiLp.topMargin = Theme.dp(host, 6);
        actions.addView(multi, multiLp);

        TextView meLabel = new TextView(host);
        meLabel.setText("设置你的角色（主角）");
        meLabel.setTextSize(13);
        meLabel.setTextColor(Theme.FG);
        meLabel.setPadding(0, Theme.dp(host, 10), 0, Theme.dp(host, 2));
        actions.addView(meLabel);

        final EditText call = new Field(host);
        call.setSingleLine(true);
        call.setTextSize(13);
        call.setHint("你的名字（她这么叫你）");
        call.setText(story.playerName == null || story.playerName.isEmpty()
                ? (story.address == null ? "" : story.address) : story.playerName);
        actions.addView(call, barLp(6));

        final EditText myIdentity = new Field(host);
        myIdentity.setSingleLine(true);
        myIdentity.setTextSize(13);
        myIdentity.setHint("身份，一句话：比如「刚调来的调查员」");
        myIdentity.setText(story.playerIdentity == null ? "" : story.playerIdentity);
        actions.addView(myIdentity, barLp(4));

        final EditText myBrief = new Field(host);
        myBrief.setTextSize(13);
        myBrief.setHint("设定：外貌、性格、来历（可留空）");
        myBrief.setMinLines(2);
        myBrief.setText(story.playerBrief == null ? "" : story.playerBrief);
        actions.addView(myBrief, barLp(4));

        TextView start = new TextView(host);
        start.setText("就这样开局");
        start.setTextSize(15);
        start.setTextColor(0xFFFFFFFF);
        start.setGravity(Gravity.CENTER);
        start.setBackground(Theme.rounded(host, Theme.PRIMARY, 14));
        start.setPadding(0, Theme.dp(host, 12), 0, Theme.dp(host, 12));
        start.setOnClickListener(v -> {
            if (preview == null) {
                return;
            }
            preview.playerName = call.getText().toString().trim();
            preview.playerIdentity = myIdentity.getText().toString().trim();
            preview.playerBrief = myBrief.getText().toString().trim();
            preview.address = preview.playerName;
            preview.playerCast = multi.isChecked();
            CharacterCard star = createCards(preview);
            if (star == null) {
                say("角色没建出来，我再试一次？");
                return;
            }
            done.ready(star, preview);
            dialog.dismiss();
        });
        Theme.pressable(start);
        actions.addView(start, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView again = Theme.textButton(host, "重新编一版", Theme.SUB);
        again.setOnClickListener(v -> askOutline());
        LinearLayout.LayoutParams againLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        againLp.topMargin = Theme.dp(host, 6);
        actions.addView(again, againLp);

        TextView hint = new TextView(host);
        hint.setText("不满意就在下面说一句（比如「更黑暗一点」「主角换成女性」），编剧会重写。");
        hint.setTextSize(11);
        hint.setTextColor(Theme.SUB);
        hint.setPadding(0, Theme.dp(host, 6), 0, 0);
        actions.addView(hint);
    }

    /** 按大纲把这一本需要的人建出来：主演返回给聊天，配角只进导演提示。 */
    private CharacterCard createCards(Story story) {
        CharacterCard star = null;
        CharacterCard first = null;
        for (Story.Cast member : story.cast) {
            CharacterCard card = CharacterStore.create(member.name);
            card.desc.put("品种", safe(member.species));
            card.desc.put("性别", safe(member.gender));
            card.desc.put("特长", safe(member.talent));
            card.desc.put("爱好", safe(member.hobby));
            card.desc.put("装扮", safe(member.look));
            card.persona = safe(member.persona);
            card.style = safe(member.style);
            card.taboo = safe(member.taboo);
            card.length = "3-5句";
            StringBuilder outline = new StringBuilder(safe(story.logline));
            if (!story.chapters.isEmpty() && !story.chapters.get(0).summary.isEmpty()) {
                if (outline.length() > 0) {
                    outline.append('\n');
                }
                outline.append(story.chapters.get(0).summary);
            }
            card.outline = outline.toString();
            card.origin = "story";
            card.storyTitle = safe(story.title);
            CharacterStore.save(card);
            member.cardId = card.id;
            if (first == null) {
                first = card;
            }
            if (star == null && "主演".equals(member.role)) {
                star = card;
            }
        }
        return star != null ? star : first;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
    // ---------------------------------------------------------------- JSON

    private static JSONObject object(String raw) {
        if (raw == null) {
            return null;
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            return new JSONObject(raw.substring(start, end + 1));
        } catch (Throwable error) {
            return null;
        }
    }

    private Story build(JSONObject json) {
        try {
            Story story = new Story();
            story.title = json.optString("title", "");
            story.tone = json.optString("tone", "");
            story.logline = json.optString("logline", "");
            story.world = json.optString("world", "");
            JSONArray worldRules = json.optJSONArray("rules");
            if (worldRules != null) {
                for (int i = 0; i < worldRules.length(); i++) {
                    String rule = worldRules.optString(i, "").trim();
                    if (!rule.isEmpty()) {
                        story.rules.add(rule);
                    }
                }
            }
            JSONArray crew = json.optJSONArray("cast");
            if (crew != null) {
                for (int i = 0; i < crew.length(); i++) {
                    JSONObject raw = crew.optJSONObject(i);
                    if (raw == null) {
                        continue;
                    }
                    Story.Cast member = new Story.Cast();
                    member.name = raw.optString("name", "").trim();
                    if (member.name.isEmpty()) {
                        continue;
                    }
                    member.role = raw.optString("role", "配角");
                    member.brief = raw.optString("brief", "");
                    member.species = raw.optString("species", "");
                    member.gender = raw.optString("gender", "");
                    member.talent = raw.optString("talent", "");
                    member.hobby = raw.optString("hobby", "");
                    member.look = raw.optString("look", "");
                    member.persona = raw.optString("persona", "");
                    member.style = raw.optString("style", "");
                    member.address = raw.optString("address", "你");
                    member.taboo = raw.optString("taboo", "");
                    story.cast.add(member);
                }
            }
            JSONArray chapters = json.optJSONArray("chapters");
            if (chapters != null) {
                for (int i = 0; i < chapters.length(); i++) {
                    JSONObject raw = chapters.optJSONObject(i);
                    if (raw == null) {
                        continue;
                    }
                    Story.Chapter chapter = new Story.Chapter();
                    chapter.no = i + 1;
                    chapter.title = raw.optString("title", "第 " + (i + 1) + " 章");
                    chapter.summary = raw.optString("summary", "");
                    chapter.goal = raw.optString("goal", "");
                    chapter.reveal = raw.optString("reveal", "");
                    JSONArray beats = raw.optJSONArray("beats");
                    if (beats != null) {
                        for (int b = 0; b < beats.length(); b++) {
                            Story.Beat beat = new Story.Beat();
                            beat.no = b + 1;
                            beat.text = beats.optString(b, "");
                            chapter.beats.add(beat);
                        }
                    }
                    if (chapter.beats.isEmpty() && !chapter.goal.isEmpty()) {
                        Story.Beat beat = new Story.Beat();
                        beat.no = 1;
                        beat.text = chapter.goal;
                        chapter.beats.add(beat);
                    }
                    story.chapters.add(chapter);
                }
            }
            if (story.chapters.isEmpty()) {
                return null;
            }
            story.chapter = 1;
            story.beat = 0;
            return story;
        } catch (Throwable error) {
            return null;
        }
    }

    /** 打不开也别死：提示一句然后继续用普通模式。 */
    static void toast(Activity host, String text) {
        Toast.makeText(host, text, Toast.LENGTH_SHORT).show();
    }
}
