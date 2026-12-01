package com.zhiti.roleplay;

import android.app.Activity;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 设置里的「提示词」：自己改，改完就生效，不花 token。 */
final class PromptPanel {

    private PromptPanel() {
    }

    static void open(final Activity host) {
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < PromptStore.KEYS.length; i++) {
            final String key = PromptStore.KEYS[i];
            final String name = PromptStore.NAMES[i];

            TextView row = new TextView(host);
            String state = PromptStore.isDefault(key)
                    ? "默认" : "已改 · " + PromptStore.length(key) + " 字";
            row.setText(name + "\n" + state);
            row.setTextSize(Theme.TEXT_BODY);
            row.setTextColor(Theme.FG);
            row.setLineSpacing(Theme.dp(host, 3), 1f);
            row.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                    Theme.dp(host, 12), Theme.dp(host, 10));
            row.setBackground(Theme.rounded(host, Theme.CARD, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Theme.dp(host, 8);
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> edit(host, key, name));
            row.setOnLongClickListener(v -> {
                reset(host, key, name);
                return true;
            });
            Theme.pressable(row);
            list.addView(row);
        }

        final Sheet[] holder = new Sheet[1];
        holder[0] = new Sheet.Builder(host, "提示词")
                .message("点开改，长按恢复默认。改完立刻生效，只影响这台手机。")
                .content(list)
                .only("关闭")
                .show();
    }

    private static void edit(final Activity host, final String key, final String name) {
        final EditText input = new Field(host);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setTextSize(Theme.TEXT_SUB + 1);
        input.setTextColor(Theme.FG);
        input.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 12));
        input.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                Theme.dp(host, 12), Theme.dp(host, 10));
        input.setMinLines(8);
        String value = PromptStore.get(key);
        if (value == null) {
            value = PromptStore.defaultText(key);
        }
        input.setText(value == null ? "" : value);
        input.setHint(PromptStore.defaultText(key).isEmpty()
                ? "默认没有附加指令；留空即默认" : "留空 = 用默认");

        ScrollView scroll = new ScrollView(host);
        scroll.addView(input);

        new Sheet.Builder(host, name)
                .message("留空就用代码里的默认版本；写什么都会原样替换或追加。")
                .content(scroll)
                .cancel("取消", null)
                .confirm("保存", () -> {
                    PromptStore.put(key, input.getText().toString());
                    Logs.add("prompt: saved " + key + " " + PromptStore.length(key) + " chars");
                    Toast.makeText(host, "已保存", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private static void reset(final Activity host, final String key, final String name) {
        new Sheet.Builder(host, "恢复默认")
                .message("「" + name + "」会回到代码里的默认版本，你自己写的会被清掉。")
                .cancel("算了", null)
                .confirm("恢复默认", () -> {
                    PromptStore.put(key, null);
                    Toast.makeText(host, "已恢复默认", Toast.LENGTH_SHORT).show();
                })
                .show();
    }
}
