package ekuzo.crazyworldprogression.mobforge.script;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** NPC and quest functions load in Python-style scripts even before their part registers them. */
class GameNativesTest {
    private final MobScriptCode code = new MobScriptCode();

    @Test void npcAndQuestFunctionsLoad() {
        MobScript script = code.decode("""
                script escort
                npc_spawn("miller", pos(10, 64, 3), tag="miller", mode="escort")
                npc_mode("miller", "escort", target=pos(40, 64, 3))
                wait("1s")
                if npc_downed("miller"):
                    message("Help the miller!")
                if npc_arrived("miller"):
                    quest_progress("rescue", "escort", players="party")
                n = quest_players("rescue", "escort")
                quest_start("rescue")
                quest_set_step("rescue", "escort")
                quest_fail("rescue")
                npc_set("miller", vulnerability="mortal")
                npc_despawn("miller")
                step = quest_step("rescue")
                if quest_active("rescue") or quest_done("rescue"):
                    o = origin()
                    npc_spawn("miller", pos(o["x"] + 2, o["y"], o["z"]))
                    p = npc_pos("miller")
                    if p != None and abs(p["x"] - o["x"]) > 5:
                        log("moved")
                """);
        assertTrue(script.usesLanguage());
        assertTrue(ScriptCommands.callable().contains("npc_spawn"));
    }

    @Test void unknownFunctionsStillFail() {
        var error = assertThrows(IllegalArgumentException.class, () -> code.decode("""
                script x
                def go():
                    npc_dance(tag="miller")
                go()
                """));
        assertEquals("Line 3: unknown command npc_dance", error.getMessage());
    }

    @Test void onlyListedNamesRegister() {
        assertThrows(IllegalArgumentException.class, () -> ScriptNatives.register("npc_dance", (host, args) -> null));
    }
}
