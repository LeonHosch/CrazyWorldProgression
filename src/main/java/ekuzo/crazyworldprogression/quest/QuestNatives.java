package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.mobforge.script.ScriptHost;
import ekuzo.crazyworldprogression.mobforge.script.ScriptNatives;
import ekuzo.crazyworldprogression.script.lang.Arguments;
import net.minecraft.server.level.ServerPlayer;

/**
 * The quest functions of Python-style scripts (and dialog actions, where the players default to the talking player):
 * <pre>
 * n = quest_progress("rescue", "wolves", 2)           # everyone online in the world on that step; returns how many
 * quest_progress("rescue", "home", players="party")    # a player list of the script, a name or a list of names
 * if quest_players("rescue", "protect") > 0: ...
 * quest_start("rescue")
 * quest_set_step("rescue", "protect")
 * quest_fail("rescue")
 * step = quest_step("rescue")                          # the talking player's step (dialog code), else None
 * if quest_active("rescue"): ...                       # the talking player is on it (dialog code), else False
 * if quest_done("rescue"): ...                         # the talking player completed it at least once
 * </pre>
 */
public final class QuestNatives {
    private QuestNatives() { }

    static void register() {
        ScriptNatives.register("quest_progress", QuestNatives::progress);
        ScriptNatives.register("quest_players", (host, args) -> {
            args.allowOnly(2, "quest", "step");
            String quest = known(args.requireString(0, "quest"));
            String step = args.requireString(1, "step");
            long count = 0;
            for (ServerPlayer player : host.players(null)) if (QuestService.onStep(player, quest, step)) count++;
            return count;
        });
        ScriptNatives.register("quest_start", (host, args) -> {
            args.allowOnly(2, "quest", "players");
            String quest = known(args.requireString(0, "quest"));
            long count = 0;
            for (ServerPlayer player : host.players(args.get(1, "players")))
                if (QuestService.start(player, quest, host.speaker() == player)) count++;
            return count;
        });
        ScriptNatives.register("quest_set_step", (host, args) -> {
            args.allowOnly(3, "quest", "step", "players");
            String quest = known(args.requireString(0, "quest"));
            String step = args.requireString(1, "step");
            if (QuestService.definition(quest).step(step) == null) throw new IllegalArgumentException(quest + " has no step " + step);
            long count = 0;
            for (ServerPlayer player : host.players(args.get(2, "players"))) {
                QuestService.setStep(player, quest, step);
                count++;
            }
            return count;
        });
        ScriptNatives.register("quest_fail", (host, args) -> {
            args.allowOnly(2, "quest", "players");
            String quest = known(args.requireString(0, "quest"));
            long count = 0;
            for (ServerPlayer player : host.players(args.get(1, "players"))) if (QuestService.fail(player, quest)) count++;
            return count;
        });
        ScriptNatives.register("quest_step", (host, args) -> {
            args.allowOnly(1, "quest");
            String quest = known(args.requireString(0, "quest"));
            ServerPlayer speaker = host.speaker();
            return speaker == null ? null : QuestService.log(speaker).step(quest);
        });
        ScriptNatives.register("quest_active", (host, args) -> {
            args.allowOnly(1, "quest");
            String quest = known(args.requireString(0, "quest"));
            ServerPlayer speaker = host.speaker();
            return speaker != null && QuestService.log(speaker).active(quest);
        });
        ScriptNatives.register("quest_done", (host, args) -> {
            args.allowOnly(1, "quest");
            String quest = known(args.requireString(0, "quest"));
            ServerPlayer speaker = host.speaker();
            return speaker != null && QuestService.log(speaker).done(quest);
        });
    }

    private static Object progress(ScriptHost host, Arguments args) {
        args.allowOnly(4, "quest", "step", "amount", "players");
        String quest = known(args.requireString(0, "quest"));
        String step = args.requireString(1, "step");
        if (QuestService.definition(quest).step(step) == null) throw new IllegalArgumentException(quest + " has no step " + step);
        int amount = (int) args.getLong(2, "amount", 1);
        long count = 0;
        for (ServerPlayer player : host.players(args.get(3, "players")))
            if (QuestService.progress(player, quest, step, amount)) count++;
        return count;
    }

    private static String known(String quest) {
        QuestService.definition(quest);
        return quest;
    }
}
