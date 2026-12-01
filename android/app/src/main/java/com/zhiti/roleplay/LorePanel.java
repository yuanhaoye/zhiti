package com.zhiti.roleplay;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 对话框上那排 chip 打开的东西：世界观、角色背景、角色卡、记忆、聊天背景。
 *
 * 世界观与背景属于这一段对话（files/lore/<conversationId>.json）；
 * 背景确认后锁死，想改只能新开一局。
 */
final class LorePanel {

    private LorePanel() {
    }

    // ---------------------------------------------------------------- 世界观

    static void world(final Activity host, final Store.Conversation conversation,
                      final Runnable after) {
        final Lore lore = Lore.of(conversation);
        final LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);

        if (lore.ready()) {
            TextView current = new TextView(host);
            String rules = "";
            for (String rule : lore.rules) {
                rules = rules.isEmpty() ? rule : rules + "；" + rule;
            }
            current.setText("现在是：" + lore.world + (rules.isEmpty() ? "" : "\n规则：" + rules));
            current.setTextSize(Theme.TEXT_SUB + 1);
            current.setTextColor(Theme.FG);
            current.setLineSpacing(Theme.dp(host, 3), 1f);
            current.setBackground(Theme.rounded(host, Theme.CARD, 12));
            current.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                    Theme.dp(host, 12), Theme.dp(host, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Theme.dp(host, 10);
            box.addView(current, lp);
        }

        TextView presets = label(host, "选一个起点");
        box.addView(presets);
        LinearLayout chips = new LinearLayout(host);
        chips.setOrientation(LinearLayout.VERTICAL);
        for (final String preset : Lore.PRESETS) {
            TextView chip = chipView(host, preset);
            chip.setOnClickListener(v -> {
                lore.world = preset;
                lore.rules.clear();
                lore.rules.addAll(presetRules(preset));
                lore.save(conversation);
                relock(conversation, lore);
                after.run();
            });
            chips.addView(chip);
        }
        box.addView(chips);

        box.addView(label(host, "或者写一句，让云端整理成三条规则"));
        final EditText idea = field(host, "例：海边小镇，没有手机，晚上会起雾", 2);
        box.addView(idea);

        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        final TextView forge = Theme.textButton(host, "云端整理", Theme.PRIMARY);
        LinearLayout.LayoutParams forgeLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        forgeLp.rightMargin = Theme.dp(host, 8);
        actions.addView(forge, forgeLp);
        final TextView edit = Theme.textButton(host, "直接手写", Theme.PRIMARY);
        actions.addView(edit, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(actions);

        final Sheet[] sheet = new Sheet[1];
        sheet[0] = new Sheet.Builder(host, "世界观")
                .message("她活在一个什么样的世界里。规则写清楚，之后剧情才不会自相矛盾。")
                .content(box)
                .only("关闭")
                .show();

        forge.setOnClickListener(v -> {
            sheet[0].dismiss();
            toast(host, "正在整理…");
            LoreForge.world(lore, idea.getText().toString(), new LoreForge.Callback() {
                @Override
                public void onDone(Lore result) {
                    result.save(conversation);
                    relock(conversation, result);
                    after.run();
                    host.runOnUiThread(() -> {
                        toast(host, "世界观：" + result.world);
                        world(host, conversation, after);
                    });
                }

                @Override
                public void onError(String message) {
                    host.runOnUiThread(() -> toast(host, message));
                }
            });
        });

        edit.setOnClickListener(v -> {
            sheet[0].dismiss();
            worldEdit(host, conversation, lore, after);
        });
    }

    /** 这一局已经聊起来了：改完世界观就立刻重新定死，不用等下一句。 */
    private static void relock(Store.Conversation conversation, Lore lore) {
        if (conversation.messages.isEmpty() || !lore.ready() || lore.frozen) {
            return;
        }
        lore.frozen = true;
        lore.save(conversation);
    }

    /** 预设自带的规则，省得用户自己想。 */
    private static java.util.List<String> presetRules(String preset) {
        java.util.List<String> rules = new java.util.ArrayList<String>();
        if ("现实世界".equals(preset)) {
            rules.add("没有魔法和超能力");
            rules.add("手机和网络都能用");
            rules.add("发生的事情要符合常识");
        } else if ("魔法世界".equals(preset)) {
            rules.add("魔法存在，但有代价");
            rules.add("没有电和网络");
            rules.add("会法术的人不是多数");
        } else if ("古代".equals(preset)) {
            rules.add("没有电、手机和网络");
            rules.add("讲究礼法，称呼不能乱");
            rules.add("出行靠走、马或船");
        } else if ("架空世界".equals(preset)) {
            rules.add("地理与朝代都是虚构的");
            rules.add("有一条不能违反的铁律");
            rules.add("普通人不知道的势力在暗中活动");
        } else if ("赛博都市".equals(preset)) {
            rules.add("义体与网络普及");
            rules.add("公司比政府更有权");
            rules.add("底层区没有监控，也没有秩序");
        }
        return rules;
    }

    /** 手写世界观与规则。 */
    private static void worldEdit(final Activity host, final Store.Conversation conversation,
                                  final Lore lore, final Runnable after) {
        ScrollView scroll = new ScrollView(host);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, Theme.dp(host, 4));

        box.addView(label(host, "世界观一句话"));
        final EditText world = field(host, "时代 + 地点 + 独特之处", 2);
        world.setText(lore.world);
        box.addView(world);

        final EditText[] rules = new EditText[Lore.RULE_MAX];
        for (int i = 0; i < Lore.RULE_MAX; i++) {
            box.addView(label(host, "规则 " + (i + 1)));
            rules[i] = field(host, "例：没有电、魔法有代价、夜里不能出门", 1);
            if (i < lore.rules.size()) {
                rules[i].setText(lore.rules.get(i));
            }
            box.addView(rules[i]);
        }
        scroll.addView(box);

        new Sheet.Builder(host, "世界观")
                .content(scroll)
                .cancel("取消", null)
                .confirm("保存", () -> {
                    lore.world = world.getText().toString().trim();
                    lore.rules.clear();
                    for (EditText one : rules) {
                        String text = one.getText().toString().trim();
                        if (!text.isEmpty() && lore.rules.size() < Lore.RULE_MAX) {
                            lore.rules.add(text);
                        }
                    }
                    lore.save(conversation);
                    relock(conversation, lore);
                    after.run();
                })
                .show();
    }

    // ---------------------------------------------------------------- 角色背景

    /** 世界观已经固定时的只读展示：内容原样摊开，不给编辑入口。 */
    static void worldReadOnly(final Activity host, final Store.Conversation conversation) {
        final Lore lore = Lore.of(conversation);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView text = new TextView(host);
        StringBuilder text2 = new StringBuilder(lore.world == null || lore.world.isEmpty()
                ? "这一局还没写世界观。" : lore.world);
        if (!lore.rules.isEmpty()) {
            text2.append("\n");
            for (String rule : lore.rules) {
                text2.append("· ").append(rule).append("\n");
            }
        }
        text.setText(text2.toString().trim());
        text.setTextSize(Theme.TEXT_BODY);
        text.setTextColor(Theme.FG);
        text.setLineSpacing(Theme.dp(host, 4), 1f);
        text.setBackground(Theme.rounded(host, Theme.CARD, 12));
        text.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                Theme.dp(host, 12), Theme.dp(host, 10));
        box.addView(text);

        TextView hint = new TextView(host);
        hint.setText("这一局的世界已经定下来了，之后不会变。\n想改的话，长按聊天里那枚 chip。");
        hint.setTextSize(Theme.TEXT_SUB);
        hint.setTextColor(Theme.SUB);
        hint.setLineSpacing(Theme.dp(host, 3), 1f);
        hint.setPadding(0, Theme.dp(host, 10), 0, 0);
        box.addView(hint);

        new Sheet.Builder(host, "世界观")
                .content(box)
                .only("关闭")
                .show();
    }
    /** 世界观 + 初始场景：合成一张卡片。定死以后只读，但仍然可以翻看。 */
    static void setting(final Activity host, final Store.Conversation conversation,
                        final CharacterCard card, final Runnable after) {
        final Lore lore = Lore.of(conversation);
        if (lore.frozen) {
            settingReadOnly(host, conversation);
            return;
        }
        ScrollView scroll = new ScrollView(host);
        final LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, Theme.dp(host, 4));

        box.addView(label(host, "世界观 · 一句话"));
        final EditText world = field(host, "时代 + 地点 + 独特之处", 2);
        world.setText(lore.world);
        box.addView(world);

        final EditText[] rules = new EditText[Lore.RULE_MAX];
        for (int i = 0; i < Lore.RULE_MAX; i++) {
            box.addView(label(host, "规则 " + (i + 1)));
            rules[i] = field(host, "例：没有电、魔法有代价、夜里不能出门", 1);
            if (i < lore.rules.size()) {
                rules[i].setText(lore.rules.get(i));
            }
            box.addView(rules[i]);
        }

        box.addView(label(host, "初始场景 · 她的出身"));
        final EditText origin = field(host, "从哪里来，过去最重要的一件事", 2);
        origin.setText(lore.origin);
        box.addView(origin);

        box.addView(label(host, "她现在"));
        final EditText now = field(host, "此刻在哪、正在做什么", 2);
        now.setText(lore.now);
        box.addView(now);

        box.addView(label(host, "和你的关系起点"));
        final EditText bond = field(host, "第一次见面是什么情形", 2);
        bond.setText(lore.bond);
        box.addView(bond);

        box.addView(label(host, "一个秘密（可以留空）"));
        final EditText secret = field(host, "她还不想说的事", 1);
        secret.setText(lore.secret);
        box.addView(secret);

        scroll.addView(box);

        new Sheet.Builder(host, "世界观 · 初始场景")
                .message("这张纸定下来就不改了；想改只能长按聊天里那枚 chip。")
                .content(scroll)
                .cancel("取消", null)
                .confirm("保存并定死", () -> {
                    lore.world = world.getText().toString().trim();
                    lore.rules.clear();
                    for (EditText one : rules) {
                        String text = one.getText().toString().trim();
                        if (!text.isEmpty() && lore.rules.size() < Lore.RULE_MAX) {
                            lore.rules.add(text);
                        }
                    }
                    lore.origin = origin.getText().toString().trim();
                    lore.now = now.getText().toString().trim();
                    lore.bond = bond.getText().toString().trim();
                    lore.secret = secret.getText().toString().trim();
                    lore.locked = lore.complete();
                    lore.save(conversation);
                    relock(conversation, lore);
                    after.run();
                })
                .show();
    }

    /** 定死以后看这张纸：世界观 + 初始场景，只读，能翻不能改。 */
    static void settingReadOnly(final Activity host, final Store.Conversation conversation) {
        final Lore lore = Lore.of(conversation);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);

        box.addView(label(host, "世界观"));
        TextView world = new TextView(host);
        StringBuilder text = new StringBuilder(lore.world == null || lore.world.isEmpty()
                ? "这一局还没写世界观。" : lore.world.trim());
        for (String rule : lore.rules) {
            text.append("\n· ").append(rule);
        }
        world.setText(text.toString().trim());
        world.setTextSize(Theme.TEXT_BODY);
        world.setTextColor(Theme.FG);
        world.setLineSpacing(Theme.dp(host, 4), 1f);
        world.setBackground(Theme.rounded(host, Theme.CARD, 12));
        world.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                Theme.dp(host, 12), Theme.dp(host, 10));
        box.addView(world);

        box.addView(label(host, "初始场景"));
        TextView scene = new TextView(host);
        StringBuilder text2 = new StringBuilder();
        appendLine(text2, "出身", lore.origin);
        appendLine(text2, "现在", lore.now);
        appendLine(text2, "关系起点", lore.bond);
        appendLine(text2, "秘密", lore.secret);
        scene.setText(text2.length() == 0 ? "还没写。" : text2.toString().trim());
        scene.setTextSize(Theme.TEXT_BODY);
        scene.setTextColor(Theme.FG);
        scene.setLineSpacing(Theme.dp(host, 4), 1f);
        scene.setBackground(Theme.rounded(host, Theme.CARD, 12));
        scene.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                Theme.dp(host, 12), Theme.dp(host, 10));
        box.addView(scene);

        box.addView(hint(host, "定死之后只读，想改的话长按聊天里那枚 chip。"));

        new Sheet.Builder(host, "世界观 · 初始场景")
                .content(box)
                .only("关闭")
                .show();
    }

    private static void appendLine(StringBuilder out, String name, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        if (out.length() > 0) {
            out.append('\n');
        }
        out.append(name).append('：').append(value.trim());
    }

    static void background(final Activity host, final Store.Conversation conversation,
                           final CharacterCard card, final Runnable after) {
        final Lore lore = Lore.of(conversation);
        if (lore.locked) {
            new Sheet.Builder(host, "角色背景 · 已确认")
                    .message(readonlyText(lore) + "\n\n已确认的背景不能再改；想换一种开局，只能新建对话。")
                    .only("知道了")
                    .show();
            return;
        }
        openBackgroundEditor(host, conversation, card, lore, after);
    }

    private static void openBackgroundEditor(final Activity host,
                                             final Store.Conversation conversation,
                                             final CharacterCard card, final Lore lore,
                                             final Runnable after) {
        ScrollView scroll = new ScrollView(host);
        final LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, Theme.dp(host, 4));

        box.addView(label(host, "她的出身"));
        final EditText origin = field(host, "从哪里来，过去最重要的一件事", 2);
        origin.setText(lore.origin);
        box.addView(origin);

        box.addView(label(host, "她现在"));
        final EditText now = field(host, "此刻在哪、正在做什么", 2);
        now.setText(lore.now);
        box.addView(now);

        box.addView(label(host, "和你的关系起点"));
        final EditText bond = field(host, "第一次见面是什么情形", 2);
        bond.setText(lore.bond);
        box.addView(bond);

        box.addView(label(host, "一个秘密（可以留空）"));
        final EditText secret = field(host, "她还不想说的事", 1);
        secret.setText(lore.secret);
        box.addView(secret);

        final LinearLayout forgeRow = new LinearLayout(host);
        forgeRow.setOrientation(LinearLayout.HORIZONTAL);
        forgeRow.setPadding(0, Theme.dp(host, 12), 0, 0);
        final TextView forge = Theme.textButton(host, "让云端写一份", Theme.PRIMARY);
        forgeRow.addView(forge, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(forgeRow);

        if (!lore.ready()) {
            box.addView(hint(host, "先定世界观，云端才知道她活在什么年代。"));
        }
        scroll.addView(box);

        final Sheet[] sheet = new Sheet[1];
        sheet[0] = new Sheet.Builder(host, "角色背景")
                .message("这一局开始时已经发生的事。四条都短，才不会和后面的剧情打架。")
                .content(scroll)
                .cancel("再改改", null)
                .confirm("确认并开始", () -> {
                    lore.origin = origin.getText().toString().trim();
                    lore.now = now.getText().toString().trim();
                    lore.bond = bond.getText().toString().trim();
                    lore.secret = secret.getText().toString().trim();
                    lore.save(conversation);
                    confirmLock(host, conversation, lore, after);
                })
                .show();

        forge.setOnClickListener(v -> {
            if (!lore.ready()) {
                toast(host, "先定世界观");
                return;
            }
            if (card == null) {
                toast(host, "先绑定一张角色卡");
                return;
            }
            sheet[0].dismiss();
            toast(host, "正在写…");
            LoreForge.background(card, lore, new LoreForge.Callback() {
                @Override
                public void onDone(Lore result) {
                    result.save(conversation);
                    host.runOnUiThread(() ->
                            openBackgroundEditor(host, conversation, card, result, after));
                }

                @Override
                public void onError(String message) {
                    host.runOnUiThread(() -> toast(host, message));
                }
            });
        });
    }

    private static void confirmLock(final Activity host, final Store.Conversation conversation,
                                    final Lore lore, final Runnable after) {
        new Sheet.Builder(host, "确认这段背景？")
                .message("确认后这段背景就定死了，之后剧情都会照着它走；想改只能重新开一局。")
                .cancel("再看看", null)
                .confirm("就这么开始", () -> {
                    lore.locked = true;
                    lore.save(conversation);
                    relock(conversation, lore);
                    after.run();
                })
                .show();
    }

    private static String readonlyText(Lore lore) {
        return "世界观：" + lore.world
                + (lore.rules.isEmpty() ? "" : "\n规则：" + join(lore.rules))
                + "\n出身：" + lore.origin
                + "\n现在：" + lore.now
                + (lore.bond.isEmpty() ? "" : "\n关系：" + lore.bond)
                + (lore.secret.isEmpty() ? "" : "\n秘密：" + lore.secret);
    }

    // ---------------------------------------------------------------- 记忆

    static void memory(Activity host, Store.Conversation conversation) {
        if (conversation == null) {
            return;
        }
        ScrollView scroll = new ScrollView(host);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, Theme.dp(host, 4));

        if (!conversation.segments.isEmpty() && conversation.summary != null
                && !conversation.summary.trim().isEmpty()) {
            TextView now = new TextView(host);
            now.setText("此刻的前情：\n" + shortText(conversation.summary, 220));
            now.setTextSize(Theme.TEXT_SUB + 1);
            now.setTextColor(Theme.FG);
            now.setLineSpacing(Theme.dp(host, 2), 1f);
            now.setBackground(Theme.rounded(host, Theme.CARD, 12));
            now.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                    Theme.dp(host, 12), Theme.dp(host, 10));
            box.addView(now, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else if (conversation.segments.isEmpty() && conversation.summary != null
                && !conversation.summary.trim().isEmpty()) {
            TextView now = new TextView(host);
            now.setText("还没分段，但她已经记得这些：\n" + shortText(conversation.summary, 260));
            now.setTextSize(Theme.TEXT_SUB + 1);
            now.setTextColor(Theme.FG);
            now.setLineSpacing(Theme.dp(host, 2), 1f);
            now.setBackground(Theme.rounded(host, Theme.CARD, 12));
            now.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                    Theme.dp(host, 12), Theme.dp(host, 10));
            box.addView(now, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        box.addView(label(host, "分段摘要 · " + conversation.segments.size() + " 段"));
        if (conversation.segments.isEmpty()) {
            box.addView(hint(host, "还没分段。聊满 8 条，她会自己回头整理一次。"));
        }
        for (Store.Segment segment : conversation.segments) {
            TextView card = new TextView(host);
            card.setText("第 " + (conversation.segments.indexOf(segment) + 1) + " 段 · "
                    + shortText(segment.title, 18) + "\n" + shortText(segment.summary, 120));
            card.setTextSize(Theme.TEXT_SUB + 1);
            card.setTextColor(Theme.SUB);
            card.setLineSpacing(Theme.dp(host, 2), 1f);
            card.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 12));
            card.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                    Theme.dp(host, 12), Theme.dp(host, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Theme.dp(host, 8);
            box.addView(card, lp);
        }

        box.addView(label(host, "她记着的事实"));
        java.util.List<Store.Fact> facts = Store.liveFacts(conversation);
        if (facts.isEmpty()) {
            box.addView(hint(host, "还没有。"));
        }
        for (Store.Fact fact : facts) {
            TextView line = new TextView(host);
            line.setText("· " + fact.attr + "：" + shortText(fact.value, 40));
            line.setTextSize(Theme.TEXT_SUB + 1);
            line.setTextColor(Theme.FG);
            line.setLineSpacing(Theme.dp(host, 2), 1f);
            line.setPadding(0, Theme.dp(host, 5), 0, 0);
            box.addView(line);
        }
        scroll.addView(box);

        new Sheet.Builder(host, "她记得的")
                .content(scroll)
                .only("关闭")
                .show();
    }

    // ---------------------------------------------------------------- 聊天背景

    static void chatBackground(final Activity host, final CharacterCard card, final Runnable after) {
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);

        final android.widget.Switch toggle = new android.widget.Switch(host);
        toggle.setText("用她的立绘当聊天背景");
        toggle.setTextSize(14);
        toggle.setChecked(App.prefs().getBoolean("chat_bg", false));
        Theme.tintSwitch(toggle);
        toggle.setOnCheckedChangeListener((v, on) -> {
            App.prefs().edit().putBoolean("chat_bg", on).apply();
            after.run();
        });
        box.addView(toggle);

        box.addView(hint(host, card == null || card.cover.isEmpty()
                ? "这张卡还没有立绘。去工坊给她挑一张，再回来打开这个开关。"
                : "背景会自动压暗一层，文字才看得清。"));
        box.addView(hint(host, "动态立绘（live2D）要另装资源，之后再说。"));

        new Sheet.Builder(host, "聊天背景")
                .content(box)
                .only("关闭")
                .show();
    }

    // ---------------------------------------------------------------- 小积木

    private static TextView label(Activity host, String text) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(11);
        view.setTextColor(Theme.SUB);
        view.setPadding(0, Theme.dp(host, 12), 0, Theme.dp(host, 4));
        return view;
    }

    private static TextView hint(Activity host, String text) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(11);
        view.setTextColor(Theme.SUB);
        view.setLineSpacing(Theme.dp(host, 2), 1f);
        view.setPadding(0, Theme.dp(host, 6), 0, 0);
        return view;
    }

    private static TextView chipView(Activity host, String text) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(14);
        view.setTextColor(Theme.FG);
        view.setBackground(Theme.rounded(host, Theme.CARD, 12));
        view.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 6);
        view.setLayoutParams(lp);
        Theme.pressable(view);
        return view;
    }

    private static EditText field(Activity host, String hint, int lines) {
        EditText view = new Field(host);
        view.setHint(hint);
        view.setHintTextColor(Theme.SUB);
        view.setTextColor(Theme.FG);
        view.setTextSize(Theme.TEXT_BODY - 1);
        view.setBackground(Theme.outlined(host, Theme.INPUT, Theme.LINE, 12));
        view.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                Theme.dp(host, 12), Theme.dp(host, 10));
        view.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        view.setMinLines(lines);
        view.setMaxLines(Math.max(lines, 4));
        view.setGravity(Gravity.TOP | Gravity.START);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 4);
        view.setLayoutParams(lp);
        return view;
    }

    private static String join(java.util.List<String> parts) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                builder.append("；");
            }
            builder.append(parts.get(i));
        }
        return builder.toString();
    }

    private static String shortText(String text, int limit) {
        if (text == null) {
            return "";
        }
        String clean = text.replace('\n', ' ').trim();
        return clean.length() <= limit ? clean : clean.substring(0, limit) + "…";
    }

    private static void toast(Activity host, String text) {
        Toast.makeText(host, text, Toast.LENGTH_SHORT).show();
    }
}
