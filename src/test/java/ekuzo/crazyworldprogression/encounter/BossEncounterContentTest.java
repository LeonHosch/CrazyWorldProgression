package ekuzo.crazyworldprogression.encounter;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentEntry;
import ekuzo.crazyworldprogression.content.ContentRefs;
import ekuzo.crazyworldprogression.content.ContentSection;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Area;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Boss;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Encounter;
import ekuzo.crazyworldprogression.worldboundary.restriction.Restriction;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BossEncounterContentTest {
    private static final String JSON = """
            {"id": "cwp:crypt", "name": "The Crypt",
             "area": {"dimension": "minecraft:overworld", "shape": "cube", "x": 10.5, "y": 64, "z": -3,
                      "size_x": 20, "size_y": 12, "size_z": 16},
             "bosses": [{"type": "minecraft:zombie", "x": 10, "y": 64, "z": -3, "yaw": 90}],
             "loot_pools": ["cwp:crypt_loot", "cwp:other"], "respawn_seconds": 600}
            """;

    @Test
    void codecRoundTripKeepsEverything() {
        Encounter encounter = Encounter.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(JSON)).getOrThrow();
        assertEquals(Identifier.parse("cwp:crypt"), encounter.id());
        assertEquals(new Area(Identifier.parse("minecraft:overworld"), Restriction.Shape.CUBE, 10.5, 64, -3, 20, 12, 16),
                encounter.area());
        assertEquals(List.of(new Boss(Identifier.parse("minecraft:zombie"), 10, 64, -3, 90)), encounter.bosses());
        assertEquals(600, encounter.respawnSeconds());
        assertEquals(Encounter.DEFAULT_AGGRO_RADIUS, encounter.aggroRadius());

        Encounter again = Encounter.CODEC.parse(JsonOps.INSTANCE,
                Encounter.CODEC.encodeStart(JsonOps.INSTANCE, encounter).getOrThrow()).getOrThrow();
        assertEquals(encounter.id(), again.id());
        assertEquals(encounter.name(), again.name());
        assertEquals(encounter.area(), again.area());
        assertEquals(encounter.bosses(), again.bosses());
        assertEquals(encounter.lootPools(), again.lootPools());
        assertEquals(encounter.respawnSeconds(), again.respawnSeconds());
        assertEquals(encounter.protectionMargin(), again.protectionMargin());
    }

    @Test
    void roundAreasUseTheirRadiusEverywhere() {
        Area sphere = new Area(Identifier.parse("minecraft:overworld"), Restriction.Shape.SPHERE, 0, 0, 0, 9, 1, 2);
        assertEquals(9, sphere.sizeY());
        assertEquals(9, sphere.sizeZ());
    }

    @Test
    void renamedEncounterFollowsRenamedLootPools() {
        ContentSection section = BossEncounterContent.encounters();
        ContentEntry entry = ContentEntry.text("boss_encounter", "cwp:crypt", "json", JSON);
        assertEquals(List.of(new ContentRefs.Ref("loot_pool", "cwp:crypt_loot"), new ContentRefs.Ref("loot_pool", "cwp:other")),
                section.references(entry));
        ContentEntry renamed = section.rewrite(entry, "cwp:crypt_2",
                (kind, id) -> kind.equals("loot_pool") && id.equals("cwp:crypt_loot") ? "cwp:crypt_loot_2" : id);
        JsonObject json = CodecSection.json(renamed);
        assertEquals("cwp:crypt_2", renamed.id());
        assertEquals("cwp:crypt_2", json.get("id").getAsString());
        assertEquals("cwp:crypt_loot_2", json.getAsJsonArray("loot_pools").get(0).getAsString());
        assertEquals("cwp:other", json.getAsJsonArray("loot_pools").get(1).getAsString());
        section.check(null, renamed);
    }
}
