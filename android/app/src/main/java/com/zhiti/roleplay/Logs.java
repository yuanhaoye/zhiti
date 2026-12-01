package com.zhiti.roleplay;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/** Ring buffer + file sink for runtime output, shared by the service and the UI. */
public final class Logs {

    public interface Listener {
        void onLog(String line);
    }

    private static final int MAX_LINES = 3000;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final SimpleDateFormat TS = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private static FileWriter writer;
    private static final Object LOCK = new Object();

    private Logs() {
    }

    public static void init(File dir) {
        synchronized (LOCK) {
            if (!dir.isDirectory()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            try {
                File file = new File(dir, "harness.log");
        // Keep one previous generation: an unbounded log made /log and the
        // device's storage grow without limit across weeks of use.
        if (file.isFile() && file.length() > 2L * 1024 * 1024) {
            File old = new File(dir, "harness.log.1");
            if (old.isFile()) {
                old.delete();
            }
            file.renameTo(old);
        }
        writer = new FileWriter(file, true);
            } catch (IOException ignored) {
                writer = null;
            }
        }
    }

    public static void add(String line) {
        String stamped = "[" + TS.format(new Date()) + "] " + line;
        synchronized (LOCK) {
            LINES.addLast(stamped);
            while (LINES.size() > MAX_LINES) {
                LINES.removeFirst();
            }
            if (writer != null) {
                try {
                    writer.write(stamped);
                    writer.write('\n');
                    writer.flush();
                } catch (IOException ignored) {
                }
            }
        }
        android.util.Log.i("ZHITI", stamped);
        for (Listener l : LISTENERS) {
            try {
                l.onLog(stamped);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void add(Throwable t) {
        add(t.getClass().getSimpleName() + ": " + t.getMessage());
        for (StackTraceElement e : t.getStackTrace()) {
            add("    at " + e);
        }
    }

    public static List<String> tail(int n) {
        synchronized (LOCK) {
            List<String> out = new ArrayList<>();
            int skip = Math.max(0, LINES.size() - n);
            int i = 0;
            for (String l : LINES) {
                if (i++ >= skip) {
                    out.add(l);
                }
            }
            return out;
        }
    }

    public static void addListener(Listener l) {
        LISTENERS.addIfAbsent(l);
    }

}
