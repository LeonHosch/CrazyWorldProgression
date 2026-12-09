package ekuzo.crazyworldprogression.encounter;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * What each boss encounter is doing in this world (idle, fighting, cleared until when) and which entity it spawned
 * for each boss, so a restart finds them again. The definitions are in {@link BossEncounterData}.
 */
public final class BossEncounterRuns extends SavedData {
    public enum State {
        /** Bosses wait in the area; anyone may come and go. */
        IDLE,
        /** A fight is on: whoever leaves the area cannot come back until it resets. */
        ACTIVE,
        /** All bosses are dead; they come back once the respawn time is over and nobody is inside. */
        CLEARED;

        static State parse(String value) { return valueOf(value.toUpperCase(Locale.ROOT)); }

        public String serializedName() { return name().toLowerCase(Locale.ROOT); }
    }

    static final class Run {
        static final Codec<Run> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.optionalFieldOf("state", "idle").forGetter(run -> run.state.serializedName()),
                Codec.STRING.listOf().optionalFieldOf("spawned", List.of()).forGetter(run -> run.spawned.stream()
                        .map(id -> id == null ? "" : id.toString()).toList()),
                Codec.LONG.optionalFieldOf("cleared_until", 0L).forGetter(run -> run.clearedUntil)
        ).apply(instance, Run::new));

        State state = State.IDLE;
        /** The entity spawned for each boss (null: none yet, or it died). Same order as the encounter's bosses. */
        final List<UUID> spawned = new ArrayList<>();
        /** Game time a cleared encounter's bosses may come back. */
        long clearedUntil;

        Run() { }

        private Run(String state, List<String> spawned, long clearedUntil) {
            this.state = State.parse(state);
            for (String uuid : spawned) this.spawned.add(uuid.isEmpty() ? null : UUID.fromString(uuid));
            this.clearedUntil = clearedUntil;
        }

        /** Keeps {@link #spawned} one entry per boss. */
        void fit(int bosses) {
            while (spawned.size() < bosses) spawned.add(null);
            while (spawned.size() > bosses) spawned.removeLast();
        }
    }

    private static final Codec<BossEncounterRuns> CODEC = Codec.unboundedMap(Identifier.CODEC, Run.CODEC)
            .optionalFieldOf("runs", Map.of()).xmap(BossEncounterRuns::new, data -> data.runs).codec();
    private static final SavedDataType<BossEncounterRuns> TYPE = new SavedDataType<>(
            CrazyWorldProgression.id("boss_encounter_runs"), BossEncounterRuns::new, CODEC, null);

    private final Map<Identifier, Run> runs = new LinkedHashMap<>();

    private BossEncounterRuns() { }

    private BossEncounterRuns(Map<Identifier, Run> loaded) { runs.putAll(loaded); }

    static BossEncounterRuns get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    Run run(Identifier encounter) { return runs.computeIfAbsent(encounter, id -> new Run()); }

    void remove(Identifier encounter) {
        if (runs.remove(encounter) != null) setDirty();
    }

    /** Runs whose encounter no longer exists. */
    List<Identifier> ids() { return List.copyOf(runs.keySet()); }
}
