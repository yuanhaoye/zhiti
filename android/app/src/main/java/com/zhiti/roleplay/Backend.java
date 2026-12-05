package com.zhiti.roleplay;

/**
 * 对话后端：本地 llama-server、DeepSeek 账号（OAuth 换 token）或任意 OpenAI 兼容接口。
 * 本地模型只负责出对话；记忆蒸馏、世界与背景生成这些「扶正」调用固定走云端。
 */
final class Backend {

    static final String LOCAL = "local";
    static final String ACCOUNT = "account";
    static final String CUSTOM = "custom";

    /** 账号模式下的默认档位（和 harness mini 保持一致）。 */
    static final String ACCOUNT_MODEL = "deepseek-flash";

    /**
     * 本地模型这一档现在是收起来的：代码、服务、面板都留着，只是不出现。
     * 想放回来：长按设置页最下面的「关于」，或者把这个常量改成 true 重编一次。
     */
    private static final boolean LOCAL_BUILT_IN = false;

    private Backend() {
    }

    static boolean localAllowed() {
        return LOCAL_BUILT_IN || App.prefs().getBoolean("feature_local", false);
    }

    static String mode() {
        String value = App.prefs().getString("backend_mode", ACCOUNT);
        if (CUSTOM.equals(value)) {
            return CUSTOM;
        }
        if (LOCAL.equals(value) && localAllowed()) {
            return LOCAL;
        }
        return ACCOUNT;
    }

    static void setMode(String mode) {
        String next = CUSTOM.equals(mode) ? CUSTOM : (LOCAL.equals(mode) ? LOCAL : ACCOUNT);
        App.prefs().edit().putString("backend_mode", next).apply();
    }

    static boolean local() {
        return LOCAL.equals(mode());
    }

    static boolean account() {
        return ACCOUNT.equals(mode());
    }

    static boolean custom() {
        return CUSTOM.equals(mode());
    }

    static String label() {
        if (local()) {
            return "本地模型";
        }
        return custom() ? "自定义 API" : "DeepSeek 账号";
    }

    // ---------------------------------------------------------------- 自定义接口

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

    // ---------------------------------------------------------------- 生效值

    static String model() {
        if (local()) {
            return "local";
        }
        if (account()) {
            return App.prefs().getString("account_model", ACCOUNT_MODEL);
        }
        return customModel();
    }

    static void setAccountModel(String value) {
        App.prefs().edit().putString("account_model", value == null ? "" : value.trim()).apply();
    }

    /** 能不能发请求；不能时返回给用户看的原因，能用返回空串。 */
    static String problem() {
        return problem(false);
    }

    /**
     * forceCloud 的调用（蒸馏、编剧、世界观）即使当前跑在本地模型上也要走云端，
     * 所以本地模型没加载不能成为它们的错误。
     */
    static String problem(boolean forceCloud) {
        if (local() && !forceCloud) {
            if (LocalModel.modelPath().isEmpty()) {
                return "先在设置里选一个本地模型文件（.gguf）";
            }
            if (!LocalModel.running()) {
                return "本地模型还没加载好，去设置里点一下「加载」";
            }
            return "";
        }
        if (forceCloud && local()) {
            if (Account.loggedIn()) {
                return "";
            }
            if (baseUrl().length() > 0 && customModel().length() > 0) {
                return "";
            }
            return "这一步只能走云端：先在设置里登录 DeepSeek 账号";
        }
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
