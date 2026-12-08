package ekuzo.crazyworldprogression.quest;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One player's quests (saved on the player, kept on death): per quest its status, current step, progress on that
 * step and how often it was completed; the quest shown in the tracker; and small dialog variables (set_var/var).
 * Immutable: every change returns a new log.
 */
public record QuestLog(Map<String, Entry> quests, String tracked, Map<String, String> vars) {
    public static final QuestLog EMPTY = new QuestLog(Map.of(), "", Map.of());

    public enum Status { ACTIVE, COMPLETED, FAILED }

    /**
     * {@code step} is empty when the quest is not active; {@code day} is the quest day (see QuestDaily) it was last
     * started or completed on, -1 when unknown. For clan quests the player's own entry counts the completions they
     * were rewarded for. {@code path} lists the steps finished on the current (or last) run, in order (branches
     * make it differ from the list); {@code outcome} is the ending the last completion took ("" the normal one).
     */
    public record Entry(Status status, String step, int progress, int completions, long day, List<String> path, String outcome) {
        public Entry {
            path = List.copyOf(path);
            outcome = outcome == null ? "" : outcome;
        }

        public Entry(Status status, String step, int progress, int completions, long day) {
            this(status, step, progress, completions, day, List.of(), "");
        }

        public Entry(Status status, String step, int progress, int completions) { this(status, step, progress, completions, -1); }

        /** This entry with another status, step and progress, keeping completions, day, path and outcome. */
        public Entry at(Status status, String step, int progress) {
            return new Entry(status, step, progress, completions, day, path, outcome);
        }

        static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.xmap(value -> Status.valueOf(value.toUpperCase(Locale.ROOT)), value -> value.name().toLowerCase(Locale.ROOT))
                        .fieldOf("status").forGetter(Entry::status),
                Codec.STRING.optionalFieldOf("step", "").forGetter(Entry::step),
                Codec.INT.optionalFieldOf("progress", 0).forGetter(Entry::progress),
                Codec.INT.optionalFieldOf("completions", 0).forGetter(Entry::completions),
                Codec.LONG.optionalFieldOf("day", -1L).forGetter(Entry::day),
                Codec.STRING.listOf().optionalFieldOf("path", List.of()).forGetter(Entry::path),
                Codec.STRING.optionalFieldOf("outcome", "").forGetter(Entry::outcome)
        ).apply(instance, Entry::new));

        public boolean active() { return status == Status.ACTIVE; }
    }

    public static final Codec<QuestLog> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, Entry.CODEC).optionalFieldOf("quests", Map.of()).forGetter(QuestLog::quests),
            Codec.STRING.optionalFieldOf("tracked", "").forGetter(QuestLog::tracked),
            Codec.unboundedMap(Codec.STRING, Codec.STRING).optionalFieldOf("vars", Map.of()).forGetter(QuestLog::vars)
    ).apply(instance, QuestLog::new));

    public QuestLog {
        quests = Map.copyOf(quests);
        tracked = tracked == null ? "" : tracked;
        vars = Map.copyOf(vars);
    }

    public Entry entry(String quest) { return quests.get(quest); }

    public boolean active(String quest) {
        Entry entry = quests.get(quest);
        return entry != null && entry.active();
    }

    /** Completed at least once (also while repeating it). */
    public boolean done(String quest) {
        Entry entry = quests.get(quest);
        return entry != null && entry.completions() > 0;
    }

    /** The current step while the quest is active, else null. */
    public String step(String quest) {
        Entry entry = quests.get(quest);
        return entry != null && entry.active() ? entry.step() : null;
    }

    public QuestLog with(String quest, Entry entry) {
        Map<String, Entry> copy = new LinkedHashMap<>(quests);
        if (entry == null) copy.remove(quest); else copy.put(quest, entry);
        return new QuestLog(copy, tracked.equals(quest) && entry == null ? "" : tracked, vars);
    }

    public QuestLog track(String quest) { return new QuestLog(quests, quest == null ? "" : quest, vars); }

    public QuestLog var(String name, String value) {
        Map<String, String> copy = new LinkedHashMap<>(vars);
        if (value == null) copy.remove(name); else copy.put(name, value);
        return new QuestLog(quests, tracked, copy);
    }
}
