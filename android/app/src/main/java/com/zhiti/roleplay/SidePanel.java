package com.zhiti.roleplay;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 普通模式的副角色名单：按对话增删改，发送时由 Side.block() 注入 system。
 *
 * <p>名单是模型自己按轮提取的，同一个角色可能被写成好几条同名/近名的条目。
 * 这一页给了两条出路：顶部的「整理重名」收一次，或者长按任意一条手动合并到另一条。</p>
 */
final class SidePanel {

    private SidePanel() {
    }

    static void show(final Activity host, final Store.Conversation conversation,
                     final Runnable after) {
        final Side side = Side.of(conversation);
        if (side == null) {
            return;
        }
        final Sheet[] holder = new Sheet[1];
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);

        if (side.members.isEmpty()) {
            TextView empty = new TextView(host);
            empty.setText("还没有识别到副角色。\n继续聊天，模型在整理记忆时会自动把有名字的配角记进来。");
            empty.setTextSize(13);
            empty.setTextColor(Theme.SUB);
            empty.setLineSpacing(Theme.dp(host, 4), 1f);
            empty.setPadding(0, Theme.dp(host, 4), 0, Theme.dp(host, 10));
            body.addView(empty);
        }

        // 自动合并拿不准的（李警长 / 李医生 这种同姓不同称谓）：只提示，点开手动确认
        final java.util.List<Side.Member[]> suspects = Side.suspects(side);
        if (!suspects.isEmpty()) {
            final Side.Member[] pair = suspects.get(0);
            TextView tidy = new TextView(host);
            tidy.setText("疑似同一个角色 · " + suspects.size() + " 组\n"
                    + pair[0].name + " ／ " + pair[1].name + " · 点开确认");
            tidy.setTextSize(13);
            tidy.setTextColor(Theme.PRIMARY);
            tidy.setLineSpacing(Theme.dp(host, 2), 1f);
            tidy.setPadding(Theme.dp(host, 14), Theme.dp(host, 12),
                    Theme.dp(host, 14), Theme.dp(host, 12));
            tidy.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 12));
            LinearLayout.LayoutParams tidyLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            tidyLp.bottomMargin = Theme.dp(host, 8);
            tidy.setLayoutParams(tidyLp);
            tidy.setOnClickListener(v -> {
                if (holder[0] != null) {
                    holder[0].dismiss();
                }
                mergeInto(host, conversation, side, side.members.indexOf(pair[0]), after);
            });
            Theme.pressable(tidy);
            body.addView(tidy);
        }

        boolean activeHeader = false;
        boolean archivedHeader = false;
        for (int i = 0; i < side.members.size(); i++) {
            final int index = i;
            final Side.Member member = side.members.get(i);
            if (member.archived && !archivedHeader) {
                body.addView(sectionLabel(host, "已归档 · 不再注入 prompt"));
                archivedHeader = true;
            }
            if (!member.archived && !activeHeader) {
                body.addView(sectionLabel(host, "活跃"));
                activeHeader = true;
            }
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                    Theme.dp(host, 14), Theme.dp(host, 10));
            row.setBackground(Theme.rounded(host,
                    member.archived ? Theme.BG_LIGHT : Theme.CARD, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Theme.dp(host, 8);
            row.setLayoutParams(lp);

            TextView title = new TextView(host);
            title.setText((member.relation == null || member.relation.trim().isEmpty()
                    ? member.name : member.name + " · " + member.relation)
                    + (member.pinned ? " · 常驻" : ""));
            title.setTextSize(15);
            title.setTextColor(member.archived ? Theme.SUB : Theme.FG);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(title);

            if (!member.aliases.isEmpty()) {
                TextView alias = new TextView(host);
                StringBuilder names = new StringBuilder();
                for (String one : member.aliases) {
                    if (names.length() > 0) {
                        names.append(" / ");
                    }
                    names.append(one);
                }
                alias.setText("也叫：" + names);
                alias.setTextSize(11);
                alias.setTextColor(Theme.SUB);
                alias.setPadding(0, Theme.dp(host, 2), 0, 0);
                row.addView(alias);
            }

            TextView brief = new TextView(host);
            brief.setText(member.brief == null ? "" : member.brief);
            brief.setTextSize(12);
            brief.setTextColor(Theme.SUB);
            brief.setPadding(0, Theme.dp(host, 3), 0, 0);
            row.addView(brief);

            if (member.archived) {
                TextView restore = new TextView(host);
                restore.setText("恢复 · 重新开始 30 回合计时");
                restore.setTextSize(12);
                restore.setTextColor(Theme.PRIMARY);
                restore.setPadding(0, Theme.dp(host, 6), 0, 0);
                restore.setOnClickListener(v -> {
                    if (holder[0] != null) {
                        holder[0].dismiss();
                    }
                    Side.restore(conversation.id, member);
                    show(host, conversation, after);
                });
                Theme.pressable(restore);
                row.addView(restore);
            } else {
                row.setOnClickListener(v -> {
                    if (holder[0] != null) {
                        holder[0].dismiss();
                    }
                    edit(host, conversation, side, index, after);
                });
                row.setOnLongClickListener(v -> {
                    if (holder[0] != null) {
                        holder[0].dismiss();
                    }
                    menu(host, conversation, side, index, after);
                    return true;
                });
                Theme.pressable(row);
            }
            body.addView(row);
        }

        TextView note = new TextView(host);
        note.setText("名单由对话自动提取；30 个用户回合未提及会自动归档，"
                + "长按可设为常驻（永不归档）。"
                + "点活跃行可修正，长按还能合并到另一个副角色、删除。");
        note.setTextSize(11);
        note.setTextColor(Theme.SUB);
        note.setPadding(0, Theme.dp(host, 8), 0, 0);
        body.addView(note);

        holder[0] = new Sheet.Builder(host, "副角色")
                .message("让其他角色在这局里被稳定记住。")
                .content(body).only("关闭").onDismiss(after).show();
    }

    private static TextView sectionLabel(Activity host, String text) {
        TextView label = new TextView(host);
        label.setText(text);
        label.setTextSize(10);
        label.setTextColor(Theme.SUB);
        label.setLetterSpacing(0.08f);
        label.setPadding(0, Theme.dp(host, 8), 0, Theme.dp(host, 6));
        return label;
    }

    /** 长按菜单：编辑 /（合并到…）/ 删除。 */
    private static void menu(final Activity host, final Store.Conversation conversation,
                             final Side side, final int index, final Runnable after) {
        final Side.Member member = side.members.get(index);
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        final Sheet[] sheet = new Sheet[1];

        // 常驻：不参与 30 回合归档，永远排在注入名单最前面
        list.addView(action(host, member.pinned ? "取消常驻" : "设为常驻 · 永不归档", false, () -> {
            if (sheet[0] != null) {
                sheet[0].dismiss();
            }
            Side.setPinned(conversation.id, member, !member.pinned);
            show(host, conversation, after);
        }));

        list.addView(action(host, "编辑这一条", false, () -> {
            if (sheet[0] != null) {
                sheet[0].dismiss();
            }
            edit(host, conversation, side, index, after);
        }));
        if (!member.archived && side.members.size() > 1) {
            list.addView(action(host, "合并到另一个副角色", false, () -> {
                if (sheet[0] != null) {
                    sheet[0].dismiss();
                }
                mergeInto(host, conversation, side, index, after);
            }));
        }
        list.addView(action(host, "删除这一条", true, () -> {
            if (sheet[0] != null) {
                sheet[0].dismiss();
            }
            remove(host, conversation, side, index, after);
        }));

        sheet[0] = new Sheet.Builder(host, member.name).content(list).only("取消").show();
    }

    /** 选一个合并目标。 */
    private static void mergeInto(final Activity host, final Store.Conversation conversation,
                                  final Side side, final int index, final Runnable after) {
        final Side.Member from = side.members.get(index);
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        final Sheet[] holder = new Sheet[1];

        int count = 0;
        for (final Side.Member other : side.members) {
            if (other == from) {
                continue;
            }
            count++;
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                    Theme.dp(host, 14), Theme.dp(host, 10));
            row.setBackground(Theme.rounded(host, Theme.CARD, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Theme.dp(host, 8);
            row.setLayoutParams(lp);

            TextView title = new TextView(host);
            title.setText((other.relation == null || other.relation.trim().isEmpty()
                    ? other.name : other.name + " · " + other.relation)
                    + (other.archived ? "（已归档）" : ""));
            title.setTextSize(15);
            title.setTextColor(Theme.FG);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(title);

            TextView brief = new TextView(host);
            String text = other.brief == null ? "" : other.brief.trim();
            brief.setText(text.length() > 40 ? text.substring(0, 40) + "…" : text);
            brief.setTextSize(12);
            brief.setTextColor(Theme.SUB);
            brief.setPadding(0, Theme.dp(host, 3), 0, 0);
            row.addView(brief);

            row.setOnClickListener(v -> {
                if (holder[0] != null) {
                    holder[0].dismiss();
                }
                confirmMerge(host, conversation, from, other, after);
            });
            Theme.pressable(row);
            body.addView(row);
        }

        if (count == 0) {
            Toast.makeText(host, "名单里还没有别的副角色", Toast.LENGTH_SHORT).show();
            return;
        }
        holder[0] = new Sheet.Builder(host, "合并到…")
                .message("把「" + from.name + "」并进哪一条？并进去之后名字用右边那条的。")
                .content(body).only("取消").show();
    }

    private static void confirmMerge(final Activity host, final Store.Conversation conversation,
                                     final Side.Member from, final Side.Member to,
                                     final Runnable after) {
        StringBuilder text = new StringBuilder();
        text.append("「").append(from.name).append("」并入「").append(to.name).append("」：\n")
                .append("· 名字保留「").append(to.name).append("」\n")
                .append("· 两边的设定合起来\n")
                .append("· 最近的提及时间取更近的那个");
        if (from.archived && !to.archived) {
            text.append("\n· 并入后这条恢复为活跃");
        } else if (from.archived && to.archived) {
            text.append("\n· 两条都已归档：合并后仍然归档，要让它重新出场请点「恢复」");
        }
        new Sheet.Builder(host, "合并副角色")
                .message(text.toString())
                .confirm("合并", () -> {
                    Side.merge(conversation.id, from, to);
                    Toast.makeText(host, "已合并", Toast.LENGTH_SHORT).show();
                    show(host, conversation, after);
                })
                .cancel("取消", null)
                .show();
    }

    private static void edit(final Activity host, final Store.Conversation conversation,
                             final Side side, final int index, final Runnable after) {
        final Side.Member old = index >= 0 ? side.members.get(index) : null;
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);

        final EditText name = field(host, "名字，例如：陈叔", old == null ? "" : old.name);
        final EditText relation = field(host, "和她的关系，例如：邻居 / 旧友", old == null ? "" : old.relation);
        final EditText brief = field(host, "设定：外貌、说话方式、他知道什么", old == null ? "" : old.brief);
        body.addView(name);
        body.addView(relation);
        body.addView(brief);

        final Sheet[] child = new Sheet[1];
        child[0] = new Sheet.Builder(host, index < 0 ? "添加副角色" : "编辑副角色")
                .content(body)
                .confirm("保存", () -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) {
                        Toast.makeText(host, "先写名字", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Side.Member member = old == null ? new Side.Member() : old;
                    if (old != null && !n.equals(old.name)) {
                        // 改过名也还认得出：旧名留作曾用名，正文里提到旧名照样算没忘
                        Side.addAlias(member, old.name);
                    }
                    member.name = n;
                    member.relation = relation.getText().toString().trim();
                    member.brief = brief.getText().toString().trim();
                    if (old == null) {
                        side.members.add(member);
                    }
                    side.save(conversation.id);
                    child[0].dismiss();
                    show(host, conversation, after);
                })
                .cancel("取消", null)
                .show();
    }

    private static void remove(final Activity host, final Store.Conversation conversation,
                               final Side side, final int index, final Runnable after) {
        Side.Member member = side.members.get(index);
        new Sheet.Builder(host, "删除副角色")
                .message("从这局的名册里删掉「" + member.name + "」。")
                .confirm("删除", () -> {
                    side.members.remove(index);
                    side.save(conversation.id);
                    show(host, conversation, after);
                })
                .cancel("取消", null)
                .destructive()
                .show();
    }

    private static TextView action(Activity host, String text, boolean danger, final Runnable run) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(Theme.TEXT_BODY);
        view.setTextColor(danger ? Theme.ERROR : Theme.FG);
        view.setPadding(Theme.dp(host, 6), Theme.dp(host, 14),
                Theme.dp(host, 6), Theme.dp(host, 14));
        view.setOnClickListener(v -> run.run());
        Theme.pressable(view);
        return view;
    }

    private static EditText field(Activity host, String hint, String value) {
        EditText input = new Field(host);
        input.setHint(hint);
        input.setText(value);
        input.setTextSize(14);
        input.setTextColor(Theme.FG);
        input.setHintTextColor(Theme.SUB);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        input.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(host, 8);
        input.setLayoutParams(lp);
        return input;
    }
}
