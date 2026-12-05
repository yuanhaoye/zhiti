package com.zhiti.roleplay;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 选模型：扫手机里已有的 gguf（harness mini 的 ModelScanDialog 移植）。
 *
 * 扫全盘需要「所有文件访问权限」；没给权限时只列应用私有目录，另外保留 SAF 导入。
 */
final class ModelPickDialog {

    private ModelPickDialog() {
    }

    static void show(final Activity host, final Runnable onPicked) {
        final LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView loading = new TextView(host);
        loading.setText("正在扫描手机里的 .gguf…");
        loading.setTextSize(12);
        loading.setTextColor(Theme.SUB);
        loading.setPadding(0, Theme.dp(host, 8), 0, Theme.dp(host, 8));
        box.addView(loading);

        final Sheet[] sheet = new Sheet[1];
        sheet[0] = new Sheet.Builder(host, "选择模型")
                .message("点一个文件直接用；长按可以删掉它。")
                .content(box)
                .only("关闭")
                .show();

        new Thread(() -> {
            final boolean allowed = ModelScanner.canScanStorage(host);
            final List<ModelScanner.Hit> hits = ModelScanner.scan(host);
            host.runOnUiThread(() -> fill(host, box, hits, allowed, onPicked, sheet));
        }, "scan-models").start();
    }

    private static void fill(final Activity host, LinearLayout box,
                             List<ModelScanner.Hit> hits, boolean allowed,
                             final Runnable onPicked, final Sheet[] sheet) {
        box.removeAllViews();

        final TextView status = new TextView(host);
        status.setTextSize(11);
        status.setTextColor(allowed ? Theme.SUB : Theme.WARN);
        status.setText(allowed ? "可扫描手机存储" : "只能看到应用目录；给权限后可扫描全盘");
        status.setPadding(0, 0, 0, Theme.dp(host, 6));
        box.addView(status);

        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, 0, 0, Theme.dp(host, 6));
        TextView grant = action(host, "授文件权限");
        grant.setOnClickListener(v -> {
            ModelScanner.requestAllFiles(host);
            sheet[0].dismiss();
        });
        actions.addView(grant, weighted());
        TextView importFile = action(host, "从文件导入");
        importFile.setOnClickListener(v -> {
            sheet[0].dismiss();
            android.content.Intent intent = new android.content.Intent(
                    android.content.Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            host.startActivityForResult(intent, LocalModelPanel.PICK);
        });
        actions.addView(importFile, weighted());
        box.addView(actions);

        Map<String, ModelScanner.Hit> unique = new LinkedHashMap<>();
        for (ModelScanner.Hit hit : hits) {
            String key = hit.name.toLowerCase(java.util.Locale.US);
            if (!unique.containsKey(key)) {
                unique.put(key, hit);
            }
        }
        if (unique.isEmpty()) {
            TextView empty = new TextView(host);
            empty.setText("没找到 .gguf。把模型放进手机，用「从文件导入」选一次。");
            empty.setTextSize(12);
            empty.setTextColor(Theme.SUB);
            empty.setPadding(0, Theme.dp(host, 10), 0, 0);
            box.addView(empty);
            return;
        }

        String current = LocalModel.modelPath();
        for (final ModelScanner.Hit hit : unique.values()) {
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(Theme.rounded(host,
                    hit.path.equals(current) ? Theme.SELECTED : Theme.CARD, 12));
            row.setPadding(Theme.dp(host, 12), Theme.dp(host, 10),
                    Theme.dp(host, 12), Theme.dp(host, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Theme.dp(host, 6);
            row.setLayoutParams(lp);

            TextView name = new TextView(host);
            name.setText(hit.name);
            name.setTextSize(14);
            name.setTextColor(Theme.FG);
            name.setTypeface(Typeface.DEFAULT,
                    hit.path.equals(current) ? Typeface.BOLD : Typeface.NORMAL);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            row.addView(name);

            TextView meta = new TextView(host);
            meta.setText(Math.round(hit.size / 1048576f) + " MB · "
                    + shortPath(host, hit.path));
            meta.setTextSize(11);
            meta.setTextColor(Theme.SUB);
            meta.setSingleLine(true);
            meta.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            row.addView(meta);

            row.setOnClickListener(v -> {
                sheet[0].dismiss();
                App.prefs().edit()
                        .putString("local_model_path", hit.path)
                        .putString("local_model_name", hit.name)
                        .apply();
                onPicked.run();
            });
            row.setOnLongClickListener(v -> {
                sheet[0].dismiss();
                confirmDelete(host, hit, onPicked);
                return true;
            });
            Theme.pressable(row);
            box.addView(row);
        }
    }

    private static void confirmDelete(final Activity host, final ModelScanner.Hit hit,
                                      final Runnable onPicked) {
        new Sheet.Builder(host, "删除这个模型文件？")
                .message(hit.name + "\n" + Math.round(hit.size / 1048576f) + " MB\n删了就没了，重新下载很费流量。")
                .destructive()
                .cancel("留着", null)
                .confirm("删除", () -> {
                    boolean ok = new File(hit.path).delete();
                    Toast.makeText(host, ok ? "已删除" : "删不掉：没有权限或文件正被占用",
                            Toast.LENGTH_SHORT).show();
                    if (ok && hit.path.equals(LocalModel.modelPath())) {
                        App.prefs().edit()
                                .putString("local_model_path", "")
                                .putString("local_model_name", "")
                                .apply();
                    }
                    onPicked.run();
                })
                .show();
    }

    private static String shortPath(Activity host, String path) {
        String text = path;
        int cut = text.indexOf("/Android/data/");
        if (cut > 0) {
            text = "…" + text.substring(cut);
        }
        String app = App.dir("models").getAbsolutePath();
        if (path.startsWith(app)) {
            return "应用目录";
        }
        if (text.contains("/Download/")) {
            return "下载目录";
        }
        return text.length() > 42 ? "…" + text.substring(text.length() - 42) : text;
    }

    private static TextView action(Activity host, String text) {
        TextView view = new TextView(host);
        view.setText(text);
        view.setTextSize(13);
        view.setTextColor(Theme.PRIMARY);
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, Theme.dp(host, 8), 0, Theme.dp(host, 8));
        view.setBackground(Theme.outlined(host, 0x00000000, Theme.LINE, 12));
        Theme.pressable(view);
        return view;
    }

    private static LinearLayout.LayoutParams weighted() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = 6;
        return lp;
    }
}
