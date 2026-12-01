package com.zhiti.roleplay;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** files/characters/<id>.json — one file per card, no database. */
final class CharacterStore {

    private CharacterStore() {
    }

    static File file(String id) {
        return new File(App.cardsDir(), id + ".json");
    }

    static List<CharacterCard> list() {
        List<CharacterCard> cards = new ArrayList<>();
        File[] files = App.cardsDir().listFiles();
        if (files == null) {
            return cards;
        }
        for (File one : files) {
            if (!one.getName().endsWith(".json")) {
                continue;
            }
            CharacterCard card = read(one);
            if (card == null || card.id.isEmpty()) {
                continue;
            }
            // 空卡只从列表里跳过，绝不在读取时删盘；清理必须走用户明确的删除动作
            if (isEmptyCard(card)) {
                continue;
            }
            cards.add(card);
        }
        migrateOrigins(cards);
        Collections.sort(cards, (a, b) -> {
            if (a.updatedAt != b.updatedAt) {
                return Long.compare(b.updatedAt, a.updatedAt);
            }
            return a.name.compareTo(b.name);
        });
        return cards;
    }

    /** 一个字都没有的卡：名字是「新角色」、描述和设定全空、没有立绘、数值和任何绑定。 */
    private static boolean isEmptyCard(CharacterCard card) {
        if (card.desc != null) {
            for (String value : card.desc.values()) {
                if (value != null && !value.trim().isEmpty()) {
                    return false;
                }
            }
        }
        if (!blank(card.outline) || !blank(card.persona) || !blank(card.style)
                || !blank(card.taboo) || !blank(card.cover) || !card.gallery.isEmpty()) {
            return false;
        }
        if (!same(card.length, "1-2句") || !same(card.art, "二次元")) {
            return false;
        }
        if (card.extra != null) {
            for (String value : card.extra.values()) {
                if (value != null && !value.trim().isEmpty()) {
                    return false;
                }
            }
        }
        if (!card.stats.isEmpty() || card.proactive) {
            return false;
        }
        if (!blank(card.relationship) || card.affinity != 50 || card.trust != 50) {
            return false;
        }
        if (!blank(card.conversationId) || !blank(card.origin)
                || !blank(card.storyId) || !blank(card.storyTitle)) {
            return false;
        }
        // 换过立绘或调过头像位置，就算描述没填，也不是空卡
        if (Math.abs(card.avatarX - 0.5f) > 0.0001f
                || Math.abs(card.avatarY - 0.5f) > 0.0001f
                || Math.abs(card.avatarZoom - 1f) > 0.0001f) {
            return false;
        }
        return card.name == null || card.name.trim().isEmpty()
                || "新角色".equals(card.name.trim());
    }

    private static boolean same(String value, String fallback) {
        return value == null || value.trim().isEmpty() || fallback.equals(value.trim());
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }

    /** rp.26 之前建的剧情卡没有 origin 字段：按 story 文件里的 cast 补一次，之后就不再扫。 */
    private static boolean originMigrated;

    private static void migrateOrigins(List<CharacterCard> cards) {
        if (originMigrated) {
            return;
        }
        originMigrated = true;
        boolean missing = false;
        for (CharacterCard card : cards) {
            if (card.origin == null || card.origin.isEmpty()) {
                missing = true;
                break;
            }
        }
        if (!missing) {
            return;
        }
        java.util.HashMap<String, String[]> index = Story.castIndex();
        if (index.isEmpty()) {
            return;
        }
        for (CharacterCard card : cards) {
            if (card.origin != null && !card.origin.isEmpty()) {
                continue;
            }
            String[] hit = index.get(card.id);
            if (hit == null) {
                continue;
            }
            card.origin = "story";
            card.storyId = hit[0];
            card.storyTitle = hit[1];
            save(card);
        }
    }

    static CharacterCard get(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        File one = file(id);
        return one.isFile() ? read(one) : null;
    }

    private static CharacterCard read(File one) {
        try {
            String text = new String(bytes(one), StandardCharsets.UTF_8);
            CharacterCard card = CharacterCard.from(new JSONObject(text));
            if (card.id.isEmpty()) {
                card.id = one.getName().substring(0, one.getName().length() - 5);
            }
            return card;
        } catch (Exception ignored) {
            return null;
        }
    }

    static CharacterCard create(String name) {
        CharacterCard card = newCard(name);
        save(card);
        return card;
    }

    /** 只分配 id 和名字，先不落盘——填好内容再 save，避免留下空卡。 */
    static CharacterCard newCard(String name) {
        CharacterCard card = new CharacterCard();
        card.id = newId();
        card.name = name == null || name.trim().isEmpty() ? "新角色" : name.trim();
        card.createdAt = System.currentTimeMillis();
        // 新卡还在初设阶段：允许在第一次打开编辑器时调一次关系/好感/信任。
        card.relationshipLocked = false;
        return card;
    }

    private static String newId() {
        String base = "c" + System.currentTimeMillis();
        String id = base;
        int suffix = 1;
        while (file(id).exists()) {
            id = base + "-" + suffix++;
        }
        return id;
    }

    static void save(CharacterCard card) {
        card.updatedAt = System.currentTimeMillis();
        if (card.createdAt == 0) {
            card.createdAt = card.updatedAt;
        }
        File target = file(card.id);
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        byte[] payload = card.json().toString().getBytes(StandardCharsets.UTF_8);
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(payload);
                out.getFD().sync();
            }
            if (!tmp.renameTo(target)) {
                // 个别文件系统不允许覆盖式 rename：退回直接写，再清掉临时文件
                try (FileOutputStream out = new FileOutputStream(target)) {
                    out.write(payload);
                    out.getFD().sync();
                }
                if (!tmp.delete()) {
                    android.util.Log.w("CharacterStore", "tmp left behind: " + tmp);
                }
            }
        } catch (Exception error) {
            android.util.Log.e("CharacterStore", "save failed: " + card.id, error);
        }
    }

    /** Deleting a card takes its conversation and memory with it. */
    static void remove(String id) {
        CharacterCard card = get(id);
        if (card == null) {
            return;
        }
        // 一张卡可能有好几局（普通/故事/剧情各一局），删卡时一起带走
        java.util.List<String> mine = new java.util.ArrayList<String>();
        for (Store.Conversation one : Store.get().conversations()) {
            if (card.id.equals(one.characterId)) {
                mine.add(one.id);
            }
        }
        if (!mine.isEmpty()) {
            Store.get().delete(mine);
        }
        deleteFile(card);
    }

    /** Deletes the card file and cover without touching any conversation. */
    static void deleteFile(CharacterCard card) {
        if (card == null) {
            return;
        }
        if (!card.cover.isEmpty()) {
            //noinspection ResultOfMethodCallIgnored
            new File(App.coversDir(), card.cover).delete();
        }
        //noinspection ResultOfMethodCallIgnored
        file(card.id).delete();
    }

    /** True for cards the story wizard wrote (they live with their story, not with 我的角色). */
    static boolean isStory(CharacterCard card) {
        return card != null && "story".equals(card.origin);
    }

    /** Cards a story brought into being, newest story first. */
    static List<CharacterCard> storyCards() {
        List<CharacterCard> out = new ArrayList<>();
        for (CharacterCard card : list()) {
            if (isStory(card)) {
                out.add(card);
            }
        }
        return out;
    }

    /** My own cards: the picker for 普通模式 only offers these. */
    static List<CharacterCard> myCards() {
        List<CharacterCard> out = new ArrayList<>();
        for (CharacterCard card : list()) {
            if (!isStory(card)) {
                out.add(card);
            }
        }
        return out;
    }

    /** Removing a story takes its cast with it (called from Store.delete). */
    static void removeStoryCards(String storyId) {
        if (storyId == null || storyId.isEmpty()) {
            return;
        }
        for (CharacterCard card : list()) {
            if (isStory(card) && storyId.equals(card.storyId)) {
                deleteFile(card);
            }
        }
    }

    private static byte[] bytes(File one) throws Exception {
        try (FileInputStream in = new FileInputStream(one)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        }
    }
}
