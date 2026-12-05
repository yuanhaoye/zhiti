package com.zhiti.roleplay;

import android.content.Context;

/**
 * 公开版占位：本地调试桥不随发行版发布。
 *
 * <p>私有开发版里这是一个跑在 127.0.0.1 上的 HTTP 调试服务，
 * 公开版把它换成空实现，调用点保持同一份源码，免得两边各改一套。</p>
 */
final class TestBridge {

    private TestBridge() {
    }

    static void start(Context context) {
        // 公开版不启动调试服务
    }
}
