package com.zhiti.roleplay;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * 用过的接口，一张卡片一个。点一下就切过去，长按改名或删掉。
 * 现在设置里这一套永远在最上面一行，切走、切回都不用手抄地址。
 */
final class ApiPanel {

    private ApiPanel() {
    }

    private static void toast(Activity host, String text) {
        android.widget.Toast.makeText(host, text, android.widget.Toast.LENGTH_SHORT).show();
    }

    static void open(final Activity host, final Runnable after) {
        ApiProfile.remember();
        final Sheet[] holder = new Sheet[1];

        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);

        final List<ApiProfile> items = ApiProfile.list();
        final ApiProfile now = ApiProfile.capture();
        if (items.isEmpty()) {
            TextView empty = new TextView(host);
            empty.setText("还没有存过接口。填好下面的地址、Key、模型名之后，会自动记在这里。");
            empty.setTextSize(Theme.TEXT_SUB);
            empty.setTextColor(Theme.SUB);
            empty.setPadding(Theme.dp(host, 4), Theme.dp(host, 10), Theme.dp(host, 4), Theme.dp(host, 10));
            body.addView(empty);
        }
        for (ApiProfile one : items) {
            body.addView(card(host, one, now.same(one), holder, after));
        }

        TextView add = new TextView(host);
        add.setText("＋ 记下现在这一套");
        add.setTextSize(Theme.TEXT_BODY);
        add.setTextColor(Theme.PRIMARY);
        add.setGravity(Gravity.CENTER);
        add.setPadding(0, Theme.dp(host, 14), 0, Theme.dp(host, 14));
        add.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 12));
        Theme.pressable(add);
        add.setOnClickListener(v -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            nameIt(host, ApiProfile.capture(), () -> open(host, after));
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.topMargin = Theme.dp(host, 10);
        body.addView(add, addLp);

        holder[0] = new Sheet.Builder(host, "用过的接口").content(body).only("关闭").show();
    }

    private static View card(final Activity host, final ApiProfile one, final boolean current,
                             final Sheet[] holder, final Runnable after) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.rounded(host, current ? Theme.SELECTED : Theme.CARD, 14));
        card.setPadding(Theme.dp(host, 14), Theme.dp(host, 12),
                Theme.dp(host, 14), Theme.dp(host, 12));

        LinearLayout top = new LinearLayout(host);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(host);
        title.setText(one.title());
        title.setTextSize(15);
        title.setTextColor(Theme.FG);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        top.addView(title, titleLp);

        if (current) {
            TextView badge = new TextView(host);
            badge.setText("● 当前");
            badge.setTextSize(11);
            badge.setTextColor(Theme.PRIMARY);
            top.addView(badge);
        }
        card.addView(top);

        if (!one.title().equals(one.model)) {
            TextView model = new TextView(host);
            model.setText(one.model.isEmpty() ? "（没填模型名）" : one.model);
            model.setTextSize(Theme.TEXT_SUB + 1);
            model.setTextColor(Theme.SUB);
            model.setPadding(0, Theme.dp(host, 4), 0, 0);
            card.addView(model);
        }

        TextView where = new TextView(host);
        where.setText(one.host() + (one.think ? " · 先想再说" : ""));
        where.setTextSize(Theme.TEXT_SUB);
        where.setTextColor(Theme.SUB);
        where.setPadding(0, Theme.dp(host, 2), 0, 0);
        card.addView(where);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(host, 8);
        card.setLayoutParams(lp);

        card.setOnClickListener(v -> {
            if (current) {
                toast(host, "已经在用这一套了");
                return;
            }
            ApiProfile.apply(one);
            Backend.setMode(Backend.CUSTOM);
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            toast(host, "已切到 " + one.title());
            after.run();
        });
        card.setOnLongClickListener(v -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            menu(host, one, () -> open(host, after));
            return true;
        });
        Theme.pressable(card);
        return card;
    }

    private static void menu(final Activity host, final ApiProfile one, final Runnable refresh) {
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        final Sheet[] sheet = new Sheet[1];

        list.addView(row(host, "重命名", false, () -> {
            if (sheet[0] != null) {
                sheet[0].dismiss();
            }
            nameIt(host, one, refresh);
        }));
        list.addView(row(host, "删除这一条", true, () -> {
            if (sheet[0] != null) {
                sheet[0].dismiss();
            }
            ApiProfile.remove(one);
            toast(host, "删掉了");
            refresh.run();
        }));

        sheet[0] = new Sheet.Builder(host, one.title()).content(list).only("取消").show();
    }

    private static View row(final Activity host, String text, boolean danger, final Runnable action) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(Theme.TEXT_BODY);
        view.setTextColor(danger ? Theme.ERROR : Theme.FG);
        view.setPadding(Theme.dp(host, 6), Theme.dp(host, 14),
                Theme.dp(host, 6), Theme.dp(host, 14));
        view.setOnClickListener(v -> action.run());
        Theme.pressable(view);
        return view;
    }

    /** 给这一套起个名字（默认用模型名）。 */
    private static void nameIt(final Activity host, final ApiProfile one, final Runnable refresh) {
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);

        TextView tip = new TextView(host);
        tip.setText("起个名字，方便以后认出来。比如「魔搭 · Qwen」或者「方舟」。");
        tip.setTextSize(Theme.TEXT_SUB);
        tip.setTextColor(Theme.SUB);
        body.addView(tip);

        final EditText input = new Field(host);
        input.setText(one.name.isEmpty() ? one.title() : one.name);
        input.setTextSize(Theme.TEXT_BODY);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setPadding(Theme.dp(host, 4), Theme.dp(host, 10),
                Theme.dp(host, 4), Theme.dp(host, 10));
        body.addView(input);

        new Sheet.Builder(host, "给这一套接口起个名字")
                .content(body)
                .cancel("取消", null)
                .confirm("保存", () -> {
                    String name = input.getText().toString().trim();
                    one.name = name.isEmpty() ? one.title() : name;
                    ApiProfile.upsert(one);
                    toast(host, "记下了");
                    refresh.run();
                })
                .show();
    }
}
