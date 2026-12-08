package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.requirements.Facts;
import ekuzo.crazyworldprogression.requirements.Requirement;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The rules of quest progress, without a server: starting (requirements, repeating, dailies), progress on the current
 * step, moving to the next step, completing, and who gets rewards. {@link QuestService} applies the result to the
 * player (or the clan) and hands out rewards.
 */
public final class QuestLogic {
    private QuestLogic() { }

    /**
     * What is true around the player besides their quest log: the quest day ({@link QuestDaily}), the daily quests
     * offered today, and the facts requirements look at (quests are answered by the log itself).
     */
    public record Context(long today, Set<String> offered, Facts facts) {
        public static final Context NONE = new Context(0, Set.of(), Facts.NONE);

        public Context {
            offered = Set.copyOf(offered);
        }
    }

    /**
     * What a change did: the new log, the steps finished on the way (for their rewards and messages), whether the
     * quest was completed, and the step the player is on now (empty when done).
     */
    public record Change(QuestLog log, boolean changed, List<QuestDefinition.Step> finished, boolean completed, String step) {
        static Change none(QuestLog log) { return new Change(log, false, List.of(), false, ""); }
    }

    /** Rewards come with the first completion only; daily quests reward every day. */
    public static boolean rewarded(QuestDefinition quest, int completionsBefore) {
        return quest.isDaily() || completionsBefore == 0;
    }

    /** Why the quest cannot start now, or null. */
    public static String cannotStart(QuestLog log, QuestDefinition quest) { return cannotStart(log, quest, Context.NONE); }

    public static String cannotStart(QuestLog log, QuestDefinition quest, Context context) {
        QuestLog.Entry entry = log.entry(quest.id());
        if (entry != null && entry.active()) return "already on " + quest.title();
        if (quest.isDaily()) {
            if (!context.offered().contains(quest.id())) return quest.title() + " is not offered today";
            if (doneToday(entry, context)) return quest.title() + " is already done today";
        } else if (entry != null && entry.completions() > 0 && !quest.repeatable()) return quest.title() + " is already done";
        List<Requirement> missing = missing(log, quest, context);
        if (!missing.isEmpty())
            return "needs " + missing.stream().map(QuestLogic::describe).collect(Collectors.joining(", ")) + " first";
        return null;
    }

    private static boolean doneToday(QuestLog.Entry entry, Context context) {
        return entry != null && entry.completions() > 0 && entry.day() == context.today() && !entry.active();
    }

    /** Quest titles by id for messages (QuestService sets it; without a server the id is used). */
    static volatile java.util.function.Function<String, String> titles = id -> id;

    /** "quest Title" for quests, else the requirement's own description. */
    public static String describe(Requirement requirement) {
        if (requirement.kind() != Requirement.Kind.QUEST) return requirement.describe();
        return "quest " + titles.apply(requirement.id());
    }

    public static Change start(QuestLog log, QuestDefinition quest) { return start(log, quest, Context.NONE); }

    public static Change start(QuestLog log, QuestDefinition quest, Context context) {
        String reason = cannotStart(log, quest, context);
        if (reason != null) throw new IllegalStateException(reason);
        return begin(log, quest, context.today());
    }

    /** Starts the quest on {@code today} without checking whether it may start (the caller did). */
    public static Change begin(QuestLog log, QuestDefinition quest, long today) {
        QuestLog.Entry old = log.entry(quest.id());
        String first = quest.steps().getFirst().id();
        QuestLog updated = log.with(quest.id(), new QuestLog.Entry(QuestLog.Status.ACTIVE, first, 0,
                old == null ? 0 : old.completions(), today, List.of(), ""));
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
            return new Change(log.with(quest.id(), entry.at(QuestLog.Status.ACTIVE, stepId, progress)), true, List.of(), false, stepId);
        return finishStep(log, quest, entry, step);
    }

    /** The step after {@code step}: its next, else the following one in the list; END when the quest is done. */
    public static String following(QuestDefinition quest, QuestDefinition.Step step) {
        if (!step.next().isEmpty()) return step.next();
        int next = quest.index(step.id()) + 1;
        return next >= quest.steps().size() ? QuestDefinition.END : quest.steps().get(next).id();
    }

    private static Change finishStep(QuestLog log, QuestDefinition quest, QuestLog.Entry entry, QuestDefinition.Step step) {
        List<QuestDefinition.Step> finished = new ArrayList<>(List.of(step));
        List<String> path = new ArrayList<>(entry.path());
        path.add(step.id());
        QuestLog.Entry walked = new QuestLog.Entry(entry.status(), entry.step(), entry.progress(), entry.completions(),
                entry.day(), path, entry.outcome());
        log = log.with(quest.id(), walked);
        String nextStep = following(quest, step);
        if (nextStep.equals(QuestDefinition.END)) {
            Change done = complete(log, quest, entry.day(), step.outcome());
            return new Change(done.log(), true, finished, true, "");
        }
        return new Change(log.with(quest.id(), walked.at(QuestLog.Status.ACTIVE, nextStep, 0)), true, finished, false, nextStep);
    }

    /** Puts the player on a step (starting the quest if needed), with no progress on it; skipped steps stay off the path. */
    public static Change setStep(QuestLog log, QuestDefinition quest, String stepId) { return setStep(log, quest, stepId, -1); }

    public static Change setStep(QuestLog log, QuestDefinition quest, String stepId, long today) {
        if (quest.step(stepId) == null) throw new IllegalArgumentException(quest.id() + " has no step " + stepId);
        QuestLog.Entry entry = log.entry(quest.id());
        boolean running = entry != null && entry.active();
        QuestLog.Entry updatedEntry = running ? entry.at(QuestLog.Status.ACTIVE, stepId, 0)
                : new QuestLog.Entry(QuestLog.Status.ACTIVE, stepId, 0, entry == null ? 0 : entry.completions(), today, List.of(), "");
        QuestLog updated = log.with(quest.id(), updatedEntry);
        if (updated.tracked().isEmpty()) updated = updated.track(quest.id());
        return new Change(updated, true, List.of(), false, stepId);
    }

    public static Change complete(QuestLog log, QuestDefinition quest) {
        QuestLog.Entry entry = log.entry(quest.id());
        return complete(log, quest, entry == null ? -1 : entry.day());
    }

    public static Change complete(QuestLog log, QuestDefinition quest, long day) { return complete(log, quest, day, ""); }

    /**
     * Completes the quest on {@code day} (the quest day it counts for) with {@code outcome} ("" the normal ending; an
     * outcome of the quest gives its own rewards, see {@link QuestDefinition#rewardsFor}).
     */
    public static Change complete(QuestLog log, QuestDefinition quest, long day, String outcome) {
        if (outcome != null && !outcome.isEmpty() && !quest.outcomes().containsKey(outcome))
            throw new IllegalArgumentException(quest.id() + " has no outcome " + outcome);
        QuestLog.Entry entry = log.entry(quest.id());
        int completions = (entry == null ? 0 : entry.completions()) + 1;
        List<String> path = entry != null && entry.active() ? entry.path() : List.of();
        QuestLog updated = log.with(quest.id(), new QuestLog.Entry(QuestLog.Status.COMPLETED, "", 0, completions, day, path,
                outcome == null ? "" : outcome));
        if (updated.tracked().equals(quest.id())) updated = updated.track(nextTracked(updated));
        return new Change(updated, true, List.of(), true, "");
    }

    /** Fails an active quest; returns no change when it is not active. */
    public static Change fail(QuestLog log, QuestDefinition quest) {
        QuestLog.Entry entry = log.entry(quest.id());
        if (entry == null || !entry.active()) return Change.none(log);
        QuestLog updated = log.with(quest.id(), entry.at(QuestLog.Status.FAILED, "", 0));
        if (updated.tracked().equals(quest.id())) updated = updated.track(nextTracked(updated));
        return new Change(updated, true, List.of(), false, "");
    }

    /** An active daily quest from an earlier quest day: it ends at the daily reset. */
    public static boolean expired(QuestLog log, QuestDefinition quest, long today) {
        QuestLog.Entry entry = log.entry(quest.id());
        return quest.isDaily() && entry != null && entry.active() && entry.day() < today;
    }

    /** A failed quest can be started again (its requirements still apply); a completed one only when repeatable. */
    public static boolean canRetry(QuestLog log, QuestDefinition quest) { return cannotStart(log, quest) == null; }

    /** Where a quest stands for the player in the journal; HIDDEN: not listed. */
    public enum JournalStatus { ACTIVE, AVAILABLE, LOCKED, DONE, FAILED, HIDDEN }

    public static JournalStatus journalStatus(QuestLog log, QuestDefinition quest) { return journalStatus(log, quest, Context.NONE); }

    public static JournalStatus journalStatus(QuestLog log, QuestDefinition quest, Context context) {
        QuestLog.Entry entry = log.entry(quest.id());
        if (entry != null && entry.active()) return JournalStatus.ACTIVE;
        if (quest.isDaily()) {
            if (!context.offered().contains(quest.id())) return JournalStatus.HIDDEN;
            if (doneToday(entry, context)) return JournalStatus.DONE;
            return missing(log, quest, context).isEmpty() ? JournalStatus.AVAILABLE : JournalStatus.LOCKED;
        }
        if (entry != null && entry.completions() > 0 && !quest.repeatable()) return JournalStatus.DONE;
        if (!missing(log, quest, context).isEmpty()) return entry != null && entry.completions() > 0 ? JournalStatus.DONE : JournalStatus.LOCKED;
        if (entry != null && entry.status() == QuestLog.Status.FAILED) return JournalStatus.FAILED;
        if (entry != null && entry.completions() > 0) return JournalStatus.DONE;
        return JournalStatus.AVAILABLE;
    }

    /** The requirements (required quests included) the player does not meet. */
    public static List<Requirement> missing(QuestLog log, QuestDefinition quest) { return missing(log, quest, Context.NONE); }

    public static List<Requirement> missing(QuestLog log, QuestDefinition quest, Context context) {
        return Requirement.missing(quest.requirements(), context.facts().withQuests(log::done));
    }

    /**
     * Whether the journal lists the quest: active, done and failed quests, and available ones; never quests whose
     * requirements are not met or dailies not offered today. Hidden quests are not listed as available.
     */
    public static boolean listed(QuestLog log, QuestDefinition quest) { return listed(log, quest, Context.NONE); }

    public static boolean listed(QuestLog log, QuestDefinition quest, Context context) {
        return switch (journalStatus(log, quest, context)) {
            case LOCKED, HIDDEN -> false;
            case AVAILABLE -> !quest.journal().hidden() || log.entry(quest.id()) != null;
            default -> true;
        };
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
    /**
     * Whether an item counts for a deliver step: {@code target} is an item id or #tag; only the item matters, not its
     * quality or other data. {@code tags} are the item's tags (ids without #).
     */
    public static boolean itemMatches(String target, String itemId, java.util.Collection<String> tags) {
        return target.startsWith("#") ? tags.contains(target.substring(1)) : target.equals(itemId);
    }

    /**
     * Whether an item's quality is enough for a deliver step's min_quality ("" any): {@code quality} is the quality's
     * index (miserable 0 .. perfect 4), -1 for items without one (they count as normal).
     */
    public static boolean qualityEnough(String minQuality, int quality) {
        if (minQuality == null || minQuality.isEmpty()) return true;
        return (quality < 0 ? QuestDefinition.QUALITIES.indexOf("normal") : quality) >= QuestDefinition.QUALITIES.indexOf(minQuality);
    }

    public static boolean dungeonMatches(String dungeon, String portal, String pocket) {
        return dungeon.equals(portal) || dungeon.equals(pocket) || dungeon.equals(path(portal)) || dungeon.equals(path(pocket));
    }

    private static String path(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? id : id.substring(colon + 1);
    }
}
