package com.zhiti.roleplay;

import android.view.View;

/**
 * 公开版占位：调试桥用的控件树探针不随发行版发布。
 * 私有开发版里它记录当前页面的根视图，供调试接口查询/点击；公开版留空实现即可。
 */
final class UiProbe {

    private UiProbe() {
    }

    static void register(View root) {
    }

    static void unregister(View root) {
    }
}
