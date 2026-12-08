package ekuzo.crazyworldprogression.quest;

import com.mojang.serialization.JsonOps;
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
        assertEquals(List.of("arrival"), QuestLogic.missing(QuestLog.EMPTY, rescue));
        assertTrue(QuestLogic.listed(QuestLog.EMPTY, rescue), "locked but not hidden: listed");
        assertFalse(QuestLogic.listed(QuestLog.EMPTY, hiddenFollowup), "hidden until rescue is done");
        QuestLog afterArrival = QuestLogic.complete(QuestLog.EMPTY, arrival).log();
        assertEquals(QuestLogic.JournalStatus.DONE, QuestLogic.journalStatus(afterArrival, arrival));
        assertEquals(QuestLogic.JournalStatus.AVAILABLE, QuestLogic.journalStatus(afterArrival, rescue));
        QuestLog onRescue = QuestLogic.start(afterArrival, rescue).log();
        assertEquals(QuestLogic.JournalStatus.ACTIVE, QuestLogic.journalStatus(onRescue, rescue));
        QuestLog failed = QuestLogic.fail(onRescue, rescue).log();
        assertEquals(QuestLogic.JournalStatus.FAILED, QuestLogic.journalStatus(failed, rescue));
        QuestLog rescued = QuestLogic.complete(onRescue, rescue).log();
        assertTrue(QuestLogic.listed(rescued, hiddenFollowup));
        assertEquals(QuestLogic.JournalStatus.AVAILABLE, QuestLogic.journalStatus(rescued, hiddenFollowup));
    }
}
