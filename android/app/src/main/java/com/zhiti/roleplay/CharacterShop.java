package com.zhiti.roleplay;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 角色卡工坊: the list of cards plus the entry to create one. */
final class CharacterShop {

    private CharacterShop() {
    }

    static void show(final Activity host) {
        final Sheet[] holder = new Sheet[1];

        ScrollView scroll = new ScrollView(host);
        final LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, Theme.dp(host, 2), 0, Theme.dp(host, 4));

        List<CharacterCard> mine = new ArrayList<>();
        Map<String, List<CharacterCard>> stories = new LinkedHashMap<>();
        for (CharacterCard card : CharacterStore.list()) {
            if (CharacterStore.isStory(card)) {
                String key = card.storyTitle == null || card.storyTitle.trim().isEmpty()
                        ? "未命名剧情" : card.storyTitle.trim();
                List<CharacterCard> group = stories.get(key);
                if (group == null) {
                    group = new ArrayList<>();
                    stories.put(key, group);
                }
                group.add(card);
            } else {
                mine.add(card);
            }
        }

        if (mine.isEmpty() && stories.isEmpty()) {
            TextView empty = new TextView(host);
            empty.setText("还没有角色卡。\n创建第一张卡，决定她是谁。");
            empty.setTextSize(13);
            empty.setTextColor(Theme.SUB);
            empty.setLineSpacing(Theme.dp(host, 3), 1f);
            empty.setPadding(0, Theme.dp(host, 8), 0, Theme.dp(host, 12));
            body.addView(empty);
        }

        body.addView(sectionLabel(host, "我的角色", mine.size()));
        for (CharacterCard card : mine) {
            body.addView(cardRow(host, card, holder));
        }
        body.addView(createRow(host, holder));

        if (!stories.isEmpty()) {
            int total = 0;
            for (List<CharacterCard> group : stories.values()) {
                total += group.size();
            }
            LinearLayout head = sectionLabel(host, "剧情角色", total);
            head.setPadding(0, Theme.dp(host, 16), 0, 0);
            body.addView(head);

            TextView note = new TextView(host);
            note.setText("剧情模式自动生成的，跟着那一局走；删掉对话，这一组也会跟着消失。");
            note.setTextSize(11);
            note.setTextColor(Theme.SUB);
            note.setPadding(0, Theme.dp(host, 2), 0, Theme.dp(host, 8));
            body.addView(note);

            for (Map.Entry<String, List<CharacterCard>> entry : stories.entrySet()) {
                body.addView(storyGroup(host, entry.getKey(), entry.getValue(), holder));
            }
        }

        scroll.addView(body);
        int height = Math.min(host.getResources().getDisplayMetrics().heightPixels - Theme.dp(host, 300),
                Theme.dp(host, 560));
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(Theme.dp(host, 180), height)));

        holder[0] = new Sheet.Builder(host, "角色卡工坊")
                .content(scroll)
                .only("关闭")
                .show();
    }

    /** 「我的角色 3」这样的小标题。 */
    private static LinearLayout sectionLabel(final Activity host, String name, int count) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Theme.dp(host, 2), 0, Theme.dp(host, 6));

        TextView title = new TextView(host);
        title.setText(name);
        title.setTextSize(13);
        title.setTextColor(Theme.SUB);
        row.addView(title);

        TextView number = new TextView(host);
        number.setText(" " + count);
        number.setTextSize(12);
        number.setTextColor(Theme.SUB);
        row.addView(number);
        return row;
    }

    /** 一部剧一组：默认收起，点标题展开；组里可以一次删掉这一本的人。 */
    private static LinearLayout storyGroup(final Activity host, final String title,
                                           final List<CharacterCard> cards, final Sheet[] holder) {
        LinearLayout wrap = new LinearLayout(host);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(host, 8);
        wrap.setLayoutParams(lp);

        final LinearLayout rows = new LinearLayout(host);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setVisibility(android.view.View.GONE);
        for (CharacterCard card : cards) {
            rows.addView(cardRow(host, card, holder));
        }

        TextView manage = new TextView(host);
        manage.setText("删除这一组 · " + cards.size() + " 人");
        manage.setTextSize(12);
        manage.setTextColor(Theme.ERROR);
        manage.setPadding(0, Theme.dp(host, 6), 0, Theme.dp(host, 2));
        manage.setOnClickListener(v -> confirmDeleteStory(host, title, cards));
        rows.addView(manage);

        LinearLayout header = new LinearLayout(host);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 12));
        header.setPadding(Theme.dp(host, 14), Theme.dp(host, 11),
                Theme.dp(host, 14), Theme.dp(host, 11));

        final TextView arrow = new TextView(host);
        arrow.setText("▸");
        arrow.setTextSize(12);
        arrow.setTextColor(Theme.SUB);
        arrow.setPadding(0, 0, Theme.dp(host, 8), 0);
        header.addView(arrow);

        TextView name = new TextView(host);
        name.setText("《" + title + "》");
        name.setTextSize(14);
        name.setTextColor(Theme.FG);
        header.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView count = new TextView(host);
        count.setText(cards.size() + " 人");
        count.setTextSize(12);
        count.setTextColor(Theme.SUB);
        header.addView(count);

        header.setOnClickListener(v -> {
            boolean open = rows.getVisibility() == android.view.View.VISIBLE;
            rows.setVisibility(open ? android.view.View.GONE : android.view.View.VISIBLE);
            arrow.setText(open ? "▸" : "▾");
        });
        Theme.pressable(header);

        wrap.addView(header);
        LinearLayout.LayoutParams rowsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowsLp.topMargin = Theme.dp(host, 6);
        wrap.addView(rows, rowsLp);
        return wrap;
    }

    private static void confirmDeleteStory(final Activity host, final String title,
                                           final List<CharacterCard> cards) {
        new Sheet.Builder(host, "删除《" + title + "》的角色？")
                .message("这部剧的 " + cards.size() + " 张角色卡会被删掉；对话本身不动。")
                .destructive()
                .cancel("取消", null)
                .confirm("删除", () -> {
                    for (CharacterCard card : cards) {
                        CharacterStore.deleteFile(card);
                    }
                    Toast.makeText(host, "已删除 " + cards.size() + " 张剧情角色卡", Toast.LENGTH_SHORT).show();
                    show(host);
                })
                .show();
    }

    /** 工坊列表里的一行：小图 + 名字 + 两行描述。详情页才是那张大立绘卡。 */
    private static LinearLayout cardRow(final Activity host, final CharacterCard card,
                                        final Sheet[] holder) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.rounded(host, Theme.CARD, 14));
        row.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                Theme.dp(host, 12), Theme.dp(host, 10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = Theme.dp(host, 8);
        row.setLayoutParams(params);

        row.addView(CharacterEditor.cover(host, card, 56));

        LinearLayout text = new LinearLayout(host);
        text.setOrientation(LinearLayout.VERTICAL);
        text.setPadding(Theme.dp(host, 12), 0, 0, 0);

        TextView name = new TextView(host);
        name.setText(card.name);
        name.setTextSize(15.5f);
        name.setTextColor(Theme.FG);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        text.addView(name);

        TextView summary = new TextView(host);
        String line = card.summary();
        summary.setText(line.isEmpty() ? "还没有写设定" : line);
        summary.setTextSize(12);
        summary.setTextColor(Theme.SUB);
        summary.setMaxLines(2);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        summary.setLineSpacing(Theme.dp(host, 2), 1f);
        summary.setPadding(0, Theme.dp(host, 3), 0, 0);
        text.addView(summary);

        row.addView(text, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnClickListener(v -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            CharacterEditor.open(host, card);
        });
        row.setOnLongClickListener(v -> {
            confirmDelete(host, card, holder);
            return true;
        });
        Theme.pressable(row);
        return row;
    }
    private static LinearLayout createRow(final Activity host, final Sheet[] holder) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER);
        row.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 14));
        row.setPadding(0, Theme.dp(host, 12), 0, Theme.dp(host, 12));

        TextView label = new TextView(host);
        label.setText("＋ 创建新角色");
        label.setTextSize(14);
        label.setTextColor(Theme.PRIMARY);
        row.addView(label);

        row.setOnClickListener(v -> createFlow(host, holder));
        Theme.pressable(row);
        return row;
    }

    static void createFlow(final Activity host, final Sheet[] holder) {
        final EditText name = field(host, "她的名字", "", 1);
        final EditText idea = field(host,
                "用一段话描述她：身份、性格、说话方式、和你的关系…", "", 5);
        final EditText relationship = field(host, "关系，比如：旧识 / 主仆 / 恋人", "", 1);
        final String[] art = {"二次元"};
        final int[] affinity = {50};
        final int[] trust = {50};

        LinearLayout wrap = new LinearLayout(host);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(name);
        LinearLayout.LayoutParams ideaLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ideaLp.topMargin = Theme.dp(host, 10);
        wrap.addView(idea, ideaLp);

        LinearLayout.LayoutParams relLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        relLp.topMargin = Theme.dp(host, 10);
        wrap.addView(relationship, relLp);

        wrap.addView(meter(host, "开局好感", affinity), relLp);
        wrap.addView(meter(host, "开局信任", trust), relLp);

        Picker picker = new Picker(host, "立绘画风", CardForge.ARTS, 0,
                index -> art[0] = CardForge.ARTS[index]);
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        artLp.topMargin = Theme.dp(host, 6);
        wrap.addView(picker, artLp);

        new Sheet.Builder(host, "创建角色")
                .message("写一段话，云端模型会把它整理成角色卡，并给出这张卡的立绘提示词。")
                .content(wrap)
                .cancel("取消", null)
                .confirm("生成", () -> {
                    String title = name.getText().toString().trim();
                    String description = idea.getText().toString().trim();
                    if (description.length() < 4) {
                        Toast.makeText(host, "再多写一点她的样子", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (title.isEmpty()) {
                        title = "新角色";
                    }
                    forge(host, holder, title, description, art[0],
                            relationship.getText().toString().trim(), affinity[0], trust[0]);
                })
                .show();
    }

    /** 0–100 的滑动条，新建时就让她从你想要的关系起步。 */
    private static View meter(final Activity host, String label, final int[] holder) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Theme.dp(host, 4), 0, 0);

        TextView name = new TextView(host);
        name.setText(label);
        name.setTextSize(12);
        name.setTextColor(Theme.SUB);
        name.setWidth(Theme.dp(host, 72));
        row.addView(name);

        final android.widget.SeekBar bar = new android.widget.SeekBar(host);
        bar.setMax(100);
        bar.setProgress(holder[0]);
        bar.setPadding(0, 0, Theme.dp(host, 8), 0);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.PRIMARY));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(Theme.PRIMARY));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Theme.LINE));
        row.addView(bar, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView value = new TextView(host);
        value.setText(String.valueOf(holder[0]));
        value.setTextSize(12);
        value.setTextColor(Theme.PRIMARY);
        value.setGravity(Gravity.END);
        value.setWidth(Theme.dp(host, 34));
        row.addView(value);

        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar seekBar, int progress, boolean fromUser) {
                holder[0] = CharacterCard.clamp(progress);
                value.setText(String.valueOf(holder[0]));
            }

            @Override
            public void onStartTrackingTouch(android.widget.SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(android.widget.SeekBar seekBar) {
            }
        });
        return row;
    }

    private static EditText field(Activity host, String hint, String value, int lines) {
        EditText field = new Field(host);
        field.setHint(hint);
        field.setHintTextColor(Theme.SUB);
        field.setText(value);
        field.setTextColor(Theme.FG);
        field.setTextSize(15);
        field.setMinLines(lines);
        field.setGravity(lines > 2 ? android.view.Gravity.TOP : android.view.Gravity.CENTER_VERTICAL);
        field.setBackground(Theme.outlined(host, Theme.INPUT, Theme.LINE, 12));
        field.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        return field;
    }

    private static void forge(final Activity host, final Sheet[] holder, final String name,
                              final String idea, final String art, final String relationship,
                              final int affinity, final int trust) {
        final Sheet[] progress = new Sheet[1];
        progress[0] = new Sheet.Builder(host, "正在设计…")
                .message("云端模型正在把这段话整理成角色卡。")
                .only("取消")
                .show();
        CardForge.forge(name, idea, art, new CardForge.Callback() {
            @Override
            public void onCard(final CharacterCard forged, final String imagePrompt) {
                host.runOnUiThread(() -> {
                    if (progress[0] != null) {
                        progress[0].dismiss();
                    }
                    CharacterCard card = CharacterStore.newCard(forged.name);
                    card.desc.clear();
                    card.desc.putAll(forged.desc);
                    card.persona = forged.persona;
                    card.style = forged.style;
                    card.length = forged.length;
                    card.taboo = forged.taboo;
                    card.art = art;
                    card.relationship = relationship;
                    card.affinity = CharacterCard.clamp(affinity);
                    card.trust = CharacterCard.clamp(trust);
                    card.createdAt = forged.createdAt;
                    card.updatedAt = System.currentTimeMillis();
                    CharacterStore.save(card);
                    if (holder[0] != null) {
                        holder[0].dismiss();
                    }
                    CharacterEditor.showPromptText(host, imagePrompt,
                            () -> CharacterEditor.open(host, card));
                });
            }

            @Override
            public void onError(final String message) {
                host.runOnUiThread(() -> {
                    if (progress[0] != null) {
                        progress[0].dismiss();
                    }
                    Toast.makeText(host, message, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    static void confirmDelete(final Activity host, final CharacterCard card) {
        confirmDelete(host, card, new Sheet[1]);
    }

    private static void confirmDelete(final Activity host, final CharacterCard card,
                                      final Sheet[] holder) {
        new Sheet.Builder(host, "删除「" + card.name + "」？")
                .message("和她有关的那段对话、记忆和数值会一起删除，不能恢复。")
                .destructive()
                .cancel("取消", null)
                .confirm("删除", () -> {
                    CharacterStore.remove(card.id);
                    if (holder[0] != null) {
                        holder[0].dismiss();
                    }
                    show(host);
                })
                .show();
    }
}
