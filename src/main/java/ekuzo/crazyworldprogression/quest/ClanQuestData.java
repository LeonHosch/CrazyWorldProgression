package ekuzo.crazyworldprogression.quest;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Clan quests, saved with the world: per clan and quest the shared progress (a quest log entry), the members who took
 * part, the finds of the current search step (like the quest log's search vars, see QuestLog#SEARCH), and per player the clan quests completed while they were offline (their rewards wait for them).
 */
public final class ClanQuestData extends SavedData {
    private record Stored(UUID clan, String quest, QuestLog.Entry entry, List<UUID> participants) {
        static final Codec<Stored> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                UUIDUtil.CODEC.fieldOf("clan").forGetter(Stored::clan),
                Codec.STRING.fieldOf("quest").forGetter(Stored::quest),
                QuestLog.Entry.CODEC.fieldOf("entry").forGetter(Stored::entry),
                UUIDUtil.CODEC.listOf().optionalFieldOf("participants", List.of()).forGetter(Stored::participants)
        ).apply(instance, Stored::new));
    }

    static final Codec<ClanQuestData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Stored.CODEC.listOf().optionalFieldOf("quests", List.of()).forGetter(ClanQuestData::stored),
            Codec.unboundedMap(Codec.STRING, Codec.STRING.listOf()).optionalFieldOf("pending", Map.of()).forGetter(data -> {
                Map<String, List<String>> pending = new HashMap<>();
                data.pending.forEach((player, quests) -> pending.put(player.toString(), List.copyOf(quests)));
                return pending;
            }),
            Codec.unboundedMap(Codec.STRING, Codec.unboundedMap(Codec.STRING, Codec.STRING)).optionalFieldOf("searches", Map.of())
                    .forGetter(data -> {
                        Map<String, Map<String, String>> searches = new HashMap<>();
                        data.searches.forEach((clan, values) -> searches.put(clan.toString(), Map.copyOf(values)));
                        return searches;
                    })
    ).apply(instance, ClanQuestData::new));
    private static final SavedDataType<ClanQuestData> TYPE = new SavedDataType<>(CrazyWorldProgression.id("clan_quests"),
            ClanQuestData::new, CODEC, null);

    private final Map<UUID, Map<String, QuestLog.Entry>> entries = new HashMap<>();
    private final Map<UUID, Map<String, Set<UUID>>> participants = new HashMap<>();
    private final Map<UUID, List<String>> pending = new HashMap<>();
    private final Map<UUID, Map<String, String>> searches = new HashMap<>();

    private ClanQuestData() { }

    private ClanQuestData(List<Stored> stored, Map<String, List<String>> pending, Map<String, Map<String, String>> searches) {
        searches.forEach((clan, values) -> this.searches.put(UUID.fromString(clan), new HashMap<>(values)));
        for (Stored entry : stored) {
            entries.computeIfAbsent(entry.clan(), ignored -> new LinkedHashMap<>()).put(entry.quest(), entry.entry());
            participants.computeIfAbsent(entry.clan(), ignored -> new HashMap<>()).put(entry.quest(), new LinkedHashSet<>(entry.participants()));
        }
        pending.forEach((player, quests) -> this.pending.put(UUID.fromString(player), new ArrayList<>(quests)));
    }

    public static ClanQuestData get(MinecraftServer server) { return server.overworld().getDataStorage().computeIfAbsent(TYPE); }

    private List<Stored> stored() {
        List<Stored> stored = new ArrayList<>();
        entries.forEach((clan, quests) -> quests.forEach((quest, entry) -> stored.add(new Stored(clan, quest, entry,
                List.copyOf(participants.getOrDefault(clan, Map.of()).getOrDefault(quest, Set.of()))))));
        return stored;
    }

    /** The clan's quests and their entries. */
    public Map<String, QuestLog.Entry> entries(UUID clan) { return Map.copyOf(entries.getOrDefault(clan, Map.of())); }

    public QuestLog.Entry entry(UUID clan, String quest) { return entries.getOrDefault(clan, Map.of()).get(quest); }

    /** The clan's progress on one quest as a quest log of that quest alone (for QuestLogic). */
    QuestLog log(UUID clan, String quest) {
        QuestLog.Entry entry = entry(clan, quest);
        return entry == null ? QuestLog.EMPTY : QuestLog.EMPTY.with(quest, entry);
    }

    void put(UUID clan, String quest, QuestLog.Entry entry) {
        if (entry == null) {
            entries.getOrDefault(clan, new HashMap<>()).remove(quest);
            participants.getOrDefault(clan, new HashMap<>()).remove(quest);
        } else entries.computeIfAbsent(clan, ignored -> new LinkedHashMap<>()).put(quest, entry);
        // Finds of search steps the clan is no longer on are forgotten.
        Map<String, String> clanSearches = searches.get(clan);
        if (clanSearches != null) {
            String keep = entry != null && entry.active() ? QuestLog.searchKey(quest, entry.step()) : null;
            clanSearches.keySet().removeIf(key -> key.startsWith(QuestLog.SEARCH + quest + ".") && !key.equals(keep));
            if (clanSearches.isEmpty()) searches.remove(clan);
        }
        setDirty();
    }

    /** The clan's stored finds of a search step (QuestLog.searchKey), or null. */
    String search(UUID clan, String key) { return searches.getOrDefault(clan, Map.of()).get(key); }

    void setSearch(UUID clan, String key, String value) {
        searches.computeIfAbsent(clan, ignored -> new HashMap<>()).put(key, value);
        setDirty();
    }

    Set<UUID> participants(UUID clan, String quest) {
        return Set.copyOf(participants.getOrDefault(clan, Map.of()).getOrDefault(quest, Set.of()));
    }

    void participate(UUID clan, String quest, UUID player) {
        if (participants.computeIfAbsent(clan, ignored -> new HashMap<>()).computeIfAbsent(quest, ignored -> new LinkedHashSet<>()).add(player))
            setDirty();
    }

    void clearParticipants(UUID clan, String quest) {
        if (participants.getOrDefault(clan, new HashMap<>()).remove(quest) != null) setDirty();
    }

    void addPending(UUID player, String quest) {
        pending.computeIfAbsent(player, ignored -> new ArrayList<>()).add(quest);
        setDirty();
    }

    /** The clan quests completed while the player was offline; removes them. */
    List<String> takePending(UUID player) {
        List<String> quests = pending.remove(player);
        if (quests == null) return List.of();
        setDirty();
        return quests;
    }
}
