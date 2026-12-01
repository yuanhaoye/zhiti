package com.zhiti.roleplay;

import java.util.ArrayList;
import java.util.List;

/**
 * 让云端把「一段话」整理成这一局的世界观 / 她的背景。
 *
 * 只输出结构化短句，模型写长文必漂移；这里所有字段都限 30 字上下。
 */
final class LoreForge {

    private static final String WORLD_SYSTEM =
            "你是世界观设计师。把用户描述的场景压成一句话世界 + 最多三条硬规则。\n"
                    + "只输出四行，不要解释，不要编号：\n"
                    + "世界观：20字内，一个可站住的设定（时代 + 地点 + 独特之处）\n"
                    + "规则：15字内，这个世界的一条硬约束（例：没有电、魔法有代价、夜里不能出门）\n"
                    + "规则：15字内，第二条\n"
                    + "规则：15字内，第三条\n"
                    + "规则必须具体、可执行，不要写「丰富多彩」这类空话。";

    private static final String BACKGROUND_SYSTEM =
            "你是角色扮演的背景作者。根据角色卡与世界观，写她这一局开始时的处境。\n"
                    + "只输出四行，不要解释：\n"
                    + "出身：30字内，她从哪里来、过去最重要的一件事\n"
                    + "现在：30字内，她此刻在哪、正在做什么\n"
                    + "关系：30字内，第一次见玩家是什么情形、现在算什么关系\n"
                    + "秘密：20字内，一件她还不想说的事（可以留白写「无」）\n"
                    + "四条之间不能互相矛盾，也不要写会限制剧情的死结，全部用中文短句。";

    private LoreForge() {
    }

    interface Callback {
        void onDone(Lore lore);

        void onError(String message);
    }

    /** 用户给一段描述（可以是空），云端整理成世界观。 */
    static void world(final Lore lore, String idea, final Callback callback) {
        String problem = Backend.problem(true);
        if (problem != null && !problem.isEmpty()) {
            callback.onError(problem);
            return;
        }
        String prompt = idea == null ? "" : idea.trim();
        if (prompt.isEmpty()) {
            prompt = "给我一个适合角色扮演的世界观，不要太复杂。";
        }
        ask(WORLD_SYSTEM, prompt, "last_world.txt", new LineCallback() {
            @Override
            public void onLines(List<String> lines) {
                for (String line : lines) {
                    String value = value(line, "世界观");
                    if (!value.isEmpty()) {
                        lore.world = value;
                        continue;
                    }
                    String rule = value(line, "规则");
                    if (!rule.isEmpty() && lore.rules.size() < Lore.RULE_MAX) {
                        lore.rules.add(rule);
                    }
                }
                if (lore.world.isEmpty()) {
                    callback.onError("模型没按格式回答，换个说法再试一次。");
                    return;
                }
                callback.onDone(lore);
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        });
    }

    /** 卡 + 世界观 → 她的出身 / 现在 / 关系 / 秘密。 */
    static void background(final CharacterCard card, final Lore lore, final Callback callback) {
        String problem = Backend.problem(true);
        if (problem != null && !problem.isEmpty()) {
            callback.onError(problem);
            return;
        }
        StringBuilder prompt = new StringBuilder();
        prompt.append("角色：").append(card.name).append('\n');
        prompt.append("品种：").append(card.descOf("品种")).append('\n');
        prompt.append("特长：").append(card.descOf("特长")).append('\n');
        prompt.append("性格：").append(card.persona).append('\n');
        prompt.append("世界观：").append(lore.world);
        if (!lore.rules.isEmpty()) {
            prompt.append("（");
            for (int i = 0; i < lore.rules.size(); i++) {
                if (i > 0) {
                    prompt.append("；");
                }
                prompt.append(lore.rules.get(i));
            }
            prompt.append("）");
        }
        ask(BACKGROUND_SYSTEM, prompt.toString(), "last_background.txt", new LineCallback() {
            @Override
            public void onLines(List<String> lines) {
                for (String line : lines) {
                    String origin = value(line, "出身");
                    if (!origin.isEmpty()) {
                        lore.origin = origin;
                    }
                    String now = value(line, "现在");
                    if (!now.isEmpty()) {
                        lore.now = now;
                    }
                    String bond = value(line, "关系");
                    if (!bond.isEmpty()) {
                        lore.bond = bond;
                    }
                    String secret = value(line, "秘密");
                    if (!secret.isEmpty() && !"无".equals(secret)) {
                        lore.secret = secret;
                    }
                }
                if (lore.origin.isEmpty() || lore.now.isEmpty()) {
                    callback.onError("模型没按格式回答，换个说法再试一次。");
                    return;
                }
                callback.onDone(lore);
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        });
    }

    private interface LineCallback {
        void onLines(List<String> lines);

        void onError(String message);
    }

    private static void ask(String system, String prompt, final String debugFile,
                            final LineCallback callback) {
        List<Store.Msg> messages = new ArrayList<Store.Msg>();
        messages.add(new Store.Msg("user", prompt));
        new ChatClient(true).send(messages, system, 320, new ChatClient.Stream() {
            @Override
            public void onDelta(String value) {
            }

            @Override
            public void onDone(String full, double rate) {
                String raw = full == null ? "" : full;
                try {
                    App.write(new java.io.File(App.dir("store"), debugFile), raw);
                } catch (Throwable ignored) {
                }
                List<String> lines = new ArrayList<String>();
                for (String line : raw.split("\n")) {
                    String one = line.trim();
                    if (!one.isEmpty()) {
                        lines.add(one);
                    }
                }
                if (lines.isEmpty()) {
                    callback.onError("模型没有回答。");
                    return;
                }
                callback.onLines(lines);
            }

            @Override
            public void onError(String message) {
                callback.onError(message);
            }
        });
    }

    /** 取「出身：xxx」这种行里的值。 */
    private static String value(String line, String key) {
        String text = line;
        int colon = -1;
        int ascii = text.indexOf(':');
        int full = text.indexOf('：');
        if (full >= 0) {
            colon = full;
        } else if (ascii >= 0) {
            colon = ascii;
        }
        if (colon < 0) {
            return "";
        }
        String name = text.substring(0, colon).trim();
        if (!name.startsWith(key)) {
            return "";
        }
        return text.substring(colon + 1).trim();
    }
}
