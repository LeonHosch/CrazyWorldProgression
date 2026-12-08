package ekuzo.crazyworldprogression.npc;

import ekuzo.crazyworldprogression.config.DefinitionFolder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NpcDefinitionTest {
    private final DefinitionFolder<NpcDefinition> folder = new DefinitionFolder<>("NPC", Path.of("unused"),
            NpcDefinition::parse, NpcDefinition::id);

    @Test void readsAllFields() {
        NpcDefinition guard = folder.parse("""
                id: gate_guard
                name: Gate Guard
                skin: echelon:textures/entity/npc/guard.png
                slim: true
                dialog: guard_intro
                mode: escort
                health: 40
                equipment:
                  mainhand: minecraft:iron_sword
                  head: minecraft:iron_helmet
                """, "ignored");
        assertEquals("gate_guard", guard.id());
        assertEquals("Gate Guard", guard.name());
        assertEquals("echelon:textures/entity/npc/guard.png", guard.skin());
        assertTrue(guard.slim());
        assertEquals("guard_intro", guard.dialog());
        assertEquals(40, guard.health());
        assertEquals(Map.of("mainhand", "minecraft:iron_sword", "head", "minecraft:iron_helmet"), guard.equipment());
        assertEquals(new NpcSettings(NpcSettings.Movement.GOTO, NpcSettings.Vulnerability.DOWNABLE, NpcSettings.Combat.DEFENSIVE),
                guard.settings());
    }

    @Test void fileNameIsTheIdAndNameDefaultsToIt() {
        NpcDefinition miller = folder.parse("health: 10\n", "miller");
        assertEquals("miller", miller.id());
        assertEquals("miller", miller.name());
        assertEquals("", miller.skin());
        assertEquals(NpcSettings.NORMAL, miller.settings());
    }

    @Test void readsReputation() {
        assertEquals(NpcDefinition.Reputation.OFF, folder.parse("health: 10\n", "a").reputation());
        assertEquals(NpcDefinition.Reputation.OFF, folder.parse("reputation: false\n", "a").reputation());
        NpcDefinition.Reputation on = folder.parse("reputation: true\n", "a").reputation();
        assertEquals(new NpcDefinition.Reputation(true, 0, NpcDefinition.Reputation.DEFAULT_MAX), on);
        assertEquals(1000, on.clamp(5000));
        assertEquals(0, on.clamp(-5));
        NpcDefinition.Reputation wide = folder.parse("reputation: {min: -100, max: 50}\n", "a").reputation();
        assertEquals(-100, wide.clamp(-500));
        assertThrows(IllegalArgumentException.class, () -> folder.parse("reputation: {min: 5, max: 50}\n", "a"), "must start at 0");
    }

    @Test void rejectsBadValues() {
        assertThrows(IllegalArgumentException.class, () -> folder.parse("mode: dancing\n", "a"));
        assertThrows(IllegalArgumentException.class, () -> folder.parse("health: -3\n", "a"));
        assertThrows(IllegalArgumentException.class, () -> folder.parse("equipment:\n  belt: minecraft:stick\n", "a"));
        assertThrows(IllegalArgumentException.class, () -> folder.parse("skin: Not A Texture\n", "a"));
        assertThrows(IllegalArgumentException.class, () -> folder.parse("id: Bad Id!\n", "a"));
    }

    @Test void reloadSkipsBrokenFilesAndKeepsTheirProblem(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("guard.yml"), "name: Guard\n");
        Files.writeString(dir.resolve("broken.yml"), "mode: flying\n");
        Files.writeString(dir.resolve("notes.txt"), "not yaml");
        DefinitionFolder<NpcDefinition> npcs = new DefinitionFolder<>("NPC", dir, NpcDefinition::parse, NpcDefinition::id);
        assertEquals(1, npcs.reload());
        assertEquals("Guard", npcs.get("guard").name());
        assertEquals(1, npcs.problems().size());
        assertTrue(npcs.problems().getFirst().startsWith("broken.yml"));
    }
}
