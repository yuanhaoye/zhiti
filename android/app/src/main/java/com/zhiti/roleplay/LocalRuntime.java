package com.zhiti.roleplay;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/** Owns the llama-server process and mirrors its output into the log ring. */
final class LocalRuntime {

    static volatile Process process;

    private LocalRuntime() {
    }

    static void pump(final Process target, final String tag) {
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(target.getInputStream()))) {
                String line;
                while ((line = in.readLine()) != null) {
                    Logs.add(tag + ": " + line);
                }
            } catch (Throwable ignored) {
            }
        }, "local-log");
        reader.setDaemon(true);
        reader.start();
    }
}
