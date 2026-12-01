package com.zhiti.roleplay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 用过的自定义接口。一个平台一条，存名字、地址、Key、模型名、要不要先思考。
 * 换平台的时候点一下就切过去，不用再手抄地址和模型名。
 */
final class ApiProfile {

    String name = "";
    String base = "";
    String key = "";
    String model = "";
    boolean think;

    private ApiProfile() {
    }

    static ApiProfile of(String name, String base, String key, String model, boolean think) {
        ApiProfile one = new ApiProfile();
        one.name = name == null ? "" : name.trim();
        one.base = base == null ? "" : base.trim();
        one.key = key == null ? "" : key.trim();
        one.model = model == null ? "" : model.trim();
        one.think = think;
        return one;
    }

    /** 现在设置里这一套。 */
    static ApiProfile capture() {
        return of("", Backend.baseUrl(), Backend.apiKey(), Backend.customModel(),
                App.prefs().getBoolean("custom_think", false));
    }

    boolean usable() {
        return !base.isEmpty() && !model.isEmpty();
    }

    boolean same(ApiProfile other) {
        return other != null && base.equalsIgnoreCase(other.base)
                && model.equalsIgnoreCase(other.model);
    }

    String title() {
        if (!name.isEmpty()) {
            return name;
        }
        return model.isEmpty() ? base : model;
    }

    String host() {
        String value = base;
        int cut = value.indexOf("://");
        if (cut >= 0) {
            value = value.substring(cut + 3);
        }
        int slash = value.indexOf('/');
        if (slash >= 0) {
            value = value.substring(0, slash);
        }
        return value;
    }

    static void apply(ApiProfile one) {
        Backend.setBaseUrl(one.base);
        Backend.setApiKey(one.key);
        Backend.setCustomModel(one.model);
        App.prefs().edit().putBoolean("custom_think", one.think).apply();
    }

    // ---------- 存盘 ----------

    private static File file() {
        return new File(App.dir("store"), "api.json");
    }

    static List<ApiProfile> list() {
        List<ApiProfile> items = new ArrayList<>();
        File f = file();
        if (!f.exists()) {
            return items;
        }
        try {
            JSONArray array = new JSONArray(read(f));
            for (int i = 0; i < array.length(); i++) {
                JSONObject one = array.optJSONObject(i);
                if (one == null) {
                    continue;
                }
                ApiProfile p = of(one.optString("name"), one.optString("base"),
                        one.optString("key"), one.optString("model"),
                        one.optBoolean("think", false));
                if (p.usable()) {
                    items.add(p);
                }
            }
        } catch (Throwable ignored) {
        }
        return items;
    }

    static void save(List<ApiProfile> items) {
        JSONArray array = new JSONArray();
        for (ApiProfile one : items) {
            JSONObject o = new JSONObject();
            try {
                o.put("name", one.name);
                o.put("base", one.base);
                o.put("key", one.key);
                o.put("model", one.model);
                o.put("think", one.think);
            } catch (Throwable ignored) {
            }
            array.put(o);
        }
        write(file(), array.toString());
    }

    /** 把当前这一套记下来；同样地址 + 同样模型的算同一条。 */
    static void remember() {
        ApiProfile now = capture();
        if (!now.usable()) {
            return;
        }
        List<ApiProfile> items = list();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).same(now)) {
                ApiProfile old = items.get(i);
                items.set(i, of(old.name.isEmpty() ? now.title() : old.name,
                        now.base, now.key, now.model, now.think));
                save(items);
                return;
            }
        }
        now.name = now.title();
        items.add(0, now);
        save(items);
    }

    static void upsert(ApiProfile one) {
        List<ApiProfile> items = list();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).same(one)) {
                items.set(i, one);
                save(items);
                return;
            }
        }
        items.add(0, one);
        save(items);
    }

    static void remove(ApiProfile one) {
        List<ApiProfile> items = list();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).same(one)) {
                items.remove(i);
                break;
            }
        }
        save(items);
    }

    private static String read(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void write(File f, String text) {
        try {
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) {
                dir.mkdirs();
            }
            FileOutputStream out = new FileOutputStream(f);
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Throwable ignored) {
        }
    }
}
