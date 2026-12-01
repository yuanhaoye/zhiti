package com.zhiti.roleplay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * The fact library behind {@link MemoryAxis}: entities, attributed facts and a
 * scoring recall.
 *
 * Pure computation over the conversation's fact records - no I/O, no model, no
 * side effects - so it can be measured ("how long did that recall take") and
 * replaced without touching the prompt builder.
 */
final class FactAxis implements MemoryAxis {

    /** Scoring weights, in one place: entity evidence beats wording overlap. */
    private static final double W_ENTITY = 3.0;
    private static final double W_VALUE = 1.0;
    private static final double W_ATTR = 0.5;
    private static final double W_RECENT = 0.5;
    private static final double W_LONG = 0.6;
    /** Facts about someone near the subject of the question. */
    private static final double W_NEAR = 1.2;
    /** A fact whose recorded question matches the ask is very likely the one. */
    private static final double W_ASK = 2.4;
    /** Roughly one and a half characters per token for mixed Chinese text. */
    private static final double CHARS_PER_TOKEN = 1.5;
    /**
     * Below this share of the best hit, a candidate is not worth its tokens.
     * Kept low on purpose: a fact one hop away from the named entity usually
     * answers the question, and it can never outscore the entity itself.
     */
    private static final double CUTOFF = 0.2;

    @Override
    public Batch parse(String distilled, String transcript, String userTranscript, int msgIndex) {
        return Memory.parseStructured(distilled, transcript, userTranscript, msgIndex);
    }

    @Override
    public Recall recall(Store.Conversation conversation, String query, Budget budget) {
        long started = System.nanoTime();
        Recall recall = new Recall();
        List<Store.Fact> live = Store.liveFacts(conversation);
        recall.scanned = live.size();
        if (query == null || query.trim().isEmpty() || live.isEmpty() || budget == null) {
            recall.millis = (System.nanoTime() - started) / 1000000;
            return recall;
        }
        String asked = query.toLowerCase();
        List<String> terms = Memory.terms(asked);
        // How close each entity sits to whatever the question is about; the
        // model scored the edges, this only walks the graph.
        java.util.Map<String, Double> near = proximity(conversation, asked);
        int maxChars = (int) (budget.maxTokens * CHARS_PER_TOKEN);
        List<Store.Fact> ranked = new ArrayList<>();
        List<Double> scores = new ArrayList<>();
        for (Store.Fact fact : live) {
            if ((System.nanoTime() - started) / 1000000 > budget.maxMillis) {
                break;
            }
            Store.Entity entity = entityOf(conversation, fact.entityId);
            double score = 0;
            double prox = entity == null ? 0 : near.getOrDefault(entity.id, 0.0);
            String name = entity == null ? "" : entity.name;
            if (!name.isEmpty() && asked.contains(name.toLowerCase())) {
                score += W_ENTITY;
            } else if (entity != null && mentions(entity, asked)) {
                score += W_ENTITY;
            }
            if (prox > 0) {
                // A fact about someone/something close to the subject of the
                // question is worth more than a fact about a distant entity.
                score += W_NEAR * prox;
            }
            if (fact.attr != null && !fact.attr.isEmpty() && asked.contains(fact.attr)) {
                score += W_ATTR;
            }
            String value = fact.value == null ? "" : fact.value;
            // The distiller also wrote how a person might ask for this row
            // ("我住哪儿 / 哪个城市"). Matching those is the intent lookup, and
            // it costs nothing at query time.
            int askHits = 0;
            for (String ask : fact.asks) {
                if (ask.isEmpty()) {
                    continue;
                }
                List<String> askTerms = Memory.terms(ask);
                if (askTerms.isEmpty()) {
                    continue;
                }
                int hit = 0;
                for (String term : askTerms) {
                    if (asked.contains(term)) {
                        hit++;
                    }
                }
                if (hit > 0 && hit * 2 >= askTerms.size()) {
                    askHits++;
                }
            }
            if (askHits > 0) {
                score += W_ASK * Math.min(1.0, askHits);
            }
            if (!terms.isEmpty() && !value.isEmpty()) {
                int hits = 0;
                String lowered = value.toLowerCase();
                for (String term : terms) {
                    if (lowered.contains(term)) {
                        hits++;
                    }
                }
                if (hits > 0) {
                    score += W_VALUE * Math.min(1.0, hits / (double) terms.size() * 2);
                }
            }
            if (score <= 0) {
                continue;
            }
            if (fact.msgIndex >= 0) {
                int age = conversation.messages.size() - fact.msgIndex;
                score += W_RECENT / (1 + Math.max(0, age) / 10.0);
            }
            if (Store.DUR_LONG.equals(fact.stability)) {
                score += W_LONG;
            } else if (Store.DUR_SESSION.equals(fact.stability)) {
                score += W_LONG * 0.4;
            }
            int at = 0;
            while (at < scores.size() && scores.get(at) >= score) {
                at++;
            }
            scores.add(at, score);
            ranked.add(at, fact);
        }
        if (ranked.isEmpty()) {
            recall.millis = (System.nanoTime() - started) / 1000000;
            return recall;
        }
        // Spend the budget where it buys the most: score per character, not
        // score alone, so one long fact cannot crowd out three short ones.
        final List<Store.Fact> order = ranked;
        final List<Double> strength = scores;
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < order.size(); i++) {
            at.add(i);
        }
        final Store.Conversation context = conversation;
        Collections.sort(at, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                double da = strength.get(a) / Math.max(1, renderLine(context, order.get(a)).length());
                double db = strength.get(b) / Math.max(1, renderLine(context, order.get(b)).length());
                return Double.compare(db, da);
            }
        });
        double best = scores.get(0);
        int used = 0;
        for (int index : at) {
            if (recall.items.size() >= budget.maxItems) {
                break;
            }
            if (scores.get(index) < best * CUTOFF) {
                break;
            }
            Store.Fact fact = ranked.get(index);
            if (fact.veto || fact.deleted || fact.supersededBy != null) {
                continue;
            }
            String line = renderLine(conversation, fact);
            String ref = fact.msgIndex >= 0
                    ? "第" + (fact.msgIndex / 2 + 1) + "轮" : "早期";
            if (used + line.length() > maxChars) {
                continue;
            }
            used += line.length();
            recall.items.add(new Item(line, ref, scores.get(index)));
        }
        recall.millis = (System.nanoTime() - started) / 1000000;
        return recall;
    }

    @Override
    public String dossier(Store.Conversation conversation, int maxChars) {
        return dossier(conversation, null, maxChars);
    }

    /**
     * Weighted distance from the subject of the question to every entity.
     * The model puts a 0..1 closeness on each relation; the walk only adds it
     * up, so "who is near" is never a table in this file.
     */
    private static java.util.Map<String, Double> proximity(Store.Conversation conversation, String asked) {
        java.util.Map<String, Double> prox = new java.util.LinkedHashMap<>();
        if (conversation == null || conversation.entities.isEmpty()) {
            return prox;
        }
        String origin = null;
        for (Store.Entity entity : conversation.entities) {
            if (mentions(entity, asked)) {
                origin = entity.id;
                break;
            }
        }
        if (origin == null) {
            for (Store.Entity entity : conversation.entities) {
                if ("我".equals(entity.name) || entity.aliases.contains("我")) {
                    origin = entity.id;
                    break;
                }
            }
        }
        if (origin == null) {
            return prox;
        }
        java.util.Map<String, Double> dist = new java.util.HashMap<>();
        java.util.Set<String> settled = new java.util.HashSet<>();
        dist.put(origin, 0.0);
        while (true) {
            String at = null;
            double best = Double.MAX_VALUE;
            for (java.util.Map.Entry<String, Double> entry : dist.entrySet()) {
                if (!settled.contains(entry.getKey()) && entry.getValue() < best) {
                    best = entry.getValue();
                    at = entry.getKey();
                }
            }
            if (at == null) {
                break;
            }
            settled.add(at);
            for (Store.Link link : conversation.links) {
                String other;
                if (at.equals(link.from)) {
                    other = link.to;
                } else if (at.equals(link.to)) {
                    other = link.from;
                } else {
                    continue;
                }
                double cost = best + 1.0 / (0.05 + Math.max(0.05, Math.min(1, link.close)));
                Double seen = dist.get(other);
                if (seen == null || cost < seen) {
                    dist.put(other, cost);
                }
            }
        }
        for (java.util.Map.Entry<String, Double> entry : dist.entrySet()) {
            prox.put(entry.getKey(), 1.0 / (1.0 + entry.getValue()));
        }
        return prox;
    }

    /** Whether the question names this entity (by name or alias). */
    private static boolean mentions(Store.Entity entity, String asked) {
        if (entity == null || asked == null) {
            return false;
        }
        String name = entity.name == null ? "" : entity.name.toLowerCase();
        if (!name.isEmpty() && asked.contains(name)) {
            return true;
        }
        for (String alias : entity.aliases) {
            if (alias != null && !alias.isEmpty() && asked.contains(alias.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String dossier(Store.Conversation conversation, String level, int maxChars) {
        List<Store.Fact> facts = new ArrayList<>();
        for (Store.Fact fact : Store.liveFacts(conversation)) {
            if (!"global".equals(fact.audience)) {
                continue;
            }
            if (level != null && !level.equals(fact.stability)) {
                continue;
            }
            facts.add(fact);
        }
        // Stable order: entity name, then attribute. The text only changes when
        // a segment closes, which is exactly when the cached prefix may change.
        Collections.sort(facts, new Comparator<Store.Fact>() {
            @Override
            public int compare(Store.Fact a, Store.Fact b) {
                String left = entityName(conversation, a) + "·" + a.attr;
                String right = entityName(conversation, b) + "·" + b.attr;
                int byName = left.compareTo(right);
                return byName != 0 ? byName : Long.compare(a.seq, b.seq);
            }
        });
        StringBuilder builder = new StringBuilder();
        for (Store.Fact fact : facts) {
            String line = "- " + renderLine(conversation, fact);
            if (builder.length() + line.length() + 1 > maxChars) {
                break;
            }
            builder.append(line).append('\n');
        }
        return builder.toString().trim();
    }

    @Override
    public String render(Recall recall) {
        if (recall == null || recall.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (Item item : recall.items) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append("- ").append(item.text);
            if (item.ref != null && !item.ref.isEmpty()) {
                builder.append("（").append(item.ref).append("）");
            }
        }
        return builder.toString();
    }

    @Override
    public String links(Store.Conversation conversation, String query, int maxChars) {
        if (conversation == null || query == null || query.trim().isEmpty()) {
            return "";
        }
        String asked = query.toLowerCase();
        StringBuilder builder = new StringBuilder();
        for (Store.Link link : conversation.links) {
            Store.Entity from = entityOf(conversation, link.from);
            Store.Entity to = entityOf(conversation, link.to);
            if (from == null || to == null) {
                continue;
            }
            // One hop only: a relation surfaces when the question names either end.
            if (!named(from, asked) && !named(to, asked)) {
                continue;
            }
            String line = "- " + from.name + " —" + link.rel + "→ " + to.name;
            if (builder.length() + line.length() + 1 > maxChars) {
                break;
            }
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(line);
        }
        return builder.toString();
    }

    private static boolean named(Store.Entity entity, String asked) {
        if (entity.name != null && !entity.name.isEmpty()
                && asked.contains(entity.name.toLowerCase())) {
            return true;
        }
        for (String alias : entity.aliases) {
            if (alias != null && !alias.isEmpty() && asked.contains(alias.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String inspect(Store.Conversation conversation) {
        try {
            org.json.JSONObject root = new org.json.JSONObject();
            root.put("schemaVersion", conversation.schemaVersion);
            org.json.JSONArray entities = new org.json.JSONArray();
            for (Store.Entity entity : conversation.entities) {
                org.json.JSONObject item = new org.json.JSONObject();
                item.put("id", entity.id);
                item.put("name", entity.name);
                item.put("type", entity.type);
                item.put("aliases", new org.json.JSONArray(entity.aliases));
                item.put("mentions", Store.get().mentions(conversation, entity.id));
                entities.put(item);
            }
            root.put("entities", entities);
            org.json.JSONArray facts = new org.json.JSONArray();
            for (Store.Fact fact : conversation.facts) {
                org.json.JSONObject item = new org.json.JSONObject();
                item.put("id", fact.id);
                item.put("entity", entityName(conversation, fact));
                item.put("attr", fact.attr);
                item.put("value", fact.value);
                item.put("msgIndex", fact.msgIndex);
                item.put("seq", fact.seq);
                item.put("live", !fact.deleted && !fact.veto && fact.supersededBy == null);
                item.put("veto", fact.veto);
                item.put("deleted", fact.deleted);
                item.put("locked", fact.locked);
                item.put("stability", fact.stability);
                item.put("audience", fact.audience);
                item.put("expire", fact.expire);
                item.put("asks", new org.json.JSONArray(fact.asks));
            item.put("supersededBy", fact.supersededBy == null
                        ? org.json.JSONObject.NULL : fact.supersededBy);
                facts.put(item);
            }
            root.put("facts", facts);
            org.json.JSONArray links = new org.json.JSONArray();
            for (Store.Link link : conversation.links) {
                org.json.JSONObject item = new org.json.JSONObject();
                item.put("id", link.id);
                item.put("from", entityNameOf(conversation, link.from));
                item.put("rel", link.rel);
                item.put("to", entityNameOf(conversation, link.to));
                links.put(item);
            }
            root.put("links", links);
            root.put("liveCount", Store.liveFacts(conversation).size());
            return root.toString();
        } catch (Throwable failed) {
            return "{}";
        }
    }

    private static String renderLine(Store.Conversation conversation, Store.Fact fact) {
        String name = entityName(conversation, fact);
        // A label like "用户 · 职业：前端程序员" invites the model to answer "你叫
        // 用户": the entity name reads like a name fact. Facts about the person
        // being spoken to are rendered without a subject, in second person.
        if (isSelf(name)) {
            return "你 · " + fact.attr + "：" + fact.value;
        }
        // Upgraded v1 entries kept their sentences verbatim; the subject is
        // already part of the value, so repeating it would only add noise.
        if (!name.isEmpty() && fact.value != null && fact.value.startsWith(name)) {
            return fact.value;
        }
        return (name.isEmpty() ? "" : name + " · ") + fact.attr + "：" + fact.value;
    }

    private static boolean isSelf(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return name.equals("我") || name.equals("用户") || name.equals("本人")
                || lower.equals("me") || lower.equals("user") || lower.equals("self");
    }

    private static String entityName(Store.Conversation conversation, Store.Fact fact) {
        Store.Entity entity = entityOf(conversation, fact.entityId);
        return entity == null || entity.name == null ? "" : entity.name;
    }

    /**
     * Names that probably mean the same thing. Purely suggestive: the sheet
     * shows them and only a tap merges. Cheap heuristics on purpose -- the
     * same character in two scripts ("安娜" / "anna") is a lossy match that no
     * string distance catches, so containment and aliases do the work.
     */
    static java.util.List<String[]> merges(Store.Conversation conversation) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        java.util.List<Store.Entity> pool = new java.util.ArrayList<>();
        for (Store.Entity entity : conversation.entities) {
            if (entity.name == null || entity.name.trim().length() < 2) {
                continue;
            }
            if ("rule".equals(entity.type)) {
                continue;
            }
            pool.add(entity);
        }
        for (int i = 0; i < pool.size(); i++) {
            for (int j = i + 1; j < pool.size(); j++) {
                Store.Entity a = pool.get(i);
                Store.Entity b = pool.get(j);
                String reason = alike(a, b);
                if (reason != null) {
                    if (conversation.dismissedMerges.contains(a.id + "|" + b.id)
                            || conversation.dismissedMerges.contains(b.id + "|" + a.id)) {
                        continue;
                    }
                    out.add(new String[] {a.id, b.id, reason});
                }
            }
        }
        return out;
    }

    private static String alike(Store.Entity a, Store.Entity b) {
        String left = squash(a.name);
        String right = squash(b.name);
        if (left.isEmpty() || right.isEmpty()) {
            return null;
        }
        if (left.equals(right)) {
            return "名字相同";
        }
        if (left.length() >= 2 && right.length() >= 2
                && (left.contains(right) || right.contains(left))) {
            return "名字重叠";
        }
        for (String alias : a.aliases) {
            String one = squash(alias);
            if (!one.isEmpty() && (one.equals(right) || right.contains(one))) {
                return "别名重合";
            }
        }
        for (String alias : b.aliases) {
            String one = squash(alias);
            if (!one.isEmpty() && (one.equals(left) || left.contains(one))) {
                return "别名重合";
            }
        }
        return null;
    }

    private static String squash(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (java.lang.Character.isLetterOrDigit(ch)) {
                out.append(java.lang.Character.toLowerCase(ch));
            }
        }
        return out.toString();
    }

    private static String entityNameOf(Store.Conversation conversation, String id) {
        Store.Entity entity = entityOf(conversation, id);
        return entity == null || entity.name == null ? "" : entity.name;
    }

    private static Store.Entity entityOf(Store.Conversation conversation, String id) {
        if (id == null) {
            return null;
        }
        for (Store.Entity entity : conversation.entities) {
            if (id.equals(entity.id)) {
                return entity;
            }
        }
        return null;
    }
}
