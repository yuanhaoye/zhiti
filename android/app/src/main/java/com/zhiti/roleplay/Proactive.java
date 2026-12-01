package com.zhiti.roleplay;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/** 活人感：她自己决定要不要开口。所有预算（间隔、每日上限、夜间静默）都在这里。 */
final class Proactive {

    private static final long MIN_GAP_MS = 45 * 60 * 1000L;
    private static final int DAILY_MAX = 3;
    private static final int NIGHT_FROM = 23;
    private static final int NIGHT_TO = 8;

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static final Runnable TICK = () -> maybe(false, null, null);

    private Proactive() {
    }

    /** While the app is open: check again in 8–16 minutes. */
    static void schedule() {
        HANDLER.removeCallbacks(TICK);
        long delay = (8 + (long) (Math.random() * 8)) * 60_000L;
        HANDLER.postDelayed(TICK, delay);
    }

    static void cancel() {
        HANDLER.removeCallbacks(TICK);
    }

    /** Called when the app comes back: if it has been quiet long enough, she may speak first. */
    static void catchUp() {
        maybe(true, null, null);
    }

    /** Test hook: bypass the time gates, keep the daily budget. */
    static void force(java.util.function.Consumer<String> after) {
        maybe(true, after, Boolean.TRUE);
    }

    private static void maybe(boolean onReturn, java.util.function.Consumer<String> after,
                              Boolean bypass) {
        if (bypass == null) {
            schedule();
        }
        String why;
        try {
            why = attempt(onReturn, after, bypass != null);
        } catch (Throwable error) {
            why = "出错：" + error;
        }
        if (after != null && why != null) {
            String note = why;
            HANDLER.post(() -> after.accept(note));
        }
    }

    private static String attempt(boolean onReturn, java.util.function.Consumer<String> after,
                                  boolean force) {
        Store.Conversation conversation = Store.get().current();
        if (conversation == null || conversation.characterId.isEmpty()) {
            return "这段对话还没绑定角色";
        }
        if (conversation.story) {
            // 剧情模式的节奏交给导演，她不会自己跳出来找你
            return "剧情模式不主动开口";
        }
        CharacterCard card = CharacterStore.get(conversation.characterId);
        if (card == null) {
            return "角色卡不在了";
        }
        if (!card.proactive) {
            return "主动开口是关的";
        }
        if (conversation.messages.isEmpty()) {
            return "故事还没开始";
        }
        Store.Msg last = conversation.messages.get(conversation.messages.size() - 1);
        boolean sheSpokeLast = "assistant".equals(last.role);
        long now = System.currentTimeMillis();
        long quietMin = (now - conversation.updatedAt) / 60_000L;

        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        boolean night = hour >= NIGHT_FROM || hour < NIGHT_TO;
        String day = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date());
        String counted = App.prefs().getString("proactive_day", "");
        int count = day.equals(counted) ? App.prefs().getInt("proactive_count", 0) : 0;

        if (!force) {
            if (night) {
                return "夜里不打扰（23:00-8:00）";
            }
            if (sheSpokeLast) {
                return "上一句还是她说的，先等你回";
            }
            if (quietMin < 45) {
                return "才安静 " + quietMin + " 分钟";
            }
            if (!onReturn && quietMin < 120) {
                return "还没到提醒点";
            }
        }
        if (count >= DAILY_MAX) {
            return "今天已经主动开口 " + count + " 次";
        }
        if (!Backend.problem(true).isEmpty()) {
            return "没有可用的云端：" + Backend.problem(true);
        }

        String system = CardPrompt.of(card, PlayerRole.callName(conversation),
                !(conversation.story || "tale".equals(conversation.kind))) + Stats.of(conversation).block()
                + MemoryLoop.block(conversation);
        String prompt = brief(conversation, card, hour, quietMin, count);
        ask(system, prompt, force, text -> {
            if (text == null || text.trim().isEmpty()) {
                return;
            }
            deliver(conversation, card, text.trim(), day, count);
            if (after != null) {
                after.accept("");
            }
        });
        return null;
    }

    private static String brief(Store.Conversation conversation, CharacterCard card,
                                int hour, long quietMin, int count) {
        StringBuilder sb = new StringBuilder();
        sb.append("现在是 ").append(String.format(java.util.Locale.US, "%02d:00", hour))
                .append("。距你们上次说话 ").append(quietMin).append(" 分钟，今天你已经主动找他 ")
                .append(count).append(" 次。\n");
        String outline = card.outline == null ? "" : card.outline.trim();
        if (!outline.isEmpty()) {
            sb.append("故事走向：").append(shorten(outline, 120)).append("\n");
        }
        sb.append("最近的对话：\n");
        int from = Math.max(0, conversation.messages.size() - 4);
        for (int i = from; i < conversation.messages.size(); i++) {
            Store.Msg message = conversation.messages.get(i);
            if (message == null || message.content == null) {
                continue;
            }
            String who = "assistant".equals(message.role) ? "你：" : "他：";
            sb.append(who).append(shorten(message.content.replace('\n', ' '), 80)).append("\n");
        }
        sb.append("不要假设时间已经过去，不要写「天亮了」「第二天」这类时间跳跃，就接着最近一句往下说。")
                .append("现在没人说话。想他、想起什么、或者剧情该推进了，就主动说一句（第一人称，1-3 句，不超过 120 字）；")
                .append("不想说就等。只回一行 JSON：{\"action\":\"speak\",\"text\":\"…\"} 或 {\"action\":\"wait\"}。");
        return sb.toString();
    }

    private static void ask(String system, String prompt, boolean force,
                            java.util.function.Consumer<String> done) {
        List<Store.Msg> wire = new ArrayList<>();
        wire.add(new Store.Msg("user", prompt));
        ChatClient client = new ChatClient(true);
        client.send(wire, system, 200, new ChatClient.Stream() {
            @Override
            public void onDelta(String value) {
            }

            @Override
            public void onDone(String full, double speed) {
                java.io.File file = new java.io.File(App.baseDir(), "last_proactive.txt");
                try {
                    App.write(file, force ? ("[force]\n" + full) : full);
                } catch (java.io.IOException ignored) {
                    // Debug breadcrumb only; never block her from speaking.
                }
                if (full == null || full.indexOf("\"speak\"") < 0) {
                    done.accept("");
                    return;
                }
                done.accept(field(full, "text"));
            }

            @Override
            public void onError(String error) {
                done.accept("");
            }
        });
    }

    private static void deliver(Store.Conversation conversation, CharacterCard card,
                                String text, String day, int count) {
        Store store = Store.get();
        if (store.current() == null || !conversation.id.equals(store.current().id)) {
            store.select(conversation.id);
        }
        store.add("assistant", text, 0);
        store.save();
        App.prefs().edit()
                .putLong("proactive_last", System.currentTimeMillis())
                .putString("proactive_day", day)
                .putInt("proactive_count", count + 1)
                .apply();
        MainActivity activity = MainActivity.current();
        if (activity != null && activity.chat() != null) {
            activity.runOnUiThread(() -> activity.chat().appendProactive(text));
        }
    }

    private static String shorten(String text, int max) {
        return text.length() > max ? text.substring(0, max) + "…" : text;
    }

    private static String field(String json, String key) {
        int at = json.indexOf("\"" + key + "\"");
        if (at < 0) {
            return "";
        }
        int colon = json.indexOf(':', at);
        if (colon < 0) {
            return "";
        }
        int open = json.indexOf('"', colon);
        if (open < 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = open + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char next = json.charAt(++i);
                if (next == 'n') {
                    sb.append('\n');
                } else if (next == '"') {
                    sb.append('"');
                } else {
                    sb.append(next);
                }
                continue;
            }
            if (c == '"') {
                break;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }
}
