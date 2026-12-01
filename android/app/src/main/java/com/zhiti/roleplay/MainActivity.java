package com.zhiti.roleplay;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Three pages laid side by side and dragged with the finger: the conversation
 * drawer, the theatre and settings. The drawer is only 300dp wide, so the same
 * gesture opens it and switches tabs.
 */
public final class MainActivity extends Activity {

    private static MainActivity current;

    public static MainActivity current() {
        return current;
    }

    private static final String TAB_KEY = "tab";
    private static final String CHAT_KEY = "chat_id";

    private Pager pager;
    private ChatPanel chat;
    private SettingsPanel settings;
    private LinearLayout nav;
    /** 键盘弹起来的时候，底部 tab 让位——不然它会压在键盘上面。 */
    private boolean keyboardUp;
    private long pausedAt;
    private final TextView[] tabs = new TextView[2];
    private int tab;
    private boolean drawerOpen;
    private int lastNightMode;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        current = this;
        Theme.apply(this);
        lastNightMode = getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.BG);

        chat = new ChatPanel(this);
        settings = new SettingsPanel(this);

        pager = new Pager(this, new Pager.Callback() {
            @Override
            public View page(int index) {
                if (index == 0) {
                    return chat.drawerView();
                }
                return index == 1 ? chat : settings;
            }

            @Override
            public int pageWidth(int index) {
                if (index != 0) {
                    return 0;
                }
                return Math.min(Theme.dp(MainActivity.this, 300),
                        getResources().getDisplayMetrics().widthPixels
                                - Theme.dp(MainActivity.this, 56));
            }

            @Override
            public void onSettled(int index) {
                drawerOpen = index == 0;
                // 手指滑到哪一页，底 tab 就跟到哪一页（0 是抽屉，不算页）
                if (index > 0) {
                    tab = index - 1;
                }
                // 抽屉盖到屏幕最底：和 harness mini 一样，抽屉展开时底 tab 整个让位
                updateNav();
                if (index == 0) {
                    chat.onDrawerShown();
                }
                paintTabs();
            }

            @Override
            public void onSwipeStart() {
                hideKeyboard();
            }
        });
        root.addView(pager, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(Theme.SURFACE);
        nav.addView(tab("剧场", 0), weight());
        nav.addView(tab("设置", 1), weight());
        root.addView(nav, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Theme.dp(this, 52)));
        this.nav = nav;

        // 开屏不显示上一次的聊天内容：摆一张空纸，有内容之前不进侧边栏
        Store.get().startBlank();
        chat.startBlankPage();
        if (state != null) {
            chat.restoreConversation(state.getString(CHAT_KEY, ""));
        }
        setContentView(root);

        // 键盘一露头就把底 tab 藏起来；判断用「可见区域比整窗矮多少」，不依赖 API 30 的 ime insets
        final View rootView = root;
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            android.graphics.Rect frame = new android.graphics.Rect();
            rootView.getWindowVisibleDisplayFrame(frame);
            int hidden = rootView.getRootView().getHeight() - frame.height();
            boolean up = hidden > Theme.dp(MainActivity.this, 120);
            if (up != keyboardUp) {
                keyboardUp = up;
                updateNav();
            }
        });

        tab = Math.max(0, Math.min(1, state == null ? 0 : state.getInt(TAB_KEY, 0)));
        pager.setPage(tab + 1, false);
        paintTabs();
        maybeWelcome();
    }

    /** 公开体验版没有内置 API：第一次启动先告诉用户怎么接上。 */
    private void maybeWelcome() {
        if (App.prefs().getBoolean("public_onboarded", false) || Account.loggedIn()
                || (!Backend.baseUrl().isEmpty() && !Backend.model().isEmpty())) {
            return;
        }
        App.prefs().edit().putBoolean("public_onboarded", true).apply();
        new Sheet.Builder(this, "欢迎使用智体")
                .message("智体不内置 API。先登录 DeepSeek 账号，或在设置里填写自己的接口地址、API Key 和模型名。")
                .confirm("登录账号", () -> AccountDialog.open(this, () -> {
                }))
                .cancel("去设置", () -> pager.setPage(2, true))
                .show();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int night = newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (night == lastNightMode) {
            return;
        }
        lastNightMode = night;
        // 跟随系统时才重建；固定浅色/深色不受系统切换影响
        if (Theme.mode() == Theme.MODE_FOLLOW) {
            recreate();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(TAB_KEY, Math.max(0, tab));
        out.putString(CHAT_KEY, chat == null ? "" : chat.currentConversationId());
    }

    @Override
    protected void onActivityResult(int request, int result, android.content.Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 4107 && result == RESULT_OK && data != null && data.getData() != null) {
            CharacterEditor.onImagePicked(this, data.getData());
        }
        if (request == BGM_PICK && result == RESULT_OK
                && data != null && data.getData() != null) {
            importBgmFile(data.getData());
        }
        if (request == SCRIPT_PICK && result == RESULT_OK
                && data != null && data.getData() != null) {
            importScriptFile(data.getData());
        }
        if (request == SCRIPT_SAVE) {
            Logs.add("pack: save result=" + result + " data=" + (data == null ? "null" : String.valueOf(data.getData()))
                    + " pending=" + (pendingPack == null ? 0 : pendingPack.length()));
        }
        if (request == SCRIPT_SAVE && result == RESULT_OK
                && data != null && data.getData() != null && pendingPack != null) {
            writeScriptPack(data.getData(), pendingPack);
            pendingPack = null;
        }
        if (request == Tts.PICK_DIR && result == RESULT_OK
                && data != null && data.getData() != null) {
            final android.net.Uri tree = data.getData();
            android.widget.Toast.makeText(this, "正在导入语音模型…",
                    android.widget.Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                String error = Tts.importFromTree(this, tree);
                runOnUiThread(() -> {
                    android.widget.Toast.makeText(this,
                            error == null ? "语音模型已导入" : error,
                            android.widget.Toast.LENGTH_LONG).show();
                    if (settings != null) {
                        settings.reload();
                    }
                });
            }, "tts-import").start();
        }
    }

    /** 本地音乐：选一首音频，拷进 files/bgm/custom-…，然后固定放它（不再随剧情换）。 */
    static final int BGM_PICK = 4111;

    void importBgm() {
        android.content.Intent intent = new android.content.Intent(
                android.content.Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        try {
            startActivityForResult(intent, BGM_PICK);
        } catch (Throwable error) {
            android.widget.Toast.makeText(this, "这台手机没有可用的文件选择器",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void importBgmFile(final android.net.Uri uri) {
        new Thread(() -> {
            String name = "custom-" + System.currentTimeMillis();
            String error = null;
            try {
                String type = getContentResolver().getType(uri);
                String ext = type != null && type.contains("mpeg") ? ".mp3"
                        : type != null && type.contains("mp4") ? ".m4a"
                        : type != null && type.contains("ogg") ? ".ogg"
                        : type != null && type.contains("wav") ? ".wav" : ".mp3";
                java.io.File out = new java.io.File(App.dir("bgm"), name + ext);
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                try {
                    java.io.FileOutputStream stream = new java.io.FileOutputStream(out);
                    try {
                        byte[] buffer = new byte[64 * 1024];
                        int read;
                        while ((read = in.read(buffer)) > 0) {
                            stream.write(buffer, 0, read);
                        }
                        stream.getFD().sync();
                    } finally {
                        stream.close();
                    }
                } finally {
                    in.close();
                }
                Bgm.setMode(Bgm.fileMode(out));
                Bgm.reapply();
            } catch (Throwable e) {
                error = e.getMessage();
                Logs.add("bgm: import failed " + e);
            }
            final String message = error == null
                    ? "已加入本地音乐，随剧情自动切换已关掉" : "导入失败：" + error;
            runOnUiThread(() -> {
                android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
                if (settings != null) {
                    settings.reload();
                }
            });
        }, "bgm-import").start();
    }

    // ---------- 剧本包（导出 / 导入）----------

    static final int SCRIPT_PICK = 4113;
    static final int SCRIPT_SAVE = 4114;
    private String pendingPack;
    private String pendingName;

    void pickScript() {
        android.content.Intent intent = new android.content.Intent(
                android.content.Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, SCRIPT_PICK);
        } catch (Throwable error) {
            android.widget.Toast.makeText(this, "这台手机没有可用的文件选择器",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    void saveScriptPack(String pack, String suggested) {
        pendingPack = pack;
        pendingName = suggested;
        android.content.Intent intent = new android.content.Intent(
                android.content.Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        intent.putExtra(android.content.Intent.EXTRA_TITLE, suggested);
        Logs.add("pack: save asked, " + pack.length() + " chars, name=" + suggested);
        try {
            startActivityForResult(intent, SCRIPT_SAVE);
        } catch (Throwable error) {
            android.widget.Toast.makeText(this, "这台手机没有可用的文件保存器",
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void writeScriptPack(final android.net.Uri uri, final String pack) {
        new Thread(() -> {
            String error = null;
            try {
                java.io.OutputStream out = getContentResolver().openOutputStream(uri);
                try {
                    out.write(pack.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    out.flush();
                } finally {
                    out.close();
                }
            } catch (Throwable e) {
                error = e.getMessage();
                Logs.add("pack: write failed " + e);
            }
            final String message = error == null ? "剧本导出好了" : "导出失败：" + error;
            runOnUiThread(() -> android.widget.Toast.makeText(this, message,
                    android.widget.Toast.LENGTH_LONG).show());
        }, "pack-write").start();
    }

    private void importScriptFile(final android.net.Uri uri) {
        new Thread(() -> {
            String text = null;
            String error = null;
            try {
                java.io.InputStream in = getContentResolver().openInputStream(uri);
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                try {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                    }
                } finally {
                    in.close();
                }
                text = new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Throwable e) {
                error = e.getMessage();
                Logs.add("pack: read failed " + e);
            }
            final String body = text;
            final String failure = error;
            runOnUiThread(() -> {
                if (body == null) {
                    android.widget.Toast.makeText(this, "读不了这个文件：" + failure,
                            android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                ScriptPack.Result result = ScriptPack.importFrom(body);
                if (result == null) {
                    android.widget.Toast.makeText(this, "这不是智体的剧本包",
                            android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                show(0);
                chat().openImported(result);
            });
        }, "pack-import").start();
    }

    private TextView tab(String label, final int index) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setGravity(Gravity.CENTER);
        view.setTextSize(12f);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setOnClickListener(v -> show(index));
        Theme.pressable(view);
        tabs[index] = view;
        return view;
    }

    private void updateNav() {
        if (nav == null) {
            return;
        }
        nav.setVisibility(drawerOpen || keyboardUp ? View.GONE : View.VISIBLE);
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
    }

    /** Bottom tab tap: jump to that tab's page. */
    void show(int index) {
        tab = index;
        if (pager != null) {
            pager.setPage(index + 1, true);
        }
        paintTabs();
        if (index == 0) {
            Bgm.resume();
        } else {
            Bgm.pause();
        }
    }

    void showDrawer() {
        if (pager != null) {
            pager.setPage(0, true);
        }
    }

    void showChat() {
        if (pager != null) {
            pager.setPage(tab + 1, true);
        }
    }

    private void paintTabs() {
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] == null) {
                continue;
            }
            boolean on = i == tab && !drawerOpen;
            tabs[i].setTextColor(on ? Theme.PRIMARY : Theme.SUB);
        }
    }

    void hideKeyboard() {
        InputMethodManager manager =
                (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View focus = getCurrentFocus();
        if (manager != null && focus != null) {
            manager.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    int page() {
        return tab;
    }

    ChatPanel chat() {
        return chat;
    }

    /** App 是否在前台：故事模式「沉默推进」只在前台触发，不在后台偷偷花 token。 */
    static boolean visible;

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        Theme.apply(this);
        Proactive.catchUp();
        Proactive.schedule();
        if (tab == 0) {
            Bgm.resume();
        }
        // 从后台回来（超过 30 秒）也重新开一张白纸：开屏不该露出上次的聊天
        if (pausedAt > 0 && System.currentTimeMillis() - pausedAt > 30000L) {
            chat.startBlankPage();
        }
        pausedAt = 0;
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        Proactive.cancel();
        Bgm.pause();
        pausedAt = System.currentTimeMillis();
    }
}
