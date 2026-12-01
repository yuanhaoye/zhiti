package com.zhiti.roleplay;

import android.content.Context;
import android.os.PowerManager;

/**
 * 模型加载着、或者一轮回答正在流的时候，替设备压住 CPU 不睡。
 *
 * <p>没有这把锁，屏幕一黑 CPU 就挂起：流式 socket 没人读，llama-server 卡在
 * 生成中间，看起来就像「切出去回来模型就傻了」。锁带 15 分钟超时、每次请求
 * 续一次，空闲时设备照常休眠。
 */
final class Awake {

    private static final long WINDOW_MS = 15 * 60 * 1000L;
    private static PowerManager.WakeLock lock;

    private Awake() {
    }

    static synchronized void start(Context context) {
        if (lock == null) {
            PowerManager manager = (PowerManager) context.getApplicationContext()
                    .getSystemService(Context.POWER_SERVICE);
            if (manager == null) {
                return;
            }
            lock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "roleplay:model");
            lock.setReferenceCounted(false);
        }
        if (!lock.isHeld()) {
            lock.acquire(WINDOW_MS);
        }
    }

    /** 续一次窗口：再长的生成也不会让 CPU 睡过去。 */
    static synchronized void touch() {
        if (lock == null) {
            return;
        }
        if (lock.isHeld()) {
            lock.setReferenceCounted(false);
            lock.release();
        }
        lock.acquire(WINDOW_MS);
    }

    static synchronized void stop() {
        if (lock != null && lock.isHeld()) {
            lock.release();
        }
    }
}
