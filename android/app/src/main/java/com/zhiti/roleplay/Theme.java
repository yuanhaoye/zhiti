package com.zhiti.roleplay;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.widget.SeekBar;
import android.widget.Switch;

/** Palette resolved once per activity from the theme mode (follow / light / dark). */
final class Theme {

    static final int MODE_FOLLOW = 0;
    static final int MODE_LIGHT = 1;
    static final int MODE_DARK = 2;

    /* Mutated by apply(): every panel reads these fields directly. */
    static int PRIMARY;
    static int BG_LIGHT;
    static int INPUT;
    static int USER_BUBBLE;
    /** Her side of the conversation: one fixed color, independent of the background image. */
    static int AI_BUBBLE;
    static int SELECTED;
    static int BG;
    /** Card fill, one step off the page background so cards read as objects. */
    static int SURFACE;
    static int CARD;
    static int LINE;
    static int FG;
    static int SUB;
    static int ACCENT;
    static int OK;
    static int WARN;
    static int IDLE;
    static int ERROR;

    /* Shared metrics so every panel reads the same scale. */
    static final int TEXT_BODY = 15;
    static final int PAGE_TITLE = 22;
    static final int SECONDARY_HEIGHT = 40;
    static final int DRAWER_ROW_MIN = 48;
    static final int TEXT_TITLE = 14;
    static final int ROW_PAD_V = 10;
    static final int ROW_MIN_HEIGHT = 44;
    static final int BUTTON_HEIGHT = 46;
    static final int TEXT_SUB = 11;
    static final int RADIUS_CARD = 16;
    static final int RADIUS_POPUP = 14;
    static final int RADIUS_SHEET = 24;
    static final int RADIUS_BUBBLE = 18;
    static final int PAGE_PAD = 18;
    static final int CARD_PAD_H = 16;
    static final int CARD_PAD_V = 12;

    private static boolean dark;

    private Theme() {
    }

    static int mode() {
        return App.prefs().getInt("theme_mode", MODE_FOLLOW);
    }

    static void setMode(int value) {
        App.prefs().edit().putInt("theme_mode", value).apply();
    }

    static boolean isDark(Context context) {
        int mode = mode();
        if (mode == MODE_LIGHT) {
            return false;
        }
        if (mode == MODE_DARK) {
            return true;
        }
        return (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Resolve the palette and paint the system bars to match. */
    static void apply(Activity activity) {
        dark = isDark(activity);
        if (dark) {
            PRIMARY = 0xFFD77A6A;
            BG_LIGHT = 0xFF262126;
            INPUT = 0xFF211D21;
            USER_BUBBLE = 0xFF8E4A46;
            AI_BUBBLE = 0xFF211D21;
            SELECTED = 0xFF332A2E;
            BG = 0xFF121013;
            CARD = 0xFF1C191D;
            SURFACE = 0xFF1C191D;
            LINE = 0xFF2E282D;
            FG = 0xFFF1E9E1;
            SUB = 0xFFB8ADA3;
            ACCENT = PRIMARY;
            OK = 0xFF7FB58A;
            WARN = 0xFFD9B45A;
            IDLE = 0xFF8F8277;
            ERROR = 0xFFD96A5E;
        } else {
            PRIMARY = 0xFFB5544A;
            BG_LIGHT = 0xFFEFE7DC;
            INPUT = 0xFFF0E8DD;
            USER_BUBBLE = 0xFFB5544A;
            AI_BUBBLE = 0xFFFFFDFC;
            SELECTED = 0xFFF2E4D8;
            BG = 0xFFF7F2EA;
            CARD = 0xFFFFFDFC;
            SURFACE = 0xFFFFFDFC;
            LINE = 0xFFE6DCD0;
            FG = 0xFF2B2622;
            SUB = 0xFF7A6F66;
            ACCENT = PRIMARY;
            OK = 0xFF3F8A5B;
            WARN = 0xFFB58B3D;
            IDLE = 0xFFA29487;
            ERROR = 0xFFB04A42;
        }
        paintBars(activity);
    }

    private static void paintBars(Activity activity) {
        paintBars(activity.getWindow());
    }

    static void paintBars(Window window) {
        try {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            window.setStatusBarColor(dark ? 0xFF121013 : 0xFFF7F2EA);
            window.setNavigationBarColor(dark ? 0xFF121013 : 0xFFF7F2EA);
            if (Build.VERSION.SDK_INT >= 23) {
                int flags = window.getDecorView().getSystemUiVisibility();
                flags = dark
                        ? (flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR)
                        : (flags | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
                if (Build.VERSION.SDK_INT >= 26) {
                    flags = dark
                            ? (flags & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
                            : (flags | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                }
                window.getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {
        }
    }

    static boolean dark() {
        return dark;
    }

    /** Full-screen page style: no floating-dialog insets, palette still explicit. */
    /** 全屏对话框：不压暗背景，并自己把状态栏区域铺成 App 底色。 */
    static void noDim(android.app.Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) {
            return;
        }
        android.view.Window window = dialog.getWindow();
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        android.view.WindowManager.LayoutParams params = window.getAttributes();
        params.dimAmount = 0f;
        params.flags &= ~android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        params.flags |= android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        window.setAttributes(params);
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
        android.view.View decor = window.getDecorView();
        int bar = 0;
        int id = dialog.getContext().getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) {
            bar = dialog.getContext().getResources().getDimensionPixelSize(id);
        }
        if (bar > 0) {
            decor.setPadding(0, bar, 0, 0);
        }
    }

    /** 给全屏对话框的根容器补状态栏/导航栏内边距，免得内容钻到系统栏下面。 */
    static int fullScreenTheme() {
        return dark ? R.style.AppFullDialogDark
                : R.style.AppFullDialogLight;
    }

    /** Dialog style matching the resolved palette. */
    static int dialogTheme() {
        return dark ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert;
    }

    /** A button drawn as one rounded outline: no platform frame underneath. */
    /** Solid call-to-action; used once per screen at most. */
    static android.widget.TextView textButton(Context context, String label, int color) {
        android.widget.TextView view = new android.widget.TextView(context);
        view.setText(label);
        view.setTextSize(15);
        view.setTextColor(color);
        view.setGravity(android.view.Gravity.CENTER);
        view.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));
        view.setBackground(outlined(context, 0x00000000, LINE, 12));
        pressable(view);
        return view;
    }

    /** Subtle press feedback for the text-based buttons. */
    static void pressable(android.view.View view) {
        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    v.animate().scaleX(1f).scaleY(1f).setDuration(130).start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    /**
     * Rounded popup with a soft, small shadow. Spinner's popup elevation has no
     * public setter, so the ListPopupWindow behind it is reached reflectively.
     */
    /** One-line divider with the shared spacing. */
    static android.view.View divider(Context context) {
        android.view.View line = new android.view.View(context);
        line.setBackgroundColor(LINE);
        android.widget.LinearLayout.LayoutParams lp =
                new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.max(1, dp(context, 1)));
        lp.topMargin = dp(context, 6);
        lp.bottomMargin = dp(context, 6);
        line.setLayoutParams(lp);
        return line;
    }

    /** Section heading: small, quiet, same spacing everywhere. */
    static android.widget.TextView sectionLabel(Context context, String text) {
        android.widget.TextView view = new android.widget.TextView(context);
        view.setText(text);
        view.setTextSize(TEXT_SUB);
        view.setTextColor(SUB);
        view.setPadding(dp(context, 4), dp(context, 12), dp(context, 4), dp(context, 6));
        return view;
    }

    /** Standard card: one radius, one border, one padding. */
    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable rounded(Context context, int color, float radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(Math.round(radiusDp * context.getResources()
                .getDisplayMetrics().density));
        return shape;
    }

    /** Bubble fill: fixed opaque, or 92% opaque for the frosted setting. */
    static int bubbleFill(int color) {
        boolean frost = "frost".equals(App.prefs().getString("bubble_style", "solid"));
        int alpha = frost ? 0xEB : 0xFF;
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    static GradientDrawable outlined(Context context, int fill, int stroke, float radiusDp) {
        GradientDrawable shape = rounded(context, fill, radiusDp);
        shape.setStroke(Math.max(1, dp(context, 1)), stroke);
        return shape;
    }

    /** Keep platform switches on the warm palette instead of the default blue. */
    static void tintSwitch(Switch toggle) {
        // 文字也跟着主题：系统深色主题下 label 默认是白的，放在暖纸底上看不见
        if (toggle != null) {
            toggle.setTextColor(FG);
        }
        if (toggle == null || Build.VERSION.SDK_INT < 21) {
            return;
        }
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        toggle.setThumbTintList(new ColorStateList(states,
                new int[]{PRIMARY, SUB}));
        toggle.setTrackTintList(new ColorStateList(states,
                new int[]{withAlpha(PRIMARY, 0x66), withAlpha(LINE, 0xAA)}));
    }

    /** Same for seek bars: terracotta progress, warm track, warm thumb. */
    static void tintSeekBar(SeekBar bar) {
        if (bar == null || Build.VERSION.SDK_INT < 21) {
            return;
        }
        bar.setProgressTintList(ColorStateList.valueOf(PRIMARY));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        bar.setThumbTintList(ColorStateList.valueOf(PRIMARY));
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }
}
