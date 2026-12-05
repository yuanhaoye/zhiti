package com.zhiti.roleplay;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Local GGUF inference through the bundled llama-server binary.
 *
 * Defaults come from measurements on a Snapdragon 8s Gen 3: six threads beat
 * eight (big/little scheduling), and a reasoning model must run with thinking
 * disabled or it spends the whole budget inside the reasoning block. The
 * server speaks the OpenAI protocol, so the harness reaches it exactly like a
 * cloud provider.
 */
final class LocalModel {

    static final int DEFAULT_PORT = 62148;
    static final int DEFAULT_CTX = 2048;
    static final int DEFAULT_THREADS = 6;
    static final int DEFAULT_MAX_TOKENS = 512;
    static final float DEFAULT_TEMPERATURE = 0.7f;

    interface Status {
        void onStatus(boolean running, String detail);
    }

    private LocalModel() {
    }

    static SharedPreferences prefs() {
        return App.prefs();
    }

    static String modelName() {
        return prefs().getString("local_model_name", "");
    }

    static String modelPath() {
        return prefs().getString("local_model_path", "");
    }

    static int ctx() {
        return prefs().getInt("local_ctx", DEFAULT_CTX);
    }

    static int threads() {
        return prefs().getInt("local_threads", DEFAULT_THREADS);
    }

    static boolean thinking() {
        return prefs().getBoolean("local_thinking", false);
    }



    /**
     * Option B: look up facts and old segments when the question sounds like a
     * recall, or when it names something the memory axis knows about. On by
     * default now that the lookup is capped (240 tokens / 6 items / 80 ms).
     */
    static boolean recallLookup() {
        return prefs().getBoolean("recall_lookup", true);
    }

    /** Trim pleasantries and restatement: fewer tokens, same information. */

    /** How full the context may get before a segment is closed: 30, 45 or 60. */
    static int compactPercent() {
        int value = prefs().getInt("compact_percent", 45);
        return value < 20 || value > 80 ? 45 : value;
    }

    /** Always CPU: the Vulkan backend segfaults on this Adreno at first inference. */
    static boolean vulkan() {
        return false;
    }

    static int maxTokens() {
        return prefs().getInt("local_max_tokens", DEFAULT_MAX_TOKENS);
    }

    static float temperature() {
        return prefs().getFloat("local_temperature", DEFAULT_TEMPERATURE);
    }


    /** Tokens of history allowed in one request (older turns are dropped). */

    private static int generation;

    /** Bumped on every server start so chat state can detect a fresh KV. */
    static int generation() {
        return generation;
    }

    static int port() {
        int port = prefs().getInt("local_port", DEFAULT_PORT);
        return port == 8081 ? DEFAULT_PORT : port;
    }

    static boolean enabled() {
        return prefs().getBoolean("local_enabled", false);
    }

    /** Where a picked model is copied for fast mmap loading. */
    static File modelsDir() {
        File dir = App.dir("models");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    static File modelFile() {
        String path = modelPath();
        return path.isEmpty() ? null : new File(path);
    }

    /** Where the saved KV of the single slot lives (see slot()). */
    static File slotDir() {
        File dir = App.dir("slot-cache");
        if (!dir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    /**
     * Disk KV cache switch. Measured on device: restore reports n_restored and
     * reads 68 MB in 80 ms, but the next request still evaluates the whole
     * prompt from token 0 (the server logs "cache_reuse is not supported by
     * this context"), so it bought 68 MB of writes and reads for nothing.
     */
    static final boolean SLOT_CACHE = false;

    /**
     * Saves or restores the single slot's KV cache ("save" / "restore").
     *
     * Restoring turns the 800-token prefix into a disk read. Without it the
     * first question after a restart re-evaluates that prefix at ~30 tok/s,
     * which is the 27 s the user sees before the first token.
     */
    static boolean slot(String action, String name) {
        if (!SLOT_CACHE) {
            return false;
        }
        java.net.HttpURLConnection connection = null;
        try {
            String url = "http://127.0.0.1:" + port() + "/slots/0?action=" + action;
            connection = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(2000);
            connection.setReadTimeout(120000);
            connection.setRequestProperty("Content-Type", "application/json");
            // The slot endpoint takes the file name in the body, not the query.
            byte[] payload = ("{\"filename\":\"" + name + "\"}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            try (java.io.OutputStream out = connection.getOutputStream()) {
                out.write(payload);
            }
            int code = connection.getResponseCode();
            if (code >= 200 && code < 300) {
                String body = "";
                try (java.io.InputStream in = connection.getInputStream()) {
                    body = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
                if (body.length() > 120) {
                    body = body.substring(0, 120);
                }
                Logs.add("slot: " + action + " ok " + body);
                return true;
            }
            Logs.add("slot: " + action + " returned " + code);
            return false;
        } catch (Throwable t) {
            Logs.add("slot: " + action + " failed " + t);
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    static boolean hasModel() {
        File file = modelFile();
        return file != null && file.isFile() && file.length() > 0;
    }

    /** The OpenAI-compatible base URL the harness should use. */
    static String baseUrl() {
        return "http://127.0.0.1:" + port() + "/v1";
    }

    private static void waitForExit(Process process, long millis) {
        if (process == null) {
            return;
        }
        try {
            process.waitFor(millis, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        }
    }

    static synchronized boolean start(Context context) {
        if (!hasModel()) {
            Logs.add("local: no model selected");
            return false;
        }
        // A running server already owns the KV cache; restarting it would throw
        // that away and force the next reply to re-read the whole transcript.
        if (running() && healthState() != LOADING) {
            Logs.add("local: already running, keeping the loaded model");
            return true;
        }
        Process previous = LocalRuntime.process;
        stop();
        // A stopped server needs a moment to release the listening port,
        // otherwise the restart fails to bind and looks like "won't start".
        waitForExit(previous, 2000);
        try {
            Thread.sleep(350);
        } catch (InterruptedException ignored) {
        }
        File bin = new File(context.getApplicationInfo().nativeLibraryDir,
                vulkan() ? "libllamaserver_vk.so" : "libllamaserver.so");
        // Keep the workers off the two little cores: same thread count, faster
        // cores, and less migration churn while decoding.
        String prefix = new File("/system/bin/taskset").exists() ? "taskset fc " : "";
        String cmd = prefix + bin.getAbsolutePath()
                + " -m " + quote(modelFile().getAbsolutePath())
                + " --host 127.0.0.1 --port " + port()
                + " -c " + ctx()
                + " -t " + threads()
                // Small batches fit the phone caches, and quantized KV halves the
                // memory the context needs; both measured faster than defaults.
                + (vulkan() && prefs().getString("vk_env", "").contains("smallbatch")
                        ? " -b 128 -ub 64" : " -b 512 -ub 512")
                + " -ctk q8_0 -ctv q8_0"
                + " --parallel 1"
                + " -fa on"
                + " -tb 6"
                // --cache-reuse is rejected by this build (fused attention turns
                // reuse off at load time), and the slot cache measured slower
                // than a plain re-prefill; neither flag is passed any more.
                + " --jinja"
                + (vulkan() ? " -ngl 99" : "");
        Logs.add("local: " + cmd.replace(modelFile().getAbsolutePath(), modelName()));
        try {
            ProcessBuilder builder = new ProcessBuilder("sh", "-c", cmd);
            builder.redirectErrorStream(true);
            builder.directory(modelsDir());
            // Android leaves HOME unset; the binary uses it for its cache dir.
            String home = context.getFilesDir().getAbsolutePath();
            java.io.File cacheDir = new java.io.File(home, "llama-cache");
            //noinspection ResultOfMethodCallIgnored
            cacheDir.mkdirs();
            builder.environment().put("HOME", home);
            builder.environment().put("LLAMA_CACHE", cacheDir.getAbsolutePath());
            builder.environment().put("TMPDIR", context.getCacheDir().getAbsolutePath());
            if (vulkan()) {
                // Adreno rejects several shader families; each can be switched off
                // separately so a failing pipeline can be narrowed down at runtime.
                String off = prefs().getString("vk_env", "");
                if (off.contains("f16")) {
                    builder.environment().put("GGML_VK_DISABLE_F16", "1");
                }
                if (off.contains("bf16")) {
                    builder.environment().put("GGML_VK_DISABLE_BFLOAT16", "1");
                }
                if (off.contains("coopmat2")) {
                    builder.environment().put("GGML_VK_DISABLE_COOPMAT2", "1");
                }
                if (off.contains("coopmat")) {
                    builder.environment().put("GGML_VK_DISABLE_COOPMAT", "1");
                }
                if (off.contains("dot")) {
                    builder.environment().put("GGML_VK_DISABLE_INTEGER_DOT_PRODUCT", "1");
                }
            }
            LocalRuntime.process = builder.start();
            generation++;
            LocalRuntime.pump(LocalRuntime.process, "local");
            prefs().edit().putBoolean("local_enabled", true).apply();
            return true;
        } catch (Throwable t) {
            Logs.add("local: start failed " + t);
            return false;
        }
    }

    static synchronized void stop() {
        // destroyForcibly below guarantees the port is released promptly.

        Process process = LocalRuntime.process;
        LocalRuntime.process = null;
        if (process == null) {
            return;
        }
        try {
            process.destroy();
            if (!process.waitFor(1200, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                process.waitFor(800, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        } catch (Throwable ignored) {
        }
        // taskset wraps the binary, so the child handle can die while the real
        // server keeps the port. Sweep by name so a restart can bind again.
        try {
            new ProcessBuilder("sh", "-c", "pkill -f libllamaserver").start()
                    .waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        }
        try {
            Thread.sleep(250);
        } catch (InterruptedException ignored) {
        }
        prefs().edit().putBoolean("local_enabled", false).apply();
        Logs.add("local: stopped");
    }

    static boolean running() {
        Process process = LocalRuntime.process;
        if (process == null) {
            return false;
        }
        try {
            process.exitValue();
            return false;
        } catch (IllegalThreadStateException alive) {
            return true;
        }
    }

    static final int STOPPED = 0;
    static final int LOADING = 1;
    static final int READY = 2;

    /**
     * llama-server answers 503 while it loads and refuses the connection until
     * it starts listening, so "not ready yet" must not be reported as "stopped".
     */
    static int healthState() {
        if (!running()) {
            return STOPPED;
        }
        HttpURLConnection connection = null;
        try {
            URL url = new URL("http://127.0.0.1:" + port() + "/props");
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(1200);
            connection.setReadTimeout(2400);
            int code = connection.getResponseCode();
            return code == 200 ? READY : LOADING;
        } catch (Throwable t) {
            return LOADING;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
