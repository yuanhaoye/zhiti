package com.zhiti.roleplay;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a long conversation into closed segments and picks the ones that are
 * worth carrying into the next prompt.
 *
 * The point is to keep the injected text flat as the transcript grows: instead
 * of one summary that must cover everything (and therefore loses detail), each
 * segment keeps its own title, summary and facts, and only the relevant few are
 * attached to a question.
 */
final class Segments {

    private Segments() {
    }

    /** First message that is still sent verbatim. */
    static int liveStart(Store.Conversation conversation) {
        int start = Math.max(conversation.contextStart, conversation.summaryCount);
        for (int i = conversation.segments.size() - 1; i >= 0; i--) {
            Store.Segment segment = conversation.segments.get(i);
            // A closed segment owns its messages the moment it is written: the
            // raw words stay reachable through the keyword index even while the
            // summary is still waiting for a quiet minute.
            if (segment.end > start) {
                start = segment.end;
                break;
            }
        }
        return Math.min(start, conversation.messages.size());
    }

    /** Stable catalogue of closed segments; changes only when a segment closes. */
    /** Same directory, but each entry carries one line of its summary. */
    static String directory(Store.Conversation conversation, int limit) {
        List<Store.Segment> segments = conversation.segments;
        if (segments.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        int from = Math.max(0, segments.size() - limit);
        for (int i = from; i < segments.size(); i++) {
            Store.Segment segment = segments.get(i);
            String title = segment.title == null ? "" : segment.title.trim();
            String summary = segment.summary == null ? "" : segment.summary.trim();
            if (title.isEmpty() && summary.isEmpty()) {
                continue;
            }
            builder.append("- ").append(title.isEmpty() ? "片段" : title);
            if (!summary.isEmpty()) {
                builder.append("：").append(summary);
            }
            builder.append('\n');
        }
        return builder.toString().trim();
    }

    /** Long-lived facts collected from every distilled segment. */
    static String facts(Store.Conversation conversation, int limitChars) {
        StringBuilder builder = new StringBuilder();
        for (Store.Segment segment : conversation.segments) {
            String facts = segment.facts == null ? "" : segment.facts.trim();
            if (facts.isEmpty()) {
                continue;
            }
            if (builder.length() + facts.length() + 1 > limitChars) {
                break;
            }
            builder.append("- ").append(facts).append('\n');
        }
        return builder.toString().trim();
    }

    /**
     * The newest closed segment that talks about something the question named.
     *
     * The chain is a line, not a net: when a node comes up, its most recent
     * volume is the piece of history worth pulling, and newest wins because it
     * is the closest thing to "what happened last time we were here".
     */
    /** Local index of what a slice is about: entity names first, then frequent words. */
    static List<String> keywords(Store.Conversation conversation, int from, int to) {
        List<String> out = new ArrayList<>();
        if (conversation == null) {
            return out;
        }
        int start = Math.max(0, from);
        int end = Math.min(conversation.messages.size(), to);
        java.util.Map<String, Integer> entityCounts = new java.util.LinkedHashMap<>();
        for (Store.Entity entity : conversation.entities) {
            if (entity.name == null || entity.name.isEmpty() || "rule".equals(entity.type)) {
                continue;
            }
            int count = 0;
            for (int m = start; m < end; m++) {
                String said = conversation.messages.get(m).content;
                if (said != null && said.contains(entity.name)) {
                    count++;
                }
            }
            if (count > 0) {
                entityCounts.put(entity.name, count);
            }
        }
        List<String> names = new ArrayList<>(entityCounts.keySet());
        names.sort((a, b) -> entityCounts.get(b) - entityCounts.get(a));
        for (String name : names) {
            if (out.size() >= 3) {
                break;
            }
            if (!out.contains(name)) {
                out.add(name);
            }
        }
        java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        for (int m = start; m < end; m++) {
            for (String term : terms(conversation.messages.get(m).content)) {
                if (term.length() < 2) {
                    continue;
                }
                Integer previous = counts.get(term);
                counts.put(term, previous == null ? 1 : previous + 1);
            }
        }
        List<String> ranked = new ArrayList<>(counts.keySet());
        ranked.sort((a, b) -> counts.get(b) - counts.get(a));
        for (String term : ranked) {
            if (out.size() >= 6) {
                break;
            }
            if (!out.contains(term)) {
                out.add(term);
            }
        }
        return out;
    }

    /** True when the question reuses at least two words a closed volume is indexed by. */
    /**
     * True when a volume's label overlaps the question, even loosely. Used to
     * decide whether the full recall card is worth its prefill cost: a question
     * about 出行 should reach the volume labelled 旅行.
     */
    /**
     * The exchange a mentioned node sits in: raw words, not a summary.
     * A summary says "what that volume was about"; the user asked for the
     * lines themselves, so the card carries the messages and their numbers.
     */
    static String latestMentioning(Store.Conversation conversation, String query, int maxChars) {
        if (conversation == null || query == null || query.isEmpty() || conversation.segments.isEmpty()) {
            return "";
        }
        List<String> asked = new ArrayList<>();
        for (Store.Entity entity : conversation.entities) {
            if (entity.name == null || entity.name.isEmpty() || "rule".equals(entity.type)) {
                continue;
            }
            if (query.contains(entity.name)) {
                asked.add(entity.name);
            }
            if (entity.aliases != null) {
                for (String alias : entity.aliases) {
                    if (alias != null && alias.length() > 1 && query.contains(alias)) {
                        asked.add(alias);
                    }
                }
            }
        }
        List<String> terms = terms(query);
        int bestIndex = -1;
        int bestAt = -1;
        double best = -1;
        for (int i = 0; i < conversation.segments.size(); i++) {
            Store.Segment segment = conversation.segments.get(i);
            int from = Math.max(0, segment.start);
            int to = Math.min(conversation.messages.size(), segment.end);
            if (to <= from) {
                continue;
            }
            int carries = 0;
            int hits = 0;
            int at = -1;
            for (int m = from; m < to; m++) {
                String said = conversation.messages.get(m).content;
                if (said == null || said.isEmpty()) {
                    continue;
                }
                boolean named = false;
                for (String name : asked) {
                    if (said.contains(name)) {
                        named = true;
                        break;
                    }
                }
                boolean worded = false;
                for (String term : terms) {
                    if (said.contains(term)) {
                        worded = true;
                        break;
                    }
                }
                if (worded) {
                    hits++;
                }
                if (named || worded) {
                    carries++;
                    if (at < 0) {
                        at = m;
                    }
                }
            }
            int keywordHits = 0;
            for (String keyword : segment.keywords) {
                if (keyword != null && keyword.length() > 1 && query.contains(keyword)) {
                    keywordHits++;
                }
            }
            // Second index: the distiller's own labels. They catch paraphrases
            // ("自驾" vs "恩施旅游") that the bigram keywords never share.
            int topicHits = 0;
            for (String topic : segment.topics) {
                if (topic == null || topic.length() < 2) {
                    continue;
                }
                if (query.contains(topic)) {
                    topicHits++;
                    continue;
                }
                for (String term : terms) {
                    if (term.length() > 1 && (topic.contains(term) || term.contains(topic))) {
                        topicHits++;
                        break;
                    }
                    // Chinese labels rarely share a whole word with the question
                    // ("出行" vs "旅行"): one shared character still counts, at
                    // less than a full hit.
                    if (term.length() > 1 && sharesChar(topic, term)) {
                        topicHits += 1;
                        break;
                    }
                }
            }
            if (carries == 0 && keywordHits == 0 && topicHits == 0) {
                continue;
            }
            // Keywords are the index, the words only break ties, and a later
            // volume wins ties: "last time" is what people ask about. The label
            // hit is the strongest signal, and recency decays instead of
            // dominating, so an old volume can still win on topic.
            double age = conversation.segments.size() <= 1 ? 0
                    : (conversation.segments.size() - 1 - i)
                            / (double) (conversation.segments.size() - 1);
            double recency = 1.0 - 0.45 * age;
            double score = 3.0 * topicHits + 2.0 * keywordHits
                    + Math.min(1.0, carries / 3.0)
                    + (terms.isEmpty() ? 0 : Math.min(1.0, hits / (double) terms.size()))
                    + 0.4 * recency;
            if (score > best) {
                best = score;
                bestIndex = i;
                bestAt = at < 0 ? from : at;
            }
        }
        if (bestIndex < 0) {
            return "";
        }
        Store.Segment segment = conversation.segments.get(bestIndex);
        int first = Math.max(0, bestAt - 1);
        int last = Math.min(conversation.messages.size(), bestAt + 2);
        StringBuilder body = new StringBuilder("【相关段落】第").append(bestIndex + 1).append("段 · 第")
                .append(bestAt / 2 + 1).append("–").append((last - 1) / 2 + 1).append("轮");
        if (!segment.ready) {
            body.append("（整理中）");
        }
        for (int m = first; m < last; m++) {
            Store.Msg message = conversation.messages.get(m);
            String said = message.content == null ? "" : message.content.trim().replace('\n', ' ');
            if (said.isEmpty()) {
                continue;
            }
            String label = "user".equals(message.role) ? "用户" : "助手";
            String line = "\n" + label + "：" + said;
            if (body.length() + line.length() > maxChars) {
                int room = maxChars - body.length() - label.length() - 3;
                if (room > 8) {
                    body.append("\n").append(label).append("：")
                            .append(said, 0, Math.min(room, said.length())).append("…");
                }
                break;
            }
            body.append(line);
        }
        return body.toString();
    }

    /** Top matches for this question, best first. Empty when nothing overlaps. */
    static List<Store.Segment> retrieve(Store.Conversation conversation, String query, int count) {
        List<Store.Segment> ranked = new ArrayList<>();
        List<Double> scores = new ArrayList<>();
        List<String> terms = terms(query);
        if (terms.isEmpty() || conversation.segments.isEmpty()) {
            return ranked;
        }
        for (Store.Segment segment : conversation.segments) {
            String haystack = (segment.title == null ? "" : segment.title)
                    + (segment.summary == null ? "" : segment.summary)
                    + (segment.facts == null ? "" : segment.facts);
            int hits = 0;
            for (String term : terms) {
                if (haystack.contains(term)) {
                    hits++;
                }
            }
            int tagHits = 0;
            for (String tag : segment.tags) {
                if (tag != null && !tag.isEmpty() && query != null && query.contains(tag)) {
                    tagHits++;
                }
            }
            if (hits == 0 && tagHits == 0) {
                continue;
            }
            // The volume's spine beats a lucky word match: if the question names
            // an entity this stretch was about, it is probably the right volume.
            double score = hits / (double) terms.size() + (tagHits > 0 ? 0.5 : 0);
            int at = 0;
            while (at < scores.size() && scores.get(at) >= score) {
                at++;
            }
            scores.add(at, score);
            ranked.add(at, segment);
            if (ranked.size() > count) {
                ranked.remove(ranked.size() - 1);
                scores.remove(scores.size() - 1);
            }
        }
        return ranked;
    }

    /** True when the two words share at least one character (中文近似命中). */
    private static boolean sharesChar(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        for (int i = 0; i < a.length(); i++) {
            char c = a.charAt(i);
            if (c > 0x2e80 && b.indexOf(c) >= 0) {
                return true;
            }
        }
        return false;
    }

    /** Cheap tokeniser: CJK bigrams plus lowercase ASCII words. */
    private static List<String> terms(String text) {
        List<String> terms = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return terms;
        }
        String value = text.toLowerCase();
        StringBuilder ascii = new StringBuilder();
        char previousCjk = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean cjk = c >= 0x4E00 && c <= 0x9FFF;
            if (cjk) {
                if (previousCjk != 0) {
                    terms.add("" + previousCjk + c);
                }
                previousCjk = c;
                if (ascii.length() > 1) {
                    terms.add(ascii.toString());
                }
                ascii.setLength(0);
            } else if (java.lang.Character.isLetterOrDigit(c)) {
                ascii.append(c);
                previousCjk = 0;
            } else {
                if (ascii.length() > 1) {
                    terms.add(ascii.toString());
                }
                ascii.setLength(0);
                previousCjk = 0;
            }
        }
        if (ascii.length() > 1) {
            terms.add(ascii.toString());
        }
        return terms;
    }
}
