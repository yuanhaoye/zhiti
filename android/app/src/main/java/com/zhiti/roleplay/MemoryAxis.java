package com.zhiti.roleplay;

import java.util.ArrayList;
import java.util.List;

/**
 * The memory axis: the narrow waist between "what was said" and "what is
 * remembered".
 *
 * Everything that stores, extracts, ranks or renders memory goes through these
 * five operations, so the pipeline can be replaced (SQLite, embeddings, a
 * remote service) without touching a single call site:
 *
 * <ul>
 *   <li>{@link #parse} - distilled text becomes typed operations (no writes);</li>
 *   <li>{@link #recall} - a question becomes a budgeted, scored card list;</li>
 *   <li>{@link #dossier} - the always-on facts, rendered stably;</li>
 *   <li>{@link #render} - a recall becomes prompt text;</li>
 *   <li>{@link #inspect} - the axis becomes inspectable JSON (management UI).</li>
 * </ul>
 *
 * The truth itself lives in {@link Store} (messages and fact records): this
 * layer only decides what a line means and what deserves to be injected.
 */
interface MemoryAxis {

    /** The one implementation in use. */
    MemoryAxis AXIS = new FactAxis();

    /** What one recall may cost. Sized so the injected cards stay cheap. */
    final class Budget {
        final int maxTokens;
        final int maxItems;
        final long maxMillis;

        Budget(int maxTokens, int maxItems, long maxMillis) {
            this.maxTokens = maxTokens;
            this.maxItems = maxItems;
            this.maxMillis = maxMillis;
        }

        static Budget standard() {
            return new Budget(240, 6, 80);
        }
    }

    /** One recalled fact, already rendered, with its provenance. */
    final class Item {
        final String text;
        final String ref;
        final double score;

        Item(String text, String ref, double score) {
            this.text = text;
            this.ref = ref;
            this.score = score;
        }
    }

    /** Result of one recall, including what it cost. */
    final class Recall {
        final List<Item> items = new ArrayList<>();
        long millis;
        int scanned;

        boolean isEmpty() {
            return items.isEmpty();
        }

    }

    /** An entity proposed by the model: name, kind and alternative spellings. */
    final class EntityOp {
        String name;
        String type;
        final List<String> aliases = new ArrayList<>();
    }

    /** A fact proposed by the model; {@code removal} means "forget this one". */
    final class FactOp {
        String entity;
        String attr;
        String value;
        int msgIndex = -1;
        /** Set by the caller when the evidence turns out not to be a statement. */
        boolean declined;
        String quote;
        /** long / session / short, straight from the model's own wording. */
        String durability;
        /** Ways a person might ask for this fact, written by the model. */
        final java.util.List<String> asks = new java.util.ArrayList<>();
        boolean removal;
    }

    /** A relation proposed by the model: {@code from -rel-> to}. */
    final class RelationOp {
        String from;
        String rel;
        String to;
        /** 0..1 as the model judged it; 0.5 when it stayed silent. */
        double closeness = 0.5;
    }

    /** Everything one distilled segment proposed, committed in a single write. */
    final class Batch {
        final List<EntityOp> entities = new ArrayList<>();
        final List<FactOp> facts = new ArrayList<>();
        final List<RelationOp> relations = new ArrayList<>();
        /** One line saying what happened in this stretch, in the model's words. */
        String event;
        /** Two to four labels a later question can match without sharing a word. */
        final List<String> topics = new ArrayList<>();

        boolean isEmpty() {
            return facts.isEmpty() && relations.isEmpty();
        }

        /**
         * Applies the batch to a conversation. Entities are matched by name or
         * alias first so "安娜" and "Anna" never split into two cards.
         */
        void apply(Store store, Store.Conversation conversation) {
            java.util.Map<String, Store.Entity> byName = new java.util.HashMap<>();
            for (EntityOp op : entities) {
                if (op.name == null || op.name.trim().isEmpty()) {
                    continue;
                }
                Store.Entity entity = store.entity(conversation, op.name, op.type,
                        op.aliases, -1);
                byName.put(op.name.trim().toLowerCase(), entity);
                for (String alias : op.aliases) {
                    byName.put(alias.trim().toLowerCase(), entity);
                }
            }
            for (FactOp op : facts) {
                if (op.entity == null || op.entity.trim().isEmpty()) {
                    continue;
                }
                Store.Entity entity = byName.get(op.entity.trim().toLowerCase());
                if (entity == null) {
                    entity = store.entity(conversation, op.entity, "concept",
                            java.util.Collections.emptyList(), -1);
                }
                if (op.removal) {
                    store.deleteFactFor(conversation, entity.id, op.attr);
                    continue;
                }
                Store.Fact stored = store.putFact(conversation, entity.id, op.attr, op.value,
                        op.msgIndex, op.quote, op.durability);
                if (stored != null) {
                    for (String ask : op.asks) {
                        if (!stored.asks.contains(ask)) {
                            stored.asks.add(ask);
                        }
                    }
                }
            }
            for (RelationOp op : relations) {
                if (op.from == null || op.rel == null || op.to == null
                        || op.from.trim().isEmpty() || op.to.trim().isEmpty()) {
                    continue;
                }
                Store.Entity from = byName.get(op.from.trim().toLowerCase());
                if (from == null) {
                    from = store.entity(conversation, op.from, "concept",
                            java.util.Collections.emptyList(), -1);
                }
                Store.Entity to = byName.get(op.to.trim().toLowerCase());
                if (to == null) {
                    to = store.entity(conversation, op.to, "concept",
                            java.util.Collections.emptyList(), -1);
                }
                if (!from.id.equals(to.id)) {
                    store.link(conversation, from.id, op.rel, to.id, op.closeness);
                }
            }
            mergeByName(store, conversation);
        }

        /**
         * The distiller often writes "我 | 名称 = 林远" and then, in the same
         * segment, "林远 | 城市 = 深圳": two entities for one person. Two kinds
         * of evidence fold B into A:
         *
         * <ol>
         *   <li>the fact is a name-like attribute and its value is B's name;</li>
         *   <li>the fact's value is B's name and both sides are a person
         *       ("我叫林远" then "林远喜欢喝茶" — a city entity named 深圳 must
         *       never be absorbed into 我, so the type has to agree).</li>
         * </ol>
         */
        private void mergeByName(Store store, Store.Conversation conversation) {
            java.util.List<String[]> pairs = new java.util.ArrayList<>();
            for (Store.Fact fact : conversation.facts) {
                if (fact.deleted || fact.veto || fact.supersededBy != null) {
                    continue;
                }
                if (fact.attr == null || fact.value == null || fact.value.trim().isEmpty()) {
                    continue;
                }
                String attr = fact.attr.toLowerCase();
                boolean named = attr.contains("名称") || attr.contains("姓名")
                        || attr.contains("名字") || attr.contains("name");
                Store.Entity owner = store.entityById(conversation, fact.entityId);
                String value = fact.value.trim();
                if (value.length() < 2) {
                    continue;
                }
                for (Store.Entity other : conversation.entities) {
                    if (other.id.equals(fact.entityId) || other.name == null
                            || !other.name.equalsIgnoreCase(value)) {
                        continue;
                    }
                    boolean sameKind = owner != null && owner.type != null
                            && owner.type.equals(other.type)
                            && "person".equals(owner.type);
                    if (!named && !sameKind) {
                        continue;
                    }
                    pairs.add(new String[]{other.id, fact.entityId});
                }
            }
            for (String[] pair : pairs) {
                if (!store.mergeEntities(conversation.id, pair[0], pair[1])) {
                    continue;
                }
                Logs.add("merge: " + pair[0] + " -> " + pair[1] + " (name evidence)");
            }
        }
    }

    /** Turns one distilled segment into operations; never writes. */
    Batch parse(String distilled, String transcript, String userTranscript, int msgIndex);

    /** Scores the live facts against a question, within the budget. */
    Recall recall(Store.Conversation conversation, String query, Budget budget);

    /** The always-on facts (stable, global), rendered for the system block. */
    String dossier(Store.Conversation conversation, int maxChars);

    /**
     * One level of the standing facts: {@code core} is identity and rules,
     * {@code stable} is durable detail. Scene facts are never standing.
     */
    String dossier(Store.Conversation conversation, String level, int maxChars);

    /** Renders a recall as prompt text, each line carrying its provenance. */
    String render(Recall recall);

    /**
     * One-hop relations around whatever the question names: "安娜 —依赖→ Bada".
     * Empty when the question names no known entity.
     */
    String links(Store.Conversation conversation, String query, int maxChars);

    /** Machine-readable view of everything this axis knows (management UI). */
    String inspect(Store.Conversation conversation);
}
