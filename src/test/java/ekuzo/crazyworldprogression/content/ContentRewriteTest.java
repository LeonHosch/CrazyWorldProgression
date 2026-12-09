package ekuzo.crazyworldprogression.content;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import ekuzo.crazyworldprogression.loot.LootContent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContentRewriteTest {
    private static UnaryOperator<String> rename(String from, String to) {
        return value -> value.equals(from) ? to : value;
    }

    @Test
    void yamlKeepsLayoutAndChangesOnlyRenamedIds() {
        String quest = """
                id: rescue_miller   # the quest
                requires: [arrival, other]
                start:
                  npc: gate_guard
                steps:
                  - id: ask
                    npc: gate_guard
                requirements:
                  - quest: arrival
                needs:
                - arrival
                rewards:
                  - loot_pool: cwp:village
                    rolls: 2
                """;
        String changed = YamlRefs.renameTopId(YamlRefs.rewrite(quest, Map.of(
                "requires", rename("arrival", "arrival_2"), "quest", rename("arrival", "arrival_2"),
                "needs", rename("arrival", "arrival_2"), "npc", rename("gate_guard", "gate_guard_2"),
                "loot_pool", rename("cwp:village", "cwp:village_2"))), "rescue_miller_2");
        assertEquals("""
                id: rescue_miller_2   # the quest
                requires: [arrival_2, other]
                start:
                  npc: gate_guard_2
                steps:
                  - id: ask
                    npc: gate_guard_2
                requirements:
                  - quest: arrival_2
                needs:
                - arrival_2
                rewards:
                  - loot_pool: cwp:village_2
                    rolls: 2
                """, changed);
    }

    @Test
    void scriptCallsInDialogCodeFollowRenamedQuests() {
        assertEquals("do: quest_start(\"arrival_2\") and quest_done('arrival_2') or quest_done(\"other\")",
                YamlRefs.rewriteCalls("do: quest_start(\"arrival\") and quest_done('arrival') or quest_done(\"other\")",
                        "quest_", rename("arrival", "arrival_2")));
    }

    @Test
    void jsonPathsFilterListItemsAndMapValues() {
        JsonObject json = JsonParser.parseString("""
                {"entries": [{"kind": "pool", "target": "a:x"}, {"kind": "item", "target": "a:x"}],
                 "locations": {"one": {"pocket": "a:p"}, "two": {"pocket": "a:q"}}}
                """).getAsJsonObject();
        JsonPaths.replace(json, "entries[kind=pool].target", rename("a:x", "a:x_2"));
        JsonPaths.replace(json, "locations{}.pocket", rename("a:p", "a:p_2"));
        assertEquals("a:x_2", json.getAsJsonArray("entries").get(0).getAsJsonObject().get("target").getAsString());
        assertEquals("a:x", json.getAsJsonArray("entries").get(1).getAsJsonObject().get("target").getAsString());
        assertEquals("a:p_2", json.getAsJsonObject("locations").getAsJsonObject("one").get("pocket").getAsString());
        assertEquals("a:q", json.getAsJsonObject("locations").getAsJsonObject("two").get("pocket").getAsString());
    }

    @Test
    void renamedLootPoolKeepsItsNestedPoolReferencesInStep() {
        ContentSection pools = LootContent.pools();
        ContentEntry parent = ContentEntry.text("loot_pool", "cwp:boss", "json", """
                {"id": "cwp:boss", "name": "Boss", "mode": "all",
                 "entries": [{"kind": "pool", "target": "cwp:boss/nested_1"}, {"kind": "item", "target": "minecraft:cod"}]}
                """);
        ContentEntry renamed = pools.rewrite(parent, "cwp:boss_2",
                (kind, id) -> kind.equals("loot_pool") && id.equals("cwp:boss/nested_1") ? "cwp:boss/nested_1_2" : id);
        JsonObject json = CodecSection.json(renamed);
        assertEquals("cwp:boss_2", renamed.id());
        assertEquals("cwp:boss_2", json.get("id").getAsString());
        assertEquals("cwp:boss/nested_1_2", json.getAsJsonArray("entries").get(0).getAsJsonObject().get("target").getAsString());
        assertEquals("minecraft:cod", json.getAsJsonArray("entries").get(1).getAsJsonObject().get("target").getAsString());
        pools.check(null, renamed);
        assertEquals(List.of(new ContentRefs.Ref("loot_pool", "cwp:boss/nested_1")), pools.references(parent));
        assertTrue(pools.same(parent, ContentEntry.text("loot_pool", "cwp:boss", "json",
                CodecSection.GSON.toJson(CodecSection.json(parent)))));
    }
}
