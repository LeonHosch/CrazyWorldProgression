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
                steps:
                  - id: walk
                    type: reach
                    location: {x: 10, y: 64, z: -5.5, radius: 3}
                  - id: talk
                    type: talk
                    npc: mira
                    location: {x: 0, y: 70, z: 0, dimension: the_nether}
                """, "well");
        assertEquals(new QuestDefinition.Journal("The Miller", 2, true, "Mira at the gate"), quest.journal());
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

    @Test
    void collectStepWithArea() {
        QuestDefinition quest = FOLDER.parse("""
                steps:
                  - id: herbs
                    type: collect
                    item: allium
                    count: 3
                    area: {x: 100, z: -50, radius: 20}
                  - id: camp
                    type: kill
                    entity: minecraft:zombie
                    area: {from: {x: 0, z: 0}, to: {x: 9, z: 19}, dimension: the_nether}
                """, "search");
        QuestDefinition.Step herbs = quest.step("herbs");
        assertEquals(QuestDefinition.Type.COLLECT, herbs.type());
        assertEquals("minecraft:allium", herbs.target());
        assertTrue(herbs.inArea("minecraft:overworld", 110, -50));
        assertFalse(herbs.inArea("minecraft:overworld", 130, -50));
        assertFalse(herbs.inArea("minecraft:the_nether", 100, -50));
        QuestDefinition.Step camp = quest.step("camp");
        assertTrue(camp.inArea("minecraft:the_nether", 9.5, 19.5));
        assertFalse(camp.inArea("minecraft:the_nether", 10, 5));
        assertEquals(5, camp.area().centerX());
        assertTrue(quest.step("herbs").area().round());
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("steps:\n  - type: collect\n", "bad"));
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("steps:\n  - type: script\n    area: {x: 1, z: 2}\n", "bad"));
    }

    @Test
    void areaShownAt() {
        QuestDefinition quest = FOLDER.parse("""
                steps:
                  - id: herbs
                    type: collect
                    item: allium
                    area: {x: 100, z: -50, radius: 20, shown_at: {x: 115, z: -40}}
                  - id: camp
                    type: script
                    area: {from: {x: 0, z: 0}, to: {x: 9, z: 19}, shown_at: {x: 50, z: 50}}
                  - id: plain
                    type: script
                    area: {x: 1, z: 2, radius: 3}
                """, "shown");
        QuestDefinition.Area herbs = quest.step("herbs").area();
        assertTrue(herbs.moved());
        // What counts stays at x/z; only the shown circle moves.
        assertEquals(100, herbs.centerX());
        assertTrue(quest.step("herbs").inArea("minecraft:overworld", 85, -50));
        assertEquals(115, herbs.shown().centerX());
        assertEquals(-40, herbs.shown().centerZ());
        assertEquals(20, herbs.shown().sizeX());
        QuestDefinition.Area camp = quest.step("camp").area().shown();
        assertEquals(50, camp.centerX());
        assertEquals(50, camp.centerZ());
        assertEquals(10, camp.sizeX());
        assertEquals(20, camp.sizeZ());
        QuestDefinition.Area plain = quest.step("plain").area();
        assertFalse(plain.moved());
        assertSame(plain, plain.shown());
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "steps:\n  - type: script\n    area: {x: 1, z: 2, radius: 3, shown_at: {x: 4}}\n", "bad"), "shown_at without z");
    }

    @Test
    void searchStep() {
        QuestDefinition quest = FOLDER.parse("""
                steps:
                  - id: ruins
                    text: Investigate the ruins
                    type: search
                    area: {x: 410, z: 75, radius: 40}
                    finds:
                      - name: Diary
                        item: writable_book
                      - name: Skeleton
                        block: minecraft:skeleton_skull
                      - name: Sword
                        entity: minecraft:armor_stand
                      - name: Herbs
                        item: "#flowers"
                """, "ruins");
        QuestDefinition.Step ruins = quest.step("ruins");
        assertEquals(QuestDefinition.Type.SEARCH, ruins.type());
        assertEquals(4, ruins.count());
        assertEquals(List.of(new QuestDefinition.Find("Diary", "item", "minecraft:writable_book"),
                new QuestDefinition.Find("Skeleton", "block", "minecraft:skeleton_skull"),
                new QuestDefinition.Find("Sword", "entity", "minecraft:armor_stand"),
                new QuestDefinition.Find("Herbs", "item", "#minecraft:flowers")), ruins.finds());
        assertTrue(quest.step("ruins").inArea("minecraft:overworld", 420, 80));
        assertEquals(List.of(), rescue().step("wolves").finds());
    }

    @Test
    void searchStepErrors() {
        String finds = "    finds:\n      - name: Diary\n        item: writable_book\n";
        assertDoesNotThrow(() -> FOLDER.parse("steps:\n  - type: search\n    area: {x: 1, z: 2, radius: 3}\n" + finds, "ok"));
        IllegalArgumentException noArea = assertThrows(IllegalArgumentException.class,
                () -> FOLDER.parse("steps:\n  - type: search\n" + finds, "bad"));
        assertTrue(noArea.getMessage().contains("needs area"), noArea.getMessage());
        IllegalArgumentException noFinds = assertThrows(IllegalArgumentException.class,
                () -> FOLDER.parse("steps:\n  - type: search\n    area: {x: 1, z: 2, radius: 3}\n", "bad"));
        assertTrue(noFinds.getMessage().contains("needs finds"), noFinds.getMessage());
        String area = "steps:\n  - type: search\n    area: {x: 1, z: 2, radius: 3}\n    finds:\n";
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(area + "      - item: stick\n", "bad"), "no name");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(area + "      - name: Stick\n", "bad"), "no kind");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                area + "      - name: Stick\n        item: stick\n        block: stone\n", "bad"), "two kinds");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                area + "      - name: Stick\n        item: stick\n      - name: stick\n        item: stone\n", "bad"), "name twice");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "steps:\n  - type: kill\n    entity: zombie\n" + finds, "bad"), "finds on a kill step");
    }

    @Test
    void searchFindsInTheLog() {
        QuestLog log = QuestLog.EMPTY.with("ruins_quest", new QuestLog.Entry(QuestLog.Status.ACTIVE, "ruins", 2, 0))
                .var(QuestLog.searchKey("ruins_quest", "ruins"), "0,2")
                .var(QuestLog.searchKey("ruins_quest", "old"), "1")
                .var("other", "x");
        assertEquals(java.util.Set.of(0, 2), log.found("ruins_quest", "ruins"));
        QuestLog clean = log.withoutStaleSearches();
        assertEquals(java.util.Set.of("search.ruins_quest.ruins", "other"), clean.vars().keySet());
        // A step entered anew (progress 0) has found nothing yet.
        QuestLog fresh = clean.with("ruins_quest", new QuestLog.Entry(QuestLog.Status.ACTIVE, "ruins", 0, 0));
        assertTrue(fresh.found("ruins_quest", "ruins").isEmpty());
        // Done: the finds go.
        QuestLog done = clean.with("ruins_quest", new QuestLog.Entry(QuestLog.Status.COMPLETED, "", 0, 1));
        assertEquals(java.util.Set.of("other"), done.withoutStaleSearches().vars().keySet());
        assertEquals("0,1,3", QuestLog.foundValue(List.of(3, 0, 1)));
    }

    @Test
    void placedFinds() {
        QuestDefinition quest = FOLDER.parse("""
                steps:
                  - id: ruins
                    type: search
                    area: {x: 0, z: 0, radius: 40}
                    finds:
                      - name: Diary
                        item: writable_book
                        at: {x: 3, y: 64, z: -5.5}
                        pages: ["Day one", "Day two"]
                      - name: Sword
                        item: iron_sword
                        at: {x: 10, y: 65, z: 2}
                        on: wall
                        facing: west
                        keep: true
                      - name: Skull
                        block: skeleton_skull
                """, "ruins");
        List<QuestDefinition.Find> finds = quest.step("ruins").finds();
        assertEquals(new QuestDefinition.Placed(3, 64, -6, false, "", false, List.of("Day one", "Day two"), ""), finds.get(0).placed());
        assertEquals(new QuestDefinition.Placed(10, 65, 2, true, "west", true, List.of(), ""), finds.get(1).placed());
        assertNull(finds.get(2).placed());
        // Where the items sit: on the floor in the middle; on the wall side opposite the facing.
        assertArrayEquals(new double[] {3.5, 64.035, -5.5}, QuestProps.position(finds.get(0).placed()), 1e-9);
        assertArrayEquals(new double[] {10.96, 65.5, 2.5}, QuestProps.position(finds.get(1).placed()), 1e-9);
        assertEquals(90F, QuestProps.yaw("west"));
    }

    @Test
    void placedFindErrors() {
        String step = "steps:\n  - type: search\n    area: {x: 0, z: 0, radius: 10}\n    finds:\n      - name: Thing\n";
        java.util.function.Function<String, String> error = fields -> assertThrows(IllegalArgumentException.class,
                () -> FOLDER.parse(step + fields, "bad")).getMessage();
        assertTrue(error.apply("        block: stone\n        at: {x: 1, y: 2, z: 3}\n").contains("needs item"));
        assertTrue(error.apply("        item: \"#flowers\"\n        at: {x: 1, y: 2, z: 3}\n").contains("not a tag"));
        assertTrue(error.apply("        item: stick\n        at: {x: 1, z: 3}\n").contains("numbers x, y and z"));
        assertTrue(error.apply("        item: stick\n        at: {x: 1, y: 2, z: 3}\n        on: ceiling\n").contains("ground or wall"));
        assertTrue(error.apply("        item: stick\n        at: {x: 1, y: 2, z: 3}\n        on: wall\n").contains("needs facing"));
        assertTrue(error.apply("        item: stick\n        at: {x: 50, y: 2, z: 3}\n").contains("outside"));
        assertTrue(error.apply("        item: stick\n        at: {x: 1, y: 2, z: 3}\n        pages: [hi]\n").contains("writable_book"));
        assertTrue(error.apply("        item: stick\n        keep: true\n").contains("only goes with at"));
    }

    @Test
    void questItemRules() {
        QuestItems.Tag tag = new QuestItems.Tag("ruins_quest", "ruins", "Diary", false);
        assertEquals(tag, QuestItems.Tag.read(tag.write()));
        QuestItems.Tag kept = new QuestItems.Tag("ruins_quest", "ruins", "Sword", true);
        assertEquals(kept, QuestItems.Tag.read(kept.write()));
        assertNull(QuestItems.Tag.read(new net.minecraft.nbt.CompoundTag()));
        // Removed when its own quest ends, unless keep.
        assertTrue(tag.removedWhenEnded("ruins_quest"));
        assertFalse(tag.removedWhenEnded("other"));
        assertFalse(kept.removedWhenEnded("ruins_quest"));
        // Lost: a found placed find whose item is not carried; other finds never count as lost.
        List<QuestDefinition.Find> finds = List.of(
                new QuestDefinition.Find("Diary", "item", "minecraft:writable_book",
                        new QuestDefinition.Placed(0, 0, 0, false, "", false, List.of(), "")),
                new QuestDefinition.Find("Skull", "block", "minecraft:skeleton_skull"),
                new QuestDefinition.Find("Sword", "item", "minecraft:iron_sword",
                        new QuestDefinition.Placed(1, 0, 0, true, "west", false, List.of(), "")));
        assertEquals(List.of(), QuestItems.lost(finds, java.util.Set.of(0, 1), java.util.Set.of("Diary")));
        assertEquals(List.of("Diary"), QuestItems.lost(finds, java.util.Set.of(0, 1), java.util.Set.of()));
        assertEquals(List.of("Sword"), QuestItems.lost(finds, java.util.Set.of(2), java.util.Set.of("Diary")));
        assertEquals(List.of(), QuestItems.lost(finds, java.util.Set.of(), java.util.Set.of()));
    }
}
