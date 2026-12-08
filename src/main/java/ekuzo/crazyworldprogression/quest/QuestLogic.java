package ekuzo.crazyworldprogression.quest;

import java.util.ArrayList;
import java.util.List;

/**
 * The rules of quest progress, without a server: starting (requirements, repeating), progress on the current step,
 * moving to the next step and completing. {@link QuestService} applies the result to the player and hands out rewards.
 */
public final class QuestLogic {
    private QuestLogic() { }

    /**
     * What a change did: the new log, the steps finished on the way (for their rewards and messages), whether the
     * quest was completed, and the step the player is on now (empty when done).
     */
    public record Change(QuestLog log, boolean changed, List<QuestDefinition.Step> finished, boolean completed, String step) {
        static Change none(QuestLog log) { return new Change(log, false, List.of(), false, ""); }
    }

    /** Why the quest cannot start now, or null. */
    public static String cannotStart(QuestLog log, QuestDefinition quest) {
        QuestLog.Entry entry = log.entry(quest.id());
        if (entry != null && entry.active()) return "already on " + quest.title();
        if (entry != null && entry.completions() > 0 && !quest.repeatable()) return quest.title() + " is already done";
        for (String required : quest.requires()) if (!log.done(required)) return "needs quest " + required + " first";
        return null;
    }

    public static Change start(QuestLog log, QuestDefinition quest) {
        String reason = cannotStart(log, quest);
        if (reason != null) throw new IllegalStateException(reason);
        QuestLog.Entry old = log.entry(quest.id());
        String first = quest.steps().getFirst().id();
        QuestLog updated = log.with(quest.id(), new QuestLog.Entry(QuestLog.Status.ACTIVE, first, 0,
                old == null ? 0 : old.completions()));
        if (updated.tracked().isEmpty() || !updated.active(updated.tracked())) updated = updated.track(quest.id());
        return new Change(updated, true, List.of(), false, first);
    }

    /** Progress on {@code stepId}; nothing happens unless the player is on that step of the active quest. */
    public static Change progress(QuestLog log, QuestDefinition quest, String stepId, int amount) {
        QuestLog.Entry entry = log.entry(quest.id());
        if (entry == null || !entry.active() || !entry.step().equals(stepId) || amount <= 0) return Change.none(log);
        QuestDefinition.Step step = quest.step(stepId);
        if (step == null) return Change.none(log);
        int progress = entry.progress() + amount;
        if (progress < step.count())
            return new Change(log.with(quest.id(), new QuestLog.Entry(QuestLog.Status.ACTIVE, stepId, progress, entry.completions())),
                    true, List.of(), false, stepId);
        return finishStep(log, quest, entry, step);
    }

    private static Change finishStep(QuestLog log, QuestDefinition quest, QuestLog.Entry entry, QuestDefinition.Step step) {
        List<QuestDefinition.Step> finished = new ArrayList<>(List.of(step));
        int next = quest.index(step.id()) + 1;
        if (next >= quest.steps().size()) {
            Change done = complete(log, quest);
            return new Change(done.log(), true, finished, true, "");
        }
        String nextStep = quest.steps().get(next).id();
        return new Change(log.with(quest.id(), new QuestLog.Entry(QuestLog.Status.ACTIVE, nextStep, 0, entry.completions())),
                true, finished, false, nextStep);
    }

    /** Puts the player on a step (starting the quest if needed), with no progress on it. */
    public static Change setStep(QuestLog log, QuestDefinition quest, String stepId) {
        if (quest.step(stepId) == null) throw new IllegalArgumentException(quest.id() + " has no step " + stepId);
        QuestLog.Entry entry = log.entry(quest.id());
        int completions = entry == null ? 0 : entry.completions();
        QuestLog updated = log.with(quest.id(), new QuestLog.Entry(QuestLog.Status.ACTIVE, stepId, 0, completions));
        if (updated.tracked().isEmpty()) updated = updated.track(quest.id());
        return new Change(updated, true, List.of(), false, stepId);
    }

    public static Change complete(QuestLog log, QuestDefinition quest) {
        QuestLog.Entry entry = log.entry(quest.id());
        int completions = (entry == null ? 0 : entry.completions()) + 1;
        QuestLog updated = log.with(quest.id(), new QuestLog.Entry(QuestLog.Status.COMPLETED, "", 0, completions));
        if (updated.tracked().equals(quest.id())) updated = updated.track(nextTracked(updated));
        return new Change(updated, true, List.of(), true, "");
    }

    /** Fails an active quest; returns no change when it is not active. */
    public static Change fail(QuestLog log, QuestDefinition quest) {
        QuestLog.Entry entry = log.entry(quest.id());
        if (entry == null || !entry.active()) return Change.none(log);
        QuestLog updated = log.with(quest.id(), new QuestLog.Entry(QuestLog.Status.FAILED, "", 0, entry.completions()));
        if (updated.tracked().equals(quest.id())) updated = updated.track(nextTracked(updated));
        return new Change(updated, true, List.of(), false, "");
    }

    /** A failed quest can be started again (its requirements still apply); a completed one only when repeatable. */
    public static boolean canRetry(QuestLog log, QuestDefinition quest) { return cannotStart(log, quest) == null; }

    /** Where a quest stands for the player in the journal. */
    public enum JournalStatus { ACTIVE, AVAILABLE, LOCKED, DONE, FAILED }

    public static JournalStatus journalStatus(QuestLog log, QuestDefinition quest) {
        QuestLog.Entry entry = log.entry(quest.id());
        if (entry != null && entry.active()) return JournalStatus.ACTIVE;
        if (entry != null && entry.completions() > 0 && !quest.repeatable()) return JournalStatus.DONE;
        if (!missing(log, quest).isEmpty()) return JournalStatus.LOCKED;
        if (entry != null && entry.status() == QuestLog.Status.FAILED) return JournalStatus.FAILED;
        if (entry != null && entry.completions() > 0) return JournalStatus.DONE;
        return JournalStatus.AVAILABLE;
    }

    /** The required quests the player has not done yet. */
    public static List<String> missing(QuestLog log, QuestDefinition quest) {
        List<String> missing = new ArrayList<>();
        for (String required : quest.requires()) if (!log.done(required)) missing.add(required);
        return missing;
    }

    /** Whether the journal lists the quest: hidden quests only once their requirements are met (or they were started). */
    public static boolean listed(QuestLog log, QuestDefinition quest) {
        return !quest.journal().hidden() || log.entry(quest.id()) != null || missing(log, quest).isEmpty();
    }

    /** Another active quest to show in the tracker, or "". */
    static String nextTracked(QuestLog log) {
        for (var entry : log.quests().entrySet()) if (entry.getValue().active()) return entry.getKey();
        return "";
    }

    /** A kill step's entity matches any of the names of the killed entity (see QuestService.killIds). */
    public static boolean killMatches(String target, java.util.Set<String> ids) {
        return ids.contains(target) || ids.contains(target.toLowerCase(java.util.Locale.ROOT));
    }

    /** A dungeon_phase step names the portal or the pocket, with or without its namespace. */
    public static boolean dungeonMatches(String dungeon, String portal, String pocket) {
        return dungeon.equals(portal) || dungeon.equals(pocket) || dungeon.equals(path(portal)) || dungeon.equals(path(pocket));
    }

    private static String path(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? id : id.substring(colon + 1);
    }
}
