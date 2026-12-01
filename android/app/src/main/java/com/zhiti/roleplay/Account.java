package com.zhiti.roleplay;

import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/**
 * DeepSeek 账号登录：移植自 harness 桌面版的 OAuth2 + PKCE 流程。
 *
 * <p>流程与 harness 完全一致：先向 platform.deepseek.com 申请授权地址
 * （auth_init），用系统 WebView 打开；平台授权后重定向到本机回环
 * http://127.0.0.1:PORT/oauth/callback?code=..&state=..，应用用
 * code_verifier 换取 token（auth_exchange），token 只存在本机。
 *
 * <p>token 随请求放在 {@code x-dsh-auth-token} 头里，过期（401 / code 40003）
 * 就清掉本地凭证。
 */
final class Account {

    static final String ORIGIN = "https://platform.deepseek.com";
    static final String INFERENCE = "https://api.deepseek.com";
    /** Anthropic Messages 兼容入口，harness 官方也走这里。 */
    static final String ANTHROPIC = INFERENCE + "/anthropic";
    /** OpenAI 兼容入口；实测账号 token 也能直接用它，SSE 形状和本地模型一致。 */
    static final String CHAT = INFERENCE + "/v1/chat/completions";
    /** 账号模型目录。 */
    static final String MODELS = INFERENCE + "/models";

    private static final String PREFS = "account";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile ServerSocket callback;
    private static volatile boolean cancelled;

    interface Login {
        /** 授权地址已就绪，交给 WebView 打开。 */
        void onUrl(String url);

        /** 登录完成，name / contact / balance 可能为空串。 */
        void onProfile(String name, String contact, String balance);

        void onError(String message);
    }

    private Account() {
    }

    // ---------------------------------------------------------------- 状态

    static SharedPreferences prefs() {
        return App.context().getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE);
    }

    static String token() {
        return prefs().getString("token", "");
    }

    static boolean loggedIn() {
        return token().length() > 0;
    }

    static String name() {
        return prefs().getString("name", "");
    }

    static String contact() {
        return prefs().getString("contact", "");
    }

    static String balance() {
        return prefs().getString("balance", "");
    }

    /** 平台说凭证失效时清掉本地登录态，界面会回到“未登录”。 */
    static void forget() {
        clearAuth();
    }

    /** 清登录态但保留设备标识：清掉 device_id 会让平台把每次登录当成新设备。 */
    private static void clearAuth() {
        String device = prefs().getString("device_id", "");
        prefs().edit()
                .clear()
                .putBoolean("imported", true)
                .putString("device_id", device)
                .apply();
        // 退出后连网页里的登录态一起清掉：cookie / localStorage 留着的话，
        // 再点登录会直接是已登录页面，看不到输入框。
        try {
            android.webkit.CookieManager cookies = android.webkit.CookieManager.getInstance();
            cookies.removeAllCookies(null);
            cookies.flush();
        } catch (Throwable ignored) {
        }
        try {
            android.webkit.WebStorage.getInstance().deleteAllData();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 嵌套网页登录的兜底：平台页登录成功会把令牌写进 localStorage，
     * WebView 捞出来交给这里。页面里长得像令牌的字符串很多，
     * 必须真的能用它读回账号资料才算登录成功。
     */
    static boolean acceptWebToken(String candidate) {
        if (candidate == null) {
            return false;
        }
        String value = candidate.trim();
        if (value.length() < 24 || value.length() > 200 || value.indexOf(' ') >= 0) {
            return false;
        }
        try {
            JSONObject user = call("GET", ORIGIN + "/auth-api/v0/users/current", null, value);
            boolean known = user.optString("id", "").length() > 0
                    || user.optString("email", "").length() > 0
                    || user.optString("mobile", "").length() > 0
                    || user.optString("mobile_number", "").length() > 0;
            if (!known) {
                return false;
            }
        } catch (Throwable error) {
            return false;
        }
        prefs().edit().putString("token", value).putString("issuer", ORIGIN)
                .putBoolean("imported", true).apply();
        fetchProfile(value);
        return true;
    }

    /**
     * 旧版 harness 把账号授权留在同一个 files/dsh-home 里，读到就直接复用：
     * 升级后不必再走一遍浏览器登录。
     */
    static boolean importLegacy() {
        if (loggedIn() || prefs().getBoolean("imported", false)) {
            return false;
        }
        try {
            java.io.File file = new java.io.File(App.accountDir(), ".credentials.yaml");
            if (!file.isFile()) {
                return false;
            }
            String text = new String(java.nio.file.Files.readAllBytes(file.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            int at = text.indexOf("deepseek-account-platform/default:");
            if (at < 0) {
                return false;
            }
            int key = text.indexOf("token:", at);
            if (key < 0) {
                return false;
            }
            String value = text.substring(key + "token:".length());
            int end = value.indexOf('\n');
            if (end > 0) {
                value = value.substring(0, end);
            }
            value = value.trim();
            if (value.length() > 1 && (value.startsWith("\"") || value.startsWith("'"))) {
                value = value.substring(1, value.length() - 1);
            }
            if (value.length() < 16) {
                return false;
            }
            prefs().edit().putString("token", value).apply();
            try {
                fetchProfile(value);
            } catch (Throwable ignored) {
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ---------------------------------------------------------------- 登录

    /** 开始一次登录；回调都在主线程。重复调用会被忽略。 */
    static void login(Login cb) {
        if (callback != null) {
            return;
        }
        cancelled = false;
        Thread worker = new Thread(() -> runLogin(cb), "account-login");
        worker.setDaemon(true);
        worker.start();
    }

    /** 关闭回调端口；用户中途退出登录窗口时调用。 */
    static void cancel() {
        cancelled = true;
        ServerSocket server = callback;
        callback = null;
        if (server != null) {
            try {
                server.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static void runLogin(Login cb) {
        ServerSocket server = null;
        try {
            server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            server.setSoTimeout(300_000);
            callback = server;
            String redirect = "http://127.0.0.1:" + server.getLocalPort() + "/oauth/callback";

            String verifier = randomToken();
            String state = randomToken();
            String challenge = base64(sha256(verifier));

            JSONObject init = new JSONObject()
                    .put("code_challenge", challenge)
                    .put("code_challenge_method", "S256")
                    .put("state", state)
                    .put("redirect_uri", redirect)
                    .put("locale", locale())
                    .put("login_source", "web");
            JSONObject opened = call("POST", ORIGIN + "/auth-api/v0/dsh/auth_init", init, null);
            String authorize = opened.optString("authorize_url", "");
            if (authorize.length() == 0 || !authorize.contains("/dsh/authorize")) {
                throw new IOException("平台没有返回登录地址");
            }
            main(() -> cb.onUrl(authorize));

            String code = awaitCode(server, state);
            JSONObject exchanged = call("POST", ORIGIN + "/auth-api/v0/dsh/auth_exchange",
                    new JSONObject()
                            .put("code", code)
                            .put("code_verifier", verifier)
                            .put("redirect_uri", redirect)
                            .put("device_id", deviceId())
                            .put("device_model", deviceModel())
                            .put("os_version", Build.VERSION.RELEASE),
                    null);
            String token = exchanged.optString("token", "");
            if (token.length() == 0) {
                throw new IOException("平台没有返回访问令牌");
            }
            prefs().edit().putString("token", token).putString("issuer", ORIGIN).apply();
            String[] profile = fetchProfile(token);
            main(() -> cb.onProfile(profile[0], profile[1], profile[2]));
        } catch (final Throwable error) {
            if (!cancelled) {
                main(() -> cb.onError(describe(error)));
            }
        } finally {
            callback = null;
            if (server != null) {
                try {
                    server.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** 等浏览器打回来；WebView 可能先请求 favicon，所以循环到拿到 code 为止。 */
    private static String awaitCode(ServerSocket server, String state) throws IOException {
        while (true) {
            Socket socket;
            try {
                socket = server.accept();
            } catch (SocketTimeoutException timeout) {
                throw new IOException("等待浏览器授权超时");
            }
            try {
                socket.setSoTimeout(5_000);
                String request = readRequest(socket);
                String target = requestTarget(request);
                String code = callbackCode(target, state);
                if (code == null) {
                    reply(socket, 404, "<html><body>无效的回调</body></html>");
                } else {
                    reply(socket, 200, donePage());
                    return code;
                }
            } finally {
                try {
                    socket.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    // -------------------------------------------------------------- 账号资料

    private static String[] fetchProfile(String token) {
        String name = "";
        String contact = "";
        String balance = "";
        try {
            JSONObject user = call("GET", ORIGIN + "/auth-api/v0/users/current", null, token);
            contact = user.optString("mobile", "");
            if (contact.length() == 0) {
                contact = user.optString("mobile_number", "");
            }
            if (contact.length() == 0) {
                contact = user.optString("email", "");
            }
            JSONObject identity = user.optJSONObject("id_profile");
            if (identity != null) {
                name = identity.optString("name", "");
            }
            prefs().edit().putString("uid", user.optString("id", ""))
                    .putString("name", name)
                    .putString("contact", contact)
                    .apply();
        } catch (Throwable ignored) {
            // 资料拿不到不影响登录本身，下次刷新再试。
        }
        try {
            JSONObject summary = call("GET", ORIGIN + "/api/v0/users/get_user_summary", null, token);
            balance = money(summary.optJSONArray("normal_wallets"));
            prefs().edit().putString("balance", balance).apply();
        } catch (Throwable ignored) {
        }
        return new String[]{name, contact, balance};
    }

    private static String money(JSONArray wallets) {
        if (wallets == null) {
            return "";
        }
        String result = "";
        for (int i = 0; i < wallets.length(); i++) {
            JSONObject wallet = wallets.optJSONObject(i);
            if (wallet == null) {
                continue;
            }
            String currency = wallet.optString("currency", "");
            String amount = wallet.optString("balance", "");
            if (amount.length() == 0) {
                continue;
            }
            result = "CNY".equals(currency) ? "¥" + shortAmount(amount) : amount + " " + currency;
            if ("CNY".equals(currency)) {
                return result;
            }
        }
        return result;
    }

    /** 余额是十几位小数的原始金额，界面上只留两位。 */
    private static String shortAmount(String amount) {
        try {
            double value = Double.parseDouble(amount);
            return String.format(java.util.Locale.US, "%.2f", value);
        } catch (Throwable ignored) {
            return amount;
        }
    }

    /** 后台刷新名称 / 余额；登录态失效时清掉 token。 */
    static void refresh() {
        refresh(null);
    }

    static void refresh(Runnable after) {
        String token = token();
        if (token.length() == 0) {
            return;
        }
        Thread worker = new Thread(() -> {
            try {
                fetchProfile(token);
            } catch (Throwable ignored) {
            }
            if (after != null) {
                main(after);
            }
        }, "account-refresh");
        worker.setDaemon(true);
        worker.start();
    }

    static void logout(Runnable done) {
        String token = token();
        clearAuth();
        Thread worker = new Thread(() -> {
            if (token.length() > 0) {
                try {
                    call("POST", ORIGIN + "/auth-api/v0/users/logout", null, token);
                } catch (Throwable ignored) {
                }
            }
            if (done != null) {
                main(done);
            }
        }, "account-logout");
        worker.setDaemon(true);
        worker.start();
    }

    // ---------------------------------------------------------------- HTTP

    private static JSONObject call(String method, String url, JSONObject body, String token)
            throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(25_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("accept", "application/json");
            connection.setRequestProperty("user-agent", "Harness-Android/" + version());
            clientHeaders(connection);
            if (token != null) {
                connection.setRequestProperty("x-dsh-auth-token", token);
            }
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("content-type", "application/json");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int status = connection.getResponseCode();
            String text = read(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (status != 200) {
                throw new IOException("HTTP " + status + (text.length() > 0 ? " " + brief(text) : ""));
            }
            JSONObject root = new JSONObject(text);
            if (root.optInt("code", -1) != 0) {
                throw new IOException("平台返回错误 code=" + root.optInt("code", -1));
            }
            JSONObject data = root.optJSONObject("data");
            if (data == null) {
                throw new IOException("平台响应缺少 data");
            }
            int bizCode = data.optInt("biz_code", -1);
            if (bizCode != 0) {
                throw new IOException("平台业务错误 biz_code=" + bizCode);
            }
            JSONObject payload = data.optJSONObject("biz_data");
            return payload == null ? new JSONObject() : payload;
        } finally {
            connection.disconnect();
        }
    }

    /** harness 桌面版固定带的五个客户端标识头，平台靠它们区分来源。 */
    private static void clientHeaders(HttpURLConnection connection) {
        connection.setRequestProperty("x-client-bundle-id", "");
        connection.setRequestProperty("x-client-platform", "web");
        connection.setRequestProperty("x-client-version", version());
        connection.setRequestProperty("x-client-locale", locale());
        int offset = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000;
        connection.setRequestProperty("x-client-timezone-offset", String.valueOf(offset));
    }

    private static String version() {
        try {
            return App.context().getPackageManager()
                    .getPackageInfo(App.context().getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
            return "0.32.116";
        }
    }

    private static String locale() {
        String language = Locale.getDefault().getLanguage();
        return language != null && language.toLowerCase(Locale.ROOT).startsWith("zh")
                ? "zh_CN" : "en_US";
    }

    static String deviceId() {
        String id = prefs().getString("device_id", "");
        if (id.length() == 0) {
            id = UUID.randomUUID().toString();
            prefs().edit().putString("device_id", id).apply();
        }
        return id;
    }

    private static String deviceModel() {
        return "android-" + Build.SUPPORTED_ABIS[0];
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8_192];
            int read;
            while ((read = stream.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() > 262_144) {
                    break;
                }
            }
            return out.toString("UTF-8");
        }
    }

    private static String brief(String text) {
        String flat = text.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() > 160 ? flat.substring(0, 160) : flat;
    }

    // -------------------------------------------------------- 回环回调服务

    private static String readRequest(Socket socket) throws IOException {
        InputStream in = socket.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1_024];
        while (out.size() < 8_192) {
            int read = in.read(buffer);
            if (read == -1) {
                break;
            }
            out.write(buffer, 0, read);
            String sofar = out.toString("ISO-8859-1");
            if (sofar.contains("\r\n\r\n")) {
                break;
            }
        }
        String text = out.toString("ISO-8859-1");
        int line = text.indexOf("\r\n");
        return line > 0 ? text.substring(0, line) : text;
    }

    private static String requestTarget(String requestLine) {
        String[] parts = requestLine.split(" ");
        return parts.length >= 2 ? parts[1] : "";
    }

    /** 只接受一次且 state 匹配的 code；其它请求返回 null。 */
    private static String callbackCode(String target, String state) {
        if (target == null || !target.startsWith("/oauth/callback")) {
            return null;
        }
        String query = target.indexOf('?') >= 0 ? target.substring(target.indexOf('?') + 1) : "";
        String code = null;
        String got = null;
        int codeCount = 0;
        int stateCount = 0;
        for (String pair : query.split("&")) {
            if (pair.length() == 0) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = eq >= 0 ? pair.substring(0, eq) : pair;
            String value = eq >= 0 ? pair.substring(eq + 1) : "";
            String decoded;
            try {
                decoded = URLDecoder.decode(value, "UTF-8");
            } catch (Throwable ignored) {
                return null;
            }
            if ("code".equals(key)) {
                code = decoded;
                codeCount++;
            } else if ("state".equals(key)) {
                got = decoded;
                stateCount++;
            }
        }
        if (codeCount != 1 || stateCount != 1 || code == null || code.length() == 0) {
            return null;
        }
        return state.equals(got) ? code : null;
    }

    private static void reply(Socket socket, int status, String body) {
        try {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            String head = "HTTP/1.1 " + status + (status == 200 ? " OK" : " Bad Request") + "\r\n"
                    + "Content-Type: text/html; charset=utf-8\r\n"
                    + "Content-Length: " + bytes.length + "\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.ISO_8859_1));
            out.write(bytes);
            out.flush();
        } catch (Throwable ignored) {
        }
    }

    private static String donePage() {
        return "<!doctype html><html lang=\"zh\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>登录成功</title></head>"
                + "<body style=\"font-family:-apple-system,system-ui,sans-serif;background:#f6f6f6;"
                + "display:flex;align-items:center;justify-content:center;height:100vh;margin:0\">"
                + "<div style=\"text-align:center\">"
                + "<div style=\"font-size:44px\">✓</div>"
                + "<h2 style=\"color:#111;font-weight:600;margin:12px 0 6px\">登录成功</h2>"
                + "<p style=\"color:#666;font-size:14px;margin:0\">可以返回 Harness 继续使用</p>"
                + "</div></body></html>";
    }

    // ---------------------------------------------------------------- 工具

    private static String describe(Throwable error) {
        if (error instanceof SocketTimeoutException) {
            return "等待授权超时，请重试";
        }
        String message = error.getMessage();
        if (message == null || message.length() == 0) {
            return "登录失败：" + error.getClass().getSimpleName();
        }
        if (message.contains("HTTP 401")) {
            return "登录已失效，请重新登录";
        }
        return "登录失败：" + message;
    }

    private static void main(Runnable action) {
        MAIN.post(action);
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return base64(bytes);
    }

    private static byte[] sha256(String text) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII));
    }

    private static String base64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
