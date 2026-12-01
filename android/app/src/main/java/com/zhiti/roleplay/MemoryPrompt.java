package com.zhiti.roleplay;

/**
 * 记忆提示面：什么内容进“冻结前缀”，什么内容进“本轮卡片”。
 *
 * <p>纯函数、不持有 UI 状态、不碰 View —— 面板只负责决定何时调用与缓存。
 * 这样换渲染层（游戏分支）时，提示构造不用重写一遍。
 */
final class MemoryPrompt {

    private MemoryPrompt() {
    }

    /** L2：本轮问题命中的最高分事实，压成一行“已知：…”。 */
    static String card(Store.Conversation conversation, String text,
                       boolean inject, boolean recallOn) {
        if (!inject || !recallOn || text == null) {
            return "";
        }
        MemoryAxis.Recall recall = MemoryAxis.AXIS.recall(
                conversation, text, MemoryAxis.Budget.standard());
        if (recall.isEmpty()) {
            return "";
        }
        String line = MemoryAxis.AXIS.render(recall).trim().split("\n")[0].trim();
        int bar = line.indexOf(" \u00b7 ");
        if (bar >= 0) {
            line = line.substring(bar + 3);
        }
        line = line.replaceAll("\uff08[^\uff09]*\uff09$", "").replaceFirst("^- ", "");
        if (line.length() > 24) {
            line = line.substring(0, 24);
        }
        return "\u5df2\u77e5\uff1a" + line;
    }

    /** 这一轮要回忆的那句话：对话里最新的一个提问。 */
    static String lastQuestion(Store.Conversation conversation) {
        if (conversation == null) {
            return "";
        }
        for (int i = conversation.messages.size() - 1; i >= 0; i--) {
            Store.Msg message = conversation.messages.get(i);
            if ("user".equals(message.role) && message.content != null
                    && !message.content.trim().isEmpty()) {
                return message.content;
            }
        }
        return "";
    }

    /** 安静版 card()：开关和提问都从现成状态里取，调用方不用操心了。 */
    static String turnCard(Store.Conversation conversation) {
        return card(conversation, lastQuestion(conversation), true, App.prefs().getBoolean("recall_lookup", true));
    }

    /** L1 常量层：我在跟谁说话（档案），外加每段一行目录。 */
    static String knownBlock(Store.Conversation conversation, Store store) {
        StringBuilder block = new StringBuilder();
        if (store.readsProfile(conversation)) {
            String mine = MemoryAxis.AXIS.dossier(store.profile(), null, 80);
            if (!mine.isEmpty()) {
                block.append("\u3010\u6211\u7684\u6863\u6848\u3011\n").append(mine);
            }
        }
        if (!conversation.segments.isEmpty()) {
            if (block.length() > 0) {
                block.append('\n');
            }
            block.append("\u3010\u76ee\u5f55\u3011");
            int from = Math.max(0, conversation.segments.size() - 12);
            for (int i = from; i < conversation.segments.size(); i++) {
                Store.Segment segment = conversation.segments.get(i);
                boolean titled = segment.title != null && !segment.title.isEmpty();
                block.append("\n#").append(i + 1).append(' ')
                        .append(titled ? segment.title : "\uff08\u6574\u7406\u4e2d\uff09");
            }
        }
        return block.toString();
    }
}
