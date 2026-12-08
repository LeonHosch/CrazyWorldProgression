package ekuzo.crazyworldprogression.quest;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Quests that branch: next, outcomes, skipped steps, the path taken, and where quests start. */
class QuestBranchTest {
    static final QuestDefinition GARDENER = QuestLogicTest.parse("""
            title: The Gardener
            start:
              npc: gardener
            outcomes:
              kept_seeds:
                text: You kept the seeds.
                rewards:
                  - reputation: gardener
                    amount: -5
              shortcut:
                text: The plant needed no water.
                rewards:
                  - item: minecraft:bread
                    count: 1
            rewards:
              - item: minecraft:emerald
                count: 2
            steps:
              - id: bucket
                type: deliver
                npc: gardener
                item: water_bucket
              - id: seeds
                type: deliver
                npc: gardener
                item: minecraft:wheat_seeds
                count: 5
                next: plant
              - id: detour
                text: Never reached by walking
              - id: plant
                next: end
                outcome: ""
              - id: tea
                text: Drink tea (only by quest_set_step)
                next: end
                outcome: shortcut
            """, "gardener");

    @Test void deliverStepsAndStartsParse() {
        QuestDefinition.Step bucket = GARDENER.step("bucket");
        assertEquals(QuestDefinition.Type.DELIVER, bucket.type());
        assertEquals("minecraft:water_bucket", bucket.target(), "items default to the minecraft namespace");
        assertEquals(5, GARDENER.step("seeds").count());
        assertEquals("gardener", GARDENER.start().npc());
        assertFalse(GARDENER.start().byDialog());
        assertFalse(GARDENER.start().none());
        assertEquals(QuestDefinition.Start.NONE, QuestLogicTest.parse("steps: [{id: a}]", "plain").start());
    }

    @Test void nextSkipsStepsAndEndCompletes() {
        assertEquals("seeds", QuestLogic.following(GARDENER, GARDENER.step("bucket")));
        assertEquals("plant", QuestLogic.following(GARDENER, GARDENER.step("seeds")));
        assertEquals(QuestDefinition.END, QuestLogic.following(GARDENER, GARDENER.step("plant")));

        QuestLog log = QuestLogic.begin(QuestLog.EMPTY, GARDENER, 0).log();
        log = QuestLogic.progress(log, GARDENER, "bucket", 1).log();
        QuestLogic.Change seeds = QuestLogic.progress(log, GARDENER, "seeds", 5);
        assertEquals("plant", seeds.step(), "next jumps over detour");
        QuestLogic.Change plant = QuestLogic.progress(seeds.log(), GARDENER, "plant", 1);
        assertTrue(plant.completed(), "next: end completes although steps follow in the list");
        QuestLog.Entry entry = plant.log().entry("gardener");
        assertEquals(List.of("bucket", "seeds", "plant"), entry.path(), "only the steps taken");
        assertEquals("", entry.outcome());
        assertEquals(GARDENER.rewards(), GARDENER.rewardsFor(entry.outcome()));
    }

    @Test void skippingAStepLeavesItOffThePath() {
        QuestLog log = QuestLogic.begin(QuestLog.EMPTY, GARDENER, 0).log();
        // Farming 4: "the plant is overwatered anyway" skips the bucket.
        log = QuestLogic.setStep(log, GARDENER, "seeds").log();
        log = QuestLogic.progress(log, GARDENER, "seeds", 5).log();
        assertEquals(List.of("seeds"), log.entry("gardener").path());
        assertEquals("plant", log.entry("gardener").step());
    }

    @Test void stepOutcomesAndCompletingWithAnOutcome() {
        QuestLog log = QuestLogic.begin(QuestLog.EMPTY, GARDENER, 0).log();
        log = QuestLogic.setStep(log, GARDENER, "tea").log();
        QuestLogic.Change tea = QuestLogic.progress(log, GARDENER, "tea", 1);
        assertTrue(tea.completed());
        assertEquals("shortcut", tea.log().entry("gardener").outcome());
        assertEquals("minecraft:bread", GARDENER.rewardsFor("shortcut").getFirst().id());

        QuestLog kept = QuestLogic.begin(QuestLog.EMPTY, GARDENER, 0).log();
        kept = QuestLogic.progress(kept, GARDENER, "bucket", 1).log();
        QuestLogic.Change change = QuestLogic.complete(kept, GARDENER, 0, "kept_seeds");
        QuestLog.Entry entry = change.log().entry("gardener");
        assertEquals("kept_seeds", entry.outcome());
        assertEquals(List.of("bucket"), entry.path());
        assertEquals(-5, GARDENER.rewardsFor("kept_seeds").getFirst().amount());
        assertThrows(IllegalArgumentException.class, () -> QuestLogic.complete(kept(), GARDENER, 0, "nonsense"));
    }

    private static QuestLog kept() { return QuestLogic.begin(QuestLog.EMPTY, GARDENER, 0).log(); }

    @Test void pathAndOutcomeAreSaved() {
        QuestLog log = QuestLogic.begin(QuestLog.EMPTY, GARDENER, 0).log();
        log = QuestLogic.progress(log, GARDENER, "bucket", 1).log();
        log = QuestLogic.complete(log, GARDENER, 0, "kept_seeds").log();
        QuestLog read = QuestLog.CODEC.parse(JsonOps.INSTANCE, QuestLog.CODEC.encodeStart(JsonOps.INSTANCE, log).getOrThrow())
                .getOrThrow();
        assertEquals(log.entry("gardener"), read.entry("gardener"));
    }

    @Test void restartingClearsThePath() {
        QuestDefinition again = QuestLogicTest.parse("repeatable: true\nsteps: [{id: a}, {id: b}]", "again");
        QuestLog log = QuestLogic.begin(QuestLog.EMPTY, again, 0).log();
        log = QuestLogic.progress(log, again, "a", 1).log();
        log = QuestLogic.progress(log, again, "b", 1).log();
        assertEquals(List.of("a", "b"), log.entry("again").path());
        log = QuestLogic.begin(log, again, 1).log();
        assertEquals(List.of(), log.entry("again").path());
        assertEquals(1, log.entry("again").completions());
    }

    @Test void badBranchesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> QuestLogicTest.parse("steps: [{id: a, next: nowhere}]", "x"));
        assertThrows(IllegalArgumentException.class, () -> QuestLogicTest.parse("steps: [{id: a, next: end, outcome: odd}]", "x"));
        assertThrows(IllegalArgumentException.class, () -> QuestLogicTest.parse("steps: [{id: end}]", "x"));
        assertThrows(IllegalArgumentException.class, () -> QuestLogicTest.parse("steps: [{id: a, type: deliver, npc: g}]", "x"),
                "deliver needs item");
        assertThrows(IllegalArgumentException.class, () -> QuestLogicTest.parse("start: {npc: a, dungeon: b}\nsteps: [{id: a}]", "x"),
                "one kind of start");
    }

    @Test void harvestStepsAndItemMatchingIgnoreQualityUnlessAsked() {
        QuestDefinition farm = QuestLogicTest.parse("""
                steps:
                  - id: harvest
                    type: harvest
                    crop: wheat
                    count: 10
                  - id: bring
                    type: deliver
                    npc: mira
                    item: wheat
                    count: 10
                  - id: fine
                    type: deliver
                    npc: mira
                    item: "#minecraft:flowers"
                    min_quality: Fine
                """, "farm");
        QuestDefinition.Step harvest = farm.step("harvest");
        assertEquals(QuestDefinition.Type.HARVEST, harvest.type());
        assertEquals("minecraft:wheat", harvest.target());
        assertTrue(QuestLogic.killMatches(harvest.target(), java.util.Set.of("minecraft:wheat", "wheat")));
        assertFalse(QuestLogic.killMatches(harvest.target(), java.util.Set.of("minecraft:carrots", "carrots")));

        QuestDefinition.Step bring = farm.step("bring");
        assertEquals("", bring.minQuality());
        assertTrue(QuestLogic.itemMatches(bring.target(), "minecraft:wheat", List.of()));
        assertFalse(QuestLogic.itemMatches(bring.target(), "minecraft:wheat_seeds", List.of()));
        for (int quality = -1; quality <= 4; quality++)
            assertTrue(QuestLogic.qualityEnough(bring.minQuality(), quality), "every quality counts without min_quality");

        QuestDefinition.Step fine = farm.step("fine");
        assertEquals("#minecraft:flowers", fine.target());
        assertEquals("fine", fine.minQuality());
        assertTrue(QuestLogic.itemMatches(fine.target(), "minecraft:poppy", List.of("minecraft:flowers")));
        assertFalse(QuestLogic.itemMatches(fine.target(), "minecraft:wheat", List.of("minecraft:crops")));
        assertFalse(QuestLogic.qualityEnough("fine", -1), "no quality counts as normal");
        assertFalse(QuestLogic.qualityEnough("fine", 1));
        assertTrue(QuestLogic.qualityEnough("fine", 2));
        assertTrue(QuestLogic.qualityEnough("fine", 4));

        assertThrows(IllegalArgumentException.class, () -> QuestLogicTest.parse("steps: [{id: a, type: harvest}]", "x"), "needs crop");
        assertThrows(IllegalArgumentException.class,
                () -> QuestLogicTest.parse("steps: [{id: a, type: deliver, npc: m, item: wheat, min_quality: shiny}]", "x"));
    }

    @Test void placeStartsParseAndContainPlayers() {
        QuestDefinition place = QuestLogicTest.parse("""
                start:
                  location: {x: 10, z: 20, radius: 4}
                  offer: true
                steps: [{id: a}]
                """, "place");
        assertTrue(place.start().offer());
        assertTrue(place.start().inside("minecraft:overworld", 12, 70, 21));
        assertFalse(place.start().inside("minecraft:overworld", 20, 70, 21));
        assertFalse(place.start().inside("minecraft:the_nether", 12, 70, 21));

        QuestDefinition box = QuestLogicTest.parse("""
                start:
                  box: {from: {x: 5, y: 60, z: 5}, to: {x: 0, y: 64, z: 0}}
                steps: [{id: a}]
                """, "box");
        assertTrue(box.start().inside("minecraft:overworld", 5.5, 64.9, 0.2), "both corners count");
        assertFalse(box.start().inside("minecraft:overworld", 6.1, 62, 2));
        assertEquals(3, box.start().box().centerX());

        QuestDefinition dungeon = QuestLogicTest.parse("start: {dungeon: crypt}\nsteps: [{id: a}]", "dungeon");
        assertEquals("crypt", dungeon.start().dungeon());
        assertFalse(dungeon.start().inside("minecraft:overworld", 0, 0, 0));
    }
}
