package com.zhiti.roleplay;

/**
 * 对话后端：DeepSeek 账号（OAuth 换 token）或任意 OpenAI 兼容接口。
 * 记忆蒸馏、世界与背景生成固定走云端。
 */
final class Backend {

    static final String ACCOUNT = "account";
    static final String CUSTOM = "custom";

    /** 账号模式下的默认档位。 */
    static final String ACCOUNT_MODEL = "deepseek-flash";

    private Backend() {
    }

    static String mode() {
        return CUSTOM.equals(App.prefs().getString("backend_mode", ACCOUNT)) ? CUSTOM : ACCOUNT;
    }

    static void setMode(String mode) {
        App.prefs().edit().putString("backend_mode", CUSTOM.equals(mode) ? CUSTOM : ACCOUNT).apply();
    }

    static boolean account() {
        return ACCOUNT.equals(mode());
    }

    static boolean custom() {
        return CUSTOM.equals(mode());
    }

    static String label() {
        return custom() ? "自定义 API" : "DeepSeek 账号";
    }

    static String baseUrl() {
        return App.prefs().getString("custom_base", "");
    }

    static void setBaseUrl(String value) {
        App.prefs().edit().putString("custom_base", value == null ? "" : value.trim()).apply();
    }

    static String apiKey() {
        return App.prefs().getString("custom_key", "");
    }

    static void setApiKey(String value) {
        App.prefs().edit().putString("custom_key", value == null ? "" : value.trim()).apply();
    }

    static String customModel() {
        return App.prefs().getString("custom_model", "");
    }

    static void setCustomModel(String value) {
        App.prefs().edit().putString("custom_model", value == null ? "" : value.trim()).apply();
    }

    static String model() {
        return account()
                ? App.prefs().getString("account_model", ACCOUNT_MODEL)
                : customModel();
    }

    static void setAccountModel(String value) {
        App.prefs().edit().putString("account_model", value == null ? "" : value.trim()).apply();
    }

    /** 能不能发请求；不能时返回给用户看的原因，能用返回空串。 */
    static String problem() {
        return problem(false);
    }

    /**
     * forceCloud 的调用（蒸馏、编剧、世界观）在账号/自定义下都可走云端；
     * 这里保留参数，方便调用方语义不变。
     */
    static String problem(boolean forceCloud) {
        if (account()) {
            return Account.loggedIn() ? "" : "先在设置里登录 DeepSeek 账号";
        }
        if (baseUrl().length() == 0) {
            return "先在设置里填写接口地址";
        }
        if (customModel().length() == 0) {
            return "先在设置里填写模型名";
        }
        return "";
    }
}
