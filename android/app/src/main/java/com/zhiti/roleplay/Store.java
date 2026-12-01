package com.zhiti.roleplay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Conversations and their messages, persisted as one JSON file. */
final class Store {

    static final class Msg {
        String role;
        /** What the user actually said: grounding and distillation read this only. */
        String content;
        /** Memory cards attached for this turn; joined when sending, never merged into content. */
        String memory;
        /** 剧情模式里这句话是谁说的（空 = 玩家自己） */
        String speaker = "";
        long elapsedMs;

        Msg(String role, String content) {
            this(role, content, 0);
        }

        Msg(String role, String content, long elapsedMs) {
            this(role, content, elapsedMs, "");
        }

        Msg(String role, String content, long elapsedMs, String speaker) {
            this.role = role;
            this.content = content;
            this.elapsedMs = elapsedMs;
            this.speaker = speaker == null ? "" : speaker;
        }

        /** What the model receives: memory cards first, then the words themselves. */
        String sendText() {
            if (memory == null || memory.isEmpty()) {
                return content;
            }
            return memory + "\n\n" + content;
        }
    }

    /** A closed slice of the transcript, distilled in the background. */
    static final class Segment {
        int start;
        int end;
        String title;
        String summary;
        /** Frozen facts block: stable between segment closes, so the prompt prefix stays identical. */
        String factsSnapshot;
        /** Pinned role-play setting; injected verbatim every turn. */
        String persona;
        String facts;
        /** Volumes need a spine: the entities this stretch of talk was about. */
        final List<String> tags = new ArrayList<>();
        /** Local index: entities and frequent words, so a question can find this volume. */
        final List<String> keywords = new ArrayList<>();
        /** What this stretch was about, in the distiller's own words (2-4 labels). */
        final List<String> topics = new ArrayList<>();
        /** False until the background distillation succeeded. */
        boolean ready;

        Segment(int start, int end) {
            this.start = start;
            this.end = end;
        }
    }

    /** One durable fact: "角色.助手 = anna", with the words that prove it. */
    static final class Entry {
        String key;
        String value;
        String quote;

        Entry(String key, String value, String quote) {
            this.key = key;
            this.value = value;
            this.quote = quote;
        }
    }

    /** A person, object, place or concept the conversation keeps track of. */
    static final class Entity {
        String id;
        String type;
        String name;
        final List<String> aliases = new ArrayList<>();
        long firstSeen;
        long lastSeen;
    }

    /**
     * One attributed fact: {@code entity.attr = value}, with its evidence.
     *
     * Facts are the library cards: the value is the only thing injected, the
     * rest is what makes it explainable ({@code msgIndex}/{@code quote}) and
     * safe to edit ({@code veto}, {@code deleted}, {@code supersededBy}).
     */
    static final class Fact {
        String id;
        String entityId;
        String attr;
        String value;
        /** Message the fact came from, or -1 when it predates the transcript. */
        int msgIndex;
        String quote;
        long ts;
        /** Monotonic within a conversation; ordering survives clock changes. */
        long seq;
        /** user / confirmed-model. Only user evidence is accepted today. */
        String source;
        /** stable / volatile. */
        String stability;
        /** global / scene. */
        String audience;
        /** never / on-event. */
        String expire;
        /** Set when the user denied this (entity, attr): blocks future entries. */
        boolean veto;
        /** Set when a newer value replaced this one; kept for history. */
        String supersededBy;
        /** Soft delete: hidden from every prompt, still recoverable. */
        boolean deleted;
        /**
         * Pinned by the user: a newer value for the same attribute is dropped
         * instead of superseding this one.
         */
        boolean locked;
        /** Ways a person might ask for this value, written at distill time. */
        final java.util.List<String> asks = new java.util.ArrayList<>();

        Fact() {
        }
    }

    /** A one-hop relation between two entities: 安娜 -依赖-> Bada. */
    static final class Link {
        String id;
        String from;
        String rel;
        String to;
        /**
         * How close the two ends are, 0..1: the model says it when it writes
         * the relation (family/partner near, "met once" far). Recall walks the
         * graph with it instead of counting hops.
         */
        double close = 0.5;
    }

    static final class Conversation {
        String id;
        String title;
        boolean pinned;
        /** Optional collection name; null means "ungrouped". */
        String collection;
        int contextStart;
        /** Older messages folded into {@link #summary}; 0 means none. */
        int summaryCount;
        String summary;
        /** Frozen facts block: stable between segment closes, so the prompt prefix stays identical. */
        String factsSnapshot;
        /** Pinned role-play setting; injected verbatim every turn. */
        String persona;
        /**
         * What this conversation looks like so far: roleplay / assistant /
         * casual. Voted by the model, never derived from a keyword list here.
         */
        String kind;
        /** True once the user picked a kind by hand; votes stop moving it. */
        boolean kindLocked;
        /**
         * Whether this conversation also reads the cross-conversation profile.
         * Off by default: the profile is opt-in, and role-play conversations
         * must not leak a character into the user's real-life facts.
         */
        boolean readsProfile = false;
        /** bound character id; empty means unbound (old behaviour). */
        String characterId = "";
        /** 旧数据遗留：她怎么称呼你（现在由玩家角色的名字决定） */
        String address = "";
        /** 剧情模式的「选择题」：模型上一轮给出的 2–3 个可选行动 */
        final java.util.List<String> choices = new java.util.ArrayList<>();
        /** 剧情模式：有大纲、按章节推进，只走云端 */
        boolean story;
        long updatedAt;
        /** 还没说过话的新对话：不落盘、不进侧边栏。 */
        boolean draft;
        final List<Msg> messages = new ArrayList<>();
        final List<Segment> segments = new ArrayList<>();
        final List<Entry> ledger = new ArrayList<>();
        /** 2 once the structured memory model is in use; 1 files upgrade on load. */
        int schemaVersion = 5;
        final List<Entity> entities = new ArrayList<>();
        final List<Fact> facts = new ArrayList<>();
        final List<Link> links = new ArrayList<>();
    /** Pairs the user told us to stop suggesting (fromId|toId). */
    final List<String> dismissedMerges = new ArrayList<>();

        Conversation(String id, String title) {
            this.id = id;
            this.title = title;
        }
    }

    private static Store instance;
    private final List<Conversation> conversations = new ArrayList<>();
    private String currentId;
    /** Set when a v1 file was upgraded, so the original is backed up once. */
    private boolean migrated;
    /** Set when the stored file could only be partly read: saving would destroy the rest. */
    private boolean corrupt;
    /** Last write failure, surfaced by /store for debugging. */
    private String saveError;
    private int saves;
    private long savedAt;
    /**
     * Hidden conversation that holds facts true across every chat (city, job,
     * devices, long-term preferences). Kept inside {@link #conversations} so it
     * reuses all the existing fact/entity storage, but filtered out of lists.
     */
    private Conversation profile;
    private static final String PROFILE_ID = "__profile__";

    private Store() {
        load();
        if (conversations.isEmpty()) {
            newConversation();
        }
        profile = findProfile();
    }

    private Conversation findProfile() {
        for (Conversation c : conversations) {
            if (PROFILE_ID.equals(c.id)) {
                c.title = "我的档案";
                return c;
            }
        }
        Conversation created = new Conversation(PROFILE_ID, "我的档案");
        created.updatedAt = System.currentTimeMillis();
        conversations.add(created);
        return created;
    }

    /** Cross-conversation facts; never shown as a chat in the drawer. */
    Conversation profile() {
        if (profile == null) {
            profile = findProfile();
        }
        return profile;
    }

    static synchronized Store get() {
        if (instance == null) {
            instance = new Store();
        }
        return instance;
    }

    List<Conversation> conversations() {
        List<Conversation> sorted = new ArrayList<>();
        for (Conversation c : conversations) {
            if (!PROFILE_ID.equals(c.id) && !c.draft) {
                sorted.add(c);
            }
        }
        Collections.sort(sorted, (a, b) -> {
            if (a.pinned != b.pinned) {
                return a.pinned ? -1 : 1;
            }
            return Long.compare(b.updatedAt, a.updatedAt);
        });
        return sorted;
    }

    /** 开屏用：摆一张还没有任何消息的空对话，它不会落盘也不会进侧边栏。 */
    synchronized void startBlank() {
        Conversation fresh = new Conversation(UUID.randomUUID().toString(), "");
        fresh.draft = true;
        conversations.add(fresh);
        currentId = fresh.id;
    }

    Conversation current() {
        for (Conversation c : conversations) {
            // Never hand back the profile as a chat: messages would land there.
            if (!PROFILE_ID.equals(c.id) && c.id.equals(currentId)) {
                return c;
            }
        }
        Conversation fresh = new Conversation(UUID.randomUUID().toString(), "");
        fresh.draft = true;
        conversations.add(fresh);
        currentId = fresh.id;
        return fresh;
    }

    void newConversation() {
        Conversation fresh = new Conversation(UUID.randomUUID().toString(), "");
        fresh.updatedAt = System.currentTimeMillis();
        conversations.add(fresh);
        currentId = fresh.id;
        save();
    }

    void select(String id) {
        // The profile is not a chat: it must never become the current
        // conversation, or the next message would be written into it.
        if (id == null || PROFILE_ID.equals(id)) {
            return;
        }
        currentId = id;
        save();
    }

    void rename(String id, String title) {
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                c.title = title;
                save();
                return;
            }
        }
    }

    void togglePin(String id) {
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                c.pinned = !c.pinned;
                save();
                return;
            }
        }
    }

    void delete(String id) {
        if (PROFILE_ID.equals(id)) {
            return;
        }
        releaseCards(java.util.Collections.singletonList(id));
        Story.delete(id);
        Side.delete(id);
        PlayerRole.delete(id);
        CharacterStore.removeStoryCards(id);
        conversations.removeIf(c -> c.id.equals(id));
        if (id.equals(currentId)) {
            currentId = null;
            for (Conversation c : conversations) {
                if (!PROFILE_ID.equals(c.id)) {
                    currentId = c.id;
                    break;
                }
            }
            if (currentId == null) {
                newConversation();
                return;
            }
        }
        save();
    }

    /** Stops suggesting that these two entities are the same. */
    synchronized void dismissMerge(String id, String fromId, String toId) {
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            String key = fromId + "|" + toId;
            if (!c.dismissedMerges.contains(key)) {
                c.dismissedMerges.add(key);
                save();
            }
            return;
        }
    }

    /** Diagnostics for the debug bridge: why is a write not landing? */
    String debugState() {
        try {
            org.json.JSONObject root = new org.json.JSONObject();
            root.put("corrupt", corrupt);
            root.put("saveError", saveError == null ? "" : saveError);
            root.put("saves", saves);
            root.put("savedAt", savedAt);
            root.put("path", file().getAbsolutePath());
            root.put("length", file().length());
            root.put("conversations", conversations.size());
            if (currentId != null) {
                for (Conversation one : conversations) {
                    if (one.id.equals(currentId) && one.draft) {
                        currentId = "";
                        break;
                    }
                }
            }
            root.put("current", currentId == null ? "" : currentId);
            root.put("profileFacts", profile() == null ? -1 : profile().facts.size());
            return root.toString();
        } catch (Throwable error) {
            return "{\"error\":\"" + error + "\"}";
        }
    }

    /** Forget everything sent so far, keeping the transcript visible. */
    void clearContext(String id) {
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                c.contextStart = c.messages.size();
                // Nothing before this point is sent; a later summary covers it.
                c.summaryCount = c.messages.size();
                c.summary = null;
                save();
                return;
            }
        }
    }

    /**
     * Drops every message from {@code keep} onwards.
     *
     * "Regenerate" and "edit last question" both rewrite the newest turn, so
     * the live window shrinks. The two counters that describe that window are
     * clamped at the same time; a segment can never start past the end of the
     * transcript, and a stale summary must not claim messages that are gone.
     */
    synchronized void truncate(String id, int keep) {
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            if (keep < 0) {
                keep = 0;
            }
            if (keep >= c.messages.size()) {
                return;
            }
            while (c.messages.size() > keep) {
                c.messages.remove(c.messages.size() - 1);
            }
            c.contextStart = Math.min(c.contextStart, keep);
            c.summaryCount = Math.min(c.summaryCount, keep);
            c.updatedAt = System.currentTimeMillis();
            save();
            return;
        }
    }

    /** 对话删掉以后，卡上记着「这一局还在进行」也得跟着清，
     *  否则那张卡永远显示「对话进行中」，再也开不了新局。 */
    private void releaseCards(java.util.List<String> ids) {
        for (CharacterCard card : CharacterStore.list()) {
            if (card.conversationId != null && ids.contains(card.conversationId)) {
                card.conversationId = "";
                CharacterStore.save(card);
            }
        }
    }

    /** 卡上记的那一局还在不在：对话被删掉以后，这张卡要能重新开局。 */
    boolean hasConversation(String id) {
        if (id == null || id.isEmpty()) {
            return false;
        }
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                return true;
            }
        }
        return false;
    }

    /** 这张卡在这个模式下是否已经有一局（同模式只允许一局）。 */
    boolean hasInMode(String cardId, String kind) {
        if (cardId == null || cardId.isEmpty()) {
            return false;
        }
        String want = kind == null ? "" : kind;
        for (Conversation one : conversations) {
            if (!cardId.equals(one.characterId) || PROFILE_ID.equals(one.id)) {
                continue;
            }
            String has = one.kind == null ? "" : one.kind;
            if (want.equals(has)) {
                return true;
            }
        }
        return false;
    }

    /** 这张卡现在有几局对话（同一种卡在不同模式下可以各开一局）。 */
    int countFor(String cardId) {
        if (cardId == null || cardId.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (Conversation one : conversations) {
            if (cardId.equals(one.characterId) && !"__profile__".equals(one.id)) {
                count++;
            }
        }
        return count;
    }

    /** 这张卡最近的那一局（"当前剧情"和主动开口都看它）。 */
    Conversation latestFor(String cardId) {
        if (cardId == null || cardId.isEmpty()) {
            return null;
        }
        Conversation best = null;
        for (Conversation one : conversations) {
            if (!cardId.equals(one.characterId) || "__profile__".equals(one.id)) {
                continue;
            }
            if (best == null || one.updatedAt > best.updatedAt) {
                best = one;
            }
        }
        return best;
    }

    /** Assigns (or clears) a collection for several conversations at once. */
    void setCollection(java.util.List<String> ids, String name) {
        for (Conversation c : conversations) {
            if (ids.contains(c.id)) {
                c.collection = name == null || name.trim().isEmpty() ? null : name.trim();
            }
        }
        save();
    }

    List<String> collections() {
        List<String> names = new ArrayList<>();
        for (Conversation c : conversations) {
            if (c.collection != null && !c.collection.isEmpty() && !names.contains(c.collection)) {
                names.add(c.collection);
            }
        }
        java.util.Collections.sort(names);
        return names;
    }

    void delete(java.util.List<String> ids) {
        releaseCards(ids);
        for (String id : ids) {
            Story.delete(id);
            Side.delete(id);
            PlayerRole.delete(id);
            CharacterStore.removeStoryCards(id);
        }
        for (int i = conversations.size() - 1; i >= 0; i--) {
            if (ids.contains(conversations.get(i).id)) {
                conversations.remove(i);
            }
        }
        if (conversations.isEmpty()) {
            newConversation();
            return;
        }
        boolean currentGone = true;
        for (Conversation c : conversations) {
            if (c.id.equals(currentId)) {
                currentGone = false;
                break;
            }
        }
        if (currentGone) {
            currentId = conversations.get(0).id;
        }
        save();
    }

    /** Fold the first {@code upTo} messages into a rolling summary. */
    /** Newest value wins for the same key; an empty value deletes the entry. */
    void applyEntry(String id, String key, String value, String quote) {
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            for (int i = c.ledger.size() - 1; i >= 0; i--) {
                if (c.ledger.get(i).key.equals(key)) {
                    c.ledger.remove(i);
                }
            }
            if (value != null && !value.trim().isEmpty()) {
                c.ledger.add(new Entry(key, value.trim(), quote == null ? "" : quote.trim()));
            }
            save();
            return;
        }
    }

    // ── structured memory (entities and facts) ───────────────────────────────

    /** Same entity, different wording: the name is matched through aliases. */
    private static boolean aliasHit(Entity entity, String key) {
        for (String alias : entity.aliases) {
            if (normalize(alias).equals(key)) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.trim().toLowerCase();
    }

    /** Attributes are only trimmed: any semantic alias table is a domain
     *  whitelist, and the memory axis is supposed to work without one. */
    private static String canonicalAttr(String attr) {
        String value = attr == null ? "" : attr.trim();
        return value.isEmpty() ? "其他" : value;
    }

    /**
     * How long a fact is expected to hold. The model decides per fact; the code
     * only maps its wording onto three buckets, so nothing here names a domain
     * ("city", "job", "mood" ...) that a different kind of chat would not use.
     */
    static final String DUR_LONG = "long";
    static final String DUR_SESSION = "session";
    static final String DUR_SHORT = "short";

    static String durability(String raw) {
        if (raw == null) {
            return DUR_SESSION;
        }
        String text = raw.trim().toLowerCase();
        if (text.isEmpty()) {
            return DUR_SESSION;
        }
        if (text.contains("长期") || text.contains("永久") || text.contains("一直")
                || text.equals("long") || text.equals("permanent") || text.equals("always")) {
            return DUR_LONG;
        }
        if (text.contains("临时") || text.contains("此刻") || text.contains("一时")
                || text.equals("short") || text.equals("temp") || text.equals("ephemeral")) {
            return DUR_SHORT;
        }
        return DUR_SESSION;
    }

    /** @return whether the duration belongs in the per-turn prompt block. */
    static boolean standing(String duration) {
        return DUR_LONG.equals(duration) || DUR_SESSION.equals(duration);
    }

    static String audienceOf(String duration) {
        return standing(duration) ? "global" : "local";
    }

    static String expireOf(String duration) {
        return DUR_SHORT.equals(duration) ? "segment" : "never";
    }
    /** Finds (or creates) the entity a name or alias points at. */
    /**
     * Lowest free id with the given prefix. Ids used to come from list size(),
     * which reuses numbers after a merge or promote removes an entry -- a fresh
     * fact could then overwrite an unrelated older one.
     */
    private static String nextId(String prefix, java.util.List<String> used) {
        int max = -1;
        for (String id : used) {
            if (id == null || !id.startsWith(prefix)) {
                continue;
            }
            try {
                max = Math.max(max, Integer.parseInt(id.substring(prefix.length())));
            } catch (NumberFormatException ignored) {
            }
        }
        return prefix + (max + 1);
    }

    private static java.util.List<String> entityIds(Conversation c) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (Entity entity : c.entities) {
            ids.add(entity.id);
        }
        return ids;
    }

    private static java.util.List<String> factIds(Conversation c) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (Fact fact : c.facts) {
            ids.add(fact.id);
        }
        return ids;
    }

    private static java.util.List<String> linkIds(Conversation c) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (Link link : c.links) {
            ids.add(link.id);
        }
        return ids;
    }
    synchronized Entity entity(Conversation c, String name, String type, java.util.List<String> aliases,
            int msgIndex) {
        String key = normalize(name);
        if (key.isEmpty()) {
            key = "未命名";
        }
        Entity found = null;
        for (Entity e : c.entities) {
            if (normalize(e.name).equals(key) || aliasHit(e, key)) {
                found = e;
                break;
            }
        }
        if (found == null) {
            for (Entity e : c.entities) {
                if (aliasHit(e, key)) {
                    found = e;
                    break;
                }
            }
        }
        long now = System.currentTimeMillis();
        if (found == null) {
            found = new Entity();
            found.id = nextId("e", entityIds(c));
            found.name = name == null ? "" : name.trim();
            found.type = type == null || type.trim().isEmpty() ? "concept" : type.trim();
            found.firstSeen = now;
            c.entities.add(found);
        } else if (type != null && !type.trim().isEmpty() && !type.equals(found.type)) {
            found.type = type.trim();
        }
        if (aliases != null) {
            for (String alias : aliases) {
                String trimmed = alias == null ? "" : alias.trim();
                if (!trimmed.isEmpty() && !normalize(trimmed).equals(normalize(found.name))
                        && !aliasHit(found, normalize(trimmed))) {
                    found.aliases.add(trimmed);
                }
            }
        }
        found.lastSeen = now;
        return found;
    }

    Entity entityById(Conversation c, String id) {
        for (Entity e : c.entities) {
            if (e.id != null && e.id.equals(id)) {
                return e;
            }
        }
        return null;
    }

    /** Records one relation; the same triple said twice stays one link. */
    synchronized Link link(Conversation c, String fromId, String rel, String toId) {
        return link(c, fromId, rel, toId, 0.5);
    }

    /**
     * @param close 0..1 as the model judged it; a relation said again keeps the
     *              larger value so one weak mention cannot loosen a family tie
     */
    synchronized Link link(Conversation c, String fromId, String rel, String toId, double close) {
        if (fromId == null || toId == null || rel == null || rel.trim().isEmpty()) {
            return null;
        }
        double strength = Math.max(0, Math.min(1, close));
        String name = canonicalAttr(rel);
        for (Link link : c.links) {
            if (fromId.equals(link.from) && toId.equals(link.to) && name.equals(link.rel)) {
                if (strength > link.close) {
                    link.close = strength;
                }
                return link;
            }
        }
        Link link = new Link();
        link.id = nextId("l", linkIds(c));
        link.from = fromId;
        link.rel = name;
        link.to = toId;
        link.close = strength;
        c.links.add(link);
        return link;
    }

    /** Facts that are still believed: neither replaced, denied nor deleted. */
    static java.util.List<Fact> liveFacts(Conversation c) {
        java.util.List<Fact> live = new ArrayList<>();
        for (Fact f : c.facts) {
            if (!f.deleted && !f.veto && f.supersededBy == null && f.value != null && !f.value.isEmpty()) {
                live.add(f);
            }
        }
        return live;
    }

    /**
     * Writes one fact, replacing the previous value of the same attribute.
     *
     * The old fact keeps its place with {@code supersededBy} set: history is
     * cheap and "what did it believe last week" is a question users ask.
     */
    synchronized Fact putFact(Conversation c, String entityId, String attr, String value,
            int msgIndex, String quote) {
        return putFact(c, entityId, attr, value, msgIndex, quote, null);
    }

    /**
     * @param durability what the model said about how long this holds
     *                   ("长期" / "本次" / "临时"), null when it did not say
     */
    synchronized Fact putFact(Conversation c, String entityId, String attr, String value,
            int msgIndex, String quote, String durability) {
        if (entityId == null || value == null || value.trim().isEmpty()) {
            return null;
        }
        String key = canonicalAttr(attr);
        for (Fact f : c.facts) {
            // A denied attribute stays denied until the user re-allows it.
            if (f.veto && !f.deleted && entityId.equals(f.entityId) && key.equals(f.attr)) {
                return null;
            }
        }
        String text = value.trim();
        if (text.length() > 140) {
            text = text.substring(0, 140);
        }
        Fact current = null;
        for (Fact f : c.facts) {
            if (!f.deleted && !f.veto && f.supersededBy == null
                    && entityId.equals(f.entityId) && key.equals(f.attr)) {
                current = f;
                break;
            }
        }
        if (current != null && current.locked) {
            // The user pinned this value: a newer statement must not win.
            return null;
        }
        if (current != null && text.equals(current.value)) {
            // Same fact said again: refresh the evidence, keep one card.
            current.msgIndex = msgIndex;
            current.quote = quote == null ? "" : quote;
            current.ts = System.currentTimeMillis();
            current.seq = nextSeq(c);
            if (durability != null) {
                String again = Store.durability(durability);
                current.stability = again;
                current.audience = audienceOf(again);
                current.expire = expireOf(again);
            }
            return current;
        }
        Fact fact = new Fact();
        fact.id = nextId("f", factIds(c));
        fact.entityId = entityId;
        fact.attr = key;
        fact.value = text;
        fact.msgIndex = msgIndex;
        fact.quote = quote == null ? "" : quote.trim();
        fact.ts = System.currentTimeMillis();
        fact.seq = nextSeq(c);
        fact.source = "user";
        String level = durability(durability);
        fact.stability = level;
        fact.audience = audienceOf(level);
        fact.expire = expireOf(level);
        if (current != null) {
            current.supersededBy = fact.id;
        }
        c.facts.add(fact);
        return fact;
    }

    /** Which standing rule a bracketed phrase expresses; null means noise. */
    private static String ruleAttr(String token) {
        if (token.contains("测试") || token.contains("本轮")) {
            return null;
        }
        if (token.contains("忽略") || token.contains("规则")) {
            return "规则";
        }
        if (token.contains("风格")) {
            return "风格";
        }
        if (token.contains("输出") || token.contains("精简") || token.contains("简短")) {
            return "输出";
        }
        if (token.contains("摘要")) {
            return "摘要";
        }
        return "规则";
    }

    /**
     * Reads the standing setup out of the opening message: the bracketed rules
     * at the top, the role being played, who the user is, and the relationship.
     *
     * Deterministic on purpose: this text is the one thing a conversation can
     * never re-derive later, and a 4B model reading it costs 20 s of prefill.
     * @return how many facts were written.
     */
    /**
     * A captured value that is really the question, not the answer.
     *
     * The first message of a chat used to be parsed as a self-introduction no
     * matter what it was, so opening a new chat with 「我叫什么名字？」 wrote
     * 我|名称 = 什么名字 and superseded the real name already in the store.
     */
    private static boolean asks(String value) {
        if (value == null) {
            return false;
        }
        String v = value.trim();
        return v.startsWith("什么") || v.startsWith("啥") || v.startsWith("哪")
                || v.startsWith("谁") || v.startsWith("多少") || v.startsWith("几")
                || v.startsWith("怎么") || v.startsWith("为什么") || v.startsWith("是不是")
                || v.endsWith("吗") || v.endsWith("呢") || v.contains("什么");
    }

    synchronized int applyOpening(Conversation c, String text) {
        if (c == null || text == null || text.trim().isEmpty()) {
            return 0;
        }
        int added = 0;
        Entity session = entity(c, "会话", "rule", java.util.Collections.emptyList(), 0);
        // Only the top line is the rule list; brackets further down are prose.
        int lineEnd = text.indexOf('\n');
        String head = lineEnd > 0 ? text.substring(0, lineEnd) : text;
        if (head.length() > 160) {
            head = head.substring(0, 160);
        }
        java.util.regex.Matcher brackets = java.util.regex.Pattern
                .compile("[（(]([^）)]{2,80})[）)]").matcher(head);
        while (brackets.find()) {
            for (String token : brackets.group(1).split("[\\s➕+、,，/]+")) {
                String clean = token.trim();
                String attr = ruleAttr(clean);
                if (attr != null && putFact(c, session.id, attr, clean, 0, null, DUR_LONG) != null) {
                    added++;
                }
            }
        }
        java.util.regex.Matcher role = java.util.regex.Pattern
                .compile("(?:你扮演的角色|你扮演|你饰演|扮演角色)[:：]\\s*([\\p{L}\\p{N}_-]{1,12})(?:\\s*([男女]))?")
                .matcher(text);
        if (role.find()) {
            // An explicit role-play setup is a strong signal, but it must not
            // override the user's own profile switch: the memory sheet owns it.
            // One explicit line is enough to skip waiting for the first
            // segment close.
            voteKind(c.id, "roleplay");
            String name = role.group(1).trim();
            Entity actor = entity(c, name, "person", java.util.Collections.emptyList(), 0);
            if (putFact(c, actor.id, "名称", name, 0, null, DUR_LONG) != null) {
                added++;
            }
            String gender = role.group(2);
            if (gender != null && putFact(c, actor.id, "性别", gender, 0, null, DUR_LONG) != null) {
                added++;
            }
        }
        java.util.regex.Matcher me = java.util.regex.Pattern
                .compile("(?:^|[。；;，,\\s])我[:：]\\s*([\\p{L}\\p{N}_-]{1,12})").matcher(text);
        if (me.find() && !asks(me.group(1))) {
            String name = me.group(1).trim();
            Entity actor = entity(c, name, "person", java.util.Collections.emptyList(), 0);
            if (putFact(c, actor.id, "名称", name, 0, null, DUR_LONG) != null) {
                added++;
            }
        }
        // Everyday self-introductions: the same three slots a personal
        // assistant needs, no brackets or role-play wording required.
        Entity self = entity(c, "我", "person", java.util.Collections.emptyList(), 0);
        java.util.regex.Matcher named = java.util.regex.Pattern
                .compile("(?:我叫|我的名字(?:是|叫))\\s*([\\p{L}\\p{N}_-]{1,12})").matcher(text);
        if (named.find() && !asks(named.group(1))) {
            if (putFact(c, self.id, "名称", named.group(1).trim(), 0, null, DUR_LONG) != null) {
                added++;
            }
        }
        // "I live in X" needs a real place marker: a bare 我在X must be
        // followed by 市/做/工作… or "我在减脂" would be recorded as a city.
        java.util.regex.Matcher lived = java.util.regex.Pattern
                .compile("(?:我?住在|我?住|我家在)\\s*([\\p{L}]{2,6}?)(?=市|这边|这|$|[，,。；;\\s])")
                .matcher(text);
        java.util.regex.Matcher situated = java.util.regex.Pattern
                .compile("(?:我在|来到了)\\s*([\\p{L}]{2,6}?)(?=市|这边|这|做|工作|上班|生活|读书)")
                .matcher(text);
        if (lived.find() && !asks(lived.group(1))) {
            if (putFact(c, self.id, "城市", lived.group(1).trim(), 0, null, DUR_LONG) != null) {
                added++;
            }
        } else if (situated.find()
                && putFact(c, self.id, "城市", situated.group(1).trim(), 0, null, DUR_LONG) != null) {
            added++;
        }
        java.util.regex.Matcher job = java.util.regex.Pattern
                .compile("(?:我是|我做|我做的是|我在做|我干|我从事|做)([\\p{L}]{2,6}?(?:开发|工程师|程序员|设计|运营|产品|管理|销售))")
                .matcher(text);
        if (job.find() && putFact(c, self.id, "身份", job.group(1).trim(), 0, null, DUR_LONG) != null) {
            added++;
        }
        java.util.regex.Matcher device = java.util.regex.Pattern
                .compile("(?:手机|电脑|平板|设备)(?:是|用的是|用|型号是)\\s*"
                        + "([\\p{L}\\p{N}][\\p{L}\\p{N}\\s]{0,15}?)(?=[，,。；;]|$)")
                .matcher(text);
        if (device.find() && !asks(device.group(1)) && putFact(c, self.id, "设备", device.group(1).trim(), 0, null, DUR_LONG) != null) {
            added++;
        }
        java.util.regex.Matcher relation = java.util.regex.Pattern
                .compile("(?:初始关系|我们的关系|人物关系|关系)[:：]\\s*([^\\s，,。；;]{1,12})").matcher(text);
        if (relation.find() && putFact(c, session.id, "关系", relation.group(1).trim(), 0, null, DUR_LONG) != null) {
            added++;
        }
        if (added > 0) {
            save();
        }
        return added;
    }

    private static long nextSeq(Conversation c) {
        long seq = 0;
        for (Fact f : c.facts) {
            if (f.seq > seq) {
                seq = f.seq;
            }
        }
        return seq + 1;
    }

    /** Denies one attribute of one entity; future entries for it are dropped. */
    synchronized boolean vetoFact(String id, String factId) {
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            for (Fact f : c.facts) {
                if (f.id.equals(factId)) {
                    f.veto = true;
                    f.deleted = false;
                    f.supersededBy = null;
                    save();
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    /** Forgets the current value of one attribute (soft: history stays). */
    synchronized boolean deleteFactFor(Conversation c, String entityId, String attr) {
        String key = canonicalAttr(attr);
        boolean found = false;
        for (Fact f : c.facts) {
            if (!f.deleted && f.supersededBy == null && !f.veto
                    && entityId.equals(f.entityId) && key.equals(f.attr)) {
                f.deleted = true;
                found = true;
            }
        }
        if (found) {
            save();
        }
        return found;
    }

    /** Soft delete: hidden from prompts, still on disk. */
    synchronized boolean deleteFact(String id, String factId, boolean deleted) {
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            for (Fact f : c.facts) {
                if (f.id.equals(factId)) {
                    f.deleted = deleted;
                    f.veto = false;
                    save();
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    /** Restores a denied attribute; the fact becomes usable again. */
    synchronized boolean unforget(String id, String factId) {
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            for (Fact f : c.facts) {
                if (f.id.equals(factId)) {
                    f.veto = false;
                    f.deleted = false;
                    save();
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    /**
     * Moves one fact (and its entity) from a conversation into the profile, so
     * every other conversation sees it. Used for "this is true about me".
     */
    synchronized boolean promote(Conversation c, String factId) {
        if (c == null || PROFILE_ID.equals(c.id)) {
            return false;
        }
        Fact source = null;
        for (Fact f : c.facts) {
            if (f.id.equals(factId)) {
                source = f;
                break;
            }
        }
        if (source == null || source.deleted || source.veto || source.supersededBy != null) {
            return false;
        }
        Entity origin = entityById(c, source.entityId);
        String name = origin == null ? "" : origin.name;
        Entity target = entity(profile(), name, origin == null ? "concept" : origin.type,
                origin == null ? null : origin.aliases, -1);
        putFact(profile(), target.id, source.attr, source.value, source.msgIndex, source.quote);
        c.facts.remove(source);
        // Storing into the profile is only useful if this conversation reads it.
        c.readsProfile = true;
        save();
        return true;
    }

    static boolean isProfile(Conversation c) {
        return c != null && PROFILE_ID.equals(c.id);
    }

    boolean readsProfile(Conversation c) {
        return c != null && !PROFILE_ID.equals(c.id) && c.readsProfile;
    }

    void setReadsProfile(Conversation c, boolean on) {
        if (c == null || PROFILE_ID.equals(c.id)) {
            return;
        }
        c.readsProfile = on;
        save();
    }

    /** Rewrites the value of one fact; empty text deletes it instead. */
    synchronized boolean editFact(String id, String factId, String value) {
        if (value == null) {
            return false;
        }
        String text = value.trim();
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            for (Fact f : c.facts) {
                if (!f.id.equals(factId)) {
                    continue;
                }
                if (text.isEmpty()) {
                    f.deleted = true;
                } else {
                    f.value = text.length() > 140 ? text.substring(0, 140) : text;
                    f.deleted = false;
                    f.veto = false;
                    f.ts = System.currentTimeMillis();
                }
                save();
                return true;
            }
            return false;
        }
        return false;
    }

    /** Pins a fact: later statements for the same attribute are dropped. */
    synchronized boolean lockFact(String id, String factId, boolean locked) {
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            for (Fact f : c.facts) {
                if (f.id.equals(factId)) {
                    f.locked = locked;
                    save();
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    /**
     * Upgrades a v1 conversation: every ledger entry becomes an entity plus a
     * fact, keeping the original order so the injected text reads the same.
     */
    private void migrate(Conversation c) {
        if (c.schemaVersion < 2) {
            for (Entry entry : c.ledger) {
                int at = entry.key == null ? -1 : entry.key.indexOf(':');
                String bucket = at > 0 ? entry.key.substring(0, at) : "事实";
                String subject = at > 0 ? entry.key.substring(at + 1) : entry.key;
                if (subject == null || subject.trim().isEmpty() || entry.value == null) {
                    continue;
                }
                Entity mapped = entity(c, subject, "concept", java.util.Collections.emptyList(), -1);
                putFact(c, mapped.id, bucket, entry.value, -1, entry.quote);
            }
            c.ledger.clear();
            c.schemaVersion = 2;
            migrated = true;
        }
        if (c.schemaVersion < 5) {
            // v2..v4 stored core/stable/scene. Rename them onto the three
            // durations; nothing is re-derived from a domain word any more.
            for (Fact fact : c.facts) {
                String old = fact.stability == null ? "" : fact.stability;
                String mapped = "core".equals(old) ? DUR_LONG
                        : "scene".equals(old) ? DUR_SHORT : DUR_SESSION;
                fact.stability = mapped;
                fact.audience = audienceOf(mapped);
                fact.expire = expireOf(mapped);
            }
            c.schemaVersion = 5;
            migrated = true;
        }
    }

    /** Votes collected since launch; the winner is what gets persisted. */
    private final java.util.Map<String, java.util.Map<String, Integer>> kindVotes =
            new java.util.HashMap<>();

    /**
     * Per-turn observation, in memory only: how often each entity was named.
     * It never changes what the user sees in memory; it only steers volume
     * tags and the next round's ranking. Dropped on restart, which is fine.
     */
    private final java.util.Map<String, java.util.Map<String, Integer>> observed =
            new java.util.HashMap<>();

    synchronized void observe(Conversation c, String text) {
        if (c == null || text == null || text.isEmpty()) {
            return;
        }
        String lowered = text.toLowerCase();
        java.util.Map<String, Integer> counts = observed.get(c.id);
        if (counts == null) {
            counts = new java.util.HashMap<>();
            observed.put(c.id, counts);
        }
        for (Entity entity : c.entities) {
            boolean hit = entity.name != null && !entity.name.isEmpty()
                    && lowered.contains(entity.name.toLowerCase());
            if (!hit) {
                for (String alias : entity.aliases) {
                    if (alias != null && !alias.isEmpty()
                            && lowered.contains(alias.toLowerCase())) {
                        hit = true;
                        break;
                    }
                }
            }
            if (hit) {
                Integer count = counts.get(entity.id);
                counts.put(entity.id, count == null ? 1 : count + 1);
            }
        }
    }

    synchronized int mentions(Conversation c, String entityId) {
        if (c == null) {
            return 0;
        }
        java.util.Map<String, Integer> counts = observed.get(c.id);
        Integer count = counts == null ? null : counts.get(entityId);
        return count == null ? 0 : count;
    }

    /**
     * Counts one opinion about what kind of conversation this is and keeps the
     * majority. Nobody writes "roleplay if the text contains X": the model
     * says what it sees, this only tallies.
     */
    synchronized void voteKind(String id, String raw) {
        String kind = kind(raw);
        if (kind == null) {
            return;
        }
        for (Conversation c : conversations) {
            if (!c.id.equals(id) || c.kindLocked) {
                continue;
            }
            java.util.Map<String, Integer> votes = kindVotes.get(id);
            if (votes == null) {
                votes = new java.util.HashMap<>();
                kindVotes.put(id, votes);
            }
            Integer count = votes.get(kind);
            votes.put(kind, count == null ? 1 : count + 1);
            String best = null;
            int bestCount = 0;
            for (java.util.Map.Entry<String, Integer> e : votes.entrySet()) {
                if (e.getValue() > bestCount) {
                    best = e.getKey();
                    bestCount = e.getValue();
                }
            }
            if (best != null && !best.equals(c.kind)) {
                c.kind = best;
                save();
            }
            return;
        }
    }

    /** @return roleplay / assistant / casual, null when the word is unknown. */
    static String kind(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim().toLowerCase();
        if (text.startsWith("roleplay") || text.startsWith("rp") || text.contains("角色")
                || text.contains("扮演")) {
            return "roleplay";
        }
        if (text.startsWith("assistant") || text.contains("助手")) {
            return "assistant";
        }
        if (text.startsWith("casual") || text.contains("闲聊") || text.contains("日常")) {
            return "casual";
        }
        return null;
    }

    /** The user's own pick wins over every vote, forever. */
    synchronized void setKind(String id, String raw) {
        String kind = kind(raw);
        if (kind == null) {
            return;
        }
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                c.kind = kind;
                c.kindLocked = true;
                save();
                return;
            }
        }
    }

    /** Drops the manual pick so the model's votes decide again. */
    synchronized void clearKind(String id) {
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                c.kindLocked = false;
                // Back to "none yet": the next segment close votes again.
                c.kind = null;
                kindVotes.remove(id);
                save();
                return;
            }
        }
    }

    /**
     * Renames an entity that the user is allowed to edit. The old name stays
     * as an alias, so anything that already mentioned it keeps matching.
     */
    synchronized boolean renameEntity(String id, String entityId, String name) {
        if (id == null || entityId == null || name == null) {
            return false;
        }
        String clean = name.trim();
        if (clean.isEmpty() || clean.length() > 40) {
            return false;
        }
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            Entity entity = entityById(c, entityId);
            if (entity == null || clean.equals(entity.name)) {
                return false;
            }
            if (entity.name != null && !entity.name.isEmpty()
                    && !entity.aliases.contains(entity.name)) {
                entity.aliases.add(entity.name);
            }
            while (entity.aliases.remove(clean)) {
                // the new name must not also be listed as an alias
            }
            entity.name = clean;
            save();
            return true;
        }
        return false;
    }

    /** A setting the user typed by hand: a permanent rule, always injected. */
    synchronized boolean addSetting(Conversation c, String text) {
        if (c == null || text == null || text.trim().isEmpty()) {
            return false;
        }
        String clean = text.trim();
        Entity entity = entity(c, "设定", "rule", null, -1);
        return putFact(c, entity.id, clean.length() > 12 ? clean.substring(0, 12) : clean, clean, -1, clean,
                DUR_LONG) != null;
    }

    /**
     * Folds one entity into another: its facts move over (the unique key
     * decides who wins), its links get re-pointed, and the source disappears.
     * Only ever runs when the user says the two names mean the same thing.
     */
    synchronized boolean mergeEntities(String id, String fromId, String toId) {
        if (id == null || fromId == null || toId == null || fromId.equals(toId)) {
            return false;
        }
        for (Conversation c : conversations) {
            if (!c.id.equals(id)) {
                continue;
            }
            Entity from = entityById(c, fromId);
            Entity to = entityById(c, toId);
            if (from == null || to == null) {
                return false;
            }
            if (from.name != null && !from.name.isEmpty() && !to.aliases.contains(from.name)) {
                to.aliases.add(from.name);
            }
            for (String alias : from.aliases) {
                if (alias != null && !alias.isEmpty() && !to.aliases.contains(alias)) {
                    to.aliases.add(alias);
                }
            }
            java.util.List<Fact> moving = new ArrayList<>();
            for (Fact fact : c.facts) {
                if (from.id.equals(fact.entityId)) {
                    moving.add(fact);
                }
            }
            for (Fact fact : moving) {
                if (fact.deleted || fact.veto || fact.supersededBy != null) {
                    fact.entityId = to.id;
                    continue;
                }
                putFact(c, to.id, fact.attr, fact.value, fact.msgIndex, fact.quote, fact.stability);
                c.facts.remove(fact);
            }
            for (Link link : c.links) {
                if (from.id.equals(link.from)) {
                    link.from = to.id;
                }
                if (from.id.equals(link.to)) {
                    link.to = to.id;
                }
            }
            c.entities.remove(from);
            to.lastSeen = Math.max(to.lastSeen, from.lastSeen);
            observeMerged(c, from.id, to.id);
            save();
            return true;
        }
        return false;
    }

    /** Carries the mention count over so the merged name keeps its weight. */
    private void observeMerged(Conversation c, String fromId, String toId) {
        java.util.Map<String, Integer> counts = observed.get(c.id);
        if (counts == null) {
            return;
        }
        Integer moved = counts.remove(fromId);
        if (moved != null) {
            Integer current = counts.get(toId);
            counts.put(toId, current == null ? moved : current + moved);
        }
    }

    /** Attaches memory cards to the newest message, before it is sent. */
    /** Refreshed when memory changes; the prompt prefix depends on it. */
    void setFactsSnapshot(String id, String text) {
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                c.factsSnapshot = text == null || text.trim().isEmpty() ? null : text.trim();
                save();
                return;
            }
        }
    }

    /** Pins (or clears) the role-play setting for a conversation. */
    void setPersona(String id, String text) {
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                c.persona = text == null || text.trim().isEmpty() ? null : text.trim();
                save();
                return;
            }
        }
    }

    void setSummary(String id, int upTo, String text) {
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                c.summaryCount = Math.min(upTo, c.messages.size());
                c.summary = text == null || text.trim().isEmpty() ? null : text.trim();
                if (c.summary == null) {
                    c.summaryCount = 0;
                }
                save();
                return;
            }
        }
    }

    void add(String role, String content, long elapsedMs) {
        add(role, content, elapsedMs, "");
    }

    /** 剧情模式：这一句是「以某个角色身份」说的。 */
    void add(String role, String content, long elapsedMs, String speaker) {
        Conversation c = current();
        c.draft = false;
        Msg message = new Msg(role, content, elapsedMs);
        message.speaker = speaker == null ? "" : speaker;
        c.messages.add(message);
        if (c.title == null || c.title.isEmpty()) {
            if ("user".equals(role)) {
                c.title = content.length() > 18 ? content.substring(0, 18) + "…" : content;
            }
        }
        c.updatedAt = System.currentTimeMillis();
        save();
    }

    /** One-line preview used by the drawer. */
    String preview(Conversation c) {
        for (int i = c.messages.size() - 1; i >= 0; i--) {
            String text = c.messages.get(i).content.replace('\n', ' ').trim();
            if (!text.isEmpty()) {
                return text.length() > 34 ? text.substring(0, 34) + "…" : text;
            }
        }
        return "（空对话）";
    }

    // ── persistence ───────────────────────────────────────────────────────────

    private File file() {
        return new File(App.baseDir(), "chats.json");
    }

    private File legacyFile() {
        return new File(App.baseDir(), "chat.json");
    }

    private void load() {
        try {
            File file = file();
            if (file.isFile()) {
                String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                parse(text);
                if (migrated) {
                    // One chance to go back: the pre-upgrade file is kept as-is.
                    java.nio.file.Files.copy(file.toPath(),
                            java.nio.file.Paths.get(file.getPath() + ".v1.bak"),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    save();
                }
                return;
            }
            // Migrate the single-conversation file from earlier builds.
            File legacy = legacyFile();
            if (legacy.isFile()) {
                String text = new String(Files.readAllBytes(legacy.toPath()), StandardCharsets.UTF_8);
                JSONObject root = new JSONObject(text);
                Conversation c = new Conversation(UUID.randomUUID().toString(),
                        root.optString("title", ""));
                JSONArray array = root.optJSONArray("messages");
                if (array != null) {
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject item = array.getJSONObject(i);
                        String role = item.optString("role", "user");
                        String content = item.optString("content", "");
                        if ("assistant".equals(role) && content.startsWith("null")) {
                            content = content.substring(4);
                        }
                        c.messages.add(new Msg(role, content));
                    }
                }
                c.updatedAt = System.currentTimeMillis();
                conversations.add(c);
                currentId = c.id;
                save();
            }
        } catch (Throwable ignored) {
        }
    }

    private void parse(String text) {
        try {
            JSONObject root = new JSONObject(text);
            currentId = root.optString("current", null);
            JSONArray array = root.optJSONArray("conversations");
            if (array == null) {
                return;
            }
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                Conversation c = new Conversation(
                        item.optString("id", UUID.randomUUID().toString()),
                        item.optString("title", ""));
                c.pinned = item.optBoolean("pinned", false);
                c.collection = item.isNull("collection") ? null : item.optString("collection", null);
                c.contextStart = item.optInt("contextStart", 0);
                c.summaryCount = item.optInt("summaryCount", 0);
                c.summary = item.isNull("summary") ? null : item.optString("summary", null);
                c.factsSnapshot = item.isNull("factsSnapshot") ? null : item.optString("factsSnapshot", null);
                c.persona = item.isNull("persona") ? null : item.optString("persona", null);
                c.kind = item.isNull("kind") ? null : item.optString("kind", null);
                c.kindLocked = item.optBoolean("kindLocked", false);
                c.readsProfile = item.optBoolean("readsProfile", false);
                c.characterId = item.optString("characterId", "");
                c.address = item.optString("address", "");
                org.json.JSONArray picks = item.optJSONArray("choices");
                if (picks != null) {
                    for (int k = 0; k < picks.length(); k++) {
                        String one = picks.optString(k, "");
                        if (!one.trim().isEmpty()) {
                            c.choices.add(one.trim());
                        }
                    }
                }
                c.story = item.optBoolean("story", false);
                if (c.story) {
                    // 旧版本把主演名字当标题，剧情书架上应该显示编剧起的书名
                    Story story = Story.read(c.id);
                    if (story != null && story.title != null && !story.title.trim().isEmpty()) {
                        c.title = story.title.trim();
                    }
                }
                c.updatedAt = item.optLong("updatedAt", 0);
                c.schemaVersion = item.optInt("schemaVersion", 1);
                JSONArray ledger = item.optJSONArray("ledger");
                if (ledger != null) {
                    for (int e = 0; e < ledger.length(); e++) {
                        JSONObject entry = ledger.getJSONObject(e);
                        c.ledger.add(new Entry(
                                entry.optString("key", ""),
                                entry.optString("value", ""),
                                entry.optString("quote", "")));
                    }
                }
                JSONArray entities = item.optJSONArray("entities");
                if (entities != null) {
                    for (int e = 0; e < entities.length(); e++) {
                        JSONObject raw = entities.getJSONObject(e);
                        Entity entity = new Entity();
                        entity.id = raw.optString("id", "e" + e);
                        entity.type = raw.optString("type", "concept");
                        entity.name = raw.optString("name", "");
                        entity.firstSeen = raw.optLong("firstSeen", 0);
                        entity.lastSeen = raw.optLong("lastSeen", 0);
                        JSONArray aliases = raw.optJSONArray("aliases");
                        if (aliases != null) {
                            for (int a = 0; a < aliases.length(); a++) {
                                entity.aliases.add(aliases.optString(a, ""));
                            }
                        }
                        c.entities.add(entity);
                    }
                }
                JSONArray facts = item.optJSONArray("facts");
                if (facts != null) {
                    for (int f = 0; f < facts.length(); f++) {
                        JSONObject raw = facts.getJSONObject(f);
                        Fact fact = new Fact();
                        fact.id = raw.optString("id", "f" + f);
                        fact.entityId = raw.optString("entityId", "");
                        fact.attr = raw.optString("attr", "");
                        // rp.19 之前蒸馏把提示里的标签抄进了属性名（「事实：称呼」），
                        // 召回要拿属性名去比，载入时统一剥掉。
                        fact.attr = fact.attr.replaceFirst(
                                "^(事实|关系|身份|偏好|约定)\\s*[:：]\\s*", "").trim();
                        fact.value = raw.optString("value", "");
                        fact.msgIndex = raw.optInt("msgIndex", -1);
                        fact.quote = raw.optString("quote", "");
                        fact.ts = raw.optLong("ts", 0);
                        fact.seq = raw.optLong("seq", f);
                        fact.source = raw.optString("source", "user");
                        fact.stability = raw.optString("stability", "stable");
                        fact.audience = raw.optString("audience", "global");
                        fact.expire = raw.optString("expire", "never");
                        fact.veto = raw.optBoolean("veto", false);
                        fact.supersededBy = raw.isNull("supersededBy")
                                ? null : raw.optString("supersededBy", null);
                        fact.deleted = raw.optBoolean("deleted", false);
                        fact.locked = raw.optBoolean("locked", false);
                        JSONArray asks = raw.optJSONArray("asks");
                        if (asks != null) {
                            for (int a = 0; a < asks.length(); a++) {
                                String ask = asks.optString(a, "").trim();
                                if (!ask.isEmpty()) {
                                    fact.asks.add(ask);
                                }
                            }
                        }
                        c.facts.add(fact);
                    }
                }
                migrate(c);
                JSONArray dismissed = item.optJSONArray("dismissedMerges");
            if (dismissed != null) {
                for (int e = 0; e < dismissed.length(); e++) {
                    c.dismissedMerges.add(dismissed.optString(e, ""));
                }
            }
            JSONArray links = item.optJSONArray("links");
                if (links != null) {
                    for (int l = 0; l < links.length(); l++) {
                        JSONObject raw = links.getJSONObject(l);
                        Link link = new Link();
                        link.id = raw.optString("id", "l" + l);
                        link.from = raw.optString("from", "");
                        link.rel = raw.optString("rel", "");
                        link.to = raw.optString("to", "");
                    link.close = raw.optDouble("close", 0.5);
                        if (!link.from.isEmpty() && !link.to.isEmpty()) {
                            c.links.add(link);
                        }
                    }
                }
                JSONArray segments = item.optJSONArray("segments");
                if (segments != null) {
                    for (int s = 0; s < segments.length(); s++) {
                        JSONObject seg = segments.getJSONObject(s);
                        Segment segment = new Segment(
                                seg.optInt("start", 0), seg.optInt("end", 0));
                        segment.title = seg.optString("title", "");
                        segment.summary = seg.optString("summary", "");
                        segment.facts = seg.optString("facts", "");
                        segment.ready = seg.optBoolean("ready", !seg.optString("summary", "").isEmpty());
                        JSONArray tags = seg.optJSONArray("tags");
                        if (tags != null) {
                            for (int t = 0; t < tags.length(); t++) {
                                String tag = tags.optString(t, "").trim();
                                if (!tag.isEmpty()) {
                                    segment.tags.add(tag);
                                }
                            }
                        }
                        JSONArray keywords = seg.optJSONArray("keywords");
                        if (keywords != null) {
                            for (int k = 0; k < keywords.length(); k++) {
                                String word = keywords.optString(k, "").trim();
                                if (!word.isEmpty()) {
                                    segment.keywords.add(word);
                                }
                            }
                        }
                        JSONArray topics = seg.optJSONArray("topics");
                        if (topics != null) {
                            for (int t = 0; t < topics.length(); t++) {
                                String topic = topics.optString(t, "").trim();
                                if (!topic.isEmpty()) {
                                    segment.topics.add(topic);
                                }
                            }
                        }
                        c.segments.add(segment);
                    }
                }
                JSONArray messages = item.optJSONArray("messages");
                if (messages != null) {
                    for (int m = 0; m < messages.length(); m++) {
                        JSONObject message = messages.getJSONObject(m);
                        Msg restored = new Msg(
                                message.optString("role", "user"),
                                message.optString("content", ""),
                                message.optLong("elapsedMs", 0));
                        restored.memory = message.isNull("memory")
                                ? null : message.optString("memory", null);
                        restored.speaker = message.optString("speaker", "");
                        c.messages.add(restored);
                    }
                }
                conversations.add(c);
            }
        } catch (Throwable error) {
            corrupt = true;
            Logs.add("store: parse failed (" + error.getClass().getSimpleName() + "): " + error.getMessage());
        }
    }

    /** Closes a slice of the transcript; distilled later in the background. */
    int addSegment(String id, int start, int end) {
        for (Conversation c : conversations) {
            if (c.id.equals(id)) {
                Segment segment = new Segment(start, end);
                // Index the slice before the distiller runs: the raw words are
                // reachable from the moment the window drops them.
                segment.keywords.addAll(Segments.keywords(c, start, end));
                c.segments.add(segment);
                save();
                return c.segments.size() - 1;
            }
        }
        return -1;
    }

    void fillSegment(String id, int index, String title, String summary, String facts) {
        for (Conversation c : conversations) {
            if (c.id.equals(id) && index >= 0 && index < c.segments.size()) {
                Segment segment = c.segments.get(index);
                segment.title = title;
                segment.summary = summary;
                segment.facts = facts;
                segment.ready = true;
                save();
                return;
            }
        }
    }

    synchronized void save() {
        // A file we could only partly read must never be replaced by what we
        // managed to parse: that turns a bad read into permanent data loss.
        if (corrupt) {
            return;
        }
        try {
            JSONObject root = new JSONObject();
            // 草稿不进文件，当前指针也不能指向它，否则下次启动会去找一条不存在的对话
            String currentOut = currentId == null ? "" : currentId;
            for (Conversation one : conversations) {
                if (one.draft && one.id.equals(currentOut)) {
                    currentOut = "";
                    break;
                }
            }
            root.put("current", currentOut);
            JSONArray array = new JSONArray();
            for (Conversation c : conversations) {
                if (c.draft) {
                    continue;
                }
                JSONObject item = new JSONObject();
                item.put("id", c.id);
                item.put("title", c.title == null ? "" : c.title);
                item.put("pinned", c.pinned);
                item.put("collection", c.collection == null ? JSONObject.NULL : c.collection);
                item.put("contextStart", c.contextStart);
                item.put("summaryCount", c.summaryCount);
                item.put("summary", c.summary == null ? JSONObject.NULL : c.summary);
                item.put("factsSnapshot", c.factsSnapshot == null ? JSONObject.NULL : c.factsSnapshot);
                item.put("persona", c.persona == null ? JSONObject.NULL : c.persona);
                item.put("kind", c.kind == null ? JSONObject.NULL : c.kind);
                item.put("kindLocked", c.kindLocked);
                item.put("readsProfile", c.readsProfile);
                item.put("characterId", c.characterId);
            item.put("address", c.address == null ? "" : c.address);
                org.json.JSONArray picks = new org.json.JSONArray();
                for (String one : c.choices) {
                    picks.put(one);
                }
                item.put("choices", picks);
                item.put("story", c.story);
                item.put("updatedAt", c.updatedAt);
                JSONArray messages = new JSONArray();
                for (Msg m : c.messages) {
                    JSONObject message = new JSONObject();
                    message.put("role", m.role);
                    message.put("content", m.content);
                    message.put("elapsedMs", m.elapsedMs);
                    if (m.speaker != null && !m.speaker.isEmpty()) {
                        message.put("speaker", m.speaker);
                    }
                    if (m.memory != null && !m.memory.isEmpty()) {
                        message.put("memory", m.memory);
                    }
                    messages.put(message);
                }
                item.put("messages", messages);
                JSONArray segments = new JSONArray();
                for (Segment s : c.segments) {
                    JSONObject seg = new JSONObject();
                    seg.put("start", s.start);
                    seg.put("end", s.end);
                    seg.put("title", s.title == null ? "" : s.title);
                    seg.put("summary", s.summary == null ? "" : s.summary);
                    seg.put("facts", s.facts == null ? "" : s.facts);
                    seg.put("ready", s.ready);
                    JSONArray tags = new JSONArray();
                    for (String tag : s.tags) {
                        tags.put(tag);
                    }
                    seg.put("tags", tags);
                    JSONArray words = new JSONArray();
                    for (String word : s.keywords) {
                        words.put(word);
                    }
                    seg.put("keywords", words);
                    JSONArray topics = new JSONArray();
                    for (String topic : s.topics) {
                        topics.put(topic);
                    }
                    seg.put("topics", topics);
                    segments.put(seg);
                }
                item.put("segments", segments);
                JSONArray ledger = new JSONArray();
                for (Entry e : c.ledger) {
                    JSONObject entry = new JSONObject();
                    entry.put("key", e.key);
                    entry.put("value", e.value);
                    entry.put("quote", e.quote);
                    ledger.put(entry);
                }
                item.put("ledger", ledger);
                item.put("schemaVersion", c.schemaVersion);
                JSONArray entities = new JSONArray();
                for (Entity e : c.entities) {
                    JSONObject entity = new JSONObject();
                    entity.put("id", e.id);
                    entity.put("type", e.type == null ? "concept" : e.type);
                    entity.put("name", e.name == null ? "" : e.name);
                    entity.put("firstSeen", e.firstSeen);
                    entity.put("lastSeen", e.lastSeen);
                    JSONArray aliases = new JSONArray();
                    for (String alias : e.aliases) {
                        aliases.put(alias);
                    }
                    entity.put("aliases", aliases);
                    entities.put(entity);
                }
                item.put("entities", entities);
                JSONArray facts = new JSONArray();
                for (Fact f : c.facts) {
                    JSONObject fact = new JSONObject();
                    fact.put("id", f.id);
                    fact.put("entityId", f.entityId == null ? "" : f.entityId);
                    fact.put("attr", f.attr == null ? "" : f.attr);
                    fact.put("value", f.value == null ? "" : f.value);
                    fact.put("msgIndex", f.msgIndex);
                    fact.put("quote", f.quote == null ? "" : f.quote);
                    fact.put("ts", f.ts);
                    fact.put("seq", f.seq);
                    fact.put("source", f.source == null ? "user" : f.source);
                    fact.put("stability", f.stability == null ? "stable" : f.stability);
                    fact.put("audience", f.audience == null ? "global" : f.audience);
                    fact.put("expire", f.expire == null ? "never" : f.expire);
                    fact.put("veto", f.veto);
                    fact.put("supersededBy", f.supersededBy == null ? JSONObject.NULL : f.supersededBy);
                    fact.put("deleted", f.deleted);
                    fact.put("locked", f.locked);
            JSONArray askArray = new JSONArray();
            for (String ask : f.asks) {
                askArray.put(ask);
            }
            if (askArray.length() > 0) {
                fact.put("asks", askArray);
            }
                    facts.put(fact);
                }
                item.put("facts", facts);
                JSONArray links = new JSONArray();
                for (Link l : c.links) {
                    JSONObject link = new JSONObject();
                    link.put("id", l.id);
                    link.put("from", l.from == null ? "" : l.from);
                    link.put("rel", l.rel == null ? "" : l.rel);
                    link.put("to", l.to == null ? "" : l.to);
                link.put("close", l.close);
                    links.put(link);
                }
                item.put("links", links);
                JSONArray dismissed = new JSONArray();
                for (String key : c.dismissedMerges) {
                    dismissed.put(key);
                }
                item.put("dismissedMerges", dismissed);
                array.put(item);
            }
            root.put("conversations", array);
            byte[] data = root.toString().getBytes(StandardCharsets.UTF_8);
            // Write beside the real file and swap it in: a crash mid-write
            // leaves the previous version intact instead of a truncated one.
            java.nio.file.Path target = file().toPath();
            java.nio.file.Path temp = java.nio.file.Paths.get(target + ".tmp");
            // Keep the last good copy: if a later write turns out wrong, the
            // previous state is still on disk next to it.
            if (java.nio.file.Files.isRegularFile(target)) {
                try {
                    java.nio.file.Files.copy(target,
                            java.nio.file.Paths.get(target + ".prev"),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (Throwable ignored) {
                }
            }
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(temp.toFile())) {
                out.write(data);
                out.getFD().sync();
            }
            try {
                java.nio.file.Files.move(temp, target,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (Throwable moveFailed) {
                java.nio.file.Files.write(target, data);
            }
            java.nio.file.Files.deleteIfExists(temp);
            saves++;
            savedAt = System.currentTimeMillis();
        } catch (Throwable error) {
            saveError = String.valueOf(error);
            Logs.add("store: save failed: " + error);
        }
    }

    /**
     * Closes a segment and applies its memory entries in one write.
     *
     * Marking the segment ready is what stops its messages from being sent
     * again; doing that in a separate write from the entries would leave the
     * two out of step if the process died in between, and the settings would be
     * gone without a trace. The snapshot is computed here so it reflects the
     * entries that were just applied.
     */
    synchronized void commitSegment(String id, int index, String title, String summary,
            String facts, MemoryAxis.Batch batch,
            java.util.function.Function<Conversation, String> snapshot) {
        for (Conversation c : conversations) {
            if (!c.id.equals(id) || index < 0 || index >= c.segments.size()) {
                continue;
            }
            Segment segment = c.segments.get(index);
            segment.title = title;
            segment.summary = summary;
            segment.facts = facts;
            segment.ready = true;
            // Semantic labels are the first hop of recall: a question about
            // "自驾" should reach a segment labelled 旅行 even without sharing
            // a single word with it.
            segment.topics.clear();
            if (batch != null) {
                segment.topics.addAll(batch.topics);
                if ((segment.title == null || segment.title.isEmpty())
                        && batch.event != null && !batch.event.isEmpty()) {
                    segment.title = batch.event;
                }
            }
            if (segment.topics.isEmpty()) {
                for (String word : segment.keywords) {
                    if (segment.topics.size() >= 3) {
                        break;
                    }
                    segment.topics.add(word);
                }
            }
            long before = 0;
            for (Fact fact : c.facts) {
                if (fact.seq > before) {
                    before = fact.seq;
                }
            }
            if (batch != null) {
                c.schemaVersion = 5;
                batch.apply(this, c);
            }
            // The volume's spine: what this stretch kept talking about.
            // Observed mentions first (what the user actually said), then
            // the entities the distiller introduced, as a fallback. Runs even
            // when nothing was distilled -- the tags are still useful.
            segment.tags.clear();
            java.util.List<Entity> byMention = new ArrayList<>(c.entities);
            final Conversation current = c;
            java.util.Collections.sort(byMention, new java.util.Comparator<Entity>() {
                @Override
                public int compare(Entity a, Entity b) {
                    return Integer.compare(mentions(current, b.id), mentions(current, a.id));
                }
            });
            for (Entity entity : byMention) {
                if (segment.tags.size() >= 4) {
                    break;
                }
                if (mentions(c, entity.id) > 0 && entity.name != null && !entity.name.isEmpty()
                        && !segment.tags.contains(entity.name)) {
                    segment.tags.add(entity.name);
                }
            }
            for (Fact fact : c.facts) {
                if (fact.seq <= before) {
                    continue;
                }
                Entity owner = entityById(c, fact.entityId);
                if (owner != null && owner.name != null && !owner.name.isEmpty()
                        && !segment.tags.contains(owner.name) && segment.tags.size() < 4) {
                    segment.tags.add(owner.name);
                }
            }
            if (snapshot != null) {
                try {
                    String text = snapshot.apply(c);
                    c.factsSnapshot = text == null || text.trim().isEmpty() ? null : text.trim();
                } catch (Throwable ignored) {
                    // Keep the previous snapshot; it is derived data.
                }
            }
            save();
            return;
        }
    }
}
