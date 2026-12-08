package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.config.DefinitionFolder;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class QuestDefinitionTest {
    static final String RESCUE = """
            id: rescue_miller
            title: The Missing Miller
            description: He went to the cave.
            requires: [arrival]
            steps:
              - id: ask_guard
                text: Ask the gate guard
                type: talk
                npc: gate_guard
              - id: wolves
                text: Kill wolves
                type: kill
                entity: minecraft:wolf
                count: 3
                rewards:
                  - item: minecraft:bread
                    count: 2
              - id: cave
                text: Clear the first hall
                type: dungeon_phase
                dungeon: miller_cave
                encounter: 1
              - id: protect
                text: Keep the miller alive
                type: defend
                npc: miller
                reset_to: ask_guard
              - id: home
                text: Bring him home
                type: escort
                npc: miller
              - id: report
                text: Report back
                type: talk
                npc: gate_guard
                complete: action
            rewards:
              - currency: crazy-world-progression:gold
                amount: 50
              - skill_xp: fighting
                amount: 200
              - loot_pool: crazy-world-progression:village_chest
            """;
    static final DefinitionFolder<QuestDefinition> FOLDER = new DefinitionFolder<>("quest", Path.of("unused"),
            QuestDefinition::parse, QuestDefinition::id);

    static QuestDefinition rescue() { return FOLDER.parse(RESCUE, "x"); }

    @Test void readsStepsAndRewards() {
        QuestDefinition quest = rescue();
        assertEquals("rescue_miller", quest.id());
        assertEquals("The Missing Miller", quest.title());
        assertEquals(List.of("arrival"), quest.requires());
        assertFalse(quest.repeatable());
        assertEquals(List.of("ask_guard", "wolves", "cave", "protect", "home", "report"), quest.stepIds());
        QuestDefinition.Step wolves = quest.step("wolves");
        assertEquals(QuestDefinition.Type.KILL, wolves.type());
        assertEquals("minecraft:wolf", wolves.target());
        assertEquals(3, wolves.count());
        assertEquals(List.of(new QuestDefinition.Reward("item", "minecraft:bread", 2)), wolves.rewards());
        assertEquals("miller_cave", quest.step("cave").dungeon());
        assertEquals("ask_guard", quest.step("protect").resetTo());
        assertTrue(quest.step("ask_guard").completeOnOpen());
        assertFalse(quest.step("report").completeOnOpen());
        assertEquals(List.of(new QuestDefinition.Reward("currency", "crazy-world-progression:gold", 50),
                new QuestDefinition.Reward("skill_xp", "fighting", 200),
                new QuestDefinition.Reward("loot_pool", "crazy-world-progression:village_chest", 1)), quest.rewards());
    }

    @Test void rejectsBrokenQuests() {
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("title: Empty\n", "a"), "no steps");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("steps:\n  - type: talk\n", "a"), "talk without npc");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("steps:\n  - type: kill\n", "a"), "kill without entity");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("steps:\n  - type: fly\n", "a"), "unknown type");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("steps:\n  - id: a\n  - id: a\n", "a"), "same id twice");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("steps:\n  - id: a\n    reset_to: b\n", "a"), "reset_to unknown");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("steps:\n  - id: a\nrewards:\n  - gold: 5\n", "a"), "unknown reward");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("requires: [a]\nsteps:\n  - id: s\n", "a"), "requires itself");
    }

    @Test void stepsWithoutIdOrTypeAreScriptSteps() {
        QuestDefinition quest = FOLDER.parse("steps:\n  - text: Wait for the signal\n", "signal");
        assertEquals("step1", quest.steps().getFirst().id());
        assertEquals(QuestDefinition.Type.SCRIPT, quest.steps().getFirst().type());
    }

    @Test void readsJournalFieldsLocationsAndReachSteps() {
        QuestDefinition quest = FOLDER.parse("""
                id: well
                chain: The Miller
                order: 2
                hidden: true
                giver: Mira at the gate
                journal_start: true
                steps:
                  - id: walk
                    type: reach
                    location: {x: 10, y: 64, z: -5.5, radius: 3}
                  - id: talk
                    type: talk
                    npc: mira
                    location: {x: 0, y: 70, z: 0, dimension: the_nether}
                """, "well");
        assertEquals(new QuestDefinition.Journal("The Miller", 2, true, "Mira at the gate", true), quest.journal());
        QuestDefinition.Location walk = quest.step("walk").location();
        assertEquals(new QuestDefinition.Location("minecraft:overworld", 10, 64, -5.5, 3), walk);
        assertTrue(walk.contains("minecraft:overworld", 12, 64, -5));
        assertFalse(walk.contains("minecraft:overworld", 14, 64, -5), "outside the radius");
        assertFalse(walk.contains("minecraft:the_nether", 10, 64, -5.5), "other dimension");
        assertEquals("minecraft:the_nether", quest.step("talk").location().dimension());
        assertEquals(QuestDefinition.Location.DEFAULT_RADIUS, quest.step("talk").location().radius());
        assertEquals(QuestDefinition.Journal.NONE, rescue().journal());
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("steps:\n  - type: reach\n", "a"), "reach without location");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "steps:\n  - type: reach\n    location: {x: 1, y: 2}\n", "a"), "location without z");
        QuestDefinition.Location anyHeight = FOLDER.parse("steps:\n  - type: reach\n    location: {x: 1, z: 2}\n", "a")
                .steps().getFirst().location();
        assertTrue(Double.isNaN(anyHeight.y()));
        assertTrue(anyHeight.contains("minecraft:overworld", 1, 200, 2), "without y any height counts");
    }

    @Test void readsScopeDailyRequirementsAndNewRewards() {
        QuestDefinition quest = FOLDER.parse("""
                requires: [intro]
                requirements:
                  - skill: farming
                    level: 3
                scope: clan
                daily: Village
                steps:
                  - id: go
                rewards:
                  - reputation: Mira
                    amount: -5
                  - clan_xp: 200
                """, "harvest");
        assertTrue(quest.clan());
        assertTrue(quest.isDaily());
        assertEquals("village", quest.daily());
        assertEquals(List.of(ekuzo.crazyworldprogression.requirements.Requirement.quest("intro"),
                new ekuzo.crazyworldprogression.requirements.Requirement(ekuzo.crazyworldprogression.requirements.Requirement.Kind.SKILL,
                        "farming", 3, Double.POSITIVE_INFINITY)), quest.requirements());
        assertEquals(List.of(new QuestDefinition.Reward("reputation", "mira", -5), new QuestDefinition.Reward("clan_xp", "", 200)),
                quest.rewards());
        assertTrue(quest.rewards().get(1).forClan());
        assertEquals("200 clan XP", quest.rewards().get(1).describe());
        assertEquals("daily", FOLDER.parse("daily: true\nsteps:\n  - id: go\n", "a").daily());
        assertFalse(rescue().isDaily());
        assertFalse(rescue().clan());
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("scope: guild\nsteps:\n  - id: go\n", "a"), "unknown scope");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "steps:\n  - id: go\nrewards:\n  - reputation: mira\n    amount: 0\n", "a"), "reputation 0");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "requirements:\n  - quest: a\nsteps:\n  - id: go\n", "a"), "requires itself");
    }
}
