package com.zhiti.roleplay;

import java.util.ArrayList;
import java.util.List;

/**
 * The language rules of memory: what a distilled line means, and whether it may
 * be believed.
 *
 * It stores nothing. Believed statements live in {@link Store} as entity and
 * fact records; this class is the gate in front of them. The model proposes,
 * three tests decide:
 *
 * <ol>
 *   <li>the line must follow the announced format (ENTITY / FACT / legacy SET);</li>
 *   <li>the words must really occur in what the user said ({@link #grounded});</li>
 *   <li>a role-play setting must be durable, not a passing scene.</li>
 * </ol>
 */
final class Memory {

    private static final String PINNED = "设定";
    private static final String FACT = "事实";
    /** Upper bound per segment: a 4B model starts inventing past this. */
    private static final int MAX_FACTS = 8;
    /** One hop only: a segment rarely needs more than two relations. */
    private static final int MAX_RELATIONS = 2;

    private Memory() {
    }

    /**
     * Parses one distillation into operations. Never writes, never throws: an
     * unparsable line is dropped, the rest of the segment keeps its memory.
     */
    static MemoryAxis.Batch parseStructured(String text, String transcript,
            String userTranscript, int msgIndex) {
        MemoryAxis.Batch batch = new MemoryAxis.Batch();
        if (text == null || transcript == null) {
            return batch;
        }
        // Only what the user actually said counts as evidence: the assistant's
        // own phrasing must never become a "setting".
        String haystack = squash(userTranscript == null || userTranscript.isEmpty()
                ? transcript : userTranscript);
        int accepted = 0;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("EVENT")) {
                String text0 = body(line).trim();
                if (!text0.isEmpty()) {
                    batch.event = text0.length() > 40 ? text0.substring(0, 40) : text0;
                }
                continue;
            }
            if (line.startsWith("TOPIC")) {
                for (String topic : body(line).split("[/、,，]")) {
                    String trimmed = topic.trim();
                    // Labels are the index a later question matches; role words
                    // and one-character labels carry no meaning.
                    if (trimmed.length() > 1 && !generic(trimmed)
                            && !batch.topics.contains(trimmed) && batch.topics.size() < 4) {
                        batch.topics.add(trimmed);
                    }
                }
                continue;
            }
            if (line.startsWith("ENTITY")) {
                String body = body(line);
                String[] fields = fields(body);
                if (fields.length == 0 || fields[0].isEmpty()) {
                    continue;
                }
                MemoryAxis.EntityOp op = new MemoryAxis.EntityOp();
                op.name = fields[0];
                op.type = fields.length > 1 ? type(fields[1]) : "concept";
                if (fields.length > 2) {
                    for (String alias : fields[2].split("[/、,，]")) {
                        String trimmed = alias.trim();
                        // "用户"/"助手" are role words, not names: as aliases
                        // they would make every question hit this entity.
                        if (!trimmed.isEmpty() && !trimmed.equals(op.name)
                                && !generic(trimmed)) {
                            op.aliases.add(trimmed);
                        }
                    }
                }
                batch.entities.add(op);
                continue;
            }
            if (line.startsWith("FACT")) {
                String[] fields = fields(body(line));
                if (fields.length < 3) {
                    continue;
                }
                String entity = fields[0];
                String attr = fields[1];
                String value = fields[2];
                if (entity.isEmpty() || attr.isEmpty() || value.isEmpty()) {
                    continue;
                }
                String duration = fields.length > 3 ? fields[3].trim() : null;
                MemoryAxis.FactOp op = factOp(entity, attr, value, msgIndex, haystack);
                if (op != null) {
                    op.durability = duration;
                    // Fifth column: how a person might ask for this. Written at
                    // distill time so a lookup costs no model call later.
                    if (fields.length > 4) {
                        for (String ask : fields[4].split("[/／、]")) {
                            String clean = ask.trim();
                            if (clean.isEmpty() || clean.length() > 14) {
                                continue;
                            }
                            if (!op.asks.contains(clean)) {
                                op.asks.add(clean);
                            }
                            if (op.asks.size() >= 3) {
                                break;
                            }
                        }
                    }
                }
                if (op != null && accepted < MAX_FACTS) {
                    batch.facts.add(op);
                    accepted++;
                }
                continue;
            }
            if (line.startsWith("REL")) {
                String[] fields = fields(body(line));
                if (fields.length < 3) {
                    continue;
                }
                String from = fields[0].trim();
                String rel = fields[1].trim();
                String to = fields[2].trim();
                if (from.isEmpty() || rel.isEmpty() || to.isEmpty() || from.equals(to)) {
                    continue;
                }
                if (batch.relations.size() >= MAX_RELATIONS) {
                    continue;
                }
                MemoryAxis.RelationOp op = new MemoryAxis.RelationOp();
                op.from = from;
                op.rel = rel;
                op.to = to;
                if (fields.length > 3) {
                    op.closeness = closeness(fields[3]);
                }
                batch.relations.add(op);
                continue;
            }
            // Legacy lines from older prompts; still accepted so an upgraded
            // install keeps learning from the same model.
            boolean delete = line.startsWith("DEL ");
            if (!delete && !line.startsWith("SET ")) {
                continue;
            }
            String body = line.substring(4).trim();
            int equals = body.indexOf('=');
            if (equals <= 0) {
                continue;
            }
            String bucket = body.substring(0, equals).trim();
            String value = body.substring(equals + 1).trim();
            String attr = bucket.startsWith(PINNED) ? PINNED
                    : bucket.startsWith(FACT) ? FACT : null;
            if (attr == null || value.isEmpty()) {
                continue;
            }
            MemoryAxis.FactOp op = factOp(subject(value), attr, value, msgIndex, haystack);
            if (op == null) {
                continue;
            }
            if (delete) {
                op.removal = true;
                op.value = "";
                batch.facts.add(op);
                accepted++;
                continue;
            }
            if (accepted < MAX_FACTS) {
                batch.facts.add(op);
                accepted++;
            }
        }
        return batch;
    }

    /** Applies the three gates; returns null when the proposal is rejected. */
    private static MemoryAxis.FactOp factOp(String entity, String attr, String value,
            int msgIndex, String haystack) {
        String trimmed = value.trim();
        if (trimmed.length() > 100) {
            trimmed = trimmed.substring(0, 100);
        }
        if (!grounded(trimmed, haystack)) {
            return null;
        }
        // A role-play setting is a permanent rule, not a passing scene.
        if (PINNED.equals(attr) && !durable(trimmed)) {
            return null;
        }
        MemoryAxis.FactOp op = new MemoryAxis.FactOp();
        op.entity = entity.trim();
        op.attr = attr;
        op.value = trimmed;
        op.msgIndex = msgIndex;
        op.quote = trimmed;
        return op;
    }

    /** "ENTITY = 安娜 | person | Anna" -> "安娜 | person | Anna". */
    private static String body(String line) {
        int equals = line.indexOf('=');
        return equals >= 0 ? line.substring(equals + 1).trim() : "";
    }

    /**
     * Turns whatever the model wrote in the fourth REL column into 0..1. It is
     * a reading of the model's words, not a table of relationship names: any
     * word the model uses is either near, middle or far.
     */
    private static double closeness(String raw) {
        String text = raw == null ? "" : raw.trim().toLowerCase();
        if (text.isEmpty()) {
            return 0.5;
        }
        try {
            double value = Double.parseDouble(text);
            return Math.max(0, Math.min(1, value > 1 ? value / 10 : value));
        } catch (NumberFormatException ignored) {
            // The model may answer with a word instead of a number.
        }
        if (text.contains("很近") || text.contains("至亲") || text.contains("家人")
                || text.contains("亲属") || text.contains("父母") || text.contains("伴侣")
                || text.contains("爱人") || text.contains("主人") || text.contains("依赖")
                || text.contains("亲密") || text.contains("close")) {
            return 0.9;
        }
        if (text.contains("远") || text.contains("陌生") || text.contains("见过")
                || text.contains("听说") || text.contains("网友") || text.contains("far")) {
            return 0.3;
        }
        return 0.6;
    }

    /** Reads the one KIND line the distiller is asked for; null when absent. */    static String kindOf(String text) {
        if (text == null) {
            return null;
        }
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("KIND")) {
                continue;
            }
            int equals = trimmed.indexOf('=');
            if (equals < 0) {
                continue;
            }
            String value = trimmed.substring(equals + 1).trim();
            int cut = value.indexOf('|');
            return cut > 0 ? value.substring(0, cut).trim() : value;
        }
        return null;
    }

    private static String[] fields(String body) {
        String[] parts = body.split("\\|");
        for (int i = 0; i < parts.length; i++) {
            parts[i] = parts[i].trim();
        }
        return parts;
    }

    private static String type(String raw) {
        String value = raw.toLowerCase();
        if (value.startsWith("person") || raw.contains("人")) {
            return "person";
        }
        if (value.startsWith("item") || raw.contains("物")) {
            return "item";
        }
        if (value.startsWith("place") || raw.contains("地")) {
            return "place";
        }
        return "concept";
    }

    /**
     * Accepts a value when its words really occur in the transcript. Paraphrase
     * is fine, invention is not: a fabricated preference has no anchors at all.
     */
    private static boolean grounded(String value, String haystack) {
        List<String> terms = terms(value);
        if (terms.isEmpty()) {
            return false;
        }
        int hits = 0;
        for (String term : terms) {
            if (haystack.contains(term)) {
                hits++;
            }
        }
        return hits >= Math.max(1, (int) Math.ceil(terms.size() * 0.4));
    }

    /** "助手角色：Anna" -> "助手角色"; "用户是程序员" -> "用户是程". */
    private static String subject(String value) {
        int colon = value.indexOf('：');
        if (colon < 0) {
            colon = value.indexOf(':');
        }
        String head = colon > 0 ? value.substring(0, colon) : value;
        head = head.trim();
        int limit = Math.min(head.length(), 6);
        return head.substring(0, limit);
    }

    /** A passing scene is not a setting. */
    private static boolean durable(String value) {
        String[] passing = {"当前", "此刻", "现在", "今天", "刚才", "情境", "场景",
                "临时", "暂时", "这一", "正在", "昨晚", "昨天", "今晚", "半夜", "早上",
                "清晨", "床头", "卧室", "客厅", "楼道", "怀里", "身边", "一整夜"};
        for (String word : passing) {
            if (value.contains(word)) {
                return false;
            }
        }
        return true;
    }

    /** Cheap tokeniser: CJK bigrams plus lowercase ASCII words. */
    static List<String> terms(String text) {
        List<String> terms = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        char previous = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean cjk = c >= 0x4E00 && c <= 0x9FFF;
            if (cjk) {
                if (previous != 0) {
                    terms.add("" + previous + c);
                }
                previous = c;
                if (word.length() > 1) {
                    terms.add(word.toString().toLowerCase());
                }
                word.setLength(0);
            } else if (java.lang.Character.isLetterOrDigit(c)) {
                word.append(c);
                previous = 0;
            } else {
                if (word.length() > 1) {
                    terms.add(word.toString().toLowerCase());
                }
                word.setLength(0);
                previous = 0;
            }
        }
        if (word.length() > 1) {
            terms.add(word.toString().toLowerCase());
        }
        // Generic role words appear in almost any paraphrase, so they would let
        // a fabricated value pass; they carry no evidence.
        List<String> kept = new ArrayList<>();
        for (String term : terms) {
            if (!generic(term)) {
                kept.add(term);
            }
        }
        return kept;
    }

    /** Role words that are never names, aliases or evidence. */
    private static boolean generic(String word) {
        String[] stop = {"用户", "助手", "角色", "设定", "事实", "内容", "信息", "身份"};
        for (String candidate : stop) {
            if (candidate.contains(word) || word.contains(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static String squash(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!java.lang.Character.isWhitespace(c)) {
                builder.append(c);
            }
        }
        return builder.toString();
    }
}
