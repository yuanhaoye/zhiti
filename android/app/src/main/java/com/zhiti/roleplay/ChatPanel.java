package com.zhiti.roleplay;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** The stage: one conversation at a time, answered by the cloud model. */
final class ChatPanel extends FrameLayout {

    private static final int VERTICAL = LinearLayout.VERTICAL;
    private static final int HORIZONTAL = LinearLayout.HORIZONTAL;

    private final Activity host;
    private final ChatClient client = new ChatClient();
    /** 剧情模式固定走云端/自定义接口，本地模型不参与。 */
    private final ChatClient cloudClient = new ChatClient(true);
    private final EditText input;
    private final LinearLayout bubbles;
    private final ScrollView scroller;
    private final TextView title;
    private final LinearLayout statusBar;
    private LinearLayout chipsRow;
    private ImageView chatBg;
    private HorizontalScrollView chipsScroll;
    private LinearLayout taskBar;
    private TextView taskText;
    private TextView localStats;
    private final View welcome;
    private final TextView welcomeHead;
    private final TextView welcomeSub;
    private final TextView welcomeStart;

    private TextView live;
    private View liveRow;
    private TextView sendBtn;
    /** 每条回复的播放键：按消息序号登记，播放时只把「正在念的那条」换成停止。 */
    private final java.util.Map<Integer, android.widget.ImageView> playButtons = new java.util.LinkedHashMap<>();
    private int playingIndex = -1;
    private TextView mute;
    private TextView modeTag;
    private FrameLayout headerAvatar;
    private TextView headerSub;
    private Runnable idleAdvance;
    private boolean idleDone;
    private LinearLayout editBar;
    private int editIndex = -1;
    /** 每次请求领一张号牌：停止或换对话后，迟到的片段靠它认领不了。 */
    private int requestToken;
    private boolean busy;
    /** 用户是贴着底部在看，还是翻上去看历史了。决定新内容来了要不要跟着滚。 */
    private boolean stickBottom = true;
    /** 一帧里只滚一次：流式每来一段都触发滚动会一顿一顿的。 */
    private boolean scrollQueued;
    /** 程序自己滚的，别当成"用户翻上去了"。 */
    private boolean selfScroll;
    /**
     * 整页重建期间先别跟着滚。
     *
     * <p>重建是「先清空、再一条条加回来」，内容高度会从 0 一路涨到满。如果每次变高都贴底，
     * 看起来就是从顶部一路滚到底——这就是用户说的"跳一下"。所以重建期间静默，
     * 加完再一次性到位。</p>
     */
    private boolean quiet;
    /** 聊天流里那组"选择题"气泡；换轮/点选后要能立刻摘掉。 */
    private android.view.View choicesBlock;

    /**
     * 最后一次真正发出去的 system，只给 /context 用。
     *
     * <p>rp.122 之前 /context 是自己按同一套顺序再拼一份，两边一漂就骗人：
     * rp.114 那次是漏了 Side，rp.118 那次是多补了角色卡（真实请求里根本没发）。
     * 现在排障接口直接读这里——「发出去的是什么」只能有一个来源。</p>
     */
    private static volatile String sentSystem = "";
    private static volatile String sentSystemConv = "";

    /** 这个对话最后一次请求用的 system；还没发过（或换了对话）返回 null。 */
    static String sentSystem(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) {
            return null;
        }
        return conversationId.equals(sentSystemConv) ? sentSystem : null;
    }

    private static void rememberSent(String conversationId, String system) {
        sentSystemConv = conversationId == null ? "" : conversationId;
        sentSystem = system == null ? "" : system;
    }

    /** 故事模式：她来讲，可以连发几条。 */
    private static final String TALE = "tale";

    private static boolean tale(Store.Conversation conversation) {
        return conversation != null && TALE.equals(conversation.kind);
    }
    private LinearLayout body;
    private LinearLayout drawer;
    private LinearLayout drawerList;
    private TextView jump;
    private View composerBar;

    private TextView selectToggle;
    private TextView selectAllToggle;
    private LinearLayout selectionBar;
    private boolean selecting;
    private final java.util.Set<String> selected = new java.util.LinkedHashSet<>();

    ChatPanel(Activity host) {
        super(host);
        this.host = host;
        Speaker.setIdle(() -> host.runOnUiThread(() -> {
            if (!Speaker.speaking()) {
                playingIndex = -1;
                syncPlayIcons();
            }
        }));
        setBackgroundColor(Theme.BG);

        // 背景图单独一层，高度锁死为整屏：输入法弹出时窗口变矮，
        // 这层只被裁切，不会被拉伸变形（CENTER_CROP 保持比例）。
        chatBg = new ImageView(host);
        chatBg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        chatBg.setVisibility(View.GONE);
        FrameLayout.LayoutParams bgLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                host.getResources().getDisplayMetrics().heightPixels);
        addView(chatBg, bgLp);

        // 底色保持 Theme.BG，立绘单独一层；可见度与高斯模糊全由 chatBg 自己承担，
        // 不再盖压暗遮罩，避免把“跟随 UI 的底色”又涂成一块死灰。
        body = new LinearLayout(host);
        body.setOrientation(VERTICAL);
        body.setBackgroundColor(0x00000000);
        addView(body, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        addView(jumpButton(), jumpParams());

        title = new TextView(host);
        body.addView(header(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        statusBar = new LinearLayout(host);
        statusBar.setOrientation(LinearLayout.HORIZONTAL);
        statusBar.setGravity(Gravity.CENTER_VERTICAL);
        statusBar.setPadding(Theme.dp(host, 96), 0, Theme.dp(host, 18), Theme.dp(host, 6));
        statusBar.setVisibility(View.GONE);
        statusBar.setOnClickListener(v -> showStats());
        body.addView(statusBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));


        scroller = new ScrollView(host);
        scroller.setFillViewport(true);
        bubbles = new LinearLayout(host);
        bubbles.setOrientation(VERTICAL);
        bubbles.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        scroller.addView(bubbles);
        body.addView(scroller, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        // 贴底才跟：用户翻上去看历史时，新内容不把他拽回来
        scroller.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            if (!selfScroll) {
                stickBottom = distanceFromBottom() <= Theme.dp(host, 24);
            }
            updateJump();
        });
        // 键盘收起 / 弹层关闭会让可见区变高，这时内容会整体上跳——在底部就重新贴住
        scroller.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (stickBottom && bottom != oldBottom) {
                jumpToEnd();
            }
        });
        // 内容一变高就贴底：整页重建、流式变长、图片晚到，都走同一条路。
        // 只靠 post 不够——post 跑在布局之前，那时拿到的还是旧高度，
        // 滚到的"底部"其实是上一条的位置（正好停在用户自己那句话上）。
        bubbles.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (!quiet && bottom != oldBottom && stickBottom) {
                jumpToEnd();
            }
        });

        welcomeHead = new TextView(host);
        welcomeSub = new TextView(host);
        welcomeStart = new TextView(host);
        welcome = emptyState();
        body.addView(welcome, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        chipsRow = new LinearLayout(host);
        chipsRow.setOrientation(HORIZONTAL);
        chipsRow.setPadding(Theme.dp(host, 12), 0, Theme.dp(host, 8), 0);
        chipsRow.setVisibility(View.GONE);
        chipsScroll = new HorizontalScrollView(host);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        chipsScroll.setVisibility(View.GONE);
        chipsScroll.addView(chipsRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        // 横向拖动交给 chip 行，别让外层 Pager 当成翻页
        chipsScroll.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                v.getParent().requestDisallowInterceptTouchEvent(false);
            }
            return false;
        });
        body.addView(chipsScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // 剧情模式的任务条：当前章节 + 目标，点开看大纲
        taskBar = new LinearLayout(host);
        taskBar.setOrientation(HORIZONTAL);
        taskBar.setGravity(Gravity.CENTER_VERTICAL);
        taskBar.setPadding(Theme.dp(host, 18), Theme.dp(host, 4),
                Theme.dp(host, 18), Theme.dp(host, 4));
        taskBar.setBackgroundColor(Theme.BG_LIGHT);
        taskBar.setVisibility(View.GONE);
        taskText = new TextView(host);
        taskText.setTextSize(Theme.TEXT_SUB);
        taskText.setTextColor(Theme.FG);
        taskText.setSingleLine(true);
        taskText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        taskBar.addView(taskText, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView taskMore = new TextView(host);
        taskMore.setText("大纲 ›");
        taskMore.setTextSize(Theme.TEXT_SUB);
        taskMore.setTextColor(Theme.PRIMARY);
        taskBar.addView(taskMore);
        taskBar.setOnClickListener(v -> showOutline());
        Theme.pressable(taskBar);
        // 贴在标题下面（不是输入框上面）：这里才是「对话页顶部」
        body.addView(taskBar, 1, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        editBar = new LinearLayout(host);
        editBar.setOrientation(HORIZONTAL);
        editBar.setGravity(Gravity.CENTER_VERTICAL);
        editBar.setPadding(Theme.dp(host, 18), Theme.dp(host, 2),
                Theme.dp(host, 18), Theme.dp(host, 2));
        editBar.setVisibility(View.GONE);
        TextView editHint = new TextView(host);
        editHint.setText("正在修改上一问");
        editHint.setTextSize(Theme.TEXT_SUB);
        editHint.setTextColor(Theme.SUB);
        editBar.addView(editHint, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView editCancel = new TextView(host);
        editCancel.setText("取消");
        editCancel.setTextSize(Theme.TEXT_SUB);
        editCancel.setTextColor(Theme.PRIMARY);
        editCancel.setPadding(Theme.dp(host, 10), Theme.dp(host, 4), 0, Theme.dp(host, 4));
        editCancel.setOnClickListener(v -> endEdit());
        Theme.pressable(editCancel);
        editBar.addView(editCancel);
        body.addView(editBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        input = new Field(host);
        input.setHint("说点什么…");
        input.setHintTextColor(Theme.SUB);
        input.setTextColor(Theme.FG);
        input.setTextSize(Theme.TEXT_BODY);
        input.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 24));
        input.setPadding(Theme.dp(host, 18), Theme.dp(host, 10),
                Theme.dp(host, 18), Theme.dp(host, 10));
        input.setMaxLines(4);
        body.addView(composerBar = composer(), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // 输入区高度会变（chip 行、状态条、键盘），跳转按钮跟着它走，别用写死的边距
        composerBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionJump());

        localStats = new TextView(host);
        localStats.setTextSize(10);
        localStats.setTextColor(Theme.SUB);
        localStats.setPadding(Theme.dp(host, 18), 0, Theme.dp(host, 18), Theme.dp(host, 4));
        localStats.setVisibility(View.GONE);
        body.addView(localStats, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        render();
        buildDrawer();
    }

    // ---------------------------------------------------------------- 顶部

    private View header() {
        LinearLayout bar = new LinearLayout(host);
        bar.setOrientation(HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Theme.dp(host, 16), Theme.dp(host, 10),
                Theme.dp(host, 16), Theme.dp(host, 6));

        TextView menu = new TextView(host);
        menu.setText("☰");
        menu.setTextSize(19f);
        menu.setTextColor(Theme.SUB);
        menu.setGravity(Gravity.CENTER);
        menu.setBackground(Theme.outlined(host, 0x00000000, Theme.LINE, 14));
        menu.setOnClickListener(v -> openDrawer());
        Theme.pressable(menu);
        LinearLayout.LayoutParams menuLp = new LinearLayout.LayoutParams(
                Theme.dp(host, 42), Theme.dp(host, 42));
        menuLp.rightMargin = Theme.dp(host, 10);
        bar.addView(menu, menuLp);

        headerAvatar = new FrameLayout(host);
        headerAvatar.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 21));
        headerAvatar.setClipToOutline(true);
        headerAvatar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(
                Theme.dp(host, 42), Theme.dp(host, 42));
        avatarLp.rightMargin = Theme.dp(host, 10);
        bar.addView(headerAvatar, avatarLp);

        LinearLayout titleBox = new LinearLayout(host);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout nameRow = new LinearLayout(host);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);

        title.setTypeface(Typeface.SERIF, Typeface.NORMAL);
        title.setTextSize(19f);
        title.setTextColor(Theme.FG);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nameRow.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        modeTag = new TextView(host);
        modeTag.setTextSize(10);
        modeTag.setTextColor(Theme.SUB);
        modeTag.setPadding(Theme.dp(host, 7), Theme.dp(host, 2),
                Theme.dp(host, 7), Theme.dp(host, 2));
        modeTag.setBackground(Theme.rounded(host, Theme.SELECTED, 7));
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tagLp.leftMargin = Theme.dp(host, 8);
        nameRow.addView(modeTag, tagLp);
        titleBox.addView(nameRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        headerSub = new TextView(host);
        headerSub.setTextSize(Theme.TEXT_SUB);
        headerSub.setTextColor(Theme.SUB);
        headerSub.setSingleLine(true);
        headerSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        headerSub.setPadding(0, Theme.dp(host, 2), 0, 0);
        titleBox.addView(headerSub);

        bar.addView(titleBox, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        mute = new TextView(host);
        mute.setText("♪");
        mute.setTextSize(18f);
        mute.setTextColor(Theme.SUB);
        mute.setGravity(Gravity.CENTER);
        mute.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 20));
        mute.setOnClickListener(v -> {
            Bgm.setMuted(!Bgm.muted());
            syncMute();
            toast(Bgm.muted() ? "已静音" : "声音回来了");
        });
        Theme.pressable(mute);
        LinearLayout.LayoutParams muteLp = new LinearLayout.LayoutParams(
                Theme.dp(host, 40), Theme.dp(host, 40));
        muteLp.rightMargin = Theme.dp(host, 7);
        bar.addView(mute, muteLp);

        TextView add = new TextView(host);
        add.setText("＋");
        add.setTextSize(20f);
        add.setTextColor(Theme.PRIMARY);
        add.setGravity(Gravity.CENTER);
        add.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 20));
        add.setOnClickListener(v -> newConversation());
        Theme.pressable(add);
        bar.addView(add, new LinearLayout.LayoutParams(
                Theme.dp(host, 40), Theme.dp(host, 40)));
        return bar;
    }

    private View emptyState() {
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(Theme.dp(host, 32), 0, Theme.dp(host, 32), 0);

        TextView head = welcomeHead;
        head.setText("还没有对话");
        head.setTextSize(18f);
        head.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        head.setTextColor(Theme.FG);
        head.setGravity(Gravity.CENTER);
        box.addView(head);

        TextView sub = welcomeSub;
        sub.setText("新建一个对话，选一张角色卡，开始一段故事。");
        sub.setTextSize(Theme.TEXT_BODY - 2);
        sub.setTextColor(Theme.SUB);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, Theme.dp(host, 8), 0, Theme.dp(host, 20));
        box.addView(sub);

        TextView start = welcomeStart;
        start.setText("＋ 新对话");
        start.setTextColor(Theme.PRIMARY);
        start.setTextSize(Theme.TEXT_BODY);
        start.setGravity(Gravity.CENTER);
        start.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 12));
        start.setPadding(Theme.dp(host, 28), Theme.dp(host, 12),
                Theme.dp(host, 28), Theme.dp(host, 12));
        start.setOnClickListener(v -> newConversation());
        Theme.pressable(start);
        box.addView(start);
        return box;
    }

    // ---------------------------------------------------------------- 输入

    private View composer() {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        row.setPadding(Theme.dp(host, 12), Theme.dp(host, 6), Theme.dp(host, 12), Theme.dp(host, 10));
        row.addView(input, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView plus = new TextView(host);
        plus.setText("＋");
        plus.setTextSize(19f);
        plus.setTextColor(Theme.SUB);
        plus.setGravity(Gravity.CENTER);
        plus.setBackground(Theme.outlined(host, Theme.CARD, Theme.LINE, 20));
        plus.setOnClickListener(v -> showComposerMenu());
        Theme.pressable(plus);
        LinearLayout.LayoutParams plusLp = new LinearLayout.LayoutParams(
                Theme.dp(host, 40), Theme.dp(host, 40));
        plusLp.leftMargin = Theme.dp(host, 8);
        row.addView(plus, plusLp);

        sendBtn = new TextView(host);
        sendBtn.setText("↑");
        sendBtn.setTextSize(18f);
        sendBtn.setTextColor(0xFFFFFFFF);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setBackground(Theme.rounded(host, Theme.PRIMARY, 22));
        sendBtn.setOnClickListener(v -> {
            // 生成中这颗按钮是「停止」：掐掉这一轮，已经写出来的话留下。
            if (busy) {
                stopStreaming();
            } else {
                sendCurrent();
            }
        });
        Theme.pressable(sendBtn);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Theme.dp(host, 44), Theme.dp(host, 44));
        lp.leftMargin = Theme.dp(host, 8);
        row.addView(sendBtn, lp);
        return row;
    }

    /** Small action sheet behind the composer's + — keeps the chat page from growing more buttons. */
    private void showComposerMenu() {
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        final Sheet[] holder = new Sheet[1];
        list.addView(composerRow("角色卡", this::openCardEditor, holder));
        Store.Conversation now = current();
        if (now != null && !now.story && !tale(now) && !bare(now)) {
            // 副角色只影响下一轮注入，不动聊天流：关掉时不必重建
            list.addView(composerRow("副角色", () ->
                    SidePanel.show(host, now, () -> { }), holder));
        }
        list.addView(composerRow("聊天背景", () -> ChatLook.show(host, this::render), holder));
        list.addView(composerRow("新对话", this::newConversation, holder));
        holder[0] = new Sheet.Builder(host, "快捷操作")
                .message("不动输入框，也能做这几件事。")
                .content(list).only("关闭").show();
    }

    /**
     * 打开角色卡编辑器。关掉时先比一下卡片有没有真的改过——
     * 只是打开看一眼又按「完成」，不该把整个聊天流重建一遍（会整页跳一下）。
     */
    private void openCardEditor() {
        final CharacterCard card = card();
        if (card == null) {
            return;
        }
        final String before = String.valueOf(card.json());
        CharacterEditor.open(host, card, () -> {
            CharacterCard latest = card();
            if (latest == null || !before.equals(String.valueOf(latest.json()))) {
                stickBottom = true;
                render();
            }
        });
    }

    private View composerRow(String label, Runnable action, Sheet[] holder) {
        TextView row = new TextView(host);
        row.setText(label);
        row.setTextSize(15);
        row.setTextColor(Theme.FG);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(host, 16), 0, Theme.dp(host, 16), 0);
        row.setBackground(Theme.rounded(host, Theme.CARD, 12));
        row.setOnClickListener(v -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            action.run();
        });
        Theme.pressable(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Theme.dp(host, 48));
        lp.bottomMargin = Theme.dp(host, 8);
        row.setLayoutParams(lp);
        return row;
    }

    // ---------------------------------------------------------------- 数据

    private Store.Conversation current() {
        return Store.get().current();
    }

    /** 无角色模式：没有角色卡，用户直接和 AI 说话。 */
    private static boolean bare(Store.Conversation conversation) {
        return conversation != null && "bare".equals(conversation.kind);
    }

    private CharacterCard card() {
        Store.Conversation c = current();
        if (c == null || c.characterId == null || c.characterId.isEmpty()) {
            return null;
        }
        return CharacterStore.get(c.characterId);
    }

    void newConversation() {
        final List<CharacterCard> cards = CharacterStore.myCards();
        // 先选模式：普通（自由聊）还是剧情（云端编剧定故事和角色、按章节走）
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(VERTICAL);
        final Sheet[] holder = new Sheet[1];

        LinearLayout normal = modeRow("普通模式", "自由聊天，想说什么说什么");
        normal.setOnClickListener(v -> {
            if (cards.isEmpty()) {
                toast("还没有角色卡，去「设置 → 角色卡工坊」建一张");
                return;
            }
            holder[0].dismiss();
            pickCard(cards);
        });
        list.addView(normal);

        LinearLayout bare = modeRow("无角色模式", "不套角色卡，也不设世界观，直接和 AI 聊天");
        bare.setOnClickListener(v -> {
            holder[0].dismiss();
            startBare();
        });
        list.addView(bare);

        LinearLayout story = modeRow("剧情模式", "编剧先定故事和角色，再按章节往下演；只走云端");
        story.setOnClickListener(v -> {
            holder[0].dismiss();
            // 剧情模式自己的一套人：编剧按大纲建卡，不再挑已有角色
            StoryWizard.open(host, (star, preview) -> openStory(star, preview));
        });
        list.addView(story);

        LinearLayout tale = modeRow("故事模式", "她来讲，你来听；想插话随时插，她会自己决定说几条");
        tale.setOnClickListener(v -> {
            if (cards.isEmpty()) {
                toast("还没有角色卡，去「设置 → 角色卡工坊」建一张");
                return;
            }
            holder[0].dismiss();
            pickCard(cards, true);
        });
        list.addView(tale);

        LinearLayout importRow = modeRow("导入剧本", "别人导出的剧本包，选一个文件就能直接开演");
        importRow.setOnClickListener(v -> {
            holder[0].dismiss();
            if (host instanceof MainActivity) {
                ((MainActivity) host).pickScript();
            }
        });
        list.addView(importRow);

        holder[0] = new Sheet.Builder(host, "新对话").content(list).only("取消").show();
    }

    private LinearLayout modeRow(String name, String note) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(VERTICAL);
        row.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 12));
        row.setPadding(Theme.dp(host, 14), Theme.dp(host, 12),
                Theme.dp(host, 14), Theme.dp(host, 12));
        TextView title = new TextView(host);
        title.setText(name);
        title.setTextSize(15);
        title.setTextColor(Theme.FG);
        row.addView(title);
        TextView sub = new TextView(host);
        sub.setText(note);
        sub.setTextSize(11);
        sub.setTextColor(Theme.SUB);
        sub.setPadding(0, Theme.dp(host, 3), 0, 0);
        row.addView(sub);
        Theme.pressable(row);
        return row;
    }

    /** 把带标题的卡片包装成一个可点的“按钮”（Sheet 行只认 TextView 也行，这里统一用 View）。 */
    private TextView wrap(View row, String name) {
        TextView holder = new TextView(host);
        holder.setVisibility(View.GONE);
        return holder;
    }

    private void pickCard(final List<CharacterCard> cards) {
        pickCard(cards, false);
    }

    private void pickCard(final List<CharacterCard> cards, final boolean taleMode) {
        Sheet.Builder sheet = new Sheet.Builder(host,
                taleMode ? "故事模式 · 选一位说书人" : "选一张角色卡");
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(VERTICAL);
        final Sheet[] holder = new Sheet[1];
        for (CharacterCard card : cards) {
            boolean taken = Store.get().hasConversation(card.conversationId);
            list.addView(cardRow(card, taken, holder, taleMode));
        }
        // 选卡这里也能直接造人，走的是和工坊「创建新角色」同一条流程
        TextView add = new TextView(host);
        add.setText("＋ 创建新角色");
        add.setTextSize(Theme.TEXT_BODY);
        add.setTextColor(Theme.PRIMARY);
        add.setGravity(Gravity.CENTER);
        add.setPadding(0, Theme.dp(host, 14), 0, Theme.dp(host, 14));
        add.setBackground(Theme.rounded(host, Theme.CARD, 12));
        add.setOnClickListener(v -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            CharacterShop.createFlow(host, new Sheet[1]);
        });
        Theme.pressable(add);
        list.addView(add);
        holder[0] = sheet.content(list).only("取消").show();
    }

    private View cardRow(CharacterCard card, boolean taken, Sheet[] holder) {
        return cardRow(card, taken, holder, false);
    }

    private View cardRow(CharacterCard card, boolean taken, Sheet[] holder, final boolean taleMode) {
        // 同一个模式下这张卡只允许一局；别的模式的局不影响这里
        final String mode = taleMode ? TALE : "";
        final boolean sameMode = Store.get().hasInMode(card.id, mode);
        final int total = Store.get().countFor(card.id);
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(VERTICAL);
        row.setBackground(Theme.rounded(host, Theme.CARD, 12));
        row.setPadding(Theme.dp(host, 14), Theme.dp(host, 12),
                Theme.dp(host, 14), Theme.dp(host, 12));

        TextView name = new TextView(host);
        if (sameMode) {
            name.setText(card.name + " · 这个模式已有一局");
        } else if (total > 0) {
            name.setText(card.name + " · 另一个模式有 " + total + " 局");
        } else {
            name.setText(card.name);
        }
        name.setTextSize(Theme.TEXT_BODY);
        name.setTextColor(sameMode ? Theme.SUB : Theme.FG);
        row.addView(name);

        TextView note = new TextView(host);
        note.setText(card.summary().isEmpty() ? "还没有填写人设" : card.summary());
        note.setTextSize(Theme.TEXT_SUB + 1);
        note.setTextColor(Theme.SUB);
        note.setPadding(0, Theme.dp(host, 3), 0, 0);
        row.addView(note);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(host, 8);
        row.setLayoutParams(lp);

        if (sameMode) {
            row.setOnClickListener(v -> toast("这个模式已经有一局了，先删掉那一局，或者换一个模式"));
        } else {
            // 不同模式各自独立，可以再开一局
            row.setOnClickListener(v -> {
                if (holder[0] != null) {
                    holder[0].dismiss();
                }

                if (taleMode) {
                    // 故事模式：先点题材、选身份，幕后编剧写好三幕再开演
                    TaleWizard.open(host, card, tale -> openTale(card, tale));
                    return;
                }
                Store store = Store.get();
                store.newConversation();
                bind(store.current(), card);
                render();
            });
            Theme.pressable(row);
        }
        return row;
    }

    /** 三幕走完：散场，给她一张梗概。 */
    private void showCurtain(Tale tale) {
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(VERTICAL);
        TextView tip = new TextView(host);
        tip.setText("这出戏到这儿就散了。可以让她再讲一段，或者收下这份梗概。");
        tip.setTextSize(Theme.TEXT_SUB + 1);
        tip.setTextColor(Theme.SUB);
        tip.setPadding(0, 0, 0, Theme.dp(host, 8));
        list.addView(tip);
        TextView body = new TextView(host);
        body.setText(tale.recap());
        body.setTextSize(Theme.TEXT_SUB + 1);
        body.setTextColor(Theme.FG);
        body.setLineSpacing(Theme.dp(host, 4), 1f);
        body.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 12));
        body.setPadding(Theme.dp(host, 14), Theme.dp(host, 12),
                Theme.dp(host, 14), Theme.dp(host, 12));
        list.addView(body);
        new Sheet.Builder(host, "《" + tale.title + "》").content(list)
                .confirm("续写下一段", () -> nextSegment(tale))
                .cancel("收下", null)
                .show();
    }

    /** 散场之后再来一段：同一张卡、同一个题材的调子，但人和事全换新的。 */
    private void nextSegment(final Tale old) {
        if (busy || old == null) {
            return;
        }
        TaleWizard.open(host, card(), old, fresh -> {
            Store.Conversation c = current();
            if (c == null || fresh == null) {
                return;
            }
            fresh.segment = old.segment + 1;
            fresh.actIndex = 0;
            fresh.beatIndex = 0;
            fresh.ended = false;
            fresh.save(c.id);
            c.title = fresh.title == null || fresh.title.isEmpty() ? c.title : fresh.title;
            Store.get().save();
            render();
            String kickoff = "（新的一段）这一段叫《" + c.title + "》，和前面那些故事没有关系。"
                    + "你演主角，用户在戏里是「"
                    + (fresh.userRole.isEmpty() ? "一个路过的人" : fresh.userRole) + "」。"
                    + "用 2–3 条消息重新搭一个场子：新的地方、新的在场的人，直接开演。"
                    + "不要提前面出现过的人，也不要解释设定。";
            stream(c, kickoff);
        });
    }
    /** 故事模式开演：建对话、把幕后的剧本写盘、让她从第一幕第一拍开始。 */
    private void openTale(CharacterCard card, Tale tale) {
        Store store = Store.get();
        store.newConversation();
        Store.Conversation c = store.current();
        if (c == null) {
            return;
        }
        bind(c, card);
        c.kind = TALE;
        c.kindLocked = true;
        c.title = tale.title == null || tale.title.isEmpty() ? card.name + "的故事" : tale.title;
        c.address = tale.address == null ? "" : tale.address.trim();
        store.save();
        tale.save(c.id);
        render();
        String kickoff = "（开演）这出戏叫《" + c.title + "》，你演主角，用户在戏里是「"
                + (tale.userRole.isEmpty() ? "一个路过的人" : tale.userRole) + "」。"
                + "用 2–3 条消息把场子立起来：先给一个具体的地方、几个在场的人，再让事情动起来。"
                + "别解释设定，别问他准备好了没有。";
        stream(c, kickoff);
    }
    /** 剧情向导确认后：新建对话、绑卡、把大纲写盘、开局。 */
    private void openStory(CharacterCard card, Story story) {
        Store store = Store.get();
        store.newConversation();
        Store.Conversation c = store.current();
        if (c == null) {
            return;
        }
        bind(c, card);
        c.story = true;
        // 这一局的名字用编剧起的书名，而不是主演的名字
        c.title = story.title == null || story.title.trim().isEmpty() ? card.name : story.title.trim();
        c.address = story.address == null ? "" : story.address.trim();
        story.save(c.id);
        // 点单时填的「你的角色」落到这一局名下；删对话会一起删
        PlayerRole.Data me = new PlayerRole.Data();
        me.name = story.playerName == null || story.playerName.trim().isEmpty()
                ? c.address : story.playerName.trim();
        me.identity = story.playerIdentity == null ? "" : story.playerIdentity;
        me.brief = story.playerBrief == null ? "" : story.playerBrief;
        if (!me.empty()) {
            PlayerRole.save(c.id, me);
            c.address = me.name;
        }
        // 这一本的人物归到这一局名下：剧情角色在工坊里单独一组，删对话时一起删
        for (Story.Cast member : story.cast) {
            CharacterCard one = CharacterStore.get(member.cardId);
            if (one == null) {
                continue;
            }
            one.storyId = c.id;
            one.storyTitle = c.title;
            one.origin = "story";
            CharacterStore.save(one);
        }
        store.save();
        if (Backend.local()) {
            toast("剧情模式只走云端，这一局会用账号或自定义接口");
        }
        render();
        toast("大纲记下了，先说你此刻在做什么");
    }

    /** 无角色：不绑卡，标题就叫「和 AI 的对话」。 */
    private void startBare() {
        Store store = Store.get();
        store.newConversation();
        Store.Conversation c = store.current();
        if (c == null) {
            return;
        }
        c.kind = "bare";
        c.kindLocked = true;
        c.characterId = "";
        c.title = "和 AI 的对话";
        store.save();
        render();
        toast("不用角色卡，直接说");
    }

    private void bind(Store.Conversation conversation, CharacterCard card) {
        if (conversation == null || card == null) {
            return;
        }
        conversation.characterId = card.id;
        conversation.title = card.name;
        Stats.seed(card, conversation);
        card.conversationId = conversation.id;
        CharacterStore.save(card);
        Store.get().save();
    }

    /** 回到前端时换一张白纸：只换当前指针，不写盘、不新建对话记录。 */
    void startBlankPage() {
        Speaker.stop();
        if (busy) {
            client.cancel();
            cloudClient.cancel();
            requestToken++;
            setBusyUi(false);
        }
        cancelEdit();
        Store.get().startBlank();
        // 顺手把文件里的「当前对话」清成空串，免得下次冷启动前它一直指着上一局
        Store.get().save();
        render();
    }

    /** 主题切换重建 Activity 时用：把用户原来那一局接回来。 */
    String currentConversationId() {
        Store.Conversation c = current();
        return c == null ? "" : c.id;
    }

    void restoreConversation(String id) {
        if (id == null || id.isEmpty()) {
            return;
        }
        Store.get().select(id);
        render();
    }

    void render() {
        if (busy) {
            // 换对话时把还在跑的那一轮掐掉，免得迟到的片段画到别人身上
            client.cancel();
            cloudClient.cancel();
            requestToken++;
            setBusyUi(false);
            Speaker.stop();
        }
        cancelEdit();
        Store.Conversation c = current();
        // 重建前记下位置：用户在看历史就还回原处，在底部才跟到底
        final boolean keepBottom = stickBottom;
        final int keepY = scroller.getScrollY();
        // 重建期间静默：高度从 0 涨到满，逐帧贴底会看起来像一路往下滚
        quiet = true;
        bubbles.removeAllViews();
        choicesBlock = null;
        playButtons.clear();
        live = null;
        liveRow = null;
        boolean empty = c == null || c.messages.isEmpty();
        CharacterCard bound = card();
        if (c != null && bare(c)) {
            welcomeHead.setText("直接聊");
            welcomeSub.setText("没有角色卡，也没有设定，像和朋友说话那样。");
            welcomeStart.setVisibility(View.GONE);
        } else if (bound != null) {
            welcomeHead.setText("和「" + bound.name + "」的故事还没开始");
            welcomeSub.setText("说一句开场，她会用自己的语气接住。");
            welcomeStart.setVisibility(View.GONE);
        } else {
            welcomeHead.setText("还没有对话");
            welcomeSub.setText("新建一个对话，选一张角色卡，开始一段故事。");
            welcomeStart.setVisibility(View.VISIBLE);
        }
        welcome.setVisibility(empty ? View.VISIBLE : View.GONE);
        scroller.setVisibility(empty ? View.GONE : View.VISIBLE);
        CharacterCard card = card();
        String heading;
        if (c != null && c.story) {
            // 剧情模式：标题用编剧起的书名
            String name = c.title == null || c.title.trim().isEmpty() ? "剧情" : c.title.trim();
            heading = name.startsWith("《") ? name : "《" + name + "》";
        } else if (card != null) {
            heading = card.name;
        } else if (c != null && bare(c)) {
            heading = "AI";
        } else {
            heading = c == null || c.title == null || c.title.isEmpty() ? "剧场" : c.title;
        }
        title.setText(heading);
        String modeText;
        if (c == null || c.messages.isEmpty()) {
            modeText = "未开始";
        } else if (c.story) {
            modeText = "剧情";
        } else if (tale(c)) {
            modeText = "故事";
        } else if (bare(c)) {
            modeText = "无角色";
        } else {
            modeText = "普通";
        }
        if (modeTag != null) {
            boolean isStory = c != null && c.story;
            boolean isTale = c != null && tale(c);
            boolean isBare = c != null && bare(c);
            modeTag.setText(modeText);
            modeTag.setTextColor(isStory || isTale || isBare ? Theme.PRIMARY : Theme.SUB);
        }
        if (headerSub != null) {
            int count = c == null ? 0 : c.messages.size();
            String sub = modeText + " · " + count + " 条";
            if (card != null && c != null && !c.story && !tale(c)) {
                Stats.seed(card, c);
                sub = Stats.of(c).line();
            }
            headerSub.setText(sub);
            headerSub.setOnClickListener(v -> showStats());
        }
        refreshHeaderAvatar(card);
        refreshStatus(card);
        syncChips(card);
        updateTaskBar();
        updateLocalStats();
        applyChatBackground(card);
        Bgm.apply(bgmTag(c));
        syncMute();
        syncPlayIcons();
        if (empty) {
            stickBottom = true;
            quiet = false;
            return;
        }
        for (int i = 0; i < c.messages.size(); i++) {
            Store.Msg message = c.messages.get(i);
            // 普通模式的副角色发言：名字单独一行做标签，正文里不再塞「【名字】」
            boolean sideSpeaker = !c.story && !tale(c) && !bare(c)
                    && message.speaker != null && !message.speaker.isEmpty();
            if (sideSpeaker) {
                bubble(message.role, message.content, i, message.speaker);
            } else {
                bubble(message.role,
                        message.speaker == null || message.speaker.isEmpty()
                                ? message.content
                                : "【" + message.speaker + "】" + message.content, i, "");
            }
        }
        if (c != null && c.story && !c.choices.isEmpty() && !busy) {
            addChoicesBlock(c);
        }
        quiet = false;
        if (keepBottom) {
            stickBottom = true;
            // 现在滚一次（可能还是旧高度），布局真正走完后再补一次——那时高度才是准的
            jumpToEnd();
            scroller.post(this::jumpToEnd);
        } else {
            // 翻历史时重建（改卡、开副角色、换主题）不该把人弹回底部
            stickBottom = false;
            scroller.post(() -> scroller.scrollTo(0, keepY));
        }
    }

    /** Header avatar follows the current card; no card gets a quiet letter tile. */
    private void refreshHeaderAvatar(CharacterCard card) {
        if (headerAvatar == null) {
            return;
        }
        headerAvatar.removeAllViews();
        if (card != null) {
            View cover = CharacterEditor.cover(host, card, 42);
            headerAvatar.addView(cover, new FrameLayout.LayoutParams(
                    Theme.dp(host, 42), Theme.dp(host, 42)));
            headerAvatar.setOnClickListener(v -> openCardEditor());
            return;
        }
        TextView letter = new TextView(host);
        letter.setText("AI");
        letter.setTextSize(13);
        letter.setTextColor(Theme.PRIMARY);
        letter.setGravity(Gravity.CENTER);
        headerAvatar.addView(letter, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        headerAvatar.setOnClickListener(null);
    }

    /** The one-line meter strip under the title, plus her portrait when she has one. */
    private void refreshStatus(CharacterCard card) {
        statusBar.removeAllViews();
        Store.Conversation conversation = current();
        if (card == null || conversation == null) {
            statusBar.setVisibility(View.GONE);
            return;
        }
        // 数值已经并到标题下面那行，不再单独占一条
        if (conversation.story || tale(conversation)) {
            statusBar.setVisibility(View.GONE);
            return;
        }
        Stats.seed(card, conversation);
        statusBar.setVisibility(View.GONE);
    }

    /** 本地模式下输入框下面的小字：速度、首字耗时、可用内存、上下文。 */
    /** 这一局该放哪首：普通模式固定日常，剧情模式看书的基调。 */
    private static String bgmTag(Store.Conversation conversation) {
        if (conversation == null || !conversation.story) {
            return "calm";
        }
        Story story = Story.of(conversation);
        return story == null ? "mystery" : story.toneTag();
    }

    private void updateLocalStats() {
        if (localStats == null) {
            return;
        }
        Store.Conversation conversation = current();
        boolean local = Backend.local() && (conversation == null || !conversation.story);
        if (!local) {
            localStats.setVisibility(View.GONE);
            return;
        }
        localStats.setVisibility(View.VISIBLE);
        StringBuilder text = new StringBuilder();
        if (!LocalModel.running()) {
            text.append("本地模型未运行（设置里点「启动」）");
        } else {
            double speed = ChatClient.lastSpeed;
            long ttft = ChatClient.lastTtftMs;
            text.append(speed > 0
                    ? String.format(java.util.Locale.ROOT, "%.1f tok/s", speed) : "-- tok/s");
            text.append(" · 首字 ").append(ttft > 0
                    ? String.format(java.util.Locale.ROOT, "%.1fs", ttft / 1000.0) : "--");
            text.append(" · ctx ").append(LocalModel.ctx());
        }
        text.append(" · 可用 ").append(availableMemoryMb() / 1024).append("G");
        localStats.setText(text.toString());
    }

    private long availableMemoryMb() {
        try {
            android.app.ActivityManager manager = (android.app.ActivityManager)
                    host.getSystemService(android.content.Context.ACTIVITY_SERVICE);
            if (manager == null) {
                return 0;
            }
            android.app.ActivityManager.MemoryInfo info = new android.app.ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            return info.availMem / (1024 * 1024);
        } catch (Throwable error) {
            return 0;
        }
    }
    /** 剧情模式顶上那条：第几章 · 章名 —— 当前目标。 */
    private void updateTaskBar() {
        Store.Conversation c = current();
        if (c != null && tale(c)) {
            Tale tale = Tale.of(c);
            if (tale == null || tale.acts.isEmpty()) {
                taskBar.setVisibility(View.GONE);
                return;
            }
            taskBar.setVisibility(View.VISIBLE);
            StringBuilder line = new StringBuilder();
            line.append("《").append(tale.title == null || tale.title.isEmpty() ? "无题" : tale.title)
                    .append("》 · 第 ").append(tale.actIndex + 1).append("/")
                    .append(tale.acts.size()).append(" 幕 · 第 ")
                    .append(tale.beatIndex + 1).append(" 拍");
            if (tale.ended) {
                line.append(" · 已散场");
            }
            // 当前这一拍的一句话梗概，让它自己解释「现在演到哪儿」
            String nowBeat = tale.beat();
            if (nowBeat != null && !nowBeat.trim().isEmpty()) {
                String brief = nowBeat.trim();
                if (brief.length() > 46) {
                    brief = brief.substring(0, 46) + "…";
                }
                line.append(" —— ").append(brief);
            }
            taskText.setText(line.toString());
            return;
        }
        Story story = c == null || !c.story ? null : Story.of(c);
        if (story == null || story.chapters.isEmpty()) {
            taskBar.setVisibility(View.GONE);
            return;
        }
        taskBar.setVisibility(View.VISIBLE);
        String line = story.taskLine();
        String goal = story.goalLine();
        taskText.setText(goal.isEmpty() ? line : line + " —— " + goal);
    }

    /** 点任务条看整份大纲（当前章/当前拍标出来）。 */
    private void showOutline() {
        Store.Conversation c = current();
        if (c != null && tale(c)) {
            showTaleOutline(Tale.of(c));
            return;
        }
        Story story = c == null || !c.story ? null : Story.of(c);
        if (story == null) {
            return;
        }
        StringBuilder text = new StringBuilder();
        text.append("《").append(story.title == null || story.title.isEmpty() ? "无题" : story.title)
                .append("》");
        if (story.tone != null && !story.tone.isEmpty()) {
            text.append(" · ").append(story.tone);
        }
        if (story.logline != null && !story.logline.isEmpty()) {
            text.append("\n").append(story.logline);
        }
        text.append('\n');
        for (int i = 0; i < story.chapters.size(); i++) {
            Story.Chapter chapter = story.chapters.get(i);
            boolean now = (i + 1) == story.chapter;
            text.append(now ? "\n▶ 第 " : "\n第 ").append(i + 1).append(" 章 · ")
                    .append(chapter.title);
            if (!chapter.goal.isEmpty()) {
                text.append("\n   目标：").append(chapter.goal);
            }
            if (now && !chapter.summary.isEmpty()) {
                text.append("\n   ").append(chapter.summary);
            }
        }
        TextView view = new TextView(host);
        view.setText(text.toString());
        view.setTextSize(Theme.TEXT_BODY - 1);
        view.setTextColor(Theme.FG);
        view.setLineSpacing(Theme.dp(host, 3), 1f);
        ScrollView scroll = new ScrollView(host);
        scroll.addView(view);
        final Sheet[] holder = new Sheet[1];
        TextView back = new TextView(host);
        back.setText("↩ 退回本幕开头");
        back.setTextSize(Theme.TEXT_BODY);
        back.setTextColor(Theme.ERROR);
        back.setGravity(Gravity.CENTER);
        back.setPadding(0, Theme.dp(host, 14), 0, Theme.dp(host, 6));
        back.setOnClickListener(v -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            confirmRewind(story);
        });
        Theme.pressable(back);
        TextView save = new TextView(host);
        save.setText("⇪ 导出这一部剧本");
        save.setTextSize(Theme.TEXT_BODY);
        save.setTextColor(Theme.PRIMARY);
        save.setGravity(Gravity.CENTER);
        save.setPadding(0, Theme.dp(host, 14), 0, Theme.dp(host, 6));
        save.setOnClickListener(v -> {
            if (holder[0] != null) {
                holder[0].dismiss();
            }
            exportScript();
        });
        Theme.pressable(save);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(scroll);
        box.addView(save);
        box.addView(back);
        holder[0] = new Sheet.Builder(host, "故事大纲")
                .content(box)
                .only("关闭")
                .show();
    }

    /** 故事模式的「剧情查看」：五幕 + 每拍的进度，当前幕/拍标出来。 */
    private void showTaleOutline(Tale tale) {
        if (tale == null) {
            return;
        }
        StringBuilder text = new StringBuilder();
        text.append("《").append(tale.title == null || tale.title.isEmpty() ? "无题" : tale.title)
                .append("》");
        if (tale.genre != null && !tale.genre.isEmpty()) {
            text.append(" · ").append(tale.genre);
        }
        text.append("\n进度：第 ").append(tale.actIndex + 1).append("/").append(tale.acts.size())
                .append(" 幕 · 第 ").append(tale.beatIndex + 1).append(" 拍");
        if (tale.segment > 1) {
            text.append(" · 第 ").append(tale.segment).append(" 段");
        }
        if (tale.userRole != null && !tale.userRole.isEmpty()) {
            text.append("\n你扮：").append(tale.userRole);
        }
        Tale.Act act = tale.act();
        if (act != null) {
            text.append("\n\n▶ 第 ").append(tale.actIndex + 1).append(" 幕 · ").append(act.title);
            if (act.summary != null && !act.summary.isEmpty()) {
                text.append("\n").append(act.summary);
            }
            String beat = tale.beat();
            if (beat != null && !beat.isEmpty()) {
                text.append("\n\n此刻：").append(beat);
            }
        }
        if (tale.ended) {
            text.append("\n\n这出戏已经散场，可以让她续写下一段。");
        }
        TextView view = new TextView(host);
        view.setText(text.toString());
        view.setTextSize(Theme.TEXT_BODY - 1);
        view.setTextColor(Theme.FG);
        view.setLineSpacing(Theme.dp(host, 3), 1f);
        ScrollView scroll = new ScrollView(host);
        scroll.addView(view);
        TextView save = new TextView(host);
        save.setText("⇪ 导出这个故事");
        save.setTextSize(Theme.TEXT_BODY);
        save.setTextColor(Theme.PRIMARY);
        save.setGravity(Gravity.CENTER);
        save.setPadding(0, Theme.dp(host, 14), 0, Theme.dp(host, 6));
        save.setOnClickListener(v -> exportScript());
        Theme.pressable(save);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(scroll);
        box.addView(save);
        new Sheet.Builder(host, "剧情")
                .content(box)
                .only("关闭")
                .show();
    }

    /** 导出这一部剧本（剧情/故事）。 */
    void exportScript() {
        Store.Conversation c = current();
        String pack = ScriptPack.export(c);
        if (pack == null) {
            toast("导出失败，看看日志");
            return;
        }
        if ("ERR_NOT_SCRIPT".equals(pack)) {
            toast("只有剧情模式和故事模式能导出剧本");
            return;
        }
        if ("ERR_NO_SCRIPT".equals(pack)) {
            toast("这一局没有找到剧本文件");
            return;
        }
        if (host instanceof MainActivity) {
            ((MainActivity) host).saveScriptPack(pack, ScriptPack.suggestedName(c));
        }
    }

    /** 导入完成后打开这一局。 */
    void openImported(ScriptPack.Result result) {
        if (result == null || result.conversation == null) {
            toast("这个剧本包读不了");
            return;
        }
        bind(result.conversation, result.star);
        if (!result.title.isEmpty()) {
            result.conversation.title = result.title;
            Store.get().save();
        }
        render();
        toast("导入了《" + result.conversation.title + "》，可以开演了");
    }

    /** Tapping the meter strip: what the numbers mean right now. */
    private void showStats() {
        Store.Conversation conversation = current();
        CharacterCard card = card();
        if (conversation == null || card == null) {
            return;
        }
        Stats stats = Stats.of(conversation);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(stageCard(stats));
        box.addView(meter("好感", stats.affinity, "她有多喜欢你"));
        box.addView(meter("信任", stats.trust, "她敢把多少心事交给你"));
        for (Stats.Value one : stats.custom) {
            box.addView(meter(one.name, one.value, "这张卡自定义的数值"));
        }
        new Sheet.Builder(host, "和「" + card.name + "」的状态")
                .content(box)
                .message("数值只在蒸馏时缓慢变化：一次±1～3，不会跳。")
                .only("关闭")
                .show();
    }

    private View stageCard(Stats stats) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 14));
        card.setPadding(Theme.dp(host, 14), Theme.dp(host, 12),
                Theme.dp(host, 14), Theme.dp(host, 12));

        TextView stage = new TextView(host);
        stage.setText(stats.stage());
        stage.setTextSize(20f);
        stage.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        stage.setTextColor(Theme.PRIMARY);
        card.addView(stage);

        TextView track = new TextView(host);
        track.setText("陌生人 → 熟人 → 亲近 → 离不开");
        track.setTextSize(10);
        track.setTextColor(Theme.SUB);
        track.setPadding(0, Theme.dp(host, 4), 0, 0);
        card.addView(track);

        TextView next = new TextView(host);
        next.setText(stats.nextStage());
        next.setTextSize(11);
        next.setTextColor(Theme.SUB);
        next.setPadding(0, Theme.dp(host, 6), 0, 0);
        card.addView(next);
        return card;
    }

    private View meter(String name, int value, String hint) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, Theme.dp(host, 8), 0, Theme.dp(host, 8));

        LinearLayout top = new LinearLayout(host);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = new TextView(host);
        label.setText(name);
        label.setTextSize(Theme.TEXT_BODY);
        label.setTextColor(Theme.FG);
        top.addView(label, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView number = new TextView(host);
        number.setText(String.valueOf(value));
        number.setTextSize(Theme.TEXT_BODY);
        number.setTextColor(Theme.PRIMARY);
        top.addView(number);
        row.addView(top);

        LinearLayout track = new LinearLayout(host);
        track.setBackground(Theme.rounded(host, Theme.BG_LIGHT, 4));
        View fill = new View(host);
        fill.setBackground(Theme.rounded(host, Theme.PRIMARY, 4));
        track.addView(fill, new LinearLayout.LayoutParams(0, Theme.dp(host, 4),
                Math.max(0.02f, value / 100f)));
        View rest = new View(host);
        track.addView(rest, new LinearLayout.LayoutParams(0, Theme.dp(host, 4),
                1f - Math.max(0.02f, value / 100f)));
        LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Theme.dp(host, 4));
        trackLp.topMargin = Theme.dp(host, 6);
        row.addView(track, trackLp);

        TextView caption = new TextView(host);
        caption.setText(hint);
        caption.setTextSize(Theme.TEXT_SUB);
        caption.setTextColor(Theme.SUB);
        caption.setPadding(0, Theme.dp(host, 4), 0, 0);
        row.addView(caption);
        return row;
    }

    /** 有内容进来时把「舞台」亮出来：空对话时 welcome 盖着，scroller 是 GONE 的。 */
    private void ensureStage() {
        if (welcome != null) {
            welcome.setVisibility(View.GONE);
        }
        if (scroller != null) {
            scroller.setVisibility(View.VISIBLE);
        }
    }

    /** 聊天里那张 32dp 圆头像：点它看整张立绘，背景模糊压暗。 */
    /** 副角色的头像：带名字首字的圆。 */
    private View sideAvatar(String name) {
        TextView view = new TextView(host);
        view.setText(name == null || name.isEmpty() ? "旁" : name.substring(0, 1));
        view.setTextSize(14);
        view.setTextColor(Theme.FG);
        view.setGravity(Gravity.CENTER);
        view.setBackground(Theme.rounded(host, Theme.bubbleFill(Theme.AI_BUBBLE), 16));
        return view;
    }

    private View chatAvatar(final CharacterCard card) {
        View avatar = CharacterEditor.avatar(host, card, 32);
        avatar.setContentDescription("查看立绘");
        avatar.setOnClickListener(v -> CharacterEditor.showCover(host, card));
        return avatar;
    }

    private void bubble(final String role, final String text, final int index) {
        bubble(role, text, index, "");
    }

    /** speaker 非空时在气泡上方补一行名字（普通模式的副角色发言用）。 */
    private void bubble(final String role, final String text, final int index, final String speaker) {
        ensureStage();
        final boolean mine = "user".equals(role);
        final int color = Theme.FG;
        // 她的话永远有底板：流式时是这块底板，收尾后也是同一块，颜色不会跳
        final boolean plate = !mine;
        final int plateColor = Theme.bubbleFill(Theme.AI_BUBBLE);

        View content;
        boolean hasHtml = false;
        for (Object part : RichContent.parts(text)) {
            if (part instanceof RichContent.Html) {
                hasHtml = true;
                break;
            }
        }
        // 围栏没写完、或者整段就是个 <div>：也按网页渲染，别把源码画出来
        boolean htmlTale = tale(current()) && looksTaleHtml(text == null ? "" : text.trim());
        boolean rich = hasHtml || htmlTale || RichView.wants(text);
        if (rich) {
            content = richBox(text, mine, color, tale(current()));
        } else {
            TextView view = new TextView(host);
            view.setText(tale(current()) ? taleSpans(text) : RichContent.markdown(text, color, Theme.TEXT_BODY));
            view.setTextSize(Theme.TEXT_BODY);
            view.setTextColor(color);
            view.setLineSpacing(Theme.dp(host, 4), 1f);
            if (mine) {
                view.setBackground(Theme.rounded(host, Theme.bubbleFill(Theme.USER_BUBBLE), 16));
                view.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                        Theme.dp(host, 14), Theme.dp(host, 10));
            } else if (plate) {
                view.setBackground(Theme.rounded(host, plateColor, 16));
                view.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                        Theme.dp(host, 14), Theme.dp(host, 10));
            } else {
                view.setBackground(null);
                view.setPadding(Theme.dp(host, 10), Theme.dp(host, 4),
                        Theme.dp(host, 10), Theme.dp(host, 4));
            }
            view.setMaxWidth(getResources().getDisplayMetrics().widthPixels
                    - Theme.dp(host, mine ? 96 : 88));
            content = view;
        }
        if (!mine) {
            // 没有边框，用 1dp 高度差把气泡从底色上“抬”起来
            content.setElevation(Theme.dp(host, 1));
        }
        content.setOnLongClickListener(v -> {
            messageMenu(text, mine, index);
            return true;
        });

        LinearLayout row = new LinearLayout(host);
        row.setOrientation(HORIZONTAL);
        row.setGravity(mine ? Gravity.END : Gravity.TOP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 10);
        if (mine) {
            lp.leftMargin = Theme.dp(host, 48);
            lp.rightMargin = Theme.dp(host, 4);
            row.addView(content, lp);
        } else {
            lp.rightMargin = Theme.dp(host, 10);
            // 她说的每一条下面挂一排小动作：复制 / 念一遍 / 重新生成
            LinearLayout stack = new LinearLayout(host);
            stack.setOrientation(VERTICAL);
            if (speaker != null && !speaker.isEmpty()) {
                TextView who = new TextView(host);
                who.setText(speaker);
                who.setTextSize(11);
                who.setTextColor(Theme.SUB);
                who.setPadding(Theme.dp(host, 4), 0, 0, Theme.dp(host, 3));
                stack.addView(who, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            stack.addView(content, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            stack.addView(actions(text, index), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            // 她的头像：立绘裁圆，贴着每条消息左上角
            lp.rightMargin = Theme.dp(host, 48);
            LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(
                    Theme.dp(host, 32), Theme.dp(host, 32));
            avatarLp.topMargin = Theme.dp(host, 10);
            avatarLp.rightMargin = Theme.dp(host, 8);
            if (speaker != null && !speaker.isEmpty()) {
                // 副角色发言：用名字首字的圆，不和主演的立绘混在一起
                row.addView(sideAvatar(speaker), avatarLp);
            } else if (card() != null) {
                // 无角色模式没有头像，别放一个问号占位；点头像看整张立绘
                row.addView(chatAvatar(card()), avatarLp);
            }
            row.addView(stack, lp);
        }
        bubbles.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        if (hasHtml) {
            // WebView 量完高度会改写布局，滚到底要等它一次
            scroller.postDelayed(this::scrollToEnd, 450);
        }
    }

    /** 她每条消息下面那排小字：复制 / 念一遍 / 重新生成（只在最后一条上有）。 */
    private View actions(final String text, final int index) {
        LinearLayout bar = new LinearLayout(host);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, Theme.dp(host, 2), 0, 0);

        bar.addView(iconAction(R.drawable.ic_chat_copy, "复制", v -> copyText(text)));
        android.widget.ImageView play = iconAction(R.drawable.ic_chat_play, "念出这一条", v -> {
            if (playingIndex == index && Speaker.speaking()) {
                Speaker.stop();
                playingIndex = -1;
                toast("停下了");
            } else {
                Speaker.preview(text);
                playingIndex = index;
            }
            syncPlayIcons();
        });
        playButtons.put(index, play);
        bar.addView(play);
        Store.Conversation c = current();
        if (!busy && c != null && index == c.messages.size() - 1) {
            bar.addView(iconAction(R.drawable.ic_chat_refresh, "重新生成", v -> regenerate()));
        }
        return bar;
    }

    /** 只让「正在念的那一条」显示停止键，其余都是播放键。 */
    private void syncPlayIcons() {
        for (java.util.Map.Entry<Integer, android.widget.ImageView> entry : playButtons.entrySet()) {
            boolean on = Speaker.speaking() && entry.getKey() == playingIndex;
            android.widget.ImageView view = entry.getValue();
            view.setImageResource(on ? R.drawable.ic_chat_stop : R.drawable.ic_chat_play);
            view.setContentDescription(on ? "停止朗读" : "念出这一条");
        }
    }

    /** 气泡下面那排图标：白圆底 + 蓝图标，统一个头、统一间距。 */
    private android.widget.ImageView iconAction(int icon, String name, View.OnClickListener click) {
        android.widget.ImageView view = new android.widget.ImageView(host);
        view.setImageResource(icon);
        view.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        view.setContentDescription(name);
        // 白圆底，图标本身涂成蓝色
        android.graphics.drawable.GradientDrawable circle =
                new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(0xFFFFFFFF);
        view.setBackground(circle);
        view.setColorFilter(Theme.PRIMARY);
        int size = Theme.dp(host, 22);
        view.setPadding(Theme.dp(host, 4), Theme.dp(host, 4),
                Theme.dp(host, 4), Theme.dp(host, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.rightMargin = Theme.dp(host, 14);
        lp.topMargin = Theme.dp(host, 1);
        view.setLayoutParams(lp);
        Theme.pressable(view);
        view.setOnClickListener(click);
        return view;
    }
    /** 一条消息里既可能有文字，也可能有要跑的 HTML：竖着排，WebView 按内容高度撑开。 */
    private View richBox(String text, boolean mine, int color, boolean tale) {
        color = Theme.FG;
        int screen = getResources().getDisplayMetrics().widthPixels;
        int width = Math.min((int) (screen * 0.86f), screen - Theme.dp(host, mine ? 64 : 104));

        LinearLayout box = new LinearLayout(host);
        box.setOrientation(VERTICAL);
        if (mine) {
            box.setBackground(Theme.rounded(host, Theme.bubbleFill(Theme.USER_BUBBLE), 16));
            box.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                    Theme.dp(host, 14), Theme.dp(host, 10));
        } else {
            box.setBackground(Theme.rounded(host, Theme.bubbleFill(Theme.AI_BUBBLE), 16));
            box.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                    Theme.dp(host, 14), Theme.dp(host, 10));
        }
        // 富内容统一交给 RichView：它自己决定高度，父容器只给宽度
        RichView rich = new RichView(host, text, width, tale);
        box.addView(rich, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return box;
    }

    /** 她一轮里让几个人说话：每段以「【名字】」开头，没有标记的算主演。 */
    private static final java.util.regex.Pattern SPEAK =
            java.util.regex.Pattern.compile("(?m)^【([^】]{1,12})】[ \\t]*");

    private static java.util.List<Store.Msg> splitSpeakers(String text, Story story) {
        java.util.List<Store.Msg> parts = new ArrayList<>();
        java.util.regex.Matcher matcher = SPEAK.matcher(text);
        int cursor = 0;
        String speaker = "";
        while (matcher.find()) {
            String body = text.substring(cursor, matcher.start()).trim();
            if (!body.isEmpty()) {
                parts.add(new Store.Msg("assistant", body, 0, speaker));
            }
            speaker = knownSpeaker(story, matcher.group(1));
            cursor = matcher.end();
        }
        String tail = text.substring(cursor).trim();
        if (!tail.isEmpty()) {
            // 她也可能写成「周启正：……」这行，同样算换人
            String[] lines = tail.split("\n");
            StringBuilder buffer = new StringBuilder();
            String current = speaker;
            for (String line : lines) {
                int colon = line.indexOf('：') >= 0 ? line.indexOf('：') : line.indexOf(':');
                String head = colon > 0 ? line.substring(0, colon).trim() : "";
                String who = head.isEmpty() ? "" : knownSpeaker(story, head);
                if (!who.isEmpty() && isCastName(story, who)) {
                    String pending = buffer.toString().trim();
                    if (!pending.isEmpty()) {
                        parts.add(new Store.Msg("assistant", pending, 0, current));
                    }
                    buffer.setLength(0);
                    current = who;
                    buffer.append(line.substring(colon + 1).trim());
                } else {
                    if (buffer.length() > 0) {
                        buffer.append('\n');
                    }
                    buffer.append(line);
                }
            }
            String pending = buffer.toString().trim();
            if (!pending.isEmpty()) {
                parts.add(new Store.Msg("assistant", pending, 0, current));
            }
        }
        if (parts.size() > 1) {
            // 合并相邻同一个人、或没名字的短段，避免碎成一条条
            java.util.List<Store.Msg> merged = new ArrayList<>();
            for (Store.Msg one : parts) {
                Store.Msg last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
                if (last != null && last.speaker != null && last.speaker.equals(one.speaker)) {
                    last.content = last.content + "\n\n" + one.content;
                } else {
                    merged.add(one);
                }
            }
            parts = merged;
        }
        if (parts.isEmpty()) {
            parts.add(new Store.Msg("assistant", text, 0, ""));
        }
        return parts;
    }

    /**
     * 普通模式的多人对白：把「【名字】……」切成几条，每段记住是谁说的。
     *
     * <p>只在名字确实在副角色名单里时才切——模型偶尔会用【】写别的东西，
     * 那不该被当成换人。整段没有名单里的名字时退回一条。</p>
     */
    private static java.util.List<Store.Msg> splitSideSpeakers(String text, java.util.Set<String> names) {
        java.util.List<Store.Msg> parts = new ArrayList<Store.Msg>();
        if (text == null || text.trim().isEmpty() || names == null || names.isEmpty()) {
            return parts;
        }
        String[] lines = text.split("\n");
        StringBuilder buffer = new StringBuilder();
        String current = "";
        for (String line : lines) {
            String who = "";
            String rest = line;
            java.util.regex.Matcher matcher = SPEAK.matcher(line);
            if (matcher.find() && names.contains(matcher.group(1).trim())) {
                who = matcher.group(1).trim();
                rest = line.substring(matcher.end());
            } else {
                int colon = line.indexOf('：') >= 0 ? line.indexOf('：') : line.indexOf(':');
                if (colon > 0 && colon <= 12) {
                    String head = line.substring(0, colon).trim();
                    if (names.contains(head)) {
                        who = head;
                        rest = line.substring(colon + 1).trim();
                    }
                }
            }
            if (!who.isEmpty()) {
                String pending = buffer.toString().trim();
                if (!pending.isEmpty()) {
                    parts.add(new Store.Msg("assistant", pending, 0, current));
                }
                buffer.setLength(0);
                current = who;
                buffer.append(rest);
            } else {
                if (buffer.length() > 0) {
                    buffer.append('\n');
                }
                buffer.append(line);
            }
        }
        String pending = buffer.toString().trim();
        if (!pending.isEmpty()) {
            parts.add(new Store.Msg("assistant", pending, 0, current));
        }
        boolean anyNamed = false;
        for (Store.Msg part : parts) {
            if (part.speaker != null && !part.speaker.isEmpty()) {
                anyNamed = true;
                break;
            }
        }
        if (!anyNamed) {
            parts.clear();
            parts.add(new Store.Msg("assistant", text.trim(), 0, ""));
        }
        return parts;
    }

    private static boolean isCastName(Story story, String name) {
        if (story == null || story.cast == null || name == null) {
            return false;
        }
        for (Story.Cast member : story.cast) {
            if (member != null && name.equals(member.name)) {
                return true;
            }
        }
        return false;
    }

    private static String knownSpeaker(Story story, String raw) {
        if (raw == null) {
            return "";
        }
        String name = raw.trim();
        if (story != null && story.cast != null) {
            for (Story.Cast member : story.cast) {
                if (member != null && name.equals(member.name)) {
                    return name;
                }
            }
        }
        return name.isEmpty() || name.length() > 12 ? "" : name;
    }

    /** 看起来像一段网页（她有时直接甩 <div>，有时围栏都没写完）。 */
    private static boolean looksTaleHtml(String text) {
        return text.startsWith("```html") || text.startsWith("<div") || text.startsWith("<span")
                || text.startsWith("<style") || text.startsWith("<p>") || text.startsWith("<html");
    }

    /** 离底部的距离（px）。用容差判断"算不算在底部"，程序自己滚一下不会被当成用户翻走了。 */
    private int distanceFromBottom() {
        int visible = scroller.getHeight() - scroller.getPaddingTop() - scroller.getPaddingBottom();
        return Math.max(0, bubbles.getHeight() - scroller.getScrollY() - visible);
    }

    /** 一帧最多滚一次；用户不在底部时干脆不滚。 */
    private void scrollToEnd() {
        if (!stickBottom) {
            updateJump();
            return;
        }
        if (scrollQueued) {
            return;
        }
        scrollQueued = true;
        scroller.postOnAnimation(() -> {
            scrollQueued = false;
            if (stickBottom) {
                jumpToEnd();
            }
        });
    }

    /** 新消息进来（自己发的 / 她刚答完）：无条件跟到底。 */
    private void scrollToEndForce() {
        stickBottom = true;
        scrollToEnd();
    }

    /**
     * 立刻贴到底部。
     *
     * <p>这里只负责"现在滚一下"，<b>不代表一定滚到位</b>：内容刚重建、还没走完布局时，
     * 拿到的是旧高度，滚到的"底部"其实是重建前的位置——正好停在用户自己那句话上。
     * 真正的兜底在 {@code bubbles} 的布局监听里：布局一变高、且我们还想贴底，就再滚一次。</p>
     *
     * <p>不能再用 {@code fullScroll(View.FOCUS_DOWN)}：它内部会把焦点交给最底部的可聚焦控件。
     * 键盘一弹出，可见高度变化触发布局监听 → 这里滚一下 → 顺手把输入框的焦点抢走，
     * 表现就是"点一下输入框，键盘出来了却打不了字，要再点一下"。所以自己算位置滚，
     * 全程不碰焦点。</p>
     */
    private void jumpToEnd() {
        int visible = scroller.getHeight() - scroller.getPaddingTop() - scroller.getPaddingBottom();
        int target = Math.max(0, bubbles.getHeight() - visible);
        if (scroller.getScrollY() != target) {
            selfScroll = true;
            try {
                scroller.scrollTo(0, target);
            } finally {
                selfScroll = false;
            }
        }
        scroller.post(this::updateJump);
    }

    private void updateJump() {
        if (jump == null) {
            return;
        }
        jump.setVisibility(scroller.canScrollVertically(1) ? View.VISIBLE : View.GONE);
    }

    /** 跳转按钮贴在输入区上面，跟着它一起动。 */
    private void positionJump() {
        if (jump == null || composerBar == null) {
            return;
        }
        android.view.ViewGroup.LayoutParams params = jump.getLayoutParams();
        if (!(params instanceof FrameLayout.LayoutParams)) {
            return;
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) params;
        int bottom = composerBar.getHeight() + Theme.dp(host, 12);
        if (lp.bottomMargin != bottom) {
            lp.bottomMargin = bottom;
            jump.setLayoutParams(lp);
        }
    }

    // ---------------------------------------------------------------- 发送

    /** Bridge entry: put the text in the box and send it like a tap would. */
    void sendText(String text) {
        input.setText(text == null ? "" : text);
        sendCurrent();
    }

    void sendCurrent() {
        String text = input.getText().toString().trim();
        if (text.isEmpty() || busy) {
            return;
        }
        if (editIndex >= 0) {
            submitEdit(text);
            return;
        }
        Store store = Store.get();
        Store.Conversation c = current();
        if (card() == null && (c == null || (!bare(c) && !c.story))) {
            toast("先点右上角的 ＋ 选一张角色卡");
            return;
        }
        if (c == null) {
            store.newConversation();
            c = current();
        }
        if (c == null) {
            return;
        }
        input.setText("");
        // 用户开口了：取消待发的沉默推进，也允许下一次沉默再推一次
        cancelIdle();
        idleDone = false;
        // 剧情模式：他要是以【人物名】开头，这句就是替那个人物说的
        String asWho = "";
        String said = text;
        if (c.story) {
            Story script = Story.of(c);
            if (script != null && script.playerCast) {
                java.util.regex.Matcher matcher = java.util.regex.Pattern
                        .compile("^【([^】]{1,12})】\\s*").matcher(text);
                if (matcher.find()) {
                    String who = knownSpeaker(script, matcher.group(1));
                    if (!who.isEmpty()) {
                        asWho = who;
                        said = text.substring(matcher.end()).trim();
                    }
                }
            }
        }
        c.choices.clear();
        store.add("user", said, 0, asWho);
        freezeWorld();
        bubble("user", asWho.isEmpty() ? said : "【" + asWho + "】" + said,
                c.messages.size() - 1);
        welcome.setVisibility(View.GONE);
        scroller.setVisibility(View.VISIBLE);
        scrollToEndForce();
        stream(c);
    }

    /**
     * 记忆卡挂在最新一问的正文里，不进 system。
     *
     * <p>system 是每轮都一样的前缀，把它冻住既省时间又省 token；一句“已知：…”
     * 只对这个问题成立，塞进 system 就等于把旧事实焊进了每一轮。
     */
    private static void attachRecall(List<Store.Msg> wire, String recall) {
        if (recall == null || recall.isEmpty()) {
            return;
        }
        for (int i = wire.size() - 1; i >= 0; i--) {
            Store.Msg message = wire.get(i);
            if ("user".equals(message.role)) {
                wire.set(i, new Store.Msg("user", recall + "\n\n" + message.content,
                        message.elapsedMs));
                return;
            }
        }
    }

    /** One request in flight: the answer to the last question, or a re-take of it. */
    private void stream(final Store.Conversation c) {
        stream(c, null);
    }

    /** kickoff 只在开演那一轮用：临时塞一条 user 指令，不落盘。 */
    private void stream(final Store.Conversation c, final String kickoff) {
        beginLive();
        List<Store.Msg> wire = new ArrayList<>();
        // Local 4B prefills at ~25 tok/s, so a long window costs more than it is worth.
        int window = Backend.local() ? 8 : 24;
        int from = Math.max(0, c.messages.size() - window);
        for (int i = from; i < c.messages.size(); i++) {
            Store.Msg message = c.messages.get(i);
            if (message.speaker != null && !message.speaker.isEmpty()) {
                // 一轮里几个剧中人都说过话：带上说话人，模型才分得清谁说过什么
                wire.add(new Store.Msg(message.role,
                        "【" + message.speaker + "】" + message.content,
                        message.elapsedMs));
            } else {
                wire.add(message);
            }
        }
        if (kickoff != null && !kickoff.isEmpty()) {
            wire.add(new Store.Msg("user", kickoff));
        }
        attachRecall(wire, MemoryPrompt.turnCard(c));

        setBusyUi(true);
        final long started = System.currentTimeMillis();
        final int token = ++requestToken;
        // 朗读游标：已经交给朗读引擎的字符位置，delta 是累计全文，只念新增的那一段
        final int[] spoken = {0};
        Speaker.stop();
        CharacterCard card = card();
        final Story story = c.story ? Story.of(c) : null;
        final Tale script = (story == null && tale(c)) ? Tale.of(c) : null;
        final boolean tale = story == null && tale(c);
        // 无角色模式：不塞任何设定，模型的自我认知交给它自己
        String system = bare(c) ? ""
                : (story == null ? "" : story.block())
                + (script != null ? script.block(card) : "")
                + (card == null ? "" : CardPrompt.of(card, PlayerRole.callName(c),
                        !(c.story || tale), story != null))
                + PlayerRole.block(c)
                + (c.story ? "" : Lore.of(c).block())
                + (tale ? "" : Stats.of(c).block()) + MemoryLoop.block(c)
                + ((!c.story && !tale && !bare(c)) ? Side.block(c) : "");
        if (story != null) {
            // 由模型自己决定给不给：只在玩家真的站在岔口时才给
            system = system + "\n【做选择题（可选）】只有当玩家此刻真的站在一个岔口、给出两三个选项能帮他往前走时，"
                    + "才在这一轮回复的最后另起一行写「" + Choices.MARK + "」，"
                    + "后面跟 2 到 3 个他能做的事，用「｜」分隔，每个不超过 18 字，彼此不同、都能推进本章目标。"
                    + "其余大多数轮次不要写这一行——尤其是他刚做了明确决定、或正在自由对话的时候。"
                    + "这一行只给程序看，正文里不要提。标记不能省，格式必须是这样：\n"
                    + Choices.MARK + "写班级登记｜问她没伞怎么办｜先接伞再说";
        }
        String extra = PromptStore.get(bare(c) ? PromptStore.EXTRA_BARE
                : story != null ? PromptStore.EXTRA_STORY
                : tale ? PromptStore.EXTRA_TALE : PromptStore.EXTRA_NORMAL);
        if (extra != null) {
            system = system + "\n" + extra;
        }
        system = system + "\n对话和场景描述的总字数控制在500字以内；CSS/HTML 等代码不计入这个限制，必须完整输出，不要截断。";
        int budget = story != null ? 2000 : (tale ? 1100 : (card == null ? 800 : 220));
        // 剧情/故事模式只走云端：本地模型撑不起导演和长篇
        ChatClient out = (story != null || tale) ? cloudClient : client;
        rememberSent(c.id, system);
        out.send(wire, system, budget, new ChatClient.Stream() {
            @Override
            public void onDelta(String value) {
                if (token != requestToken || live == null) {
                    return;
                }
                live.setTextColor(Theme.FG);
                live.setText(tale ? taleSpans(stripTaleMarks(value))
                        : (story != null ? Choices.stripForDisplay(value) : value));
                scrollToEnd();
                if (!tale) {
                    speakNew(value, spoken);
                }
            }

            @Override
            public void onDone(String full, double rate) {
                if (token != requestToken) {
                    return;
                }
                setBusyUi(false);
                String answer = full == null ? "" : full.trim();
                if (tale) {
                    // 她在戏里定下（或改了）怎么称呼你：收走那一行，写进这一局
                    String learned = AddressMark.pick(answer);
                    if (!learned.isEmpty() && !learned.equals(c.address)) {
                        c.address = learned;
                        Store.get().save();
                    }
                    answer = AddressMark.strip(answer).trim();
                }
                if (answer.isEmpty()) {
                    answer = "（她没有说话）";
                }
                if (story != null) {
                    // 剧情模式：把末尾的「[[选项]]…」剥出来，正文照常显示
                    Choices picked = Choices.parse(answer);
                    answer = picked.text;
                    c.choices.clear();
                    c.choices.addAll(picked.options);
                }
                if (liveRow != null) {
                    bubbles.removeView(liveRow);
                }
                live = null;
                liveRow = null;
                if (tale) {
                    boolean moveOn = full != null && full.contains(TALE_NEXT);
                    answer = stripTaleMarks(answer).trim();
                    addTaleParts(splitTale(answer), 0, started);
                    if (script != null) {
                        String beforeBeat = script.beat();
                        int beforeAct = script.actIndex;
                        script.beatRounds++;
                        if (moveOn) {
                            // 她自己说这一拍演完了：翻页
                            script.advance();
                        } else if (script.beatRounds >= TALE_MAX_ROUNDS) {
                            // 到顶还没翻页：强推一格，但下一轮要先把这一拍收尾
                            script.advance();
                            script.settle = true;
                        }
                        script.drift = onTrack(beforeBeat, answer) ? 0 : script.drift + 1;
                        if (script.actIndex != beforeAct) {
                            // 换幕了：把上一幕实际发生的事压成一句，带去下一幕
                            script.carry = carryOf(c);
                            script.drift = 0;
                        }
                        script.save(c.id);
                        if (script.ended) {
                            showCurtain(script);
                        } else {
                            scheduleIdle(c);
                        }
                    }
                } else {
                    Speaker.flush(stripSpeakerMarks(
                            answer.substring(Math.min(spoken[0], answer.length()))));
                    long elapsed = System.currentTimeMillis() - started;
                    // 普通模式：副角色可以单独开口，按「【名字】」拆成几条落盘
                    String cleaned = stripStarMarks(answer, card);
                    java.util.List<Store.Msg> parts = null;
                    if (!bare(c) && Side.of(c) != null) {
                        java.util.Set<String> names = Side.names(c);
                        if (!names.isEmpty()) {
                            parts = splitSideSpeakers(cleaned, names);
                        }
                    }
                    if (parts != null && !parts.isEmpty()) {
                        for (int i = 0; i < parts.size(); i++) {
                            Store.Msg part = parts.get(i);
                            Store.get().add("assistant", part.content,
                                    i == parts.size() - 1 ? elapsed : 0, part.speaker);
                        }
                    } else {
                        Store.get().add("assistant", answer, elapsed);
                    }
                    render();
                    // 主演没让配角开口时，单独问一次「该不该有人接一句」
                    boolean named = false;
                    if (parts != null) {
                        for (Store.Msg part : parts) {
                            if (part.speaker != null && !part.speaker.isEmpty()) {
                                named = true;
                                break;
                            }
                        }
                    }
                    if (!named) {
                        SideTalk.maybe(c, answer, msg -> host.runOnUiThread(() -> {
                            if (msg == null) {
                                return;
                            }
                            Store.Conversation now = Store.get().current();
                            if (now == null || c.id == null || !c.id.equals(now.id)) {
                                return;
                            }
                            Store.get().add("assistant", msg.content, 0, msg.speaker);
                            render();
                        }));
                    }
                }
                Proactive.schedule();
                MemoryLoop.maybeDistill(c.id,
                        () -> host.runOnUiThread(() -> refreshStatus(card())));
            }

            @Override
            public void onError(String message) {
                if (token != requestToken) {
                    return;
                }
                setBusyUi(false);
                Speaker.stop();
                liveRow = null;
                if (live != null) {
                    live.setTextColor(Theme.ERROR);
                    live.setText(message);
                }
                live = null;
            }
        });
    }

    /**
     * 故事模式的分色：引号里是台词（正文色），引号外是旁白（次级色、小半号）。
     */
    /** 一轮最多在这拍里演几轮，超过就强推（强推时下一轮先收尾）。 */
    private static final int TALE_MAX_ROUNDS = 6;

    /** 粗判这一轮有没有碰到当前拍的内容：两字片段命中两个就算在轨道上。 */
    private static boolean onTrack(String beat, String reply) {
        if (reply == null || reply.trim().isEmpty() || beat == null || beat.isEmpty()) {
            return true;
        }
        java.util.Set<String> grams = new java.util.HashSet<>();
        for (int i = 0; i + 1 < beat.length(); i++) {
            if (isHanChar(beat.charAt(i)) && isHanChar(beat.charAt(i + 1))) {
                grams.add(beat.substring(i, i + 2));
            }
        }
        int hits = 0;
        for (String gram : grams) {
            if (reply.contains(gram)) {
                hits++;
                if (hits >= 2) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isHanChar(char ch) {
        return ch >= 0x4E00 && ch <= 0x9FFF;
    }

    /** 上一幕最后几句，各截 40 字，拼成一句「实际发生了什么」。 */
    private static String carryOf(Store.Conversation c) {
        StringBuilder out = new StringBuilder();
        int taken = 0;
        for (int i = c.messages.size() - 1; i >= 0 && taken < 3; i--) {
            Store.Msg msg = c.messages.get(i);
            if (!"assistant".equals(msg.role) || msg.content == null) {
                continue;
            }
            String line = msg.content.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.length() > 40) {
                line = line.substring(0, 40) + "…";
            }
            if (out.length() > 0) {
                out.insert(0, " / ");
            }
            out.insert(0, line);
            taken++;
        }
        return out.toString();
    }
    private CharSequence taleSpans(String rawText) {
        // 她在故事里偶尔会用 markdown 记号，气泡里不渲染，直接去掉
        String text = rawText == null ? "" : rawText.replace("**", "").replace("__", "")
                .replace("##", "").replace("`", "");
        android.text.SpannableString span = new android.text.SpannableString(text);
        // 她如果压根没用引号、改用 （）包动作（跟用户学坏了），就反过来判：
        // 括号里是旁白，括号外才是人物开口
        if (!hasTaleQuote(text) && text.indexOf('（') >= 0) {
            int start = 0;
            boolean inside = false;
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (ch == '（' && !inside) {
                    if (i > start) {
                        styleTale(span, start, i, true);
                    }
                    start = i;
                    inside = true;
                } else if (ch == '）' && inside) {
                    styleTale(span, start, i + 1, false);
                    start = i + 1;
                    inside = false;
                }
            }
            if (start < text.length()) {
                styleTale(span, start, text.length(), !inside);
            }
            return span;
        }
        int start = 0;
        boolean quote = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            boolean open = ch == '「' || ch == '『' || ch == '“' || ch == '‘';
            boolean close = ch == '」' || ch == '』' || ch == '”' || ch == '’';
            if (open && !quote) {
                if (i > start) {
                    styleTale(span, start, i, false);
                }
                start = i;
                quote = true;
            } else if (close && quote) {
                styleTale(span, start, i + 1, true);
                start = i + 1;
                quote = false;
            }
        }
        if (start < text.length()) {
            styleTale(span, start, text.length(), quote);
        }
        return span;
    }

    private static boolean hasTaleQuote(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '「' || ch == '『' || ch == '“' || ch == '‘'
                    || ch == '」' || ch == '』' || ch == '”' || ch == '’') {
                return true;
            }
        }
        return false;
    }

    private void styleTale(android.text.SpannableString span, int start, int end, boolean dialogue) {
        if (start >= end) {
            return;
        }
        span.setSpan(new android.text.style.ForegroundColorSpan(dialogue ? Theme.FG : Theme.SUB),
                start, end, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!dialogue) {
            span.setSpan(new android.text.style.RelativeSizeSpan(0.96f),
                    start, end, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
    /** 故事模式的说书人约束。分隔线是客户端约定，模型只管写 `---`。 */
    private static final String TALE_PROMPT = "\n【故事模式 · 你在讲故事】\n"
            + "你就是这个角色本人在讲，不是旁白。用第一人称「我」讲你自己经历的事，"
            + "例如「我那天夜里在加油站躲雨」。\n"
            + "- 讲别人的事，用名字或第三人称，例如「老周那时候还在跑末班车」。\n"
            + "- 「你」只用来称呼正在听你说话的这个人，例如「你说，我那时候是不是傻」。\n"
            + "- 同一段里不要把「我」「你」「他」混着指同一个人；一段只用一个视角。\n"
            + "- 默认分 2–3 条发过来，每条之间单独放一行 `---`，客户端会把它们变成几条分开的消息。\n"
            + "- 每条像一条微信，三五句话就够，别写成一大段。\n"
            + "- 到自然的停顿就停，别一次把一章讲完，也别每段都写满。\n"
            + "- 对方插话（「然后呢」「真的假的」「老李后来呢」）时，先接住这句话，再顺着往下讲。\n"
            + "- 格式就像这样（三行——、两条消息）：\n"
            + "  我那天到站时没下车。\n"
            + "  ---\n"
            + "  后排那个人站起来了，手里攥着一张湿透的票。\n"
            + "- 不要问「你想听什么」，不要解释你在讲故事，不要写「旁白」这样的说明。\n"
            + "- 保留这个角色本来的语气和口头禅。\n"
            + "记住：这一次说 2–3 条，每条 60–120 字，总共 200 字左右；每条之间放一行 `---`。\n";

    private static java.util.regex.Pattern taleSplit() {
        return java.util.regex.Pattern.compile("(?m)^\\s*[-—]{3,}\\s*$");
    }

    /** 流式显示时先把分隔线吃掉，免得聊天里闪出一串减号。 */
    /** 沉默推进：她只往前演一拍，之后不再打扰，直到用户再开口。 */
    private static final String IDLE_KICKOFF =
            "（他没有接话。你按自己的节奏往下演一小段，别问他、也别提醒他说话。）";
    private static final long IDLE_MS = 90_000L;

    private void cancelIdle() {
        if (idleAdvance != null) {
            bubbles.removeCallbacks(idleAdvance);
            idleAdvance = null;
        }
    }

    private void scheduleIdle(final Store.Conversation conversation) {
        cancelIdle();
        if (conversation == null || !tale(conversation) || idleDone) {
            return;
        }
        idleAdvance = () -> {
            idleAdvance = null;
            if (busy || idleDone || !MainActivity.visible) {
                return;
            }
            Store.Conversation now = current();
            if (now == null || !now.id.equals(conversation.id) || now.messages.isEmpty()) {
                return;
            }
            if (!"assistant".equals(now.messages.get(now.messages.size() - 1).role)) {
                return;
            }
            Tale script = Tale.of(now);
            if (script == null || script.ended) {
                return;
            }
            idleDone = true;
            stream(now, IDLE_KICKOFF);
        };
        bubbles.postDelayed(idleAdvance, IDLE_MS);
    }
    private static final String TALE_NEXT = "[[换拍]]";

    private static String stripTaleMarks(String text) {
        String clean = taleSplit().matcher(text).replaceAll("");
        return clean.replace(TALE_NEXT, "").replaceAll("(?m)^\\s*$\\n", "");
    }

    /** 把一整段按句号切成两三块，只是节奏，不改内容。 */
    private static java.util.List<String> chunk(String text) {
        java.util.List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            current.append(ch);
            boolean end = ch == '。' || ch == '！' || ch == '？' || ch == '…' || ch == '\n';
            if (end && current.length() > 60 && out.size() < 2) {
                out.add(current.toString().trim());
                current.setLength(0);
            }
        }
        if (current.length() > 0) {
            out.add(current.toString().trim());
        }
        if (out.isEmpty()) {
            out.add(text);
        }
        return out;
    }
    private static String[] splitTale(String text) {
        java.util.List<String> blocks = new ArrayList<>();
        // 先把 ```…``` 整块圈出来：里面的空行、`---` 都不算分隔，否则一段 HTML 会被切成好几条
        StringBuilder current = new StringBuilder();
        boolean inFence = false;
        for (String line : text.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inFence = !inFence;
                current.append(line).append('\n');
                continue;
            }
            if (!inFence && taleSplit().matcher(line).matches()) {
                blocks.add(current.toString());
                current.setLength(0);
                continue;
            }
            current.append(line).append('\n');
        }
        blocks.add(current.toString());

        java.util.List<String> kept = new ArrayList<>();
        for (String block : blocks) {
            String one = block.trim();
            if (one.isEmpty()) {
                continue;
            }
            // 模型没按约定写分隔线时，退一步按空行拆——但带代码块的不拆
            if (!one.contains("```") && one.contains("\n\n")) {
                for (String piece : one.split("\\n\\s*\\n")) {
                    String part = piece.trim();
                    if (!part.isEmpty()) {
                        kept.add(part);
                    }
                }
            } else {
                kept.add(one);
            }
        }
        if (kept.isEmpty()) {
            return new String[]{"（她想了想，没往下说）"};
        }
        return kept.toArray(new String[0]);
    }

    /** 一条一条吐出来，中间隔一会儿，像人在打字。 */
    private void addTaleParts(final String[] parts, final int index, final long started) {
        if (index >= parts.length) {
            return;
        }
        Store.get().add("assistant", parts[index], index == 0 ? System.currentTimeMillis() - started : 0);
        if (Speaker.enabled()) {
            Speaker.say(parts[index]);
        }
        // 逐条追加，不整页重建——否则每来一条都会闪一下
        Store.Conversation now = Store.get().current();
        bubble("assistant", parts[index], now == null ? -1 : now.messages.size() - 1);
        scrollToEnd();
        if (index + 1 < parts.length) {
            bubbles.postDelayed(() -> addTaleParts(parts, index + 1, started), 800);
        } else {
            MemoryLoop.maybeDistill(Store.get().current().id,
                    () -> host.runOnUiThread(() -> refreshStatus(card())));
        }
    }
    /** Her answer arrives in a throwaway line first, so stopping can take it back. */
    private void beginLive() {
        ensureStage();
        live = new TextView(host);
        live.setText("…");
        live.setTextSize(Theme.TEXT_BODY);
        live.setTextColor(Theme.FG);
        live.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        // 和落盘那条同一个底色：固定色或 92% 磨砂，不再跟随背景图开关
        int livePlate = Theme.bubbleFill(Theme.AI_BUBBLE);
        live.setBackground(Theme.rounded(host, livePlate, 16));
        live.setElevation(Theme.dp(host, 1));
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 10);
        lp.rightMargin = Theme.dp(host, 48);
        LinearLayout.LayoutParams avatarLp = new LinearLayout.LayoutParams(
                Theme.dp(host, 32), Theme.dp(host, 32));
        avatarLp.topMargin = Theme.dp(host, 10);
        avatarLp.rightMargin = Theme.dp(host, 8);
        if (card() != null) {
            row.addView(chatAvatar(card()), avatarLp);
        }
        row.addView(live, lp);
        liveRow = row;
        bubbles.addView(row);
        scrollToEndForce();
    }

    /** 生成中发送钮变「■」：点一下就是停止。 */
    private void setBusyUi(boolean on) {
        busy = on;
        if (sendBtn == null) {
            return;
        }
        sendBtn.setText(on ? "■" : "↑");
        sendBtn.setTextSize(on ? 12f : 18f);
        sendBtn.setBackground(Theme.rounded(host, on ? Theme.ERROR : Theme.PRIMARY, 22));
    }

    /** 只把「新说完的那几句」送进朗读队列，半句话留着等下一次 delta。 */
    private void speakNew(String full, int[] spoken) {
        if (full == null || !Speaker.enabled()) {
            return;
        }
        int end = Speaker.lastSentenceEnd(full);
        if (end <= spoken[0]) {
            return;
        }
        String fresh = full.substring(spoken[0], Math.min(end, full.length()));
        spoken[0] = Math.min(end, full.length());
        for (String sentence : Speaker.split(fresh)) {
            Speaker.say(stripSpeakerMarks(sentence));
        }
    }

    /** 朗读时不要把「【名字】」念出来（普通模式的副角色发言会带这层标签）。 */
    private static String stripSpeakerMarks(String text) {
        return text == null ? "" : text.replaceAll("【[^】]{1,12}】", "");
    }

    /** 主演不需要标注：模型如果给主演也加了「【名字】」，先摘掉再拆。 */
    private static String stripStarMarks(String text, CharacterCard card) {
        if (text == null) {
            return "";
        }
        String star = card == null || card.name == null ? "" : card.name.trim();
        if (star.isEmpty()) {
            return text;
        }
        return text.replaceAll("(?m)^【" + java.util.regex.Pattern.quote(star) + "】[ \\t]*", "");
    }
    private void stopStreaming() {
        if (!busy) {
            return;
        }
        client.cancel();
        cloudClient.cancel();
        requestToken++;
        Speaker.stop();
        setBusyUi(false);
        String partial = live == null ? ""
                : ChatClient.display(String.valueOf(live.getText())).trim();
        if (partial.isEmpty() || "…".equals(partial)) {
            if (liveRow != null) {
                bubbles.removeView(liveRow);
            }
            liveRow = null;
            live = null;
            toast("已停止");
            return;
        }
        Store.get().add("assistant", partial, 0);
        liveRow = null;
        live = null;
        render();
        Proactive.schedule();
        toast("已停止，写出来的那些留下了");
    }

    // ---------------------------------------------------------------- 改 / 重答

    private static int lastUserIndex(Store.Conversation c) {
        for (int i = c.messages.size() - 1; i >= 0; i--) {
            if ("user".equals(c.messages.get(i).role)) {
                return i;
            }
        }
        return -1;
    }

    private void messageMenu(final String text, boolean mine, final int index) {
        final Store.Conversation c = current();
        if (c == null) {
            return;
        }
        int lastUser = lastUserIndex(c);
        boolean last = index == c.messages.size() - 1;
        boolean canRetry = !busy && last && lastUser >= 0 && (!mine || index == lastUser);
        boolean canEdit = mine && !busy && index == lastUser;

        LinearLayout list = new LinearLayout(host);
        list.setOrientation(VERTICAL);
        final Sheet[] sheet = new Sheet[1];

        TextView copy = menuRow("复制", Theme.FG);
        copy.setOnClickListener(v -> {
            sheet[0].dismiss();
            copyText(text);
        });
        list.addView(copy);

        if (canRetry) {
            TextView retry = menuRow(mine ? "让她回答" : "重新回答", Theme.PRIMARY);
            retry.setOnClickListener(v -> {
                sheet[0].dismiss();
                regenerate();
            });
            list.addView(retry);
        }
        if (canEdit) {
            TextView edit = menuRow("修改这一问", Theme.PRIMARY);
            edit.setOnClickListener(v -> {
                sheet[0].dismiss();
                beginEdit(index);
            });
            list.addView(edit);
        }
        sheet[0] = new Sheet.Builder(host, "这一条").content(list).only("取消").show();
    }

    private TextView menuRow(String text, int color) {
        TextView row = new TextView(host);
        row.setText(text);
        row.setTextSize(15);
        row.setTextColor(color);
        row.setPadding(Theme.dp(host, 6), Theme.dp(host, 12),
                Theme.dp(host, 6), Theme.dp(host, 12));
        Theme.pressable(row);
        return row;
    }

    private void copyText(String text) {
        android.content.ClipboardManager clip = (android.content.ClipboardManager)
                host.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        if (clip != null) {
            clip.setPrimaryClip(android.content.ClipData.newPlainText("reply", text));
            toast("已复制");
        }
    }

    private void beginEdit(int index) {
        Store.Conversation c = current();
        if (c == null || index < 0 || index >= c.messages.size()) {
            return;
        }
        editIndex = index;
        input.setText(c.messages.get(index).content);
        input.setSelection(input.getText().length());
        editBar.setVisibility(View.VISIBLE);
        input.requestFocus();
        showKeyboard();
        scrollToEnd();
    }

    private void cancelEdit() {
        editIndex = -1;
        if (editBar != null) {
            editBar.setVisibility(View.GONE);
        }
    }

    /** 「取消」：连输入框里那句旧问题一起收回去。 */
    private void endEdit() {
        cancelEdit();
        input.setText("");
    }

    private void submitEdit(String text) {
        Store.Conversation c = current();
        int index = editIndex;
        cancelEdit();
        input.setText("");
        if (c == null || index < 0 || index >= c.messages.size()) {
            return;
        }
        Store.get().truncate(c.id, index);
        Store.get().add("user", text, 0);
        freezeWorld();
        stickBottom = true;
        render();
        stream(current());
    }

    /** 把最后一问重新问一遍：先砍掉旧答案，再走一遍同样的请求。 */
    private void regenerate() {
        if (busy) {
            return;
        }
        Store.Conversation c = current();
        if (c == null) {
            return;
        }
        int u = lastUserIndex(c);
        if (u < 0) {
            return;
        }
        Store.get().truncate(c.id, u + 1);
        render();
        stream(current());
    }

    private void showKeyboard() {
        input.postDelayed(() -> {
            android.view.inputmethod.InputMethodManager manager =
                    (android.view.inputmethod.InputMethodManager) host.getSystemService(
                            android.content.Context.INPUT_METHOD_SERVICE);
            if (manager != null) {
                manager.showSoftInput(input,
                        android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            }
        }, 120);
    }

    /** She spoke first: drop her line in without rebuilding every bubble. */
    void appendProactive(String text) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        welcome.setVisibility(View.GONE);
        scroller.setVisibility(View.VISIBLE);
        bubble("assistant", text.trim(), -1);
        scrollToEnd();
        if (jump != null) {
            jump.postDelayed(() -> jump.setVisibility(View.GONE), 260);
        }
    }

    /** 说一句，别抢她的台词。 */
    void toast(String text) {
        Toast.makeText(host, text, Toast.LENGTH_SHORT).show();
    }

    /** 顶上那个静音钮：压在音乐上，不碰用户选的曲子。 */
    private void syncMute() {
        if (mute == null) {
            return;
        }
        boolean off = Bgm.muted();
        mute.setText(off ? "🔇" : "🎵");
        mute.setTextColor(off ? Theme.SUB : Theme.PRIMARY);
    }

    // ---------------------------------------------------------------- chips

    /** The row of chips above the composer: world, background, card, memory, cover, push. */
    /** 选择题：小气泡挂在聊天流最后（AI 气泡下方），不跟固定 chips 抢地盘。 */
    private void addChoicesBlock(final Store.Conversation c) {
        LinearLayout wrap = new LinearLayout(host);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wrapLp.topMargin = Theme.dp(host, 2);
        wrap.setLayoutParams(wrapLp);

        TextView hint = new TextView(host);
        hint.setText("你可以——");
        hint.setTextSize(11);
        hint.setTextColor(Theme.SUB);
        hint.setPadding(Theme.dp(host, 46), Theme.dp(host, 4), 0, Theme.dp(host, 2));
        wrap.addView(hint);

        int maxWidth = host.getResources().getDisplayMetrics().widthPixels - Theme.dp(host, 96);
        for (final String one : c.choices) {
            TextView pick = new TextView(host);
            pick.setText(one);
            pick.setTextSize(13);
            pick.setTextColor(Theme.PRIMARY);
            pick.setMaxWidth(maxWidth);
            // 小一号的气泡：和 AI 气泡同一个底色，内边距更小、圆角更小
            pick.setBackground(Theme.rounded(host, Theme.bubbleFill(Theme.AI_BUBBLE), 14));
            int padH = Theme.dp(host, 12);
            int padV = Theme.dp(host, 8);
            pick.setPadding(padH, padV, padH, padV);
            pick.setElevation(Theme.dp(host, 1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = Theme.dp(host, 40);
            lp.bottomMargin = Theme.dp(host, 6);
            pick.setLayoutParams(lp);
            pick.setOnClickListener(v -> sendChoice(one));
            Theme.pressable(pick);
            wrap.addView(pick);
        }
        choicesBlock = wrap;
        bubbles.addView(wrap);
    }

    /** 点一个选项 = 把这句当成你说的话发出去 */    private void sendChoice(String text) {
        if (text == null || text.trim().isEmpty() || busy) {
            return;
        }
        Store.Conversation c = current();
        if (c != null) {
            c.choices.clear();
        }
        // 点完就把这一组摘掉，别等下一轮
        if (choicesBlock != null) {
            bubbles.removeView(choicesBlock);
            choicesBlock = null;
        }
        input.setText(text.trim());
        input.setSelection(input.getText().length());
        sendBtn.performClick();
    }

    private void syncChips(CharacterCard card) {
        chipsRow.removeAllViews();
        Store.Conversation conversation = current();
        if (card == null || conversation == null) {
            chipsRow.setVisibility(View.GONE);
            chipsScroll.setVisibility(View.GONE);
            return;
        }
        // 无角色模式没有卡、没有世界观，chips 全部收起来
        if (bare(conversation)) {
            chipsRow.setVisibility(View.GONE);
            chipsScroll.setVisibility(View.GONE);
            return;
        }
        // 剧情模式：世界观定死只读，人物是这一部戏的名单
        if (conversation.story) {
            final Story story = Story.of(conversation);
            if (story == null) {
                chipsRow.setVisibility(View.GONE);
                chipsScroll.setVisibility(View.GONE);
                return;
            }
            chipsRow.setVisibility(View.VISIBLE);
            chipsScroll.setVisibility(View.VISIBLE);
            chipsRow.addView(chip("世界观", () -> showStoryWorld(story), true));
            chipsRow.addView(chip("我的角色", () -> PlayerRolePanel.open(host, conversation, this::render), true));
            chipsRow.addView(chip("人物 " + story.cast.size(), () -> showStoryCast(story), true));
            chipsRow.addView(chip("记忆", () -> LorePanel.memory(host, conversation), true));
            chipsRow.addView(chip("推进一段", this::advance, true));
            return;
        }
        // 故事模式是她的舞台：不放一堆按钮，只留输入框
        if (tale(conversation)) {
            chipsRow.setVisibility(View.GONE);
            chipsScroll.setVisibility(View.GONE);
            return;
        }
        chipsRow.setVisibility(View.VISIBLE);
        chipsScroll.setVisibility(View.VISIBLE);
        final Lore lore = Lore.of(conversation);
        TextView worldChip = chip(lore.ready() ? lore.world : "世界观", () ->
                LorePanel.setting(host, conversation, card(), this::render), true);
        worldChip.setOnLongClickListener(v -> {
            if (lore.frozen) {
                unlockWorld(conversation);
            } else {
                toast("这一局还没定型，随便改");
            }
            return true;
        });
        chipsRow.addView(worldChip);
        chipsRow.addView(chip("角色卡", this::openCardEditor, true));
        chipsRow.addView(chip("我的角色", () -> PlayerRolePanel.open(host, conversation, this::render), true));
        chipsRow.addView(chip(conversation.segments.isEmpty() ? "记忆"
                        : "记忆 " + conversation.segments.size(),
                () -> LorePanel.memory(host, conversation), true));
        chipsRow.addView(chip("推进一段", this::advance, true));
    }

    /** 剧情模式：世界观只读（编剧定下的时候就锁死了）。 */
    private void showStoryWorld(Story story) {
        StringBuilder text = new StringBuilder();
        text.append(story.world == null || story.world.isEmpty()
                ? "这一部戏没有单独写世界观。" : story.world);
        for (String rule : story.rules) {
            text.append("\n\u00b7 ").append(rule);
        }
        TextView view = new TextView(host);
        view.setText(text.toString());
        view.setTextSize(Theme.TEXT_BODY - 1);
        view.setTextColor(Theme.FG);
        view.setLineSpacing(Theme.dp(host, 3), 1f);
        ScrollView scroll = new ScrollView(host);
        scroll.addView(view);
        TextView tip = new TextView(host);
        tip.setText("编剧定下的时候就锁死了，这一部戏里不会变。");
        tip.setTextSize(Theme.TEXT_SUB);
        tip.setTextColor(Theme.SUB);
        tip.setPadding(0, Theme.dp(host, 10), 0, 0);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(scroll);
        box.addView(tip);
        new Sheet.Builder(host, "本剧世界观").content(box).only("关闭").show();
    }

    /** 剧情模式：本剧人物名单，点一行可以看那张卡。 */
    private void showStoryCast(Story story) {
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        final Sheet[] holder = new Sheet[1];
        for (Story.Cast member : story.cast) {
            final CharacterCard card = CharacterStore.get(member.cardId);
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(Theme.rounded(host, Theme.CARD, 12));
            row.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                    Theme.dp(host, 14), Theme.dp(host, 10));
            TextView name = new TextView(host);
            name.setText(member.name + (member.role == null || member.role.isEmpty() ? "" : " \u00b7 " + member.role));
            name.setTextSize(Theme.TEXT_BODY);
            name.setTextColor(Theme.FG);
            row.addView(name);
            TextView brief = new TextView(host);
            String sub = member.brief == null ? "" : member.brief;
            if (sub.isEmpty() && member.persona != null) {
                sub = member.persona;
            }
            brief.setText(sub.isEmpty() ? "还没写设定" : sub);
            brief.setTextSize(Theme.TEXT_SUB);
            brief.setTextColor(Theme.SUB);
            row.addView(brief);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Theme.dp(host, 8);
            row.setLayoutParams(lp);
            list.addView(row);
        }
        TextView tip = new TextView(host);
        tip.setText("本剧人物由编剧定下，戏里不改；要改就等这一部演完，下一部重新编。");
        tip.setTextSize(Theme.TEXT_SUB);
        tip.setTextColor(Theme.SUB);
        tip.setPadding(Theme.dp(host, 4), Theme.dp(host, 6), Theme.dp(host, 4), 0);
        list.addView(tip);
        holder[0] = new Sheet.Builder(host, "本剧人物").content(list).only("关闭").show();
    }

    /** 退回本幕开头：先问一句，再截断。 */
    private void confirmRewind(final Story story) {
        new Sheet.Builder(host, "退回本幕开头？")
                .message("从这一章的第一句重新演。后面的对话会删掉，已经记下的记忆还在。")
                .cancel("算了", () -> { })
                .confirm("退回", () -> rewindAct(story))
                .show();
    }

    private void rewindAct(Story story) {
        Store.Conversation c = current();
        if (c == null || story == null) {
            return;
        }
        int keep = Math.max(0, Math.min(story.actStart, c.messages.size()));
        Store.get().truncate(c.id, keep);
        Story.Chapter now = story.currentChapter();
        if (now != null) {
            for (Story.Beat beat : now.beats) {
                beat.done = false;
            }
        }
        story.beat = 0;
        story.save(c.id);
        render();
        toast("退回到本幕开头了");
    }

    /** 玩家第一次开口：这一局的世界就定了，之后世界观与角色背景都只读。 */
    private void freezeWorld() {
        Store.Conversation c = current();
        if (c == null) {
            return;
        }
        Lore lore = Lore.of(c);
        if (lore.frozen || !lore.ready()) {
            // 还没写世界观就先不动它，等玩家把这一局的世界定下来再锁
            return;
        }
        lore.frozen = true;
        lore.save(c);
        syncChips(card());
    }
    /** 世界观固定之后的长按：二次确认后解锁，只影响后面的剧情。 */
    private void unlockWorld(final Store.Conversation conversation) {
        final Sheet[] sheet = new Sheet[1];
        sheet[0] = new Sheet.Builder(host, "解除锁定？")
                .message("改掉的只是规矩，不会改回已经说过的剧情。\n保存之后会重新定死。"
                        + "再发一句就会重新固定。")
                .cancel("算了", () -> { })
                .confirm("解锁", () -> {
                    Lore lore = Lore.of(conversation);
                    lore.frozen = false;
                    lore.save(conversation);
                    render();
                    toast("世界观解锁了，改完保存就会重新固定");
                })
                .show();
    }
    private TextView chip(String text, Runnable action, boolean active) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(11);
        view.setSingleLine(true);
        view.setMaxWidth(Theme.dp(host, 88));
        view.setEllipsize(android.text.TextUtils.TruncateAt.END);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(active ? Theme.PRIMARY : Theme.SUB);
        view.setBackground(Theme.outlined(host, active ? Theme.CARD : Theme.BG_LIGHT,
                Theme.LINE, 12));
        view.setPadding(Theme.dp(host, 10), Theme.dp(host, 5),
                Theme.dp(host, 10), Theme.dp(host, 5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Theme.dp(host, 6);
        view.setLayoutParams(lp);
        if (active) {
            view.setOnClickListener(v -> action.run());
            Theme.pressable(view);
        }
        return view;
    }

    /** Her portrait behind the whole chat, cropped (never stretched) and faded by the pref. */
    /**
     * chips 行比屏幕宽时，把横向手势从 Pager 手里抢回来：
     * 按下点落在 chip 行里就先禁止外层拦截，滚到头再交还给翻页。
     */
    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                && chipsScroll != null && chipsScroll.getVisibility() == View.VISIBLE
                && chipsRow.getWidth() > chipsScroll.getWidth()) {
            int[] spot = new int[2];
            chipsScroll.getLocationInWindow(spot);
            float y = event.getRawY();
            if (y >= spot[1] && y <= spot[1] + chipsScroll.getHeight()) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
        }
        return super.onInterceptTouchEvent(event);
    }

    private void applyChatBackground(CharacterCard card) {
        boolean on = App.prefs().getBoolean("chat_bg", false);
        String path = card == null || card.cover == null ? "" : card.cover;
        if (!on || path.isEmpty() || !new java.io.File(path).isFile()) {
            chatBg.setVisibility(View.GONE);
            chatBg.setImageBitmap(null);
            chatBg.setRenderEffect(null);
            return;
        }
        Bitmap bitmap = BitmapFactory.decodeFile(path);
        if (bitmap == null) {
            chatBg.setVisibility(View.GONE);
            chatBg.setImageBitmap(null);
            chatBg.setRenderEffect(null);
            return;
        }
        // 0 = 完全不可见；100 = 完全清晰（不透明、无模糊）
        int percent = Math.max(0, Math.min(100, App.prefs().getInt("chat_bg_alpha", 65)));
        chatBg.setImageBitmap(bitmap);
        chatBg.setImageAlpha(Math.round(255f * percent / 100f));
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            if (percent >= 100) {
                chatBg.setRenderEffect(null);
            } else {
                float radius = (1f - percent / 100f) * Theme.dp(host, 18);
                chatBg.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(
                        radius, radius, android.graphics.Shader.TileMode.CLAMP));
            }
        } else {
            // 低版本没有 GPU 模糊，只保留可见度；至少不会退回遮罩。
            chatBg.setRenderEffect(null);
        }
        chatBg.setVisibility(View.VISIBLE);
    }

    /** 聊天背景是否在显示：助手消息需要一层很淡的底，压在图上才读得清。 */
    private boolean chatBackgroundOn() {
        return chatBg != null && chatBg.getVisibility() == View.VISIBLE;
    }

    /** Let her move the scene along without the player typing anything. */
    private void advance() {
        final Store.Conversation conversation = current();
        final CharacterCard card = card();
        if (conversation == null || card == null || busy) {
            return;
        }
        if (conversation.messages.isEmpty()) {
            toast("先说一句，故事才有个开头");
            return;
        }
        setBusyUi(true);
        beginLive();
        final int token = ++requestToken;
        final int[] spoken = {0};
        Speaker.stop();
        List<Store.Msg> wire = new ArrayList<Store.Msg>();
        int from = Math.max(0, conversation.messages.size() - 24);
        for (int i = from; i < conversation.messages.size(); i++) {
            wire.add(conversation.messages.get(i));
        }
        attachRecall(wire, MemoryPrompt.turnCard(conversation));
        wire.add(new Store.Msg("user",
                "（推进剧情：她主动做点什么，或者场景往前走一点。1-3 句，不要把话说满。）"));
        final Story story = conversation.story ? Story.of(conversation) : null;
        String system = bare(conversation) ? ""
                : (story == null ? "" : story.block())
                + (card == null ? "" : CardPrompt.of(card, PlayerRole.callName(conversation),
                        !(conversation.story || tale(conversation)), story != null))
                + PlayerRole.block(conversation)
                + (conversation.story ? "" : Lore.of(conversation).block())
                + Stats.of(conversation).block() + MemoryLoop.block(conversation)
                + ((!conversation.story && !tale(conversation) && !bare(conversation))
                        ? Side.block(conversation) : "")
                + "\n玩家点了「推进一段」：请让剧情自然往前走一小步，不要说你在推进剧情。";
        String extra = PromptStore.get(story != null ? PromptStore.EXTRA_STORY
                : PromptStore.EXTRA_NORMAL);
        if (extra != null) {
            system = system + "\n" + extra;
        }
        system = system + "\n对话和场景描述的总字数控制在500字以内；CSS/HTML 等代码不计入这个限制，必须完整输出，不要截断。";
        ChatClient out = story == null ? client : cloudClient;
        rememberSent(conversation.id, system);
        out.send(wire, system, 220, new ChatClient.Stream() {
            @Override
            public void onDelta(String value) {
                if (token != requestToken || live == null) {
                    return;
                }
                live.setTextColor(Theme.FG);
                live.setText(value);
                scrollToEnd();
                speakNew(value, spoken);
            }

            @Override
            public void onDone(String full, double rate) {
                if (token != requestToken) {
                    return;
                }
                setBusyUi(false);
                String answer = full == null ? "" : full.trim();
                if (answer.isEmpty()) {
                    answer = "（她没有动）";
                }
                Speaker.flush(stripSpeakerMarks(
                        answer.substring(Math.min(spoken[0], answer.length()))));
                if (story == null) {
                    // 普通模式推进一段：副角色也可能接话，同样按名字拆条
                    java.util.Set<String> names = Side.names(conversation);
                    java.util.List<Store.Msg> parts = names.isEmpty()
                            ? null : splitSideSpeakers(stripStarMarks(answer, card), names);
                    if (parts != null && !parts.isEmpty()) {
                        for (Store.Msg part : parts) {
                            Store.get().add("assistant", part.content, 0, part.speaker);
                        }
                    } else {
                        Store.get().add("assistant", answer, 0);
                    }
                } else {
                    for (Store.Msg part : splitSpeakers(answer, story)) {
                        Store.get().add("assistant", part.content, 0, part.speaker);
                    }
                }
                if (story != null) {
                    // 点「推进一段」就等于把当前节拍走完，任务条跟着走
                    int before = story.chapter;
                    story.advance();
                    if (story.chapter != before) {
                        // 换幕了：记下这一新幕在消息里的起点，供「退回本幕开头」
                        story.actStart = conversation.messages.size();
                    }
                    story.save(conversation.id);
                }
                live = null;
                liveRow = null;
                render();
                Proactive.schedule();
                MemoryLoop.maybeDistill(conversation.id,
                        () -> host.runOnUiThread(() -> refreshStatus(card())));
            }

            @Override
            public void onError(String message) {
                if (token != requestToken) {
                    return;
                }
                setBusyUi(false);
                Speaker.stop();
                liveRow = null;
                if (live != null) {
                    live.setTextColor(Theme.ERROR);
                    live.setText(message);
                }
                live = null;
            }
        });
    }

    private TextView tinyBubble(String text) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(Theme.TEXT_BODY);
        view.setTextColor(Theme.SUB);
        view.setBackground(Theme.rounded(host, Theme.CARD, 16));
        view.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.START);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Theme.dp(host, 8);
        lp.rightMargin = Theme.dp(host, 48);
        row.addView(view, lp);
        bubbles.addView(row);
        scrollToEnd();
        return view;
    }

    // ---------------------------------------------------------------- 对话抽屉

    private TextView jumpButton() {
        jump = new TextView(host);
        jump.setText("\u2193");
        jump.setTextSize(16f);
        jump.setGravity(Gravity.CENTER);
        jump.setTextColor(Theme.PRIMARY);
        jump.setBackground(Theme.rounded(host, Theme.CARD, 20));
        jump.setVisibility(View.GONE);
        jump.setOnClickListener(v -> scrollToEndForce());
        return jump;
    }

    private FrameLayout.LayoutParams jumpParams() {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Theme.dp(host, 40), Theme.dp(host, 40));
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.rightMargin = Theme.dp(host, 18);
        lp.bottomMargin = Theme.dp(host, 152);
        return lp;
    }

    private void buildDrawer() {
        drawer = new LinearLayout(host);
        drawer.setOrientation(VERTICAL);
        drawer.setBackgroundColor(Theme.BG_LIGHT);

        LinearLayout head = new LinearLayout(host);
        head.setOrientation(VERTICAL);
        head.setPadding(Theme.dp(host, 20), Theme.dp(host, 26),
                Theme.dp(host, 20), Theme.dp(host, 4));

        LinearLayout titleRow = new LinearLayout(host);
        titleRow.setOrientation(HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = new TextView(host);
        brand.setText("智体.AI工坊");
        brand.setTextSize(18f);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        brand.setTextColor(Theme.FG);
        titleRow.addView(brand, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        selectToggle = new TextView(host);
        selectToggle.setText("多选");
        selectToggle.setTextSize(13);
        selectToggle.setTextColor(Theme.PRIMARY);
        selectToggle.setPadding(Theme.dp(host, 8), Theme.dp(host, 4),
                Theme.dp(host, 2), Theme.dp(host, 4));
        selectToggle.setOnClickListener(v -> toggleSelecting());
        Theme.pressable(selectToggle);
        titleRow.addView(selectToggle);

        selectAllToggle = new TextView(host);
        selectAllToggle.setText("全选");
        selectAllToggle.setTextSize(13);
        selectAllToggle.setTextColor(Theme.PRIMARY);
        selectAllToggle.setPadding(Theme.dp(host, 10), Theme.dp(host, 4),
                Theme.dp(host, 2), Theme.dp(host, 4));
        selectAllToggle.setVisibility(View.GONE);
        selectAllToggle.setOnClickListener(v -> selectAll());
        Theme.pressable(selectAllToggle);
        titleRow.addView(selectAllToggle);
        head.addView(titleRow);

        TextView subtitle = new TextView(host);
        subtitle.setText("你和她讲过的每一段，都在这里");
        subtitle.setTextSize(11);
        subtitle.setTextColor(Theme.SUB);
        subtitle.setPadding(0, Theme.dp(host, 4), 0, 0);
        head.addView(subtitle);
        drawer.addView(head);

        TextView fresh = new TextView(host);
        fresh.setText("\uff0b  \u65b0\u5bf9\u8bdd");
        fresh.setTextSize(15);
        fresh.setTextColor(Theme.PRIMARY);
        fresh.setPadding(Theme.dp(host, 22), Theme.dp(host, 14),
                Theme.dp(host, 20), Theme.dp(host, 8));
        fresh.setOnClickListener(v -> {
            closeDrawer();
            newConversation();
        });
        Theme.pressable(fresh);
        drawer.addView(fresh);

        ScrollView scroll = new ScrollView(host);
        drawerList = new LinearLayout(host);
        drawerList.setOrientation(VERTICAL);
        drawerList.setPadding(Theme.dp(host, 10), 0, Theme.dp(host, 10), Theme.dp(host, 16));
        scroll.addView(drawerList);
        drawer.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        selectionBar = new LinearLayout(host);
        selectionBar.setOrientation(HORIZONTAL);
        selectionBar.setBackgroundColor(Theme.CARD);
        selectionBar.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 14));
        selectionBar.setVisibility(View.GONE);
        TextView remove = new TextView(host);
        remove.setText("\u5220\u9664\u9009\u4e2d");
        remove.setTextSize(14);
        remove.setGravity(Gravity.CENTER);
        remove.setTextColor(Theme.ERROR);
        remove.setPadding(0, Theme.dp(host, 11), 0, Theme.dp(host, 11));
        remove.setBackground(Theme.outlined(host, 0x00000000, Theme.LINE, 12));
        remove.setOnClickListener(v -> confirmBulkDelete());
        Theme.pressable(remove);
        selectionBar.addView(remove, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        drawer.addView(selectionBar);
        rebuildDrawer();
    }

    /** The drawer is page 0 of the shell; opening it is page navigation. */
    View drawerView() {
        return drawer;
    }

    void openDrawer() {
        if (host instanceof MainActivity) {
            ((MainActivity) host).showDrawer();
        }
    }

    void closeDrawer() {
        if (host instanceof MainActivity) {
            ((MainActivity) host).showChat();
        }
    }

    /** A fresh open always starts with nothing selected. */
    void onDrawerShown() {
        selecting = false;
        selected.clear();
        if (selectionBar != null) {
            selectionBar.setVisibility(View.GONE);
        }
        if (selectToggle != null) {
            selectToggle.setText("\u591a\u9009");
        }
        if (selectAllToggle != null) {
            selectAllToggle.setVisibility(View.GONE);
            selectAllToggle.setText("\u5168\u9009");
        }
        rebuildDrawer();
    }

    private void toggleSelecting() {
        selecting = !selecting;
        selected.clear();
        if (selectToggle != null) {
            selectToggle.setText(selecting ? "\u53d6\u6d88" : "\u591a\u9009");
        }
        if (selectAllToggle != null) {
            selectAllToggle.setVisibility(selecting ? View.VISIBLE : View.GONE);
            selectAllToggle.setText("\u5168\u9009");
        }
        if (selectionBar != null) {
            selectionBar.setVisibility(selecting ? View.VISIBLE : View.GONE);
        }
        rebuildDrawer();
    }

    private void selectAll() {
        java.util.List<Store.Conversation> all = Store.get().conversations();
        int count = 0;
        for (Store.Conversation c : all) {
            if (!Store.isProfile(c)) {
                count++;
            }
        }
        boolean every = count > 0 && selected.size() >= count;
        selected.clear();
        if (!every) {
            for (Store.Conversation c : all) {
                if (!Store.isProfile(c)) {
                    selected.add(c.id);
                }
            }
        }
        if (selectAllToggle != null) {
            selectAllToggle.setText(every ? "\u5168\u9009" : "\u53d6\u6d88\u5168\u9009");
        }
        rebuildDrawer();
    }

    private void confirmBulkDelete() {
        if (selected.isEmpty()) {
            toast("\u5148\u9009\u51e0\u6bb5\u5bf9\u8bdd");
            return;
        }
        new Sheet.Builder(host, "\u5220\u9664\u9009\u4e2d\u7684 " + selected.size() + " \u6bb5\u5bf9\u8bdd\uff1f")
                .message("\u8bb0\u5fc6\u548c\u6570\u503c\u4f1a\u4e00\u8d77\u5220\u9664\uff0c\u4e0d\u80fd\u6062\u590d\u3002")
                .destructive()
                .cancel("\u53d6\u6d88", null)
                .confirm("\u5220\u9664", () -> {
                    for (String id : new ArrayList<>(selected)) {
                        Store.get().delete(id);
                    }
                    selected.clear();
                    selecting = false;
                    if (selectionBar != null) {
                        selectionBar.setVisibility(View.GONE);
                    }
                    if (selectToggle != null) {
                        selectToggle.setText("\u591a\u9009");
                    }
                    if (selectAllToggle != null) {
                        selectAllToggle.setVisibility(View.GONE);
                    }
                    rebuildDrawer();
                    render();
                })
                .show();
    }

    private void rebuildDrawer() {
        if (drawerList == null) {
            return;
        }
        drawerList.removeAllViews();
        Store.Conversation now = current();
        String currentId = now == null ? "" : now.id;
        String group = "";
        for (Store.Conversation conversation : Store.get().conversations()) {
            if (Store.isProfile(conversation)) {
                continue;
            }
            String tag = groupOf(conversation.updatedAt);
            if (!tag.equals(group)) {
                group = tag;
                drawerList.addView(groupLabel(tag));
            }
            drawerList.addView(drawerRow(conversation, conversation.id.equals(currentId)));
        }
    }

    private TextView groupLabel(String text) {
        TextView label = new TextView(host);
        label.setText(text);
        label.setTextSize(11);
        label.setTextColor(Theme.SUB);
        label.setPadding(Theme.dp(host, 8), Theme.dp(host, 12), 0, Theme.dp(host, 4));
        return label;
    }

    private static String groupOf(long updatedAt) {
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar then = java.util.Calendar.getInstance();
        then.setTimeInMillis(updatedAt);
        if (sameDay(now, then)) {
            return "\u4eca\u5929";
        }
        then.add(java.util.Calendar.DAY_OF_YEAR, 1);
        if (sameDay(now, then)) {
            return "\u6628\u5929";
        }
        then.add(java.util.Calendar.DAY_OF_YEAR, 6);
        return now.after(then) ? "\u66f4\u65e9" : "\u672c\u5468";
    }

    private static boolean sameDay(java.util.Calendar a, java.util.Calendar b) {
        return a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR)
                && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR);
    }

    private View drawerRow(final Store.Conversation conversation, boolean active) {
        boolean marked = selected.contains(conversation.id);
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.rounded(host,
                (marked || active) ? Theme.SELECTED : Theme.CARD, 12));
        row.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Theme.dp(host, 6);
        row.setLayoutParams(lp);

        if (selecting) {
            TextView check = new TextView(host);
            check.setText(marked ? "\u25c9" : "\u25cb");
            check.setTextSize(15);
            check.setTextColor(marked ? Theme.PRIMARY : Theme.SUB);
            check.setPadding(0, 0, Theme.dp(host, 10), 0);
            row.addView(check);
        }

        LinearLayout text = new LinearLayout(host);
        text.setOrientation(VERTICAL);

        TextView name = new TextView(host);
        String title = conversation.title == null ? "" : conversation.title.trim();
        if (conversation.story && !title.isEmpty() && !title.startsWith("《")) {
            title = "《" + title + "》";
        }
        name.setText(title.isEmpty() ? "\u65b0\u5bf9\u8bdd" : title);
        name.setTextSize(14);
        name.setTextColor(Theme.FG);
        name.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);

        // 每个对话标题旁边都标一下模式：普通 / 剧情 / 故事
        boolean isStory = conversation.story;
        boolean isTale = "tale".equals(conversation.kind);
        LinearLayout titleRow = new LinearLayout(host);
        titleRow.setOrientation(HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = new TextView(host);
        badge.setText(isStory ? "剧情" : isTale ? "故事" : bare(conversation) ? "无角色" : "普通");
        badge.setTextSize(10);
        badge.setTextColor(isStory || isTale ? Theme.PRIMARY : Theme.SUB);
        badge.setPadding(Theme.dp(host, 6), Theme.dp(host, 1),
                Theme.dp(host, 6), Theme.dp(host, 1));
        badge.setBackground(Theme.rounded(host, Theme.SELECTED, 6));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeLp.rightMargin = Theme.dp(host, 6);
        titleRow.addView(badge, badgeLp);
        titleRow.addView(name, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        text.addView(titleRow);

        TextView last = new TextView(host);
        last.setText(preview(conversation));
        last.setTextSize(11);
        last.setTextColor(Theme.SUB);
        last.setSingleLine(true);
        last.setEllipsize(android.text.TextUtils.TruncateAt.END);
        last.setPadding(0, Theme.dp(host, 3), 0, 0);
        text.addView(last);
        row.addView(text, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnClickListener(v -> {
            if (selecting) {
                if (!selected.remove(conversation.id)) {
                    selected.add(conversation.id);
                }
                rebuildDrawer();
                return;
            }
            Store.get().select(conversation.id);
            render();
            closeDrawer();
        });
        row.setOnLongClickListener(v -> {
            conversationMenu(conversation);
            return true;
        });
        Theme.pressable(row);
        return row;
    }

    private String preview(Store.Conversation conversation) {
        if (conversation.messages.isEmpty()) {
            return conversation.characterId.isEmpty() ? "空对话" : "还没开始";
        }
        Store.Msg last = conversation.messages.get(conversation.messages.size() - 1);
        String text = last.content == null ? "" : last.content.replace('\n', ' ').trim();
        return text.length() > 26 ? text.substring(0, 26) + "…" : text;
    }

    private void conversationMenu(final Store.Conversation conversation) {
        LinearLayout list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        TextView rename = new TextView(host);
        rename.setText("重命名");
        rename.setTextSize(15);
        rename.setTextColor(Theme.FG);
        rename.setPadding(Theme.dp(host, 6), Theme.dp(host, 12),
                Theme.dp(host, 6), Theme.dp(host, 12));
        TextView remove = new TextView(host);
        remove.setText("删除这段对话");
        remove.setTextSize(15);
        remove.setTextColor(Theme.ERROR);
        remove.setPadding(Theme.dp(host, 6), Theme.dp(host, 12),
                Theme.dp(host, 6), Theme.dp(host, 12));
        list.addView(rename);
        list.addView(remove);

        final Sheet[] sheet = new Sheet[1];
        rename.setOnClickListener(v -> {
            sheet[0].dismiss();
            renameConversation(conversation);
        });
        remove.setOnClickListener(v -> {
            sheet[0].dismiss();
            confirmDeleteConversation(conversation);
        });
        sheet[0] = new Sheet.Builder(host, conversation.title)
                .content(list)
                .only("取消")
                .show();
    }

    private void renameConversation(final Store.Conversation conversation) {
        final EditText field = new Field(host);
        field.setText(conversation.title);
        field.setTextColor(Theme.FG);
        field.setTextSize(15);
        field.setBackground(Theme.outlined(host, Theme.INPUT, Theme.LINE, 12));
        field.setPadding(Theme.dp(host, 14), Theme.dp(host, 10),
                Theme.dp(host, 14), Theme.dp(host, 10));
        new Sheet.Builder(host, "重命名")
                .content(field)
                .cancel("取消", null)
                .confirm("保存", () -> {
                    Store.get().rename(conversation.id, field.getText().toString().trim());
                    rebuildDrawer();
                    render();
                })
                .show();
    }

    private void confirmDeleteConversation(final Store.Conversation conversation) {
        new Sheet.Builder(host, "删除「" + conversation.title + "」？")
                .message("这段对话的记忆和数值会一起删除，不能恢复。")
                .destructive()
                .cancel("取消", null)
                .confirm("删除", () -> {
                    Store.get().delete(conversation.id);
                    render();
                    rebuildDrawer();
                })
                .show();
    }
}
