package com.zhiti.roleplay;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Finds GGUF files on shared storage so the user can pick one without SAF. */
final class ModelScanner {

    static final class Hit {
        final String path;
        final String name;
        final long size;

        Hit(String path, String name, long size) {
            this.path = path;
            this.name = name;
            this.size = size;
        }
    }

    private ModelScanner() {
    }

    /** All-files access, otherwise only app-private and app-external directories. */
    static boolean canScanStorage(Context context) {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    static List<Hit> scan(Context context) {
        List<Hit> hits = new ArrayList<>();
        // The same directory can be reached through several APIs, so roots and
        // results are both deduplicated by canonical path.
        java.util.LinkedHashSet<String> roots = new java.util.LinkedHashSet<>();
        java.util.HashSet<String> seenFiles = new java.util.HashSet<>();

        // Always reachable without extra permissions.
        File appModels = LocalModel.modelsDir();
        roots.add(appModels.getAbsolutePath());
        File external = context.getExternalFilesDir(null);
        if (external != null) {
            roots.add(external.getAbsolutePath());
        }

        if (canScanStorage(context)) {
            File primary = Environment.getExternalStorageDirectory();
            if (primary != null) {
                roots.add(primary.getAbsolutePath());
            }
            File[] volumes = context.getExternalFilesDirs(null);
            if (volumes != null) {
                for (File volume : volumes) {
                    if (volume == null) {
                        continue;
                    }
                    String path = volume.getAbsolutePath();
                    int cut = path.indexOf("/Android/");
                    if (cut > 0) {
                        roots.add(path.substring(0, cut));
                    }
                }
            }
        }

        for (String root : roots) {
            walk(new File(root), 3, hits, seenFiles);
            if (hits.size() >= 120) {
                break;
            }
        }
        Collections.sort(hits, (a, b) -> Long.compare(b.size, a.size));
        return hits;
    }

    private static void walk(File dir, int depth, List<Hit> out, java.util.Set<String> seen) {
        if (dir == null || depth < 0 || out.size() >= 120) {
            return;
        }
        File[] children;
        try {
            children = dir.listFiles();
        } catch (Throwable t) {
            return;
        }
        if (children == null) {
            return;
        }
        String canonicalDir;
        try {
            canonicalDir = dir.getCanonicalPath();
        } catch (Throwable t) {
            canonicalDir = dir.getAbsolutePath();
        }
        if (!seen.add("dir:" + canonicalDir)) {
            return;
        }
        for (File child : children) {
            if (out.size() >= 120) {
                return;
            }
            String name = child.getName();
            if (name.startsWith(".") || "Android".equals(name) && depth > 0) {
                if (!name.toLowerCase().endsWith(".gguf")) {
                    continue;
                }
            }
            if (child.isDirectory()) {
                walk(child, depth - 1, out, seen);
            } else if (name.toLowerCase().endsWith(".gguf")) {
                String canonical;
                try {
                    canonical = child.getCanonicalPath();
                } catch (Throwable t) {
                    canonical = child.getAbsolutePath();
                }
                if (seen.add("file:" + canonical)) {
                    out.add(new Hit(child.getAbsolutePath(), name, child.length()));
                }
            }
        }
    }

    /** Opens the system screen that grants "all files access" to this app. */
    static void requestAllFiles(android.app.Activity activity) {
        try {
            android.content.Intent intent = new android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        } catch (Throwable t) {
            try {
                activity.startActivity(new android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable ignored) {
            }
        }
    }
}
