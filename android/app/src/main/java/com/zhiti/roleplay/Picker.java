package com.zhiti.roleplay;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

/**
 * A value + chevron row that opens a light, softly shadowed popup. Replaces the
 * platform Spinner so every menu in the app shares one shadow and corner radius.
 */
final class Picker extends LinearLayout {

    interface OnPick {
        void onPick(int index);
    }

    private final Context context;
    private final String[] entries;
    /** Optional small grey suffix per entry, e.g. 「实验性」. */
    private final String[] smalls;
    private final TextView value;
    private int selected;
    private String footerLabel;
    private Runnable footerAction;

    Picker(Context context, String label, String[] entries, int selected, OnPick onPick) {
        this(context, label, entries, null, selected, onPick);
    }

    Picker(Context context, String label, String[] entries, String[] smalls, int selected,
           OnPick onPick) {
        super(context);
        this.context = context;
        this.entries = entries;
        this.smalls = smalls;
        this.selected = Math.max(0, Math.min(selected, entries.length - 1));
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(Theme.dp(context, Theme.ROW_MIN_HEIGHT));
        setPadding(0, Theme.dp(context, Theme.ROW_PAD_V), 0, Theme.dp(context, Theme.ROW_PAD_V));

        TextView name = new TextView(context);
        name.setText(label);
        name.setTextSize(14);
        name.setTextColor(Theme.FG);
        addView(name, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        value = new TextView(context);
        value.setText(labelOf(this.selected));
        value.setTextSize(14);
        value.setTextColor(Theme.SUB);
        addView(value);

        TextView chevron = new TextView(context);
        chevron.setText("›");
        chevron.setTextSize(16);
        chevron.setTypeface(Typeface.DEFAULT);
        chevron.setTextColor(Theme.SUB);
        chevron.setPadding(Theme.dp(context, 8), 0, 0, 0);
        addView(chevron);

        Theme.pressable(this);
        setOnClickListener(v -> show(onPick));
    }

    /** 列表底部再挂一行动作，比如「添加本地音乐」。 */
    Picker footer(String label, Runnable action) {
        this.footerLabel = label;
        this.footerAction = action;
        return this;
    }

    private void show(final OnPick onPick) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(VERTICAL);
        card.setPadding(Theme.dp(context, 6), Theme.dp(context, 6),
                Theme.dp(context, 6), Theme.dp(context, 6));
        card.setBackground(Theme.outlined(context, Theme.CARD, Theme.LINE, 14));

        for (int i = 0; i < entries.length; i++) {
            final int index = i;
            TextView item = new TextView(context);
            item.setText(labelOf(i));
            item.setTextSize(14);
            item.setTextColor(index == selected ? Theme.PRIMARY : Theme.FG);
            item.setPadding(Theme.dp(context, 12), Theme.dp(context, 11),
                    Theme.dp(context, 12), Theme.dp(context, 11));
            item.setOnClickListener(v -> {
                selected = index;
                value.setText(labelOf(index));
                dismiss(popups);
                onPick.onPick(index);
            });
            card.addView(item);
        }

        if (footerLabel != null) {
            View line = new View(context);
            line.setBackgroundColor(Theme.LINE);
            LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Theme.dp(context, 1)));
            lineLp.topMargin = Theme.dp(context, 4);
            card.addView(line, lineLp);
            TextView add = new TextView(context);
            add.setText(footerLabel);
            add.setTextSize(14);
            add.setTextColor(Theme.PRIMARY);
            add.setPadding(Theme.dp(context, 12), Theme.dp(context, 12),
                    Theme.dp(context, 12), Theme.dp(context, 12));
            add.setOnClickListener(v -> {
                dismiss(popups);
                if (footerAction != null) {
                    footerAction.run();
                }
            });
            card.addView(add);
        }

        final android.widget.ScrollView scroll = new android.widget.ScrollView(context);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.addView(card);

        int width = Math.max(getWidth(), Theme.dp(context, 180));
        int margin = Theme.dp(context, 28);
        android.graphics.Rect frame = new android.graphics.Rect();
        getWindowVisibleDisplayFrame(frame);

        // 先量一遍内容，超过上限就固定高度并允许上下滑
        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int cap = Math.min(Theme.dp(context, 320), frame.height() - margin * 4);
        int height = Math.min(card.getMeasuredHeight(), Math.max(cap, Theme.dp(context, 160)));
        scroll.setLayoutParams(new ViewGroup.LayoutParams(width, height));

        final PopupWindow popup = new PopupWindow(scroll, width,
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(Theme.rounded(context, 0x00000000, 14));
        popup.setOutsideTouchable(true);
        popup.setElevation(Theme.dp(context, 3));

        int[] location = new int[2];
        getLocationOnScreen(location);
        int x = location[0];
        int below = location[1] + getHeight() + Theme.dp(context, 4);
        int bottomLimit = frame.bottom - margin;
        if (below + height > bottomLimit) {
            below = bottomLimit - height;
        }
        if (below < frame.top + margin) {
            below = frame.top + margin;
        }
        popup.showAtLocation(this, Gravity.NO_GRAVITY, Math.max(0, x), below - frame.top);
        popups.add(popup);
    }
    /** 只留一个弹窗，下次点开先收掉旧的。 */
    private static final java.util.List<PopupWindow> popups = new java.util.ArrayList<>();

    private static void dismiss(java.util.List<PopupWindow> list) {
        for (PopupWindow window : new java.util.ArrayList<>(list)) {
            if (window.isShowing()) {
                window.dismiss();
            }
        }
        list.clear();
    }
    /** Entry text, with an optional much smaller grey tail. */
    private CharSequence labelOf(int index) {
        String text = entries[index];
        String small = smalls == null || index >= smalls.length ? null : smalls[index];
        if (small == null || small.isEmpty()) {
            return text;
        }
        SpannableString span = new SpannableString(text + " " + small);
        int start = text.length() + 1;
        span.setSpan(new RelativeSizeSpan(0.72f), start, span.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        span.setSpan(new ForegroundColorSpan(Theme.SUB), start, span.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        return span;
    }
}
