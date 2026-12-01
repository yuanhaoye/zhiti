package com.zhiti.roleplay;

import android.app.Activity;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 「我的角色」面板：名字 / 身份 / 设定。
 *
 * <p>她怎么称呼你，就是这里的名字——角色卡上已经没有称呼字段了。
 * 这份数据只属于这一局，删对话就一起删。</p>
 */
final class PlayerRolePanel {

    private PlayerRolePanel() {
    }

    static void open(final Activity host, final Store.Conversation conversation, final Runnable after) {
        if (!PlayerRole.applies(conversation)) {
            Toast.makeText(host, "这个故事里你是配角，不用设自己的角色", Toast.LENGTH_SHORT).show();
            return;
        }
        final PlayerRole.Data now = PlayerRole.of(conversation);
        final PlayerRole.Data data = new PlayerRole.Data();
        data.name = now == null ? "" : now.name;
        data.identity = now == null ? "" : now.identity;
        data.brief = now == null ? "" : now.brief;

        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);

        TextView tip = new TextView(host);
        tip.setText("这是「你」：她在这一局里怎么称呼你、把你看成什么人。只对这一局生效。");
        tip.setTextSize(12);
        tip.setTextColor(Theme.SUB);
        tip.setLineSpacing(Theme.dp(host, 3), 1f);
        body.addView(tip);

        final EditText name = field(host, "名字（她这么叫你）", data.name, false);
        final EditText identity = field(host, "身份，一句话：比如「刚调来的调查员」", data.identity, false);
        final EditText brief = field(host, "设定：外貌、性格、来历，她知道的部分", data.brief, true);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = Theme.dp(host, 10);
        body.addView(name, nameLp);
        body.addView(identity);
        body.addView(brief);

        final Sheet[] holder = new Sheet[1];
        holder[0] = new Sheet.Builder(host, "我的角色")
                .content(body)
                .cancel("取消", null)
                .confirm("保存", () -> {
                    data.name = name.getText().toString().trim();
                    data.identity = identity.getText().toString().trim();
                    data.brief = brief.getText().toString().trim();
                    PlayerRole.save(conversation.id, data);
                    // 称呼跟着玩家角色的名字走
                    conversation.address = data.name;
                    Store.get().save();
                    if (holder[0] != null) {
                        holder[0].dismiss();
                    }
                    Toast.makeText(host, data.name.isEmpty()
                            ? "还没写名字，她只会叫你「你」" : "这一局她叫你「" + data.name + "」",
                            Toast.LENGTH_SHORT).show();
                    if (after != null) {
                        after.run();
                    }
                })
                .show();
    }

    private static EditText field(Activity host, String hint, String value, boolean multiline) {
        EditText input = new Field(host);
        input.setHint(hint);
        input.setHintTextColor(Theme.SUB);
        input.setText(value);
        input.setTextSize(14);
        input.setTextColor(Theme.FG);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        input.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                Theme.dp(host, 12), Theme.dp(host, 10));
        input.setBackground(Theme.outlined(host, Theme.INPUT, Theme.LINE, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 8);
        input.setLayoutParams(lp);
        return input;
    }
}
