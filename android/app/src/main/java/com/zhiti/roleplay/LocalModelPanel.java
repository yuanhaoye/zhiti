package com.zhiti.roleplay;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 设置 → 本地模型：harness mini「模型」tab 的全套 UI 与参数。
 *
 * 结构照搬：状态行（就绪/加载中/未运行 + baseUrl）→ 模型卡（名字、大小、目录、更换）
 * → 运行参数（上下文/线程/最大输出/温度/思考）→ 操作（启动/停止）→ 自动加载 → 后台保活。
 */
final class LocalModelPanel {

    static final int PICK = 4201;

    private static final int[] CTX = {2048, 4096, 8192, 16384};
    private static final int[] THREADS = {4, 6, 8};
    private static final int[] MAX_TOKENS = {256, 512, 1024, 2048};
    private static final float[] TEMPERATURE = {0.2f, 0.7f, 1.0f};

    private LocalModelPanel() {
    }

    static LinearLayout card(final Activity host, final Runnable refresh) {
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Theme.dp(host, 8), 0, Theme.dp(host, 4));

        final TextView state = new TextView(host);
        state.setTextSize(12);
        state.setPadding(0, 0, 0, Theme.dp(host, 8));
        box.addView(state);

        // 模型卡：名字 + 大小/目录 + 更换
        LinearLayout head = new LinearLayout(host);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = new LinearLayout(host);
        names.setOrientation(LinearLayout.VERTICAL);
        final TextView name = new TextView(host);
        name.setTextSize(15);
        name.setTextColor(Theme.FG);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        names.addView(name);
        final TextView info = new TextView(host);
        info.setTextSize(11);
        info.setTextColor(Theme.SUB);
        info.setPadding(0, Theme.dp(host, 3), 0, 0);
        names.addView(info);
        head.addView(names, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView change = new TextView(host);
        change.setText("更换 ›");
        change.setTextSize(13);
        change.setTextColor(Theme.PRIMARY);
        change.setPadding(Theme.dp(host, 10), Theme.dp(host, 6), 0, Theme.dp(host, 6));
        change.setOnClickListener(v -> ModelPickDialog.show(host, refresh));
        Theme.pressable(change);
        head.addView(change);
        box.addView(head);

        box.addView(picker(host, "上下文长度", labels(CTX), indexOf(CTX, LocalModel.ctx()),
                index -> App.prefs().edit().putInt("local_ctx", CTX[index]).apply()));
        box.addView(picker(host, "线程数", labels(THREADS), indexOf(THREADS, LocalModel.threads()),
                index -> App.prefs().edit().putInt("local_threads", THREADS[index]).apply()));
        box.addView(picker(host, "最大输出", labels(MAX_TOKENS),
                indexOf(MAX_TOKENS, LocalModel.maxTokens()),
                index -> App.prefs().edit().putInt("local_max_tokens", MAX_TOKENS[index]).apply()));
        box.addView(picker(host, "温度", tempLabels(), tempIndex(),
                index -> App.prefs().edit().putFloat("local_temperature", TEMPERATURE[index]).apply()));

        box.addView(switchRow(host, "思考模式", "关掉才有正文；开着会先写一大段推理",
                "local_thinking", false, null));

        // 记忆召回：本地模型的上下文很小，靠它把一句相关的旧事带进这一轮
        box.addView(switchRow(host, "记忆召回", "开口前先想起跟这句话有关的一件事，带进这一轮",
                "recall_lookup", true, null));

        // 操作：启动 / 停止，和 harness mini 一样按状态置灰
        final TextView start = action(host, "启动");
        final TextView stop = action(host, "停止");
        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, Theme.dp(host, 6), 0, 0);
        actions.addView(start, weighted(host));
        actions.addView(stop, weighted(host));
        box.addView(actions);

        // healthState() 会发一次本机 HTTP 请求；主线程上会被 StrictMode 直接拦掉，
        // 结果永远是 LOADING（“加载完还显示加载中”就是这么来的），所以放到后台线程问。
        final int[] healthCache = {LocalModel.STOPPED};
        final Runnable render = () -> {
            int health = LocalModel.hasModel() ? healthCache[0] : LocalModel.STOPPED;
            if (health == LocalModel.READY) {
                state.setText("● 已就绪 · " + LocalModel.baseUrl());
                state.setTextColor(Theme.OK);
            } else if (health == LocalModel.LOADING) {
                state.setText("● 正在加载模型…");
                state.setTextColor(Theme.WARN);
            } else {
                state.setText("● 未运行");
                state.setTextColor(Theme.SUB);
            }
            boolean running = LocalModel.running();
            start.setEnabled(!running);
            start.setAlpha(running ? 0.45f : 1f);
            stop.setEnabled(running);
            stop.setAlpha(running ? 1f : 0.45f);
            if (LocalModel.hasModel()) {
                File file = LocalModel.modelFile();
                name.setText(LocalModel.modelName());
                String path = file.getAbsolutePath();
                String folder = path.contains("/files/models/") ? "应用目录"
                        : path.contains("/Download/") ? "下载目录" : "其他目录";
                info.setText(Math.round(file.length() / 1048576f) + " MB · " + folder);
            } else {
                name.setText("未选择模型");
                info.setText("建议选 2–4 GB 的 Q4_K_M 量化模型");
            }
        };

        start.setOnClickListener(v -> {
            if (!LocalModel.hasModel()) {
                ModelPickDialog.show(host, refresh);
                return;
            }
            Toast.makeText(host, "正在加载，可能要几十秒…", Toast.LENGTH_SHORT).show();
            // 走前台服务：模型进程在 App 退到后台以后也留着
            LocalModelService.start(host);
            host.getWindow().getDecorView().postDelayed(render, 1200);
        });
        stop.setOnClickListener(v -> {
            LocalModelService.stop(host);
            host.getWindow().getDecorView().postDelayed(() -> {
                render.run();
                if (refresh != null) {
                    refresh.run();
                }
            }, 600);
        });

        box.addView(switchRow(host, "启动时自动加载", "打开 App 后在后台起上次的模型",
                "autostart_model", false, null));

        TextView keepAlive = action(host, "后台保活设置");
        keepAlive.setOnClickListener(v -> openBattery(host));
        box.addView(keepAlive);

        TextView tip = new TextView(host);
        tip.setText("默认值来自实测：6 线程最快，思考模式建议关闭；上下文越大越占内存，"
                + "2 核小机型选 2048。本地只负责出对话，记忆蒸馏、世界观与背景生成仍走云端。");
        tip.setTextSize(11);
        tip.setTextColor(Theme.SUB);
        tip.setLineSpacing(Theme.dp(host, 2), 1f);
        tip.setPadding(0, Theme.dp(host, 8), 0, 0);
        box.addView(tip);

        render.run();

        // 加载中会持续几十秒，面板在的时候每 2.5 s 刷一次状态（同 harness mini）
        final Handler poller = new Handler(Looper.getMainLooper());
        final Runnable[] tick = new Runnable[1];
        tick[0] = () -> {
            new Thread(() -> {
                int health = LocalModel.hasModel() ? LocalModel.healthState() : LocalModel.STOPPED;
                host.runOnUiThread(() -> {
                    healthCache[0] = health;
                    render.run();
                });
            }, "local-health").start();
            poller.postDelayed(tick[0], 2500);
        };
        box.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                tick[0].run();
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                poller.removeCallbacksAndMessages(null);
            }
        });
        return box;
    }

    private static void openBattery(Activity host) {
        try {
            Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            host.startActivity(intent);
        } catch (Throwable error) {
            Toast.makeText(host, "系统没有这个设置页", Toast.LENGTH_SHORT).show();
        }
    }

    private static TextView action(Activity host, String text) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(15);
        view.setTextColor(Theme.PRIMARY);
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, Theme.dp(host, 10), 0, Theme.dp(host, 10));
        view.setBackground(Theme.outlined(host, 0x00000000, Theme.LINE, 12));
        Theme.pressable(view);
        return view;
    }

    private static LinearLayout.LayoutParams weighted(Activity host) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = Theme.dp(host, 6);
        return lp;
    }

    private static View picker(Activity host, String label, String[] entries, int selected,
                               java.util.function.IntConsumer onChange) {
        return new Picker(host, label, entries, selected, onChange::accept);
    }

    private static View switchRow(Activity host, String title, String hint, String key,
                                  boolean fallback, Runnable after) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Theme.dp(host, 9), 0, Theme.dp(host, 9));

        LinearLayout texts = new LinearLayout(host);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(host);
        name.setText(title);
        name.setTextSize(14);
        name.setTextColor(Theme.FG);
        texts.addView(name);
        TextView note = new TextView(host);
        note.setText(hint);
        note.setTextSize(11);
        note.setTextColor(Theme.SUB);
        texts.addView(note);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final Switch toggle = new Switch(host);
        toggle.setChecked(App.prefs().getBoolean(key, fallback));
        Theme.tintSwitch(toggle);
        toggle.setOnCheckedChangeListener((v, checked) -> {
            App.prefs().edit().putBoolean(key, checked).apply();
            if (after != null) {
                after.run();
            }
        });
        row.addView(toggle);
        return row;
    }

    private static String[] labels(int[] values) {
        String[] out = new String[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = String.valueOf(values[i]);
        }
        return out;
    }

    private static String[] tempLabels() {
        String[] out = new String[TEMPERATURE.length];
        for (int i = 0; i < TEMPERATURE.length; i++) {
            out[i] = String.valueOf(TEMPERATURE[i]);
        }
        return out;
    }

    private static int indexOf(int[] values, int value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == value) {
                return i;
            }
        }
        return 0;
    }

    private static int tempIndex() {
        float value = LocalModel.temperature();
        int best = 0;
        float gap = Float.MAX_VALUE;
        for (int i = 0; i < TEMPERATURE.length; i++) {
            float diff = Math.abs(TEMPERATURE[i] - value);
            if (diff < gap) {
                gap = diff;
                best = i;
            }
        }
        return best;
    }

    /** 选中文件后复制进私有目录，再把路径写进 prefs。 */
    static void onPicked(final Activity host, final Uri uri) {
        if (uri == null) {
            return;
        }
        Toast.makeText(host, "正在复制模型，文件大的话要等一会儿…", Toast.LENGTH_LONG).show();
        new Thread(() -> {
            String name = "model.gguf";
            try {
                String last = uri.getLastPathSegment();
                if (last != null && last.toLowerCase(java.util.Locale.US).endsWith(".gguf")) {
                    name = last.substring(last.lastIndexOf('/') + 1);
                }
            } catch (Throwable ignored) {
            }
            File target = new File(LocalModel.modelsDir(), name);
            boolean ok = false;
            try (InputStream in = host.getContentResolver().openInputStream(uri);
                 OutputStream out = new java.io.FileOutputStream(target)) {
                if (in != null) {
                    byte[] buffer = new byte[1 << 20];
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                    }
                    ok = true;
                }
            } catch (Throwable error) {
                Logs.add("import model failed: " + error);
            }
            final boolean done = ok;
            final File copied = target;
            host.runOnUiThread(() -> {
                if (done) {
                    App.prefs().edit()
                            .putString("local_model_path", copied.getAbsolutePath())
                            .putString("local_model_name", copied.getName())
                            .apply();
                    Toast.makeText(host, "已导入 " + copied.getName(), Toast.LENGTH_SHORT).show();
                    host.recreate();
                } else {
                    Toast.makeText(host, "导入失败，看日志", Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }
}
