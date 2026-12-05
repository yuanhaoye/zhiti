package com.zhiti.roleplay;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Settings: who answers, the card shop, theme, about. */
final class SettingsPanel extends LinearLayout {

    private final Activity host;
    private final LinearLayout body;

    SettingsPanel(Activity host) {
        super(host);
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(Theme.BG);

        LinearLayout head = new LinearLayout(host);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(Theme.dp(host, 20), Theme.dp(host, 16),
                Theme.dp(host, 20), Theme.dp(host, 6));
        TextView kicker = new TextView(host);
        kicker.setText("SETTINGS");
        kicker.setTextSize(10);
        kicker.setLetterSpacing(0.16f);
        kicker.setTextColor(Theme.SUB);
        head.addView(kicker);

        TextView title = new TextView(host);
        title.setText("设置");
        title.setTextSize(28);
        title.setTypeface(Typeface.SERIF, Typeface.NORMAL);
        title.setTextColor(Theme.FG);
        title.setPadding(0, Theme.dp(host, 2), 0, 0);
        head.addView(title);

        TextView sub = new TextView(host);
        sub.setText("连接、外观与数据，都在这里。");
        sub.setTextSize(Theme.TEXT_BODY - 2);
        sub.setTextColor(Theme.SUB);
        sub.setPadding(0, Theme.dp(host, 4), 0, 0);
        head.addView(sub);
        addView(head);

        ScrollView scroll = new ScrollView(host);
        scroll.setFillViewport(true);
        body = new LinearLayout(host);
        body.setOrientation(VERTICAL);
        body.setPadding(Theme.dp(host, 18), 0, Theme.dp(host, 18), Theme.dp(host, 24));
        scroll.addView(body);
        addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        fill();
    }

    void refresh() {
        fill();
    }

    /** 外部改了设置（比如刚导入模型）之后重画一遍。 */
    void reload() {
        fill();
    }

    private void fill() {
        body.removeAllViews();
        body.addView(section("连接"), block());
        body.addView(modelCard(), block());
        body.addView(cardGroup(
                flatRow("角色卡工坊", "创建、编辑、删除角色卡", this::openShop),
                flatRow("提示词", "自己改系统提示词，改完立刻生效", this::openPrompts)), block());

        body.addView(section("外观"), block());
        body.addView(cardGroup(
                flatRow("聊天界面", "背景图 · 气泡底色 · 聊天背景", this::openChatLook),
                themeRow()), block());

        body.addView(section("数据"), block());
        body.addView(tokenCard(), block());
        body.addView(voiceCard(), block());

        body.addView(section("关于"), block());
        View about = row("关于智体.AI工坊", "角色卡 + 纯文字扮演，不操作手机", this::openAbout);
        // 藏起来的手动开关：长按「关于」把本地模型那一档放回来 / 再收起来
        about.setOnLongClickListener(v -> {
            boolean on = !App.prefs().getBoolean("feature_local", false);
            App.prefs().edit().putBoolean("feature_local", on).apply();
            fill();
            android.widget.Toast.makeText(host,
                    on ? "本地模型已放回来，重启 App 后生效" : "本地模型已收起",
                    android.widget.Toast.LENGTH_SHORT).show();
            return true;
        });
        body.addView(about, block());
    }

    private TextView section(String text) {
        TextView label = new TextView(host);
        label.setText(text);
        label.setTextSize(10);
        label.setLetterSpacing(0.12f);
        label.setTextColor(Theme.SUB);
        label.setPadding(Theme.dp(host, 4), Theme.dp(host, 10), 0, Theme.dp(host, 2));
        return label;
    }

    /** One card holding several rows, so settings don't look like a pile of tiles. */
    private View cardGroup(View... rows) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.rounded(host, Theme.CARD, Theme.RADIUS_CARD));
        card.setClipToOutline(true);
        for (int i = 0; i < rows.length; i++) {
            card.addView(rows[i], new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            if (i < rows.length - 1) {
                View line = new View(host);
                line.setBackgroundColor(Theme.LINE);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1);
                lp.leftMargin = Theme.dp(host, 16);
                lp.rightMargin = Theme.dp(host, 16);
                card.addView(line, lp);
            }
        }
        return card;
    }

    private View flatRow(String title, String sub, Runnable click) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(Theme.dp(host, 16), Theme.dp(host, 13),
                Theme.dp(host, 16), Theme.dp(host, 12));
        TextView name = new TextView(host);
        name.setText(title);
        name.setTextSize(Theme.TEXT_BODY);
        name.setTextColor(Theme.FG);
        row.addView(name);
        TextView note = new TextView(host);
        note.setText(sub);
        note.setTextSize(Theme.TEXT_SUB + 1);
        note.setTextColor(Theme.SUB);
        note.setPadding(0, Theme.dp(host, 3), 0, 0);
        row.addView(note);
        row.setOnClickListener(v -> click.run());
        Theme.pressable(row);
        return row;
    }

    private View themeRow() {
        Picker picker = new Picker(host, "主题", new String[]{"跟随系统", "浅色", "深色"},
                Theme.mode(), index -> {
                    Theme.setMode(index);
                    host.recreate();
                });
        picker.setPadding(Theme.dp(host, 16), picker.getPaddingTop(),
                Theme.dp(host, 16), picker.getPaddingBottom());
        return picker;
    }

    // ---------------------------------------------------------------- 谁来回答
    /** 云端 token 账本：只算账号和自定义接口，本地模型不花钱也不记。 */
    private View tokenCard() {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.rounded(host, Theme.CARD, Theme.RADIUS_CARD));
        card.setPadding(Theme.dp(host, 16), Theme.dp(host, 12),
                Theme.dp(host, 16), Theme.dp(host, 12));

        TextView title = new TextView(host);
        title.setText("Token 消耗");
        title.setTextSize(15);
        title.setTextColor(Theme.FG);
        card.addView(title);

        TextView today = new TextView(host);
        today.setText(TokenMeter.dayLine());
        today.setTextSize(13);
        today.setTextColor(Theme.FG);
        today.setPadding(0, Theme.dp(host, 6), 0, 0);
        card.addView(today);

        TextView all = new TextView(host);
        all.setText(TokenMeter.totalLine());
        all.setTextSize(12);
        all.setTextColor(Theme.SUB);
        all.setPadding(0, Theme.dp(host, 3), 0, 0);
        card.addView(all);

        TextView last = new TextView(host);
        last.setText(TokenMeter.lastLine());
        last.setTextSize(12);
        last.setTextColor(Theme.SUB);
        card.addView(last);

        TextView tip = new TextView(host);
        tip.setText("只统计账号和自定义接口的用量；本地模型不计入（不花钱）。自定义接口不报用量时按字数估算。");
        tip.setTextSize(11);
        tip.setTextColor(Theme.SUB);
        tip.setPadding(0, Theme.dp(host, 8), 0, 0);
        card.addView(tip);
        return card;
    }

    /** 语音朗读：本地 VITS 模型念她的回复。 */
    private View voiceCard() {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.rounded(host, Theme.CARD, Theme.RADIUS_CARD));
        card.setPadding(Theme.dp(host, 16), Theme.dp(host, 12),
                Theme.dp(host, 16), Theme.dp(host, 12));

        TextView title = new TextView(host);
        title.setText("语音朗读");
        title.setTextSize(15);
        title.setTextColor(Theme.FG);
        card.addView(title);

        final android.widget.Switch on = new android.widget.Switch(host);
        on.setText("念出她的回复");
        on.setTextSize(13.5f);
        on.setTextColor(Theme.FG);
        on.setChecked(App.prefs().getBoolean("tts_speak", false));
        Theme.tintSwitch(on);
        on.setPadding(0, Theme.dp(host, 8), 0, 0);
        on.setOnCheckedChangeListener((button, checked) -> {
            App.prefs().edit().putBoolean("tts_speak", checked).apply();
            if (checked && !Tts.hasModel()) {
                toast("还没有语音模型：把 model.onnx、lexicon.txt、tokens.txt 放进 App 目录 files/tts/");
            }
            if (!checked) {
                Speaker.stop();
            }
        });
        card.addView(on);

        String[] labels = {"0.8× 慢", "0.9×", "1.0× 正常", "1.1×", "1.2× 快"};
        float[] values = {0.8f, 0.9f, 1.0f, 1.1f, 1.2f};
        float current = App.prefs().getFloat("tts_speed", 1.0f);
        int selected = 2;
        for (int i = 0; i < values.length; i++) {
            if (Math.abs(values[i] - current) < 0.01f) {
                selected = i;
            }
        }
        Picker speed = new Picker(host, "语速", labels, selected, which -> {
            App.prefs().edit().putFloat("tts_speed", values[which]).apply();
        });
        card.addView(speed);

        card.addView(row("导入语音模型", "选一个文件夹，里面有 model.onnx / lexicon.txt / tokens.txt", () -> {
            android.content.Intent intent = new android.content.Intent(
                    android.content.Intent.ACTION_OPEN_DOCUMENT_TREE);
            host.startActivityForResult(intent, Tts.PICK_DIR);
        }));

        card.addView(row("从下载目录导入", "在 Download 里自动找那个模型文件夹（需要「所有文件访问」）", () -> {
            if (!android.os.Environment.isExternalStorageManager()) {
                toast("先在下一行授「所有文件访问」权限");
                return;
            }
            toast("正在找下载目录里的模型…");
            new Thread(() -> {
                String error = Tts.importFromDownloads();
                host.runOnUiThread(() -> {
                    toast(error == null ? "语音模型已导入" : error);
                    fill();
                });
            }, "tts-import").start();
        }));

        if (!android.os.Environment.isExternalStorageManager()) {
            card.addView(row("授文件权限", "打开「所有文件访问」，才能从下载目录导入", () -> {
                ModelScanner.requestAllFiles(host);
            }));
        }

        card.addView(row("试听一句", "她开口前先让你听听声音", () -> {
            if (!Tts.hasModel()) {
                toast("还没有语音模型：把 model.onnx、lexicon.txt、tokens.txt 放进 App 目录 files/tts/");
                return;
            }
            Speaker.preview("你好呀，我是你的角色。今天也会好好陪着你。");
        }));

        TextView tip = new TextView(host);
        tip.setText(Tts.hasModel()
                ? "模型已就位（files/tts）。按句合成，比实时快约 2.5 倍；说话时背景音乐会压低。"
                : "还没有语音模型：把 model.onnx、lexicon.txt、tokens.txt 放进 App 目录 files/tts/ 就能用。");
        tip.setTextSize(11);
        tip.setTextColor(Theme.SUB);
        tip.setPadding(0, Theme.dp(host, 8), 0, 0);
        card.addView(tip);
        return card;
    }
    private View modelCard() {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(VERTICAL);
        card.setBackground(Theme.rounded(host, Theme.CARD, Theme.RADIUS_CARD));
        card.setPadding(Theme.dp(host, 16), Theme.dp(host, 2),
                Theme.dp(host, 16), Theme.dp(host, 2));

        boolean localOn = Backend.localAllowed();
        final String[] entries = localOn
                ? new String[]{"DeepSeek 账号", "自定义 API", "本地模型"}
                : new String[]{"DeepSeek 账号", "自定义 API"};
        final String[] smalls = localOn
                ? new String[]{null, null, "实验性"}
                : new String[]{null, null};
        card.addView(new Picker(host, "对话由谁回答", entries, smalls,
                Backend.local() ? 2 : (Backend.custom() ? 1 : 0), index -> {
                    Backend.setMode(index == 2 ? Backend.LOCAL
                            : (index == 1 ? Backend.CUSTOM : Backend.ACCOUNT));
                    fill();
                }));

        if (Backend.local()) {
            card.addView(divider());
            card.addView(LocalModelPanel.card(host, this::fill));
        } else if (Backend.account()) {
            String who = Account.loggedIn()
                    ? (Account.name().isEmpty() ? "已登录" : Account.name())
                    : "未登录";
            String note = Account.loggedIn()
                    ? (Account.balance().isEmpty() ? who : who + " · 余额 " + Account.balance())
                    : "用手机号在 App 里登录，按量计费";
            card.addView(divider());
            card.addView(row(Account.loggedIn() ? "账号" : "登录 DeepSeek 账号", note,
                    this::accountMenu));
        } else {
            card.addView(divider());
            ApiProfile.remember();
            int saved = ApiProfile.list().size();
            card.addView(row("用过的接口", saved == 0 ? "还没有存过" : "已存 " + saved + " 套 · 点这里切换",
                    () -> ApiPanel.open(host, this::fill)));
            card.addView(divider());
            card.addView(row("接口地址", emptyHint(Backend.baseUrl()), () ->
                    edit("接口地址", Backend.baseUrl(), InputType.TYPE_TEXT_VARIATION_URI,
                            value -> {
                                Backend.setBaseUrl(value);
                                ApiProfile.remember();
                            })));
            card.addView(divider());
            card.addView(row("API Key", Backend.apiKey().isEmpty() ? "未填写" : "已填写", () ->
                    edit("API Key", Backend.apiKey(),
                            InputType.TYPE_TEXT_VARIATION_PASSWORD,
                            value -> {
                                Backend.setApiKey(value);
                                ApiProfile.remember();
                            })));
            card.addView(divider());
            card.addView(row("模型名", emptyHint(Backend.customModel()), () ->
                    edit("模型名", Backend.customModel(), InputType.TYPE_CLASS_TEXT,
                            value -> {
                                Backend.setCustomModel(value);
                                ApiProfile.remember();
                            })));
            card.addView(divider());
            card.addView(thinkRow());
        }
        return card;
    }

    /** 自定义接口：先思考再回答更慢、更费 token，默认关掉。 */
    private View thinkRow() {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, Theme.dp(host, 12), 0, Theme.dp(host, 12));

        LinearLayout texts = new LinearLayout(host);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(host);
        title.setText("让模型先想再说");
        title.setTextSize(Theme.TEXT_BODY);
        title.setTextColor(Theme.FG);
        texts.addView(title);
        TextView note = new TextView(host);
        note.setText("开着更稳但更慢、更费 token；关掉直接回答");
        note.setTextSize(Theme.TEXT_SUB);
        note.setTextColor(Theme.SUB);
        note.setPadding(0, Theme.dp(host, 3), 0, 0);
        texts.addView(note);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final android.widget.Switch on = new android.widget.Switch(host);
        on.setChecked(App.prefs().getBoolean("custom_think", false));
        Theme.tintSwitch(on);
        on.setOnCheckedChangeListener((button, checked) -> {
            App.prefs().edit().putBoolean("custom_think", checked).apply();
            toast(checked ? "她会先想再说，慢一点" : "直接回答，快一些");
        });
        row.addView(on);
        return row;
    }

    /** Tapping the account row must never log out by accident. */
    private void accountMenu() {
        if (!Account.loggedIn()) {
            login();
            return;
        }
        String who = Account.name().isEmpty() ? "已登录" : Account.name();
        String note = Account.balance().isEmpty() ? who : who + " · 余额 " + Account.balance();
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        final Sheet[] sheet = new Sheet[1];
        TextView again = menuRow("重新登录", Theme.FG);
        again.setOnClickListener(v -> {
            sheet[0].dismiss();
            login();
        });
        TextView out = menuRow("退出登录", Theme.ERROR);
        out.setOnClickListener(v -> {
            sheet[0].dismiss();
            logout();
        });
        list.addView(again);
        list.addView(out);
        sheet[0] = new Sheet.Builder(host, "账号")
                .message(note)
                .content(list)
                .only("取消")
                .show();
    }

    private TextView menuRow(String text, int color) {
        TextView row = new TextView(host);
        row.setText(text);
        row.setTextSize(15);
        row.setTextColor(color);
        row.setPadding(Theme.dp(host, 6), Theme.dp(host, 12),
                Theme.dp(host, 6), Theme.dp(host, 12));
        Theme.pressable(row);
        return row;
    }

    private void login() {
        AccountDialog.open(host, this::fill);
    }

    private void logout() {
        Account.logout(this::fill);
    }

    private void edit(String title, String value, int inputType, java.util.function.Consumer<String> save) {
        EditText field = new Field(host);
        field.setHint(title);
        field.setHintTextColor(Theme.SUB);
        field.setText(value);
        field.setTextSize(Theme.TEXT_BODY);
        field.setInputType(inputType);
        field.setBackground(Theme.outlined(host, Theme.INPUT, Theme.LINE, 12));
        field.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        field.setSingleLine(true);
        if (inputType != InputType.TYPE_TEXT_VARIATION_URI) {
            field.setSelection(field.getText().length());
        }
        new Sheet.Builder(host, title)
                .content(field)
                .cancel("取消", null)
                .confirm("保存", () -> {
                    save.accept(field.getText().toString().trim());
                    fill();
                })
                .show();
    }

    private String emptyHint(String value) {
        return value == null || value.isEmpty() ? "未填写" : value;
    }

    // ---------------------------------------------------------------- 小件

    private View row(String title, String sub, Runnable click) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(VERTICAL);
        row.setBackground(Theme.rounded(host, Theme.CARD, Theme.RADIUS_CARD));
        row.setPadding(Theme.dp(host, 16), Theme.dp(host, 14),
                Theme.dp(host, 16), Theme.dp(host, 14));

        TextView name = new TextView(host);
        name.setText(title);
        name.setTextSize(Theme.TEXT_BODY);
        name.setTextColor(Theme.FG);
        row.addView(name);

        TextView note = new TextView(host);
        note.setText(sub);
        note.setTextSize(Theme.TEXT_SUB + 1);
        note.setTextColor(Theme.SUB);
        note.setPadding(0, Theme.dp(host, 4), 0, 0);
        row.addView(note);

        row.setOnClickListener(v -> click.run());
        Theme.pressable(row);
        return row;
    }

    private void toast(String text) {
        android.widget.Toast.makeText(host, text, android.widget.Toast.LENGTH_SHORT).show();
    }
    private View divider() {
        View line = new View(host);
        line.setBackgroundColor(Theme.LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = Theme.dp(host, 6);
        lp.rightMargin = Theme.dp(host, 6);
        line.setLayoutParams(lp);
        return line;
    }

    private LinearLayout.LayoutParams block() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(host, 8);
        return lp;
    }

    private void openPrompts() {
        PromptPanel.open(host);
    }

    private void openChatLook() {
        ChatLook.show(host, () -> {
            MainActivity main = MainActivity.current();
            if (main != null && main.chat() != null) {
                main.chat().render();
            }
        });
    }

    private void openShop() {
        CharacterShop.show(host);
    }

    private void openAbout() {
        new Sheet.Builder(host, "关于智体.AI工坊")
                .message("版本 " + version() + "\n\n一个用角色卡搭起来的文字剧场：你写，她回。\n"
                        + "角色卡决定她是谁，记忆轴决定她记得什么。\n"
                        + "她不会、也不能操作你的手机。")
                .only("关闭")
                .show();
    }

    private String version() {
        try {
            return host.getPackageManager().getPackageInfo(host.getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
            return "0.1.0";
        }
    }
}
