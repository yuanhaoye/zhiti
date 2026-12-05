package com.zhiti.roleplay;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The app's own dialog: rounded card, quiet title, one text button per choice.
 *
 * The platform dialog (Material, teal buttons, square corners) clashes with the
 * rest of the UI, so every confirmation goes through this instead.
 */
final class Sheet extends Dialog {

    private Sheet(Context context) {
        super(context, Theme.dialogTheme());
    }

    static final class Builder {
        private final Context context;
        private final LinearLayout card;
        private final LinearLayout body;
        private final String title;
        private String message;
        private View custom;
        private String confirmLabel = "确定";
        private String cancelLabel = "取消";
        private boolean destructive;
        private boolean onlyOne;
        private Runnable onConfirm;
        private Runnable onCancel;
        private Runnable onDismiss;

        Builder(Context context, String title) {
            this.context = context;
            this.title = title;
            this.card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(20), dp(18), dp(20), dp(8));
            card.setBackground(Theme.rounded(context, Theme.BG_LIGHT, 20));

            body = new LinearLayout(context);
            body.setOrientation(LinearLayout.VERTICAL);
        }

        Builder message(String text) {
            this.message = text;
            return this;
        }

        Builder content(View view) {
            this.custom = view;
            return this;
        }

        Builder confirm(String label, Runnable action) {
            this.confirmLabel = label;
            this.onConfirm = action;
            return this;
        }

        Builder cancel(String label, Runnable action) {
            this.cancelLabel = label;
            this.onCancel = action;
            return this;
        }

        Builder destructive() {
            this.destructive = true;
            return this;
        }

        /** 关闭后回调：先让 UiProbe 注销，再跑业务回调，别覆盖 setOnDismissListener。 */
        Builder onDismiss(Runnable action) {
            this.onDismiss = action;
            return this;
        }

        /** Dismiss-only dialogs (lists, pickers) get one button, not two. */
        Builder only(String label) {
            this.confirmLabel = label;
            this.onlyOne = true;
            return this;
        }

        Sheet show() {
            Sheet sheet = new Sheet(context);
            TextView heading = new TextView(context);
            heading.setText(title);
            heading.setTextSize(16);
            heading.setTypeface(Typeface.DEFAULT_BOLD);
            heading.setTextColor(Theme.FG);
            card.addView(heading);

            if (message != null) {
                TextView text = new TextView(context);
                text.setText(message);
                text.setTextSize(13);
                text.setTextColor(Theme.SUB);
                text.setLineSpacing(dp(3), 1f);
                text.setPadding(0, dp(8), 0, dp(4));
                card.addView(text);
            }
            if (custom != null) {
                custom.setPadding(0, dp(10), 0, dp(2));
                // 内容太长时让内容自己滚，别把下面的取消/确认顶出屏幕
                android.widget.ScrollView scroll = new android.widget.ScrollView(context);
                scroll.setFillViewport(false);
                scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
                scroll.addView(custom);
                final int maxH = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.55f);
                scroll.post(() -> {
                    int contentH = custom.getHeight();
                    if (contentH <= 0) {
                        return;
                    }
                    ViewGroup.LayoutParams lp = scroll.getLayoutParams();
                    lp.height = Math.min(contentH, maxH);
                    scroll.setLayoutParams(lp);
                });
                card.addView(scroll, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            body.setPadding(0, dp(6), 0, dp(10));
            card.addView(body);

            card.addView(Theme.divider(context));

            LinearLayout actions = new LinearLayout(context);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setPadding(0, dp(6), 0, dp(2));

            TextView cancel = action(cancelLabel, Theme.SUB);
            cancel.setOnClickListener(v -> {
                sheet.dismiss();
                if (onCancel != null) {
                    onCancel.run();
                }
            });
            if (!onlyOne) {
                actions.addView(cancel, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }

            TextView confirm = action(confirmLabel,
                    destructive ? Theme.ERROR : Theme.PRIMARY);
            confirm.setOnClickListener(v -> {
                sheet.dismiss();
                if (onConfirm != null) {
                    onConfirm.run();
                }
            });
            actions.addView(confirm, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(actions);

            sheet.setContentView(card);
            Window window = sheet.getWindow();
            if (window != null) {
                window.setBackgroundDrawableResource(android.R.color.transparent);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams();
                lp.copyFrom(window.getAttributes());
                lp.width = Math.min(dp(320),
                        context.getResources().getDisplayMetrics().widthPixels - dp(56));
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
                window.setAttributes(lp);
            }
            sheet.show();
            // 让调试桥能看见这个弹窗里的字（/dump 与 /tap）
            if (sheet.getWindow() != null) {
                final android.view.View root = sheet.getWindow().getDecorView();
                UiProbe.register(root);
                sheet.setOnDismissListener(dialog -> {
                    UiProbe.unregister(root);
                    if (onDismiss != null) {
                        onDismiss.run();
                    }
                });
            }
            return sheet;
        }

        private TextView action(String label, int color) {
            TextView view = new TextView(context);
            view.setText(label);
            view.setTextSize(14);
            view.setGravity(Gravity.CENTER);
            view.setTextColor(color);
            view.setPadding(0, dp(12), 0, dp(12));
            Theme.pressable(view);
            return view;
        }

        private int dp(int value) {
            return Theme.dp(context, value);
        }
    }
}
