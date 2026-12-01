package com.zhiti.roleplay;

import android.content.Context;
import android.text.InputType;
import android.util.AttributeSet;
import android.widget.EditText;

/**
 * 带主题配色的输入框。
 *
 * <p>AppTheme 继承的是系统深色主题，所有没显式设色的控件都继承白色文字；
 * 而这个 App 的界面是自己画的暖纸底（暮色剧场），于是输入框里的字在白底上白得看不见。
 * 统一的修法：所有输入框都 new Field(...)，在构造里把文字/提示色按当前主题刷好。</p>
 */
final class Field extends EditText {

    public Field(Context context) {
        super(context);
        applyTheme();
    }

    public Field(Context context, AttributeSet attrs) {
        super(context, attrs);
        applyTheme();
    }

    public Field(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        applyTheme();
    }

    private void applyTheme() {
        setTextColor(Theme.FG);
        setHintTextColor(Theme.SUB);
        // 光标与选区也跟主题走，别留系统蓝
        try {
            setHighlightColor(Theme.withAlpha(Theme.PRIMARY, 0x33));
        } catch (Throwable ignored) {
        }
        if (getInputType() == InputType.TYPE_NULL) {
            setInputType(InputType.TYPE_CLASS_TEXT);
        }
    }
}
