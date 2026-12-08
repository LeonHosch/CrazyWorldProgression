package ekuzo.crazyworldprogression.quest;

import com.mojang.serialization.JsonOps;
import ekuzo.crazyworldprogression.requirements.Facts;
import ekuzo.crazyworldprogression.requirements.Requirement;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class QuestLogicTest {
    private final QuestDefinition rescue = QuestDefinitionTest.rescue();
    private final QuestDefinition arrival = QuestDefinitionTest.FOLDER.parse("""
            title: Arrival
            repeatable: true
            steps:
              - id: look
                type: script
            """, "arrival");

    private QuestLog done(QuestLog log, QuestDefinition quest) { return QuestLogic.complete(log, quest).log(); }

    @Test void requirementsMustBeDoneFirst() {
        assertEquals("needs quest arrival first", QuestLogic.cannotStart(QuestLog.EMPTY, rescue));
        assertThrows(IllegalStateException.class, () -> QuestLogic.start(QuestLog.EMPTY, rescue));
        QuestLog log = done(QuestLog.EMPTY, arrival);
        QuestLogic.Change started = QuestLogic.start(log, rescue);
        assertEquals("ask_guard", started.log().step("rescue_miller"));
        assertEquals("rescue_miller", started.log().tracked());
        assertNotNull(QuestLogic.cannotStart(started.log(), rescue), "already active");
    }

    @Test void progressCountsAndMovesOn() {
        QuestLog log = QuestLogic.start(done(QuestLog.EMPTY, arrival), rescue).log();
        assertFalse(QuestLogic.progress(log, rescue, "wolves", 1).changed(), "not on that step yet");
        QuestLogic.Change talked = QuestLogic.progress(log, rescue, "ask_guard", 1);
        assertEquals("wolves", talked.step());
        assertEquals(List.of(rescue.step("ask_guard")), talked.finished());
        log = talked.log();
        log = QuestLogic.progress(log, rescue, "wolves", 2).log();
        assertEquals(2, log.entry("rescue_miller").progress());
        QuestLogic.Change third = QuestLogic.progress(log, rescue, "wolves", 1);
        assertEquals("cave", third.step());
        assertEquals(0, third.log().entry("rescue_miller").progress());
    }

    @Test void lastStepCompletesTheQuest() {
        QuestLog log = QuestLogic.start(done(QuestLog.EMPTY, arrival), rescue).log();
        log = QuestLogic.setStep(log, rescue, "report").log();
        QuestLogic.Change change = QuestLogic.progress(log, rescue, "report", 1);
        assertTrue(change.completed());
        assertEquals(QuestLog.Status.COMPLETED, change.log().entry("rescue_miller").status());
        assertEquals(1, change.log().entry("rescue_miller").completions());
        assertTrue(change.log().done("rescue_miller"));
        assertEquals("", change.log().tracked(), "nothing else to track");
        assertEquals("rescue_miller is already done".replace("rescue_miller", rescue.title()),
                QuestLogic.cannotStart(change.log(), rescue));
    }

    @Test void repeatableQuestsStartAgainAndCountCompletions() {
        QuestLog log = done(QuestLog.EMPTY, arrival);
        log = QuestLogic.start(log, arrival).log();
        log = QuestLogic.progress(log, arrival, "look", 1).log();
        assertEquals(2, log.entry("arrival").completions());
    }

    @Test void failedQuestsCanBeRetried() {
        QuestLog log = QuestLogic.start(done(QuestLog.EMPTY, arrival), rescue).log();
        log = QuestLogic.fail(log, rescue).log();
        assertEquals(QuestLog.Status.FAILED, log.entry("rescue_miller").status());
        assertNull(log.step("rescue_miller"));
        assertFalse(QuestLogic.fail(log, rescue).changed(), "only active quests fail");
        assertTrue(QuestLogic.canRetry(log, rescue));
    }

    @Test void setStepStartsAndRejectsUnknownSteps() {
        QuestLog log = QuestLogic.setStep(QuestLog.EMPTY, rescue, "protect").log();
        assertEquals("protect", log.step("rescue_miller"));
        assertThrows(IllegalArgumentException.class, () -> QuestLogic.setStep(QuestLog.EMPTY, rescue, "nope"));
    }

    @Test void savedLogReadsBack() {
        QuestLog log = QuestLogic.start(done(QuestLog.EMPTY, arrival), rescue).log().var("met_guard", "yes");
        var json = QuestLog.CODEC.encodeStart(JsonOps.INSTANCE, log).getOrThrow();
        assertEquals(log, QuestLog.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
    }

    @Test void killAndDungeonMatching() {
        assertTrue(QuestLogic.killMatches("wolf", Set.of("minecraft:wolf", "wolf")));
        assertTrue(QuestLogic.killMatches("raid_zombie", Set.of("minecraft:zombie", "raid_zombie")));
        assertFalse(QuestLogic.killMatches("skeleton", Set.of("minecraft:zombie", "zombie")));
        assertTrue(QuestLogic.dungeonMatches("miller_cave", "crazy-world-progression:miller_portal", "crazy-world-progression:miller_cave"));
        assertTrue(QuestLogic.dungeonMatches("crazy-world-progression:miller_portal", "crazy-world-progression:miller_portal", "x:y"));
        assertFalse(QuestLogic.dungeonMatches("other", "a:b", "c:d"));
    }

    @Test void journalStatusFollowsTheChain() {
        QuestDefinition hiddenFollowup = QuestDefinitionTest.FOLDER.parse("""
                id: followup
                requires: [rescue_miller]
                hidden: true
                steps:
                  - id: go
                """, "followup");
        assertEquals(QuestLogic.JournalStatus.AVAILABLE, QuestLogic.journalStatus(QuestLog.EMPTY, arrival));
        assertEquals(QuestLogic.JournalStatus.LOCKED, QuestLogic.journalStatus(QuestLog.EMPTY, rescue));
        assertEquals(List.of(Requirement.quest("arrival")), QuestLogic.missing(QuestLog.EMPTY, rescue));
        assertFalse(QuestLogic.listed(QuestLog.EMPTY, rescue), "requirements not met: not listed");
        assertTrue(QuestLogic.listed(QuestLog.EMPTY, arrival), "available: listed");
        assertFalse(QuestLogic.listed(QuestLog.EMPTY, hiddenFollowup));
        QuestLog afterArrival = QuestLogic.complete(QuestLog.EMPTY, arrival).log();
        assertEquals(QuestLogic.JournalStatus.DONE, QuestLogic.journalStatus(afterArrival, arrival));
        assertEquals(QuestLogic.JournalStatus.AVAILABLE, QuestLogic.journalStatus(afterArrival, rescue));
        QuestLog onRescue = QuestLogic.start(afterArrival, rescue).log();
        assertEquals(QuestLogic.JournalStatus.ACTIVE, QuestLogic.journalStatus(onRescue, rescue));
        QuestLog failed = QuestLogic.fail(onRescue, rescue).log();
        assertEquals(QuestLogic.JournalStatus.FAILED, QuestLogic.journalStatus(failed, rescue));
        assertTrue(QuestLogic.listed(failed, rescue), "failed quests stay listed");
        QuestLog rescued = QuestLogic.complete(onRescue, rescue).log();
        assertTrue(QuestLogic.listed(rescued, rescue), "done quests stay listed");
        assertEquals(QuestLogic.JournalStatus.AVAILABLE, QuestLogic.journalStatus(rescued, hiddenFollowup));
        assertFalse(QuestLogic.listed(rescued, hiddenFollowup), "hidden quests are not listed as available");
        assertTrue(QuestLogic.listed(QuestLogic.start(rescued, hiddenFollowup).log(), hiddenFollowup), "... but once started");
    }

    static QuestDefinition parse(String yaml, String id) { return QuestDefinitionTest.FOLDER.parse(yaml, id); }

    @Test void requirementsOfEveryKindGateTheStart() {
        QuestDefinition harvest = parse("""
                requirements:
                  - skill: farming
                    level: 3
                  - advancement: story/mine_stone
                  - reputation: mira
                    min: 10
                  - clan: true
                    level: 2
                    members: 3
                  - stat: season_week
                    min: 3
                steps:
                  - id: go
                """, "harvest");
        class Player implements Facts {
            int farming = 3, clanLevel = 2, members = 3;
            long reputation = 10, week = 3;
            boolean advancement = true;
            @Override public int skillLevel(String skill) { return skill.equals("farming") ? farming : 0; }
            @Override public boolean advancement(String id) { return advancement && id.equals("minecraft:story/mine_stone"); }
            @Override public long reputation(String npc) { return npc.equals("mira") ? reputation : 0; }
            @Override public int clanLevel() { return clanLevel; }
            @Override public int clanMembers() { return members; }
            @Override public long stat(String name) { return name.equals("season_week") ? week : 0; }
        }
        Player player = new Player();
        QuestLogic.Context context = new QuestLogic.Context(0, Set.of(), player);
        assertNull(QuestLogic.cannotStart(QuestLog.EMPTY, harvest, context), "everything met");
        assertTrue(QuestLogic.listed(QuestLog.EMPTY, harvest, context));
        player.farming = 2;
        assertEquals("needs Farming level 3+ first", QuestLogic.cannotStart(QuestLog.EMPTY, harvest, context));
        assertFalse(QuestLogic.listed(QuestLog.EMPTY, harvest, context), "not listed while a requirement is missing");
        player.farming = 5;
        player.week = 2;
        assertEquals("needs season_week 3+ first", QuestLogic.cannotStart(QuestLog.EMPTY, harvest, context));
        player.week = 4;
        player.reputation = 9;
        assertEquals(List.of(new Requirement(Requirement.Kind.REPUTATION, "mira", 10, Double.POSITIVE_INFINITY)),
                QuestLogic.missing(QuestLog.EMPTY, harvest, context));
        player.reputation = 50;
        player.clanLevel = 0;
        assertEquals(3, QuestLogic.missing(QuestLog.EMPTY, harvest, context).size(), "no clan: clan, level and members missing");
        player.clanLevel = 2;
        player.members = 2;
        assertEquals("needs clan members 3+ first", QuestLogic.cannotStart(QuestLog.EMPTY, harvest, context));
        player.members = 3;
        player.advancement = false;
        assertEquals("needs advancement minecraft:story/mine_stone first", QuestLogic.cannotStart(QuestLog.EMPTY, harvest, context));
    }

    @Test void rewardsComeWithTheFirstCompletionOnlyExceptDailies() {
        QuestDefinition daily = parse("daily: village\nsteps:\n  - id: go\n", "chores");
        assertTrue(QuestLogic.rewarded(arrival, 0));
        assertFalse(QuestLogic.rewarded(arrival, 1), "a repeatable quest rewards only the first time");
        assertTrue(QuestLogic.rewarded(daily, 0));
        assertTrue(QuestLogic.rewarded(daily, 7), "dailies reward every day");
        QuestLog once = done(QuestLog.EMPTY, arrival);
        assertEquals(1, once.entry("arrival").completions());
        assertEquals(2, done(once, arrival).entry("arrival").completions(), "the log counts every completion");
    }

    @Test void dailiesAreOfferedPerDayAndDoneOncePerDay() {
        QuestDefinition daily = parse("daily: village\nsteps:\n  - id: go\n", "chores");
        QuestLogic.Context offered = new QuestLogic.Context(100, Set.of("chores"), Facts.NONE);
        QuestLogic.Context notOffered = new QuestLogic.Context(100, Set.of(), Facts.NONE);
        assertEquals("chores is not offered today", QuestLogic.cannotStart(QuestLog.EMPTY, daily, notOffered));
        assertEquals(QuestLogic.JournalStatus.HIDDEN, QuestLogic.journalStatus(QuestLog.EMPTY, daily, notOffered));
        assertFalse(QuestLogic.listed(QuestLog.EMPTY, daily, notOffered));
        QuestLog started = QuestLogic.start(QuestLog.EMPTY, daily, offered).log();
        assertEquals(100, started.entry("chores").day());
        QuestLog finished = QuestLogic.progress(started, daily, "go", 1).log();
        assertEquals(QuestLogic.JournalStatus.DONE, QuestLogic.journalStatus(finished, daily, offered));
        assertEquals("chores is already done today", QuestLogic.cannotStart(finished, daily, offered));
        QuestLogic.Context tomorrow = new QuestLogic.Context(101, Set.of("chores"), Facts.NONE);
        assertNull(QuestLogic.cannotStart(finished, daily, tomorrow), "again the next day");
        assertEquals(QuestLogic.JournalStatus.AVAILABLE, QuestLogic.journalStatus(finished, daily, tomorrow));
        assertFalse(QuestLogic.expired(started, daily, 100));
        assertTrue(QuestLogic.expired(started, daily, 101), "an active daily ends at the reset");
        assertFalse(QuestLogic.expired(QuestLogic.start(QuestLog.EMPTY, arrival).log(), arrival, 101), "only dailies end");
    }
}
