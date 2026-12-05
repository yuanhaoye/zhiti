package com.zhiti.roleplay;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * 常驻：把 llama-server 放进前台服务里跑。
 *
 * <p>2.5 GB 的模型加载一次要几十秒，被系统回收就得重新等；普通的 Activity
 * 一退到后台、一划掉就可能被收走。这个服务带一张常驻通知，让模型进程在
 * 切后台之后继续活着，同时也替它压着 CPU（{@link Awake}）。
 */
public class LocalModelService extends Service {

    static final String ACTION_START = "ai.deepseek.roleplay.LOCAL_START";
    static final String ACTION_STOP = "ai.deepseek.roleplay.LOCAL_STOP";
    private static final String CHANNEL = "local-model";
    private static final int NOTE_ID = 0x2001;

    /** 从界面点「启动」：先要通知权限，再把服务拉起来。 */
    static void start(android.app.Activity host) {
        try {
            if (Build.VERSION.SDK_INT >= 33
                    && host.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                // 不给也行：服务照跑，只是看不到那张「本地模型运行中」的通知
                host.requestPermissions(
                        new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 4109);
            }
            host.startForegroundService(
                    new Intent(host, LocalModelService.class).setAction(ACTION_START));
        } catch (Throwable error) {
            Logs.add("local: service start failed " + error);
        }
    }

    static void stop(android.app.Activity host) {
        try {
            host.startService(new Intent(host, LocalModelService.class).setAction(ACTION_STOP));
        } catch (Throwable error) {
            LocalModel.stop();
            Awake.stop();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            LocalModel.stop();
            Awake.stop();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundCompat(notification());
        Awake.start(this);
        LocalModel.start(this);
        return START_STICKY;
    }

    private void startForegroundCompat(Notification note) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTE_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTE_ID, note);
        }
    }

    private Notification notification() {
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL, "本地模型", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
        Intent stop = new Intent(this, LocalModelService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openIntent = PendingIntent.getActivity(this, 2, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return builder
                .setContentTitle("本地模型运行中")
                .setContentText(LocalModel.modelName() + " · 切后台也不会被收走")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setOngoing(true)
                .setContentIntent(openIntent)
                .addAction(new Notification.Action.Builder(
                        null, "停止", stopIntent).build())
                .build();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        // 服务被系统收走时别把模型进程留在半空；回来时 START_STICKY 会重新加载。
        LocalModel.stop();
        Awake.stop();
    }
}
