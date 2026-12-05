package com.zhiti.roleplay;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;

/** Process-wide singletons and the on-disk layout for cards and conversations. */
public final class App extends Application {

    public static final String PREFS = "roleplay";

    private static App instance;

    public static App get() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        dir("characters");
        dir("covers");
        dir("conversations");
        dir("tmp");
        Logs.init(dir("logs"));
        TestBridge.start(this);
    }

    public static Context context() {
        return instance;
    }

    public static SharedPreferences prefs() {
        return instance.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** filesDir/<name>, created on demand. */
    public static File dir(String name) {
        File file = new File(instance.getFilesDir(), name);
        if (!file.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            file.mkdirs();
        }
        return file;
    }

    /** One JSON file per character card. */
    public static File cardsDir() {
        return dir("characters");
    }

    /** One PNG per card cover, picked from the gallery. */
    public static File coversDir() {
        return dir("covers");
    }

    /** Where the conversation store keeps chats.json. */
    public static File baseDir() {
        return dir("store");
    }

    /** Account credentials (OAuth token cache) live here. */
    public static File accountDir() {
        return dir("account");
    }

    /** Overwrite one file inside the app's private storage. */
    public static void write(File file, String text) throws java.io.IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        java.io.FileOutputStream out = new java.io.FileOutputStream(file);
        try {
            out.write(text.getBytes("UTF-8"));
            out.getFD().sync();
        } finally {
            out.close();
        }
    }
}
