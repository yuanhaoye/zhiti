package com.zhiti.roleplay;

import android.app.Activity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 设置 → 聊天界面：背景图可见度 / 模糊，以及气泡底色。
 *
 * 背景图 0% 完全不可见，100% 完全清晰（不透明、无模糊）。数值写进 prefs，对话页立刻重绘。
 * 气泡底色两档：固定色，或 92% 不透明的磨砂底。
 */
final class ChatLook {

    private static Sheet current;

    private ChatLook() {
    }

    static void show(final Activity host, final Runnable after) {
        if (current != null) {
            current.dismiss();
            current = null;
        }
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Theme.dp(host, 6), 0, Theme.dp(host, 4));

        LinearLayout head = new LinearLayout(host);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView title = new TextView(host);
        title.setText("用她的立绘当聊天背景");
        title.setTextSize(14);
        title.setTextColor(Theme.FG);
        head.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final Switch toggle = new Switch(host);
        toggle.setChecked(App.prefs().getBoolean("chat_bg", false));
        Theme.tintSwitch(toggle);
        head.addView(toggle);
        box.addView(head);

        final TextView label = new TextView(host);
        label.setTextSize(12);
        label.setTextColor(Theme.SUB);
        label.setPadding(0, Theme.dp(host, 12), 0, Theme.dp(host, 4));
        box.addView(label);

        final SeekBar bar = new SeekBar(host);
        bar.setMax(100);
        bar.setProgress(App.prefs().getInt("chat_bg_alpha", 65));
        // 默认 SeekBar 的触摸区太窄、拇指太小，拖动很容易脱手；加高触摸区并换个大拇指
        bar.setMinimumHeight(Theme.dp(host, 56));
        bar.setPadding(Theme.dp(host, 10), Theme.dp(host, 16),
                Theme.dp(host, 10), Theme.dp(host, 16));
        bar.setSplitTrack(false);
        int thumbSize = Theme.dp(host, 24);
        android.graphics.drawable.GradientDrawable thumb =
                new android.graphics.drawable.GradientDrawable();
        thumb.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        thumb.setColor(Theme.PRIMARY);
        thumb.setSize(thumbSize, thumbSize);
        bar.setThumb(thumb);
        bar.setThumbOffset(0);
        Theme.tintSeekBar(bar);
        box.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Theme.dp(host, 56)));

        final TextView hint = new TextView(host);
        hint.setTextSize(11);
        hint.setTextColor(Theme.SUB);
        hint.setLineSpacing(Theme.dp(host, 2), 1f);
        hint.setPadding(0, Theme.dp(host, 4), 0, 0);
        hint.setText("0% 完全不可见，100% 完全清晰（不透明、高斯模糊 0）。"
                + "背景图按整屏高度裁切，输入法弹出时只会被裁掉底部，不会被压扁。");
        box.addView(hint);

        boolean frost = "frost".equals(App.prefs().getString("bubble_style", "solid"));
        box.addView(styleRow(host, frost, after), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        java.util.List<String> labels = new java.util.ArrayList<>(java.util.Arrays.asList(
                "关闭", "随剧情自动", "日常", "夜聊", "悬疑", "追逐", "悲伤", "史诗", "废土", "东方"));
        java.util.List<String> values = new java.util.ArrayList<>(java.util.Arrays.asList(
                "off", "auto", "calm", "night", "mystery", "chase",
                "sorrow", "epic", "wasteland", "oriental"));
        java.util.List<String> smalls = new java.util.ArrayList<>(java.util.Arrays.asList(
                null, "普通模式放日常", null, null, null, null, null, null, null, null));
        // 自己导入的曲子排在后面，选了就固定放它，不跟着剧情换
        for (java.io.File file : Bgm.customs()) {
            labels.add(Bgm.customTitle(file));
            values.add(Bgm.fileMode(file));
            smalls.add("本地");
        }
        int picked = 1;
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).equals(Bgm.mode())) {
                picked = i;
                break;
            }
        }
        final String[] labelArray = labels.toArray(new String[0]);
        final String[] valueArray = values.toArray(new String[0]);
        final String[] smallArray = smalls.toArray(new String[0]);
        LinearLayout music = new LinearLayout(host);
        music.setOrientation(LinearLayout.VERTICAL);
        music.setPadding(0, Theme.dp(host, 14), 0, 0);
        music.addView(new Picker(host, "背景音乐", labelArray, smallArray, picked, index -> {
            Bgm.setMode(valueArray[index]);
            Bgm.reapply();
        }).footer("＋ 添加本地音乐", () -> {
            if (host instanceof MainActivity) {
                ((MainActivity) host).importBgm();
            }
        }));
        box.addView(music);

        final Runnable sync = () -> {
            int percent = bar.getProgress();
            label.setText("背景图可见度 · " + percent + "%");
        };
        sync.run();

        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int value, boolean fromUser) {
                App.prefs().edit().putInt("chat_bg_alpha", value).apply();
                sync.run();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                // 拖动过程中不要每像素重绘聊天页，松手才应用一次，手感才顺
                if (after != null) {
                    after.run();
                }
            }
        });

        toggle.setOnCheckedChangeListener((v, on) -> {
            App.prefs().edit().putBoolean("chat_bg", on).apply();
            if (after != null) {
                after.run();
            }
        });

        current = new Sheet.Builder(host, "聊天界面")
                .message("聊天背景与可读性。")
                .content(box)
                .only("关闭")
                .onDismiss(() -> current = null)
                .show();
    }

    /** A plain row that opens a nested Sheet, so the bubble menu sits above this Sheet. */
    private static View styleRow(final Activity host, boolean frost, final Runnable after) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Theme.dp(host, 46));

        TextView name = new TextView(host);
        name.setText("气泡底色");
        name.setTextSize(14);
        name.setTextColor(Theme.FG);
        row.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView value = new TextView(host);
        value.setText(frost ? "磨砂 92%" : "固定色");
        value.setTextSize(14);
        value.setTextColor(Theme.SUB);
        row.addView(value);

        TextView chev = new TextView(host);
        chev.setText("›");
        chev.setTextSize(16);
        chev.setTextColor(Theme.SUB);
        chev.setPadding(Theme.dp(host, 8), 0, 0, 0);
        row.addView(chev);

        row.setOnClickListener(v -> showStyleSheet(host, after));
        Theme.pressable(row);
        return row;
    }

    private static void showStyleSheet(final Activity host, final Runnable after) {
        final Sheet[] holder = new Sheet[1];
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);

        boolean frost = "frost".equals(App.prefs().getString("bubble_style", "solid"));
        list.addView(styleChoice(host, "固定色", !frost, () -> {
            App.prefs().edit().putString("bubble_style", "solid").apply();
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            if (after != null) {
                after.run();
            }
        }));
        list.addView(styleChoice(host, "磨砂 92%", frost, () -> {
            App.prefs().edit().putString("bubble_style", "frost").apply();
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            if (after != null) {
                after.run();
            }
        }));

        holder[0] = new Sheet.Builder(host, "气泡底色")
                .message("选一种她说话时的底。")
                .content(list)
                .only("关闭")
                .show();
    }

    private static View styleChoice(final Activity host, String label, boolean selected,
                                    final Runnable action) {
        TextView row = new TextView(host);
        row.setText(selected ? label + "  ✓" : label);
        row.setTextSize(15);
        row.setTextColor(selected ? Theme.PRIMARY : Theme.FG);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(host, 16), 0, Theme.dp(host, 16), 0);
        row.setBackground(Theme.rounded(host, selected ? Theme.SELECTED : Theme.CARD, 12));
        row.setOnClickListener(v -> action.run());
        Theme.pressable(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Theme.dp(host, 48));
        lp.bottomMargin = Theme.dp(host, 8);
        row.setLayoutParams(lp);
        return row;
    }
}
