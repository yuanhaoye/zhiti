package com.zhiti.roleplay;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 只做一件事：把一段 messages 发给后端（本地 llama-server / 账号 / 自定义接口），
 * 流式把正文吐回来。没有工具、没有引擎，永远只是纯文字。
 *
 * forceCloud 的那些实例专供记忆蒸馏、世界与背景生成、主动开口判定使用：
 * 即使当前对话跑在本地模型上，这些「扶正」调用也走云端。
 */
final class ChatClient {

    interface Stream {
        /** 累计正文（不是增量），界面直接 setText。 */
        void onDelta(String text);

        void onDone(String full, double tokensPerSecond);

        void onError(String message);
    }

    private static final Handler UI = new Handler(Looper.getMainLooper());

    private final boolean forceCloud;

    private volatile HttpURLConnection active;
    private volatile boolean cancelled;

    ChatClient() {
        this.forceCloud = false;
    }

    ChatClient(boolean forceCloud) {
        this.forceCloud = forceCloud;
    }

    static volatile int lastCode;
    static volatile String lastDetail = "";
    /** 上一次一轮的速度/首字耗时/用量：输入框下面的状态条用。 */
    static volatile double lastSpeed;
    static volatile long lastTtftMs;
    static volatile int lastPrompt;
    static volatile int lastCompletion;

    void cancel() {
        cancelled = true;
        HttpURLConnection connection = active;
        if (connection != null) {
            try {
                connection.disconnect();
            } catch (Throwable ignored) {
            }
        }
        active = null;
    }

    void send(List<Store.Msg> messages, int maxTokens, Stream stream) {
        send(messages, "", maxTokens, stream);
    }

    void send(List<Store.Msg> messages, String system, int maxTokens, Stream stream) {
        cancelled = false;
        // 每次请求续一次，生成再久也不会让 CPU 睡过去
        Awake.touch();
        String problem = Backend.problem(forceCloud);
        if (!problem.isEmpty()) {
            fail(stream, problem);
            return;
        }
        final boolean local = Backend.local() && !forceCloud;
        // forceCloud 且当前档位是本地时，改走账号（登录过）或自定义接口。
        final boolean account = !local
                && (Backend.account() || (forceCloud && Backend.local() && Account.loggedIn()));
        final String url = local
                ? "http://127.0.0.1:" + LocalModel.port() + "/v1/chat/completions"
                : (account ? Account.CHAT : customUrl(Backend.baseUrl()));
        final String token = local ? "" : (account ? Account.token() : Backend.apiKey());
        final String model = local
                ? "local"
                : (account ? App.prefs().getString("account_model", Backend.ACCOUNT_MODEL) : Backend.model());
        final JSONArray wire = new JSONArray();
        try {
            if (system != null && !system.trim().isEmpty()) {
                JSONObject head = new JSONObject();
                head.put("role", "system");
                head.put("content", system);
                wire.put(head);
            }
            for (Store.Msg message : messages) {
                JSONObject item = new JSONObject();
                item.put("role", message.role);
                item.put("content", message.content);
                wire.put(item);
            }
        } catch (Throwable error) {
            fail(stream, "请求构造失败");
            return;
        }
        final int budget = maxTokens <= 0 ? 512 : maxTokens;
        final long requestAt = System.currentTimeMillis();
        // 云端不报 usage 时（自定义接口常见）用字数估一个，本地不计账。
        final int estimatedIn = Tokens.estimate(system) + Tokens.estimate(messages, 0);
        new Thread(() -> {
            HttpURLConnection connection = null;
            try {
                JSONObject body = new JSONObject();
                body.put("model", model);
                if (local) {
                    body.put("temperature", LocalModel.temperature());
                    // Qwen3.x 默认会先写一大段思考；关掉才拿得到正文。
                    JSONObject kwargs = new JSONObject();
                    kwargs.put("enable_thinking", LocalModel.thinking());
                    body.put("chat_template_kwargs", kwargs);
                }
                body.put("stream", true);
                // 云端/自定义接口不再写 max_tokens：CSS/HTML 会被截断；
                // 生成长度交给 prompt 约束，本地模型仍用面板里的上限。
                if (local) {
                    body.put("max_tokens", LocalModel.maxTokens());
                }
                body.put("messages", wire);
                if (account) {
                    JSONObject thinking = new JSONObject();
                    thinking.put("type", "disabled");
                    body.put("thinking", thinking);
                    JSONObject options = new JSONObject();
                    options.put("include_usage", true);
                    body.put("stream_options", options);
                } else if (!local) {
                    // 自定义接口：火山方舟的模型默认开思考，会先写几百字再开口
                    //（实测同一句话 12.9s vs 1.9s）。其他家不认识这个字段，别乱发。
                    String base = Backend.baseUrl() == null ? "" : Backend.baseUrl();
                    boolean ark = base.contains("volces.com");
                    boolean scope = base.contains("modelscope");
                    boolean wantThink = App.prefs().getBoolean("custom_think", false);
                    if (ark && !wantThink) {
                        JSONObject thinking = new JSONObject();
                        thinking.put("type", "disabled");
                        body.put("thinking", thinking);
                    }
                    if (scope) {
                        // ModelScope 的 Qwen3.x 默认先写 reasoning_content，
                        // 正文迟迟不来；enable_thinking=false 就直说。
                        body.put("enable_thinking", wantThink);
                    }
                }
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                connection = (HttpURLConnection) new URL(url).openConnection();
                active = connection;
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(15_000);
                connection.setReadTimeout(180_000);
                connection.setRequestProperty("Content-Type", "application/json");
                if (local) {
                    // llama-server on loopback needs no credentials.
                } else if (account) {
                    connection.setRequestProperty("x-dsh-auth-token", token == null ? "" : token);
                } else if (token != null && token.length() > 0) {
                    connection.setRequestProperty("Authorization", "Bearer " + token);
                }
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(payload);
                }

                int code = connection.getResponseCode();
                lastCode = code;
                if (code != 200) {
                    String detail = "";
                    try (InputStream err = connection.getErrorStream()) {
                        if (err != null) {
                            detail = readAll(err);
                        }
                    } catch (Throwable ignored) {
                    }
                    if (code == 401 || code == 403) {
                        if (account) {
                            Account.forget();
                            fail(stream, "账号登录已失效，请在设置里重新登录");
                        } else {
                            fail(stream, "API Key 无效或被拒绝（HTTP " + code + "）");
                        }
                        return;
                    }
                    if (local && code == 503) {
                        fail(stream, "本地模型还在加载，等十几秒再发");
                        return;
                    }
                    String shown = detail.trim().replace('\n', ' ');
                    if (shown.length() > 160) {
                        shown = shown.substring(0, 160) + "…";
                    }
                    fail(stream, "HTTP " + code + (shown.isEmpty() ? "" : " · " + shown));
                    return;
                }

                StringBuilder full = new StringBuilder();
                long firstAt = 0;
                int completion = 0;
                int prompt = 0;
                String streamError = null;
                try (InputStream in = connection.getInputStream();
                     BufferedReader reader = new BufferedReader(
                             new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (cancelled) {
                            return;
                        }
                        if (!line.startsWith("data:")) {
                            continue;
                        }
                        String data = line.substring(5).trim();
                        if (data.isEmpty() || "[DONE]".equals(data)) {
                            continue;
                        }
                        JSONObject chunk = new JSONObject(data);
                        JSONObject error = chunk.optJSONObject("error");
                        if (error != null) {
                            streamError = error.optString("message", "服务返回错误");
                            break;
                        }
                        JSONArray choices = chunk.optJSONArray("choices");
                        if (choices != null && choices.length() > 0) {
                            JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
                            if (delta != null && delta.has("content") && !delta.isNull("content")) {
                                String piece = delta.optString("content", "");
                                if (!piece.isEmpty()) {
                                    if (firstAt == 0) {
                                        firstAt = System.currentTimeMillis();
                                    }
                                    full.append(piece);
                                    final String text = full.toString();
                                    UI.post(() -> stream.onDelta(text));
                                }
                            }
                        }
                        String finish = null;
        try {
            JSONObject first = chunk.optJSONArray("choices") == null || chunk.optJSONArray("choices").length() == 0
                    ? null : chunk.optJSONArray("choices").optJSONObject(0);
            if (first != null) {
                finish = first.optString("finish_reason", "");
            }
        } catch (Throwable ignored) {
        }
        if ("length".equals(finish)) {
            Logs.add("chat: 输出被 max_tokens 截断（" + full.length() + " 字）");
        }
        JSONObject usage = chunk.optJSONObject("usage");
                        if (usage != null) {
                            completion = usage.optInt("completion_tokens", completion);
                            prompt = usage.optInt("prompt_tokens", prompt);
                        }
                    }
                }
                if (streamError != null) {
                    fail(stream, streamError);
                    return;
                }
                String answer = display(full.toString());
                if (!local) {
                    // 账号接口会带 usage；自定义接口不报时退化成估算，界面标「估算」。
                    int in = prompt > 0 ? prompt : estimatedIn;
                    int out = completion > 0 ? completion : Tokens.estimate(answer);
                    TokenMeter.add(in, out, prompt > 0 || completion > 0);
                }
                double rate = 0;
                if (completion > 0 && firstAt > 0) {
                    double seconds = (System.currentTimeMillis() - firstAt) / 1000.0;
                    if (seconds > 0.05) {
                        rate = completion / seconds;
                    }
                }
                if (rate <= 0 && firstAt > 0 && !answer.isEmpty()) {
                    // 本地 llama-server 不报 usage 时，按字数估一个速度，别让状态条一直 -- 
                    double seconds = (System.currentTimeMillis() - firstAt) / 1000.0;
                    if (seconds > 0.05) {
                        rate = Tokens.estimate(answer) / seconds;
                    }
                }
                final double speed = rate;
                lastSpeed = speed;
                lastTtftMs = firstAt > 0 ? firstAt - requestAt : 0;
                lastPrompt = prompt > 0 ? prompt : estimatedIn;
                lastCompletion = completion > 0 ? completion : Tokens.estimate(answer);
                UI.post(() -> stream.onDone(answer, speed));
            } catch (Throwable error) {
                if (!cancelled) {
                    fail(stream, error.getClass().getSimpleName());
                }
            } finally {
                if (connection != null && connection == active) {
                    active = null;
                }
            }
        }, "roleplay-chat").start();
    }

    /** 用户自定义接口：容忍带不带 /v1、带不带 /chat/completions。 */
    static String customUrl(String base) {
        String value = base == null ? "" : base.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.endsWith("/chat/completions")) {
            return value;
        }
        if (value.endsWith("/v1")) {
            return value + "/chat/completions";
        }
        // 火山方舟这类接口的基址是 /api/v3，再补 /v1 就 404 了
        if (value.matches(".*/v\\d+[a-z]*$")) {
            return value + "/chat/completions";
        }
        return value + "/v1/chat/completions";
    }

    /** 有些模板会吐空的思考块，别显示。 */
    static String display(String text) {
        String value = text == null ? "" : text;
        int close = value.indexOf("</think>");
        if (close >= 0) {
            value = value.substring(close + "</think>".length());
        }
        return value.replace("<think>", "").replace("</think>", "").trim();
    }

    static String readAll(InputStream in) throws Exception {
        StringBuilder out = new StringBuilder();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(line);
        }
        return out.toString();
    }

    private static void fail(Stream stream, String message) {
        UI.post(() -> stream.onError(message));
    }
}
