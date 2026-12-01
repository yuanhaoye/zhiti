package com.zhiti.roleplay;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Edits one character card: description, outline, stats and cover. */
final class CharacterEditor {

    private static Activity pendingHost;
    private static CharacterCard pendingCard;
    private static Sheet[] pendingHolder;
    /** 关闭编辑器后要跑的回调（聊天页用来重绘）；touch 重建编辑器时继续传下去。 */
    private static Runnable lastAfter;

    private CharacterEditor() {
    }

    /** 编辑器里那一行显示的值，改完原地刷新，别整页重开（会闪）。 */
    private static final java.util.Map<String, TextView> LIVE = new java.util.HashMap<>();
    /** 当前编辑器的立绘区和缩略图条：切图时只改这里，不重建 Sheet。 */
    private static ImageView liveHero;
    private static TextView livePage;
    private static LinearLayout liveStrip;

    static void open(final Activity host, final CharacterCard card) {
        open(host, card, null, true);
    }

    static void open(final Activity host, final CharacterCard card, final Runnable after) {
        open(host, card, after, false);
    }

    private static void open(final Activity host, final CharacterCard card,
                             final Runnable after, boolean clearAfter) {
        if (clearAfter) {
            lastAfter = after;
        } else if (after != null) {
            lastAfter = after;
        }
        // 调用方可能拿着 render 时的旧对象；进编辑器前按 id 从盘上重读一次
        if (card != null && card.id != null && !card.id.isEmpty()) {
            CharacterCard fresh = CharacterStore.get(card.id);
            if (fresh != null) {
                copyInto(card, fresh);
            }
        }
        final Runnable afterClose = lastAfter;
        final Sheet[] holder = new Sheet[1];
        LIVE.clear();
        liveHero = null;
        livePage = null;
        liveStrip = null;

        ScrollView scroll = new ScrollView(host);
        LinearLayout body = new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);

        body.addView(headBlock(host, card, holder));
        body.addView(section(host, "角色描述"));
        LinearLayout descBlock = block(host);
        for (String key : CharacterCard.DESC_KEYS) {
            descBlock.addView(descRow(host, card, key, holder));
        }
        descBlock.addView(blockRow(host, "当前剧情", storyLine(card, 16),
                () -> showStory(host, card), true));
        body.addView(descBlock);

        body.addView(section(host, "关系"));
        LinearLayout relationBlock = block(host);
        final boolean relationLocked = card.relationshipLocked;
        if (relationLocked) {
            TextView hint = new TextView(host);
            hint.setText("初始设定，已锁定；之后随剧情推进");
            hint.setTextSize(11);
            hint.setTextColor(Theme.SUB);
            hint.setPadding(Theme.dp(host, 14), Theme.dp(host, 8),
                    Theme.dp(host, 14), 0);
            relationBlock.addView(hint);
        }
        relationBlock.addView(blockRow(host, "关系阶段",
                card.relationship == null || card.relationship.trim().isEmpty()
                        ? "未设定（按好感自动）" : card.relationship,
                relationLocked
                        ? () -> Toast.makeText(host, "初始关系已锁定", Toast.LENGTH_SHORT).show()
                        : () -> editField(host, "关系阶段", card.relationship, InputType.TYPE_CLASS_TEXT,
                        value -> {
                            card.relationship = value;
                            card.relationshipLocked = true;
                            touchValue(card, "关系阶段",
                                    value.trim().isEmpty() ? "未设定（按好感自动）" : value);
                        }), !relationLocked));
        relationBlock.addView(blockRow(host, "好感", String.valueOf(card.affinity),
                relationLocked
                        ? () -> Toast.makeText(host, "初始好感已锁定", Toast.LENGTH_SHORT).show()
                        : () -> editField(host, "开局好感（0–100）", String.valueOf(card.affinity),
                        InputType.TYPE_CLASS_NUMBER, value -> {
                            card.affinity = clampNumber(value, 50);
                            card.relationshipLocked = true;
                            touchValue(card, "好感", String.valueOf(card.affinity));
                        }), !relationLocked));
        relationBlock.addView(blockRow(host, "信任", String.valueOf(card.trust),
                relationLocked
                        ? () -> Toast.makeText(host, "初始信任已锁定", Toast.LENGTH_SHORT).show()
                        : () -> editField(host, "开局信任（0–100）", String.valueOf(card.trust),
                        InputType.TYPE_CLASS_NUMBER, value -> {
                            card.trust = clampNumber(value, 50);
                            card.relationshipLocked = true;
                            touchValue(card, "信任", String.valueOf(card.trust));
                        }), !relationLocked));
        body.addView(relationBlock);

        body.addView(section(host, "设定"));
        LinearLayout setBlock = block(host);
        body.addView(setBlock);
        setBlock.addView(blockRow(host, "性格",
                card.persona == null || card.persona.trim().isEmpty() ? "未填写" : card.persona,
                () -> editField(host, "性格", card.persona, InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_MULTI_LINE, value -> {
                    card.persona = value;
                    touchValue(card, "性格", value.trim().isEmpty() ? "未填写" : value);
                }), true));
        setBlock.addView(blockRow(host, "对话风格",
                card.style == null || card.style.trim().isEmpty() ? "未填写" : card.style,
                () -> editField(host, "对话风格", card.style, InputType.TYPE_CLASS_TEXT, value -> {
                    card.style = value;
                    touchValue(card, "对话风格", value.trim().isEmpty() ? "未填写" : value);
                }), true));
        setBlock.addView(blockRow(host, "字数", card.length == null ? "1-2句" : card.length,
                () -> pickLength(host, card, holder), true));

        setBlock.addView(blockRow(host, "禁忌",
                card.taboo == null || card.taboo.trim().isEmpty() ? "未填写" : card.taboo,
                () -> editField(host, "她不会做的事", card.taboo, InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_MULTI_LINE, value -> {
                    card.taboo = value;
                    touchValue(card, "禁忌", value.trim().isEmpty() ? "未填写" : value);
                }), true));

        for (final String extraName : new java.util.ArrayList<>(card.extra.keySet())) {
            final String saved = card.extra.get(extraName);
            View custom = blockRow(host, extraName,
                    saved == null || saved.trim().isEmpty() ? "未填写" : saved,
                    () -> editField(host, extraName, card.extra.get(extraName),
                            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                            value -> {
                        card.extra.put(extraName, value);
                        touchValue(card, extraName, value.trim().isEmpty() ? "未填写" : value);
                    }), true);
            // blockRow 把点击挂在里面那一行，长按也要挂同一层，否则被子 view 吃掉
            View customRow = ((android.view.ViewGroup) custom).getChildAt(0);
            customRow.setOnLongClickListener(v -> {
                new Sheet.Builder(host, "删掉这条设定？")
                        .message("「" + extraName + "」")
                        .cancel("留着", null)
                        .destructive()
                        .confirm("删掉", () -> {
                            card.extra.remove(extraName);
                            touch(card, host, holder);
                        })
                        .show();
                return true;
            });
            setBlock.addView(custom);
        }
        setBlock.addView(addExtraRow(host, card, holder));

        body.addView(section(host, "数值"));
        for (CharacterCard.Stat stat : card.stats) {
            body.addView(statRow(host, card, stat, holder));
        }
        if (card.stats.size() < CharacterCard.STAT_MAX) {
            body.addView(addStatRow(host, card, holder));
        }
        body.addView(row(host, "删除这张卡", "连对话、记忆和数值一起删掉", () -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            CharacterShop.confirmDelete(host, card);
        }, false));

        // 卡片别顶到屏幕上下边缘：留出标题与底部的呼吸位
        int screenH = host.getResources().getDisplayMetrics().heightPixels;
        int cardH = Math.max(Theme.dp(host, 320), screenH - Theme.dp(host, 220));
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, cardH));
        scroll.addView(body);
        holder[0] = new Sheet.Builder(host, "")
                .content(scroll)
                .only("完成")
                .onDismiss(afterClose)
                .show();
        if (!card.stats.isEmpty()) {
            scroll.post(() -> scroll.fullScroll(View.FOCUS_UP));
        }
    }

    /** 把盘上的新内容灌回调用方手里的对象，保证旧引用也能看到新值。 */
    private static void copyInto(CharacterCard target, CharacterCard source) {
        target.id = source.id;
        target.name = source.name;
        target.desc.clear();
        target.desc.putAll(source.desc);
        target.outline = source.outline;
        target.persona = source.persona;
        target.style = source.style;
        target.length = source.length;
        target.taboo = source.taboo;
        target.relationship = source.relationship;
        target.affinity = source.affinity;
        target.trust = source.trust;
        target.relationshipLocked = source.relationshipLocked;
        target.extra.clear();
        target.extra.putAll(source.extra);
        target.art = source.art;
        target.stats.clear();
        for (CharacterCard.Stat stat : source.stats) {
            target.stats.add(new CharacterCard.Stat(stat.name, stat.value));
        }
        target.cover = source.cover;
        target.gallery.clear();
        target.gallery.addAll(source.gallery);
        target.avatarX = source.avatarX;
        target.avatarY = source.avatarY;
        target.avatarZoom = source.avatarZoom;
        target.conversationId = source.conversationId;
        target.origin = source.origin;
        target.storyId = source.storyId;
        target.storyTitle = source.storyTitle;
        target.proactive = source.proactive;
        target.createdAt = source.createdAt;
        target.updatedAt = source.updatedAt;
    }

    // ---------------------------------------------------------------- 立绘

    /** 只有字的操作项：没有边框、没有底，点了有水波。 */
    private static TextView plainAction(final Activity host, String text) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(12.5f);
        view.setTextColor(Theme.PRIMARY);
        view.setGravity(Gravity.CENTER);
        view.setPadding(Theme.dp(host, 12), Theme.dp(host, 4),
                Theme.dp(host, 12), Theme.dp(host, 4));
        Theme.pressable(view);
        return view;
    }
    /** 详情页的头：整张立绘当海报铺开，名字在下面居中，齿轮压右上角。 */
    private static View headBlock(final Activity host, final CharacterCard card,
                                  final Sheet[] holder) {
        LinearLayout wrap = new LinearLayout(host);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackground(Theme.rounded(host, Theme.CARD, 20));
        wrap.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(host, 4);
        wrap.setLayoutParams(lp);

        android.widget.FrameLayout hero = new android.widget.FrameLayout(host);
        int height = Theme.dp(host, 268);
        View heroImage = coverWide(host, card, 268);
        hero.addView(heroImage, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, height));
        if (heroImage instanceof ImageView) {
            liveHero = (ImageView) heroImage;
        }
        hero.setOnClickListener(v -> showCover(host, card,
                holder[0] == null || holder[0].getWindow() == null
                        ? null : holder[0].getWindow().getDecorView()));

        TextView gear = new TextView(host);
        gear.setText("⚙");
        gear.setTextSize(17);
        gear.setTextColor(Theme.SUB);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 17));
        gear.setOnClickListener(v -> openCardSettings(host, card));
        Theme.pressable(gear);
        android.widget.FrameLayout.LayoutParams gearLp = new android.widget.FrameLayout.LayoutParams(
                Theme.dp(host, 34), Theme.dp(host, 34));
        gearLp.gravity = Gravity.TOP | Gravity.END;
        gearLp.topMargin = Theme.dp(host, 8);
        gearLp.rightMargin = Theme.dp(host, 8);
        hero.addView(gear, gearLp);

        card.syncGallery();
        if (card.gallery.size() > 1) {
            TextView count = new TextView(host);
            count.setText((card.coverIndex() + 1) + " / " + card.gallery.size());
            count.setTextSize(11);
            count.setTextColor(0xFFFFFFFF);
            count.setGravity(Gravity.CENTER);
            count.setBackground(Theme.rounded(host, 0x66000000, 12));
            count.setPadding(Theme.dp(host, 9), Theme.dp(host, 4),
                    Theme.dp(host, 9), Theme.dp(host, 4));
            android.widget.FrameLayout.LayoutParams countLp =
                    new android.widget.FrameLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            countLp.gravity = Gravity.BOTTOM | Gravity.END;
            countLp.rightMargin = Theme.dp(host, 10);
            countLp.bottomMargin = Theme.dp(host, 10);
            hero.addView(count, countLp);
            livePage = count;
        }
        wrap.addView(hero);

        TextView name = new TextView(host);
        name.setText(card.name);
        name.setTextSize(22);
        name.setTextColor(Theme.FG);
        name.setGravity(Gravity.CENTER);
        name.setTypeface(android.graphics.Typeface.SERIF, android.graphics.Typeface.NORMAL);
        name.setPadding(0, Theme.dp(host, 14), 0, Theme.dp(host, 3));
        wrap.addView(name);

        String summary = card.summary();
        if (summary != null && !summary.trim().isEmpty()) {
            TextView meta = new TextView(host);
            meta.setText(summary);
            meta.setTextSize(11);
            meta.setTextColor(Theme.SUB);
            meta.setGravity(Gravity.CENTER);
            meta.setSingleLine(true);
            meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            meta.setPadding(Theme.dp(host, 18), 0, Theme.dp(host, 18), Theme.dp(host, 3));
            wrap.addView(meta);
        }

        TextView hint = new TextView(host);
        hint.setText(card.gallery.isEmpty()
                ? "还没有立绘"
                : (card.gallery.size() > 1
                        ? "点立绘看大图 · 共 " + card.gallery.size() + " 张，下面可切换"
                        : "点立绘看大图"));
        hint.setTextSize(11.5f);
        hint.setTextColor(Theme.SUB);
        hint.setGravity(Gravity.CENTER);
        wrap.addView(hint);

        if (!card.gallery.isEmpty()) {
            wrap.addView(galleryStrip(host, card, holder));
        }

        LinearLayout actions = new LinearLayout(host);
        actions.setGravity(Gravity.CENTER);
        actions.setPadding(0, Theme.dp(host, 6), 0, Theme.dp(host, 8));
        TextView pick = plainAction(host, "添加立绘");
        pick.setOnClickListener(v -> pickImage(host, card, holder));
        actions.addView(pick);
        TextView prompt = plainAction(host, "生成提示词");
        prompt.setPadding(Theme.dp(host, 22), Theme.dp(host, 4), Theme.dp(host, 22), Theme.dp(host, 4));
        prompt.setOnClickListener(v -> showPrompt(host, card));
        actions.addView(prompt);
        wrap.addView(actions);

        return wrap;
    }

    private static View galleryStrip(final Activity host, final CharacterCard card,
                                     final Sheet[] holder) {
        LinearLayout wrap = new LinearLayout(host);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, Theme.dp(host, 4), 0, Theme.dp(host, 2));

        HorizontalScrollView scroll = new HorizontalScrollView(host);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(false);

        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(host, 10), 0, Theme.dp(host, 10), 0);
        liveStrip = row;
        card.syncGallery();
        for (int i = 0; i < card.gallery.size(); i++) {
            final String path = card.gallery.get(i);
            boolean selected = path.equals(card.cover);
            android.widget.FrameLayout cell = new android.widget.FrameLayout(host);
            cell.setPadding(Theme.dp(host, 2), Theme.dp(host, 2),
                    Theme.dp(host, 2), Theme.dp(host, 2));
            cell.setBackground(Theme.rounded(host,
                    selected ? Theme.PRIMARY : Theme.LINE, 12));
            ImageView thumb = galleryThumb(host, path);
            cell.addView(thumb, new android.widget.FrameLayout.LayoutParams(
                    Theme.dp(host, 52), Theme.dp(host, 70)));
            LinearLayout.LayoutParams cellLp = new LinearLayout.LayoutParams(
                    Theme.dp(host, 60), Theme.dp(host, 78));
            cellLp.rightMargin = Theme.dp(host, 8);
            cell.setLayoutParams(cellLp);
            cell.setTag(path);
            cell.setOnClickListener(v -> selectCover(host, card, holder, path));
            Theme.pressable(cell);
            row.addView(cell);
        }

        TextView add = new TextView(host);
        add.setText("＋\n加一页");
        add.setTextSize(10.5f);
        add.setTextColor(Theme.PRIMARY);
        add.setGravity(Gravity.CENTER);
        add.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 12));
        add.setOnClickListener(v -> pickImage(host, card, holder));
        Theme.pressable(add);
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                Theme.dp(host, 54), Theme.dp(host, 70));
        addLp.rightMargin = Theme.dp(host, 8);
        add.setLayoutParams(addLp);
        row.addView(add);

        scroll.addView(row);
        wrap.addView(scroll);

        if (card.gallery.size() > 1) {
            TextView remove = plainAction(host, "移除当前这张");
            remove.setTextColor(Theme.SUB);
            remove.setOnClickListener(v -> removeCurrentCover(host, card, holder));
            wrap.addView(remove);
        }
        return wrap;
    }

    private static ImageView galleryThumb(Activity host, String path) {
        ImageView image = new ImageView(host);
        image.setScaleType(ImageView.ScaleType.MATRIX);
        Bitmap bitmap = decodeSampled(path, 180);
        if (bitmap != null) {
            image.setImageBitmap(bitmap);
            image.setImageMatrix(coverMatrix(bitmap,
                    Theme.dp(host, 52), Theme.dp(host, 70)));
        }
        image.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 10));
        image.setClipToOutline(true);
        return image;
    }

    private static void selectCover(final Activity host, final CharacterCard card,
                                    final Sheet[] holder, final String path) {
        if (path == null || path.isEmpty() || path.equals(card.cover)) {
            return;
        }
        card.cover = path;
        card.updatedAt = System.currentTimeMillis();
        CharacterStore.save(card);
        AVATARS.clear();

        // 原地换图：不关 Sheet、不重建编辑器，避免整页闪一下。
        if (liveHero != null) {
            Bitmap bitmap = decodeSampled(path,
                    host.getResources().getDisplayMetrics().widthPixels);
            if (bitmap != null) {
                liveHero.setImageBitmap(bitmap);
                liveHero.setImageMatrix(coverMatrix(bitmap,
                        host.getResources().getDisplayMetrics().widthPixels - Theme.dp(host, 40),
                        Theme.dp(host, 268)));
            }
        }
        if (livePage != null) {
            livePage.setText((card.coverIndex() + 1) + " / " + card.gallery.size());
        }
        if (liveStrip != null) {
            for (int i = 0; i < liveStrip.getChildCount(); i++) {
                View child = liveStrip.getChildAt(i);
                Object tag = child.getTag();
                if (tag instanceof String) {
                    boolean selected = path.equals(tag);
                    child.setBackground(Theme.rounded(host,
                            selected ? Theme.PRIMARY : Theme.LINE, 12));
                }
            }
        }
    }

    private static void removeCurrentCover(final Activity host, final CharacterCard card,
                                           final Sheet[] holder) {
        card.syncGallery();
        if (card.gallery.size() <= 1) {
            return;
        }
        final String path = card.cover;
        new Sheet.Builder(host, "移除这张立绘")
                .message("只从图集移除，不会删掉原图。聊天背景会切到下一张。")
                .cancel("取消", null)
                .confirm("移除", () -> {
                    int index = Math.max(0, card.gallery.indexOf(path));
                    card.gallery.remove(path);
                    card.cover = card.gallery.get(
                            Math.min(index, card.gallery.size() - 1));
                    card.updatedAt = System.currentTimeMillis();
                    CharacterStore.save(card);
                    AVATARS.clear();
                    if (holder != null && holder[0] != null) {
                        holder[0].dismiss();
                    }
                    open(host, card, lastAfter, false);
                })
                .show();
    }
    private static void pickImage(Activity host, CharacterCard card, Sheet[] holder) {
        pendingHost = host;
        pendingCard = card;
        pendingHolder = holder;
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        host.startActivityForResult(intent, 4107);
    }

    /** Called from MainActivity.onActivityResult. */
    static void onImagePicked(Activity host, Uri uri) {
        CharacterCard card = pendingCard;
        Sheet[] holder = pendingHolder;
        pendingCard = null;
        pendingHolder = null;
        pendingHost = null;
        if (card == null || uri == null) {
            return;
        }
        try {
            InputStream in = host.getContentResolver().openInputStream(uri);
            Bitmap raw = BitmapFactory.decodeStream(in);
            if (in != null) {
                in.close();
            }
            if (raw == null) {
                Toast.makeText(host, "这张图读不出来", Toast.LENGTH_SHORT).show();
                return;
            }
            int width = Math.min(raw.getWidth(), 900);
            int height = (int) (raw.getHeight() * (width / (float) raw.getWidth()));
            Bitmap scaled = Bitmap.createScaledBitmap(raw, width, Math.max(1, height), true);
            File dir = App.get().coversDir();
            File out = new File(dir, card.id + "-" + System.currentTimeMillis() + ".png");
            int n = 1;
            while (out.exists()) {
                out = new File(dir, card.id + "-" + System.currentTimeMillis() + "-" + n + ".png");
                n++;
            }
            try (FileOutputStream stream = new FileOutputStream(out)) {
                scaled.compress(Bitmap.CompressFormat.PNG, 100, stream);
            }
            card.syncGallery();
            card.gallery.add(out.getAbsolutePath());
            card.cover = out.getAbsolutePath();
            card.updatedAt = System.currentTimeMillis();
            CharacterStore.save(card);
            AVATARS.clear();
            // 先关掉旧编辑 Sheet，再开新的，避免两层编辑器叠在一起
            if (holder != null && holder[0] != null) {
                holder[0].dismiss();
            }
            open(host, card, lastAfter, false);
        } catch (Throwable error) {
            Toast.makeText(host, "立绘保存失败", Toast.LENGTH_SHORT).show();
        }
    }

    private static void showPrompt(Activity host, CharacterCard card) {
        showPromptText(host, CardForge.imagePrompt(card, card.art), null);
    }

    /** Shows a ready-made image prompt with a copy button. */
    static void showPromptText(final Activity host, final String payload, final Runnable after) {
        TextView view = new TextView(host);
        view.setText(payload);
        view.setTextSize(13);
        view.setTextColor(Theme.FG);
        view.setTextIsSelectable(true);
        view.setLineSpacing(Theme.dp(host, 3), 1f);

        new Sheet.Builder(host, "立绘提示词")
                .message("复制这段文字，去别的 AI 画图。")
                .content(view)
                .cancel("先这样", null)
                .confirm(after == null ? "复制" : "复制并去编辑", () -> {
                    ClipboardManager clipboard = (ClipboardManager)
                            host.getSystemService(Context.CLIPBOARD_SERVICE);
                    clipboard.setPrimaryClip(ClipData.newPlainText("立绘提示词", payload));
                    Toast.makeText(host, "已复制", Toast.LENGTH_SHORT).show();
                    if (after != null) {
                        after.run();
                    }
                })
                .show();
    }

    // ---------------------------------------------------------------- 描述 / 大纲 / 数值

    private static void pickLength(final Activity host, final CharacterCard card,
                                   final Sheet[] holder) {
        final String[] options = {"1-2句", "3-5句", "长段（80字以上）"};
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        final Sheet[] picker = new Sheet[1];
        for (final String option : options) {
            TextView row = new TextView(host);
            boolean on = option.equals(card.length);
            row.setText((on ? "· " : "") + option);
            row.setTextSize(15);
            row.setTextColor(on ? Theme.PRIMARY : Theme.FG);
            row.setPadding(Theme.dp(host, 6), Theme.dp(host, 12),
                    Theme.dp(host, 6), Theme.dp(host, 12));
            row.setOnClickListener(v -> {
                card.length = option;
                if (picker[0] != null) {
                    picker[0].dismiss();
                }
                touchValue(card, "字数", option);
            });
            Theme.pressable(row);
            list.addView(row);
        }
        picker[0] = new Sheet.Builder(host, "每次回复多长")
                .content(list)
                .only("取消")
                .show();
    }


    private static View descRow(final Activity host, final CharacterCard card, final String key,
                                final Sheet[] holder) {
        String value = card.desc.get(key);
        return blockRow(host, key, value == null || value.trim().isEmpty() ? "未填写" : value,
                () -> editField(host, key, card.desc.get(key), InputType.TYPE_CLASS_TEXT, result -> {
                    card.desc.put(key, result);
                    touchValue(card, key, result.trim().isEmpty() ? "未填写" : result);
                }), false);
    }

    /** 这张卡绑着的那局对话，没有就是 null。 */
    private static Store.Conversation conversationOf(CharacterCard card) {
        // 同一张卡可能有多个对话（普通 / 故事 / 剧情各一局），取最近那一局
        return card == null ? null : Store.get().latestFor(card.id);
    }

    /** 「当前剧情」那一行显示什么：就是这局对话的上下文摘要。 */
    static String storyLine(CharacterCard card, int max) {
        Store.Conversation conversation = conversationOf(card);
        if (conversation == null) {
            return "还没开始";
        }
        String text = conversation.summary == null ? "" : conversation.summary.trim()
                .replace('\n', ' ');
        if (text.isEmpty()) {
            return "还没有摘要";
        }
        return text.length() > max ? text.substring(0, max) + "…" : text;
    }

    private static void showStory(final Activity host, final CharacterCard card) {
        Store.Conversation conversation = conversationOf(card);
        StringBuilder out = new StringBuilder();
        Story story = conversation == null || !conversation.story ? null : Story.of(conversation);
        if (story != null) {
            out.append(story.taskLine());
            if (!story.goalLine().isEmpty()) {
                out.append("\n目标：").append(story.goalLine());
            }
            out.append("\n\n");
        }
        String summary = conversation == null || conversation.summary == null
                ? "" : conversation.summary.trim();
        out.append(summary.isEmpty()
                ? "还没有摘要。聊满 8 条会自动整理一次，把之前的情节压成几句话。"
                : summary);
        new Sheet.Builder(host, "当前剧情")
                .message(out.toString())
                .only("关闭")
                .show();
    }

    /** 立绘浮层：点缩略图看整张图，点任意处关掉。 */
    static void showCover(final Activity host, final CharacterCard card) {
        showCover(host, card, null);
    }

    static void showCover(final Activity host, final CharacterCard card, final View source) {
        String path = card.cover == null ? "" : card.cover;
        if (path.isEmpty() || !new File(path).isFile()) {
            Toast.makeText(host, "先给这张卡选一张立绘", Toast.LENGTH_SHORT).show();
            return;
        }
        Bitmap bitmap = decodeSampled(path,
                Math.max(1080, host.getResources().getDisplayMetrics().widthPixels));
        if (bitmap == null) {
            Toast.makeText(host, "这张立绘读不出来", Toast.LENGTH_SHORT).show();
            return;
        }
        final android.app.Dialog dialog = new android.app.Dialog(host, Theme.fullScreenTheme());
        android.widget.FrameLayout page = new android.widget.FrameLayout(host);
        page.setBackgroundColor(0xFF363636);

        // 先截当前窗口，再盖一层模糊 + 深灰遮罩：不是纯黑，能看出后面是哪一页
        View root = source != null ? source : host.getWindow().getDecorView();
        Bitmap backdrop = captureBackdrop(root, bitmap);
        if (backdrop != null) {
            android.widget.ImageView blur = new android.widget.ImageView(host);
            blur.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            blur.setImageBitmap(backdrop);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                blur.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                        28f, 28f, android.graphics.Shader.TileMode.CLAMP));
            }
            page.addView(blur, new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        }
        View scrim = new View(host);
        scrim.setBackgroundColor(0xCC363636);
        page.addView(scrim, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        Photo photo = new Photo(host, bitmap);
        photo.onTap = dialog::dismiss;
        page.addView(photo, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        // 浮出来：先轻微放大淡入，再慢慢上下飘
        photo.setAlpha(0f);
        photo.setScaleX(0.94f);
        photo.setScaleY(0.94f);
        dialog.setContentView(page);
        dialog.show();
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            window.setDimAmount(0f);
            window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.MATCH_PARENT);
        }
        photo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        final android.animation.ObjectAnimator bob = android.animation.ObjectAnimator.ofFloat(
                photo, "translationY", 0f, -Theme.dp(host, 7), 0f);
        bob.setDuration(3600);
        bob.setStartDelay(260);
        bob.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        bob.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        bob.start();
        dialog.setOnDismissListener(d -> bob.cancel());
    }

    /** 截图缩到 1/4 再让 GPU 模糊；拿不到截图时退回立绘本身，至少不是纯黑。 */
    private static Bitmap captureBackdrop(View root, Bitmap fallback) {
        try {
            if (root != null && root.getWidth() > 0 && root.getHeight() > 0) {
                int scale = 4;
                Bitmap out = Bitmap.createBitmap(
                        Math.max(1, root.getWidth() / scale),
                        Math.max(1, root.getHeight() / scale),
                        Bitmap.Config.ARGB_8888);
                android.graphics.Canvas canvas = new android.graphics.Canvas(out);
                canvas.scale(1f / scale, 1f / scale);
                root.draw(canvas);
                return out;
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    /** 看大图：双指放大、单手拖、双击复位、单击关掉。 */
    private static final class Photo extends View {
        private final Bitmap bitmap;
        private final android.graphics.Matrix matrix = new android.graphics.Matrix();
        private final android.graphics.Matrix start = new android.graphics.Matrix();
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        private final android.view.ScaleGestureDetector scale;
        private final android.view.GestureDetector tap;
        private final float[] values = new float[9];
        private float base = 1f;
        private float scaleNow = 1f;
        private float lastX;
        private float lastY;
        private boolean fitted;
        Runnable onTap;

        Photo(android.content.Context context, Bitmap bitmap) {
            super(context);
            this.bitmap = bitmap;
            scale = new android.view.ScaleGestureDetector(context,
                    new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override
                        public boolean onScale(android.view.ScaleGestureDetector detector) {
                            float next = scaleNow * detector.getScaleFactor();
                            next = Math.max(base, Math.min(base * 6f, next));
                            float factor = next / scaleNow;
                            scaleNow = next;
                            matrix.postScale(factor, factor,
                                    detector.getFocusX(), detector.getFocusY());
                            clamp();
                            invalidate();
                            return true;
                        }
                    });
            tap = new android.view.GestureDetector(context,
                    new android.view.GestureDetector.SimpleOnGestureListener() {
                        @Override
                        public boolean onDoubleTap(android.view.MotionEvent e) {
                            if (scaleNow > base * 1.1f) {
                                reset();
                            } else {
                                zoomAt(e.getX(), e.getY(), base * 2f);
                            }
                            return true;
                        }

                        @Override
                        public boolean onSingleTapConfirmed(android.view.MotionEvent e) {
                            if (onTap != null) {
                                onTap.run();
                            }
                            return true;
                        }
                    });
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (!fitted && w > 0 && h > 0) {
                fitted = true;
                reset();
            }
        }

        private void reset() {            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            float sx = w / (float) bitmap.getWidth();
            float sy = h / (float) bitmap.getHeight();
            base = Math.min(sx, sy);
            scaleNow = base;
            matrix.reset();
            matrix.postScale(base, base);
            matrix.postTranslate((w - bitmap.getWidth() * base) / 2f,
                    (h - bitmap.getHeight() * base) / 2f);
            invalidate();
        }

        /** 以某个点为中心放大到指定倍数（双击用）。 */
        private void zoomAt(float px, float py, float target) {
            float next = Math.max(base, Math.min(base * 6f, target));
            float factor = next / scaleNow;
            scaleNow = next;
            matrix.postScale(factor, factor, px, py);
            clamp();
            invalidate();
        }

        /** 别把它拖出屏幕：放大后可以自由看，缩到最小时四个方向都居中。 */
        private void clamp() {
            matrix.getValues(values);
            float dx = values[android.graphics.Matrix.MTRANS_X];
            float dy = values[android.graphics.Matrix.MTRANS_Y];
            float sw = bitmap.getWidth() * values[android.graphics.Matrix.MSCALE_X];
            float sh = bitmap.getHeight() * values[android.graphics.Matrix.MSCALE_Y];
            int w = getWidth();
            int h = getHeight();
            float nx = sw <= w ? (w - sw) / 2f : Math.max(w - sw, Math.min(0f, dx));
            float ny = sh <= h ? (h - sh) / 2f : Math.max(h - sh, Math.min(0f, dy));
            if (nx != dx || ny != dy) {
                matrix.postTranslate(nx - dx, ny - dy);
            }
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            if (!fitted) {
                reset();
            }
            canvas.drawBitmap(bitmap, matrix, paint);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent event) {
            tap.onTouchEvent(event);
            scale.onTouchEvent(event);
            if (scale.isInProgress()) {
                lastX = event.getX();
                lastY = event.getY();
                return true;
            }
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    start.set(matrix);
                    lastX = event.getX();
                    lastY = event.getY();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    matrix.set(start);
                    matrix.postTranslate(event.getX() - lastX, event.getY() - lastY);
                    clamp();
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_POINTER_UP:
                    // 松掉一根手指后接着拖，不要跳回缩放前的位置
                    start.set(matrix);
                    lastX = event.getX();
                    lastY = event.getY();
                    return true;
                default:
                    return true;
            }
        }
    }

    /** 角色卡设置：头像入口和「主动找你」都收在这颗齿轮下面。 */
    static void openCardSettings(final Activity host, final CharacterCard card) {
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(row(host, "头像", "聊天里那张圆头像显示立绘的哪一块，可以拖动和放大",
                () -> openAvatarCrop(host, card), true));

        LinearLayout live = new LinearLayout(host);
        live.setOrientation(LinearLayout.VERTICAL);
        live.setBackground(Theme.rounded(host, Theme.CARD, 12));
        live.setPadding(Theme.dp(host, 14), Theme.dp(host, 12),
                Theme.dp(host, 14), Theme.dp(host, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 6);
        live.setLayoutParams(lp);

        LinearLayout line = new LinearLayout(host);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(host);
        name.setText("主动找你");
        name.setTextSize(14);
        name.setTextColor(Theme.FG);
        line.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final android.widget.Switch toggle = new android.widget.Switch(host);
        toggle.setChecked(card.proactive);
        Theme.tintSwitch(toggle);
        toggle.setOnCheckedChangeListener((v, on) -> {
            card.proactive = on;
            card.updatedAt = System.currentTimeMillis();
            CharacterStore.save(card);
            if (on) {
                Proactive.schedule();
            } else {
                Proactive.cancel();
            }
        });
        line.addView(toggle);
        live.addView(line);

        TextView tip = new TextView(host);
        tip.setText("有空的时候她会自己开口。每天最多 3 次，夜里不打扰，太久没说话也不会硬找。");
        tip.setTextSize(11);
        tip.setTextColor(Theme.SUB);
        tip.setPadding(0, Theme.dp(host, 6), 0, 0);
        live.addView(tip);
        box.addView(live);

        new Sheet.Builder(host, "角色卡设置")
                .content(box)
                .only("完成")
                .show();
    }

    private static View statRow(final Activity host, final CharacterCard card,
                                final CharacterCard.Stat stat, final Sheet[] holder) {
        return row(host, stat.name, String.valueOf(stat.value), () -> {
            final EditText name = textField(host, stat.name);
            final EditText value = numberField(host, stat.value);
            LinearLayout box = new LinearLayout(host);
            box.setOrientation(LinearLayout.VERTICAL);
            box.addView(name);
            LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Theme.dp(host, 8));
            box.addView(new View(host), gap);
            box.addView(value);

            new Sheet.Builder(host, stat.name)
                    .content(box)
                    .cancel("删除", () -> {
                        card.stats.remove(stat);
                        touch(card, host, holder);
                    })
                    .confirm("保存", () -> {
                        String label = name.getText().toString().trim();
                        int number = 50;
                        try {
                            number = Integer.parseInt(value.getText().toString().trim());
                        } catch (Throwable ignored) {
                        }
                        if (!label.isEmpty()) {
                            stat.name = label;
                        }
                        stat.value = CharacterCard.clamp(number);
                        touch(card, host, holder);
                    })
                    .show();
        }, true);
    }


    private static View addExtraRow(final Activity host, final CharacterCard card,
                                   final Sheet[] holder) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER);
        row.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 12));
        row.setPadding(0, Theme.dp(host, 10), 0, Theme.dp(host, 10));
        TextView label = new TextView(host);
        label.setText("＋ 添加设定");
        label.setTextSize(13);
        label.setTextColor(Theme.PRIMARY);
        row.addView(label);
        row.setOnClickListener(v -> askExtra(host, card, holder));
        Theme.pressable(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 6);
        row.setLayoutParams(lp);
        return row;
    }

    private static void askExtra(final Activity host, final CharacterCard card,
                                 final Sheet[] holder) {
        LinearLayout column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        final EditText name = textField(host, "");
        name.setHint("叫什么，比如 口头禅");
        name.setHintTextColor(Theme.SUB);
        final EditText value = textField(host, "");
        value.setHint("内容，比如 每句话末尾带一声「喵」");
        value.setHintTextColor(Theme.SUB);
        value.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        value.setMinLines(2);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        gap.topMargin = Theme.dp(host, 8);
        column.addView(name);
        column.addView(value, gap);

        new Sheet.Builder(host, "新的设定")
                .message("这条会跟着她的人设一起进提示词；长按这一行可以删掉。")
                .content(column)
                .cancel("取消", null)
                .confirm("添加", () -> {
                    String label = name.getText().toString().trim();
                    if (label.isEmpty()) {
                        return;
                    }
                    card.extra.put(label, value.getText().toString().trim());
                    touch(card, host, holder);
                })
                .show();
    }

    private static View addStatRow(final Activity host, final CharacterCard card,
                                   final Sheet[] holder) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER);
        row.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 12));
        row.setPadding(0, Theme.dp(host, 10), 0, Theme.dp(host, 10));
        TextView label = new TextView(host);
        label.setText("＋ 添加数值");
        label.setTextSize(13);
        label.setTextColor(Theme.PRIMARY);
        row.addView(label);
        row.setOnClickListener(v -> askStat(host, card, holder));
        Theme.pressable(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 6);
        row.setLayoutParams(lp);
        return row;
    }

    private static void askStat(final Activity host, final CharacterCard card,
                                final Sheet[] holder) {
        final EditText name = new Field(host);
        name.setHint("名字，比如 体力");
        name.setHintTextColor(Theme.SUB);
        name.setTextColor(Theme.FG);
        name.setTextSize(15);
        name.setBackground(Theme.outlined(host, Theme.INPUT, Theme.LINE, 12));
        name.setPadding(Theme.dp(host, 12), Theme.dp(host, 8),
                Theme.dp(host, 12), Theme.dp(host, 8));

        new Sheet.Builder(host, "新的数值")
                .message("最多三个，会显示在角色面板上。初始值 50。")
                .content(name)
                .cancel("取消", null)
                .confirm("添加", () -> {
                    String label = name.getText().toString().trim();
                    if (label.isEmpty()) {
                        return;
                    }
                    card.stats.add(new CharacterCard.Stat(label, 50));
                    touch(card, host, holder);
                })
                .show();
    }

    private static EditText numberField(Activity host, int value) {
        EditText field = new Field(host);
        field.setText(String.valueOf(value));
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setTextSize(15);
        field.setTextColor(Theme.FG);
        field.setBackground(Theme.outlined(host, Theme.INPUT, Theme.LINE, 12));
        field.setPadding(Theme.dp(host, 12), Theme.dp(host, 8),
                Theme.dp(host, 12), Theme.dp(host, 8));
        return field;
    }

    private static EditText textField(Activity host, String value) {
        EditText field = new Field(host);
        field.setText(value);
        field.setTextColor(Theme.FG);
        field.setTextSize(15);
        field.setBackground(Theme.outlined(host, Theme.INPUT, Theme.LINE, 12));
        field.setPadding(Theme.dp(host, 12), Theme.dp(host, 8),
                Theme.dp(host, 12), Theme.dp(host, 8));
        return field;
    }

    // ---------------------------------------------------------------- 小件

    private static int clampNumber(String value, int fallback) {
        try {
            return CharacterCard.clamp(Integer.parseInt(value.trim()));
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static void editField(final Activity host, String title, String value,
                                  int inputType, final java.util.function.Consumer<String> save) {
        EditText field = new Field(host);
        field.setText(value == null ? "" : value);
        field.setTextColor(Theme.FG);
        field.setHint(title);
        field.setHintTextColor(Theme.SUB);
        field.setTextSize(15);
        field.setInputType(inputType);
        field.setBackground(Theme.outlined(host, Theme.INPUT, Theme.LINE, 12));
        field.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        if ((inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) {
            field.setMinLines(4);
            field.setGravity(Gravity.TOP);
        }
        new Sheet.Builder(host, title)
                .content(field)
                .cancel("取消", null)
                .confirm("保存", () -> save.accept(field.getText().toString().trim()))
                .show();
    }

    /** 只改一个值：存一下，再把那一行的字换掉，不重建整页。 */
    private static void touchValue(CharacterCard card, String title, String shown) {
        card.updatedAt = System.currentTimeMillis();
        CharacterStore.save(card);
        TextView view = LIVE.get(title);
        if (view != null && shown != null) {
            view.setText(shown);
        }
    }

    private static void touch(CharacterCard card, Activity host, Sheet[] holder) {
        card.updatedAt = System.currentTimeMillis();
        CharacterStore.save(card);
        if (holder[0] != null) {
            holder[0].dismiss();
        }
        open(host, card, lastAfter, false);
    }

    private static View section(Activity host, String text) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(10);
        view.setLetterSpacing(0.12f);
        view.setTextColor(Theme.SUB);
        view.setPadding(Theme.dp(host, 4), Theme.dp(host, 12), 0, Theme.dp(host, 4));
        return view;
    }

    /** 一整块白卡，几行信息都塞进去，行与行之间只用一根细线——比一行一张卡短得多。 */
    private static LinearLayout block(final Activity host) {
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Theme.rounded(host, Theme.CARD, 16));
        box.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 2);
        box.setLayoutParams(lp);
        return box;
    }

    private static View blockRow(final Activity host, String title, String value,
                                 Runnable click, boolean chevron) {
        LinearLayout wrap = new LinearLayout(host);
        wrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(host, 14), Theme.dp(host, 9),
                Theme.dp(host, 14), Theme.dp(host, 9));

        TextView name = new TextView(host);
        name.setText(title);
        name.setTextSize(13.5f);
        name.setTextColor(Theme.FG);
        row.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView shown = new TextView(host);
        shown.setText(value);
        shown.setTextSize(12.5f);
        shown.setTextColor(Theme.SUB);
        shown.setSingleLine(true);
        shown.setEllipsize(android.text.TextUtils.TruncateAt.END);
        shown.setMaxWidth(Theme.dp(host, 190));
        row.addView(shown);
        LIVE.put(title, shown);

        if (chevron) {
            TextView arrow = new TextView(host);
            arrow.setText("›");
            arrow.setTextSize(15);
            arrow.setTextColor(Theme.SUB);
            arrow.setPadding(Theme.dp(host, 6), 0, 0, 0);
            row.addView(arrow);
        }
        wrap.addView(row);

        View line = new View(host);
        line.setBackgroundColor(Theme.LINE);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1);
        lineLp.leftMargin = Theme.dp(host, 14);
        wrap.addView(line, lineLp);

        row.setOnClickListener(v -> click.run());
        Theme.pressable(row);
        return wrap;
    }
    private static View row(final Activity host, String title, String value,
                            Runnable click, boolean chevron) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.rounded(host, Theme.CARD, 10));
        row.setPadding(Theme.dp(host, 13), Theme.dp(host, 9),
                Theme.dp(host, 13), Theme.dp(host, 9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 4);
        row.setLayoutParams(lp);

        TextView name = new TextView(host);
        name.setText(title);
        name.setTextSize(13.5f);
        name.setTextColor(Theme.FG);
        row.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView shown = new TextView(host);
        shown.setText(value);
        shown.setTextSize(12.5f);
        shown.setTextColor(Theme.SUB);
        shown.setSingleLine(true);
        shown.setEllipsize(android.text.TextUtils.TruncateAt.END);
        shown.setMaxWidth(Theme.dp(host, 160));
        row.addView(shown);

        if (chevron) {
            TextView arrow = new TextView(host);
            arrow.setText("›");
            arrow.setTextSize(15);
            arrow.setTextColor(Theme.SUB);
            arrow.setPadding(Theme.dp(host, 6), 0, 0, 0);
            row.addView(arrow);
        }
        row.setOnClickListener(v -> click.run());
        Theme.pressable(row);
        return row;
    }

    /** 聊天里用的圆形头像：立绘按圆心裁切，没立绘就用名字第一个字。 */
    static View avatar(Activity host, CharacterCard card, int sizeDp) {
        int size = Theme.dp(host, sizeDp);
        ImageView image = new ImageView(host);
        Bitmap bitmap = avatarBitmap(host, card, size);
        if (bitmap != null) {
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageBitmap(bitmap);
        } else {
            // 没立绘：退回名字首字，仍然是圆的
            TextView letter = new TextView(host);
            letter.setGravity(Gravity.CENTER);
            letter.setTextSize(15);
            letter.setTextColor(Theme.PRIMARY);
            String name = card == null || card.name == null ? "" : card.name.trim();
            letter.setText(name.isEmpty() ? "?" : name.substring(0, 1));
            letter.setBackground(Theme.rounded(host, Theme.BG_LIGHT, sizeDp / 2));
            letter.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            return letter;
        }
        image.setBackground(Theme.rounded(host, Theme.BG_LIGHT, sizeDp / 2));
        image.setClipToOutline(true);
        image.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return image;
    }

    private static final java.util.HashMap<String, Bitmap> AVATARS = new java.util.HashMap<>();

    private static Bitmap avatarBitmap(Activity host, CharacterCard card, int size) {
        String path = card == null || card.cover == null ? "" : card.cover;
        if (path.isEmpty() || !new File(path).isFile()) {
            return null;
        }
        String key = path + "#" + size + "#" + (card == null ? "0.5,0.5,1"
                : card.avatarX + "," + card.avatarY + "," + card.avatarZoom)
                + "#" + new File(path).lastModified() + ":" + new File(path).length();
        Bitmap cached = AVATARS.get(key);
        if (cached != null) {
            return cached;
        }
        Bitmap source = decodeSampled(path, size);
        if (source == null) {
            return null;
        }
        Bitmap circle = toCircle(source, size, card);
        if (AVATARS.size() > 12) {
            AVATARS.clear();
        }
        AVATARS.put(key, circle);
        return circle;
    }

    /** 只解到够用的像素，立绘动辄 2000px，一张一张全解会吃光内存。 */
    private static Bitmap decodeSampled(String path, int need) {
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, probe);
            int sample = 1;
            while (probe.outWidth / (sample * 2) >= need * 2
                    && probe.outHeight / (sample * 2) >= need * 2) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(path, options);
        } catch (Throwable error) {
            return null;
        }
    }

    private static Bitmap toCircle(Bitmap source, int size, CharacterCard card) {
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(out);
        android.graphics.Paint paint = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        android.graphics.BitmapShader shader = new android.graphics.BitmapShader(
                source, android.graphics.Shader.TileMode.CLAMP,
                android.graphics.Shader.TileMode.CLAMP);
        float zoom = card == null ? 1f : Math.max(1f, Math.min(4f, card.avatarZoom));
        float cx = card == null ? 0.5f : card.avatarX;
        float cy = card == null ? 0.5f : card.avatarY;
        int w = source.getWidth();
        int h = source.getHeight();
        float side = Math.min(w, h) / zoom;
        float half = side / 2f;
        float px = Math.max(half, Math.min(w - half, cx * w));
        float py = Math.max(half, Math.min(h - half, cy * h));
        float scale = size / side;
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        matrix.setScale(scale, scale);
        matrix.postTranslate(-(px - half) * scale, -(py - half) * scale);
        shader.setLocalMatrix(matrix);
        paint.setShader(shader);
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint);
        return out;
    }

    /** 头像裁切：拖动调整位置、滑杆缩放，把立绘上的一块方形取景当成聊天里的圆头像。 */
    private static void openAvatarCrop(final Activity host, final CharacterCard card) {
        final String path = card.cover == null ? "" : card.cover;
        if (path.isEmpty() || !new File(path).isFile()) {
            Toast.makeText(host, "先给这张卡选一张立绘", Toast.LENGTH_SHORT).show();
            return;
        }
        int need = Math.max(600, host.getResources().getDisplayMetrics().widthPixels);
        final Bitmap bitmap = decodeSampled(path, need);
        if (bitmap == null) {
            Toast.makeText(host, "这张立绘读不出来", Toast.LENGTH_SHORT).show();
            return;
        }

        final android.app.Dialog dialog = new android.app.Dialog(host, Theme.fullScreenTheme());
        LinearLayout page = new LinearLayout(host);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Theme.BG);
        page.setPadding(Theme.dp(host, 20), Theme.dp(host, 20),
                Theme.dp(host, 20), Theme.dp(host, 16));

        TextView title = new TextView(host);
        title.setText("头像");
        title.setTextSize(18);
        title.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        title.setTextColor(Theme.FG);
        page.addView(title);

        TextView hint = new TextView(host);
        hint.setText("拖动调整位置，双指或下面的滑杆放大。聊天里显示成圆形，圆里这块就是头像。");
        hint.setTextSize(12);
        hint.setTextColor(Theme.SUB);
        hint.setPadding(0, Theme.dp(host, 6), 0, Theme.dp(host, 14));
        page.addView(hint);

        final CropView crop = new CropView(host, bitmap, card);
        int width = host.getResources().getDisplayMetrics().widthPixels
                - Theme.dp(host, 40);
        int side = Math.min(width, Theme.dp(host, 380));
        LinearLayout.LayoutParams cropLp = new LinearLayout.LayoutParams(side, side);
        cropLp.gravity = Gravity.CENTER_HORIZONTAL;
        page.addView(crop, cropLp);

        LinearLayout zoomRow = new LinearLayout(host);
        zoomRow.setOrientation(LinearLayout.HORIZONTAL);
        zoomRow.setGravity(Gravity.CENTER_VERTICAL);
        zoomRow.setPadding(0, Theme.dp(host, 10), 0, 0);

        final TextView zoomLabel = new TextView(host);
        zoomLabel.setText("放大 " + String.format(java.util.Locale.ROOT, "%.1f", card.avatarZoom) + "×");
        zoomLabel.setTextSize(12);
        zoomLabel.setTextColor(Theme.SUB);
        zoomLabel.setPadding(0, 0, Theme.dp(host, 8), 0);
        zoomRow.addView(zoomLabel);

        final android.widget.SeekBar zoom = new android.widget.SeekBar(host);
        zoom.setMax(300);
        zoom.setProgress(Math.max(0, Math.min(300,
                Math.round((card.avatarZoom - 1f) * 100f))));
        Theme.tintSeekBar(zoom);
        zoom.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) {
                crop.setZoom(1f + progress / 100f);
                zoomLabel.setText("放大 " + String.format(java.util.Locale.ROOT, "%.1f", crop.valueZoom()) + "×");
            }

            @Override
            public void onStartTrackingTouch(android.widget.SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(android.widget.SeekBar bar) {
            }
        });
        zoomRow.addView(zoom, new LinearLayout.LayoutParams(0,
                Theme.dp(host, 40), 1f));
        page.addView(zoomRow);

        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, Theme.dp(host, 12), 0, 0);
        TextView cancel = Theme.textButton(host, "取消", Theme.SUB);
        cancel.setOnClickListener(v -> dialog.dismiss());
        actions.addView(cancel, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView save = Theme.textButton(host, "保存", Theme.PRIMARY);
        save.setOnClickListener(v -> {
            card.avatarX = crop.valueX();
            card.avatarY = crop.valueY();
            card.avatarZoom = crop.valueZoom();
            card.updatedAt = System.currentTimeMillis();
            CharacterStore.save(card);
            AVATARS.clear();
            Toast.makeText(host, "头像位置已保存", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });
        actions.addView(save, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        page.addView(actions);

        dialog.setContentView(page);
        dialog.show();
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Theme.BG));
            window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    /** 正方形取景：显示立绘上的一块方形区域，手指拖、滑杆缩放。 */
    private static final class CropView extends View {
        private final Bitmap bitmap;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Paint ring =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint shade =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path scrim = new android.graphics.Path();
        private final android.graphics.Rect src = new android.graphics.Rect();
        private final android.graphics.Rect dst = new android.graphics.Rect();
        private float cx = 0.5f;
        private float cy = 0.5f;
        private float zoom = 1f;
        private final android.view.ScaleGestureDetector scale;
        private float lastX;
        private float lastY;

        CropView(android.content.Context context, Bitmap bitmap, CharacterCard card) {
            super(context);
            this.bitmap = bitmap;
            cx = card == null ? 0.5f : card.avatarX;
            cy = card == null ? 0.5f : card.avatarY;
            zoom = card == null ? 1f : Math.max(1f, Math.min(4f, card.avatarZoom));
            scale = new android.view.ScaleGestureDetector(context,
                    new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override
                        public boolean onScale(android.view.ScaleGestureDetector detector) {
                            setZoom(zoom * detector.getScaleFactor());
                            return true;
                        }
                    });
            ring.setStyle(android.graphics.Paint.Style.STROKE);
            ring.setStrokeWidth(2 * context.getResources().getDisplayMetrics().density);
            ring.setColor(0xD0FFFFFF);
            setBackgroundColor(0xFF1F1F26);
            setClipToOutline(true);
        }

        float valueX() {
            return cx;
        }

        float valueY() {
            return cy;
        }

        float valueZoom() {
            return zoom;
        }

        void setZoom(float value) {
            zoom = Math.max(1f, Math.min(4f, value));
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) {
                return;
            }
            int bw = bitmap.getWidth();
            int bh = bitmap.getHeight();
            float side = Math.min(bw, bh) / zoom;
            float half = side / 2f;
            float px = Math.max(half, Math.min(bw - half, cx * bw));
            float py = Math.max(half, Math.min(bh - half, cy * bh));
            src.set(Math.round(px - half), Math.round(py - half),
                    Math.round(px + half), Math.round(py + half));
            dst.set(0, 0, w, h);
            canvas.drawBitmap(bitmap, src, dst, paint);
            // 圆形取景：圆外压暗、圆上一个白圈，告诉用户最后哪里会被裁掉
            float mask = Math.min(w, h) / 2f - 2;
            scrim.reset();
            scrim.setFillType(android.graphics.Path.FillType.EVEN_ODD);
            scrim.addRect(0, 0, w, h, android.graphics.Path.Direction.CW);
            scrim.addCircle(w / 2f, h / 2f, mask, android.graphics.Path.Direction.CW);
            shade.setColor(0x66000000);
            canvas.drawPath(scrim, shade);
            canvas.drawCircle(w / 2f, h / 2f, mask, ring);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent event) {
            boolean scaling = scale.onTouchEvent(event);
            if (scale.isInProgress()) {
                lastX = event.getX();
                lastY = event.getY();
                return true;
            }
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    lastX = event.getX();
                    lastY = event.getY();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (src.width() <= 0 || getWidth() <= 0) {
                        return true;
                    }
                    float step = src.width() / (float) getWidth();
                    cx -= (event.getX() - lastX) * step / bitmap.getWidth();
                    cy -= (event.getY() - lastY) * step / bitmap.getHeight();
                    lastX = event.getX();
                    lastY = event.getY();
                    cx = Math.max(0f, Math.min(1f, cx));
                    cy = Math.max(0f, Math.min(1f, cy));
                    invalidate();
                    return true;
                default:
                    return scaling || super.onTouchEvent(event);
            }
        }
    }

    /** 封面裁切：按「铺满宽度、从头顶开始」算一个矩阵。 */
    private static android.graphics.Matrix coverMatrix(Bitmap bitmap, int width, int height) {
        android.graphics.Matrix matrix = new android.graphics.Matrix();
        if (bitmap == null || width <= 0 || height <= 0) {
            return matrix;
        }
        float scale = Math.max(width / (float) bitmap.getWidth(), height / (float) bitmap.getHeight());
        float dx = (width - bitmap.getWidth() * scale) / 2f;
        float dy = Math.min(0f, (height - bitmap.getHeight() * scale) * 0.12f);
        matrix.postScale(scale, scale);
        matrix.postTranslate(dx, dy);
        return matrix;
    }
    /** 角色卡列表里的宽幅封面：铺满宽度，按高度裁切；没立绘就是一块浅底加首字。 */
    static View coverWide(Activity host, CharacterCard card, int heightDp) {
        int height = Theme.dp(host, heightDp);
        String path = card.cover == null ? "" : card.cover;
        if (!path.isEmpty() && new File(path).isFile()) {
            ImageView image = new ImageView(host);
            image.setScaleType(ImageView.ScaleType.MATRIX);
            Bitmap bitmap = decodeSampled(path, host.getResources().getDisplayMetrics().widthPixels);
            if (bitmap != null) {
                image.setImageBitmap(bitmap);
                // 铺满宽度、从头顶开始裁：卡片里看到的是脸和肩，而不是腰
                image.setImageMatrix(coverMatrix(bitmap,
                        host.getResources().getDisplayMetrics().widthPixels - Theme.dp(host, 40), height));
            }
            image.setBackgroundColor(Theme.BG_LIGHT);
            image.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, height));
            return image;
        }
        TextView letter = new TextView(host);
        letter.setGravity(Gravity.CENTER);
        letter.setTextSize(44);
        letter.setTextColor(Theme.PRIMARY);
        letter.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 0));
        String name = card.name == null ? "" : card.name.trim();
        letter.setText(name.isEmpty() ? "?" : name.substring(0, 1));
        letter.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, height));
        return letter;
    }

    /** Round cover thumbnail: the image if she has one, otherwise her first character. */
    static View cover(Activity host, CharacterCard card, int sizeDp) {
        int size = Theme.dp(host, sizeDp);
        String path = card.cover == null ? "" : card.cover;
        if (!path.isEmpty() && new File(path).isFile()) {
            ImageView image = new ImageView(host);
            image.setScaleType(ImageView.ScaleType.MATRIX);
            Bitmap bitmap = BitmapFactory.decodeFile(path);
            if (bitmap != null) {
                image.setImageBitmap(bitmap);
                image.setImageMatrix(coverMatrix(bitmap, size, size));
            }
            image.setBackground(Theme.rounded(host, Theme.BG_LIGHT, sizeDp / 2f));
            image.setClipToOutline(true);
            image.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setOval(0, 0, view.getWidth(), view.getHeight());
                }
            });
            image.setLayoutParams(new LinearLayout.LayoutParams(size, size));
            return image;
        }
        TextView avatar = new TextView(host);
        avatar.setGravity(Gravity.CENTER);
        avatar.setTextSize(18);
        avatar.setTextColor(Theme.PRIMARY);
        avatar.setBackground(Theme.rounded(host, Theme.BG_LIGHT, sizeDp / 2f));
        String name = card.name == null ? "" : card.name.trim();
        avatar.setText(name.isEmpty() ? "?" : name.substring(0, 1));
        avatar.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return avatar;
    }
}
