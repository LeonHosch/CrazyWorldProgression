package ekuzo.crazyworldprogression.api.effects;

import ekuzo.crazyworldprogression.mobforge.script.MobScriptCode;
import ekuzo.crazyworldprogression.npc.NpcDefinition;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The effect registry: built-in ids, other mods' ids, settings, and the checks when scripts and NPC files load. */
class VisualEffectsTest {
    @Test void builtInEffectsAreKnown() {
        for (String id : new String[]{"lightning", "explosion", "smoke", "poof", "portal", "flame", "soul_fire", "end_rod",
                "totem", "dragon_breath", "firework", "magic", "thunder", "explosion_sound", "teleport_sound", "sound"})
            assertTrue(VisualEffects.exists(id), id);
        assertEquals("lightning", VisualEffects.Use.parse("cwp:lightning").id());
        assertEquals("portal", VisualEffects.Use.parse(" Portal ").id());
        assertNull(VisualEffects.Use.parse("none"));
        assertNull(VisualEffects.Use.parse(""));
        assertTrue(VisualEffects.ids().contains("dragon_breath"));
    }

    @Test void unknownEffectsFail() {
        var error = assertThrows(IllegalArgumentException.class, () -> VisualEffects.Use.parse("lightnin"));
        assertTrue(error.getMessage().startsWith("unknown effect lightnin (known: "), error.getMessage());
    }

    @Test void settingsAreRead() {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("id", "portal");
        spec.put("count", 120L);
        spec.put("radius", 1.5);
        spec.put("sound", "minecraft:entity.evoker.cast_spell");
        spec.put("delay", 20L);
        VisualEffects.Use use = VisualEffects.Use.parse(spec);
        assertEquals(new VisualEffects.Use("portal", new VisualEffects.Params(120, 1.5, "minecraft:entity.evoker.cast_spell"), 20), use);
        assertEquals(-1, VisualEffects.Use.parse("portal").delay());
        spec.put("speed", 3);
        assertThrows(IllegalArgumentException.class, () -> VisualEffects.Use.parse(spec));
        assertThrows(IllegalArgumentException.class, () -> VisualEffects.Use.parse(Map.of("id", "portal", "count", -1)));
        assertThrows(IllegalArgumentException.class, () -> VisualEffects.Use.parse(Map.of("count", 3)));
    }

    @Test void otherModsRegisterWithTheirNamespace() {
        VisualEffects.register("testmod:sparkle", new VisualEffects.Effect() {
            @Override public void play(net.minecraft.server.level.ServerLevel level, net.minecraft.world.phys.Vec3 at,
                                       VisualEffects.Params params) { }
            @Override public int delay() { return 30; }
        });
        assertTrue(VisualEffects.exists("testmod:sparkle"));
        assertEquals("testmod:sparkle", VisualEffects.Use.parse("testmod:sparkle").id());
        assertTrue(VisualEffects.ids().indexOf("testmod:sparkle") > VisualEffects.ids().indexOf("totem"));
        assertThrows(IllegalArgumentException.class, () -> VisualEffects.register("sparkle", (level, at, params) -> { }));
        assertThrows(IllegalArgumentException.class, () -> VisualEffects.register("cwp:sparkle", (level, at, params) -> { }));
        assertThrows(IllegalArgumentException.class, () -> VisualEffects.register("minecraft:sparkle", (level, at, params) -> { }));
        // A known namespace with a wrong name fails; a mod that registered nothing (not installed) is left to run time.
        assertThrows(IllegalArgumentException.class, () -> VisualEffects.check("testmod:sparkel"));
        assertDoesNotThrow(() -> VisualEffects.check("othermod:black_hole"));
        assertThrows(IllegalArgumentException.class, () -> VisualEffects.check(Map.of("id", "othermod:black_hole", "count", -5)));
    }

    @Test void scriptsAreCheckedWhenTheyLoad() {
        MobScriptCode code = new MobScriptCode();
        assertDoesNotThrow(() -> code.decode("""
                script fx
                npc_spawn("miller", pos(1, 64, 1), tag="m", effect="lightning")
                npc_despawn("m", effect={"id": "portal", "count": 80, "delay": 10})
                play_effect("totem", pos(1, 64, 1), count=40)
                name = "flame"
                play_effect(name, pos(1, 64, 1))
                npc_despawn("m", effect="none")
                """));
        var error = assertThrows(IllegalArgumentException.class, () -> code.decode("""
                script fx
                wait("1s")
                npc_spawn("miller", pos(1, 64, 1), effect="lightnin")
                """));
        assertTrue(error.getMessage().startsWith("Line 3: npc_spawn() unknown effect lightnin"), error.getMessage());
        error = assertThrows(IllegalArgumentException.class, () -> code.decode("""
                script fx
                play_effect("smok", pos(1, 64, 1))
                """));
        assertTrue(error.getMessage().startsWith("Line 2: play_effect() unknown effect smok"), error.getMessage());
    }

    @Test void npcFilesNameEffectsAndBodies() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("id", "witch");
        fields.put("body", "echelon-core:brazier_witch");
        fields.put("spawn_effect", "lightning");
        fields.put("despawn_effect", "none");
        NpcDefinition definition = NpcDefinition.parse(fields);
        assertEquals("echelon-core:brazier_witch", definition.body());
        assertEquals("lightning", definition.spawnEffect());
        assertEquals("", definition.despawnEffect());
        fields.put("spawn_effect", "lightnin");
        var error = assertThrows(IllegalArgumentException.class, () -> NpcDefinition.parse(fields));
        assertTrue(error.getMessage().startsWith("spawn_effect: unknown effect lightnin"), error.getMessage());
        fields.put("spawn_effect", "poof");
        fields.put("body", "Not A Body!");
        assertThrows(IllegalArgumentException.class, () -> NpcDefinition.parse(fields));
    }
}
