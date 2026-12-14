package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.CwpPayloads;
import ekuzo.crazyworldprogression.npc.NpcEntity;
import ekuzo.crazyworldprogression.npc.Npcs;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Guides players to the goal of a quest's current step with the client's coordinate guide (the waypoint arrow): the
 * step's location, or the NPC it names while that NPC is loaded. With auto guide on (the default, switched in the
 * journal and kept in the quest log), the tracked quest's goal is set whenever it changes.
 */
public final class QuestGuide {
    /** Quest log variable for auto guide: "False" turns it off. */
    static final String AUTO = "journal.autoguide";
    /** The last goal sent per player, so auto guide does not set the same point again (and again). */
    private static final Map<UUID, String> SENT = new ConcurrentHashMap<>();

    private QuestGuide() { }

    /** A goal: dimension, position and what is there. */
    public record Target(String dimension, double x, double y, double z, String label) {
        String key() { return dimension + "|" + Math.round(x) + "|" + Math.round(y) + "|" + Math.round(z); }
    }

    static void forget(ServerPlayer player) { SENT.remove(player.getUUID()); }

    static boolean auto(QuestLog log) { return !"False".equals(log.vars().get(AUTO)); }

    /**
     * The goal of the player's current step of the quest; for a quest they are not on, where it starts (its NPC, place
     * or box). Null when it points nowhere now (an NPC that is not loaded, a dungeon start).
     */
    public static Target target(ServerPlayer player, String questId) {
        QuestDefinition quest = QuestService.DEFINITIONS.get(questId);
        if (quest == null) return null;
        QuestLog view = QuestService.view(player);
        if (!view.active(questId)) return startTarget(player, quest);
        String stepId = view.step(questId);
        QuestDefinition.Step step = stepId == null ? null : quest.step(stepId);
        if (step == null) return null;
        if (step.location() != null) return at(player, step.location(), step.text());
        if (!step.npc().isEmpty()) {
            Target npc = nearest(player, step.npc());
            if (npc != null || step.area() == null) return npc;
        }
        // A step with only an area: the middle of the area as maps show it (shown_at moves it; the map shows the whole
        // area to search).
        if (step.area() != null) {
            QuestDefinition.Area shown = step.area().shown();
            return new Target(shown.dimension(), shown.centerX(), player.getY(), shown.centerZ(), step.text());
        }
        return null;
    }

    private static Target startTarget(ServerPlayer player, QuestDefinition quest) {
        QuestDefinition.Start start = quest.start();
        String label = quest.title();
        if (start.location() != null) return at(player, start.location(), label);
        if (start.box() != null) {
            QuestDefinition.Box box = start.box();
            return new Target(box.dimension(), box.centerX(), box.centerY(), box.centerZ(), label);
        }
        return start.npc().isEmpty() ? null : nearest(player, start.npc());
    }

    private static Target at(ServerPlayer player, QuestDefinition.Location location, String label) {
        // Without a height the arrow points at the player's own height there.
        double y = Double.isNaN(location.y()) ? player.getY() : location.y();
        return new Target(location.dimension(), location.x(), y, location.z(), label);
    }

    /** The loaded NPC of this definition nearest to the player, or null. */
    private static Target nearest(ServerPlayer player, String npcId) {
        NpcEntity nearest = null;
        double best = Double.MAX_VALUE;
        for (NpcEntity npc : Npcs.loaded(player.level().getServer())) {
            if (!npc.definitionId().equals(npcId)) continue;
            double distance = npc.level() == player.level() ? npc.distanceToSqr(player) : Double.MAX_VALUE / 2;
            if (distance < best) {
                best = distance;
                nearest = npc;
            }
        }
        return nearest == null ? null : new Target(nearest.level().dimension().identifier().toString(), nearest.getX(),
                nearest.getY(), nearest.getZ(), nearest.getName().getString());
    }

    /** Points the player's coordinate guide at the quest's goal; false (with a note when {@code tell}) when there is none. */
    public static boolean guide(ServerPlayer player, String questId, boolean tell) {
        Target target = target(player, questId);
        if (target == null) {
            if (tell) player.sendOverlayMessage(Component.literal("There is no place to guide you to right now.")
                    .withStyle(ChatFormatting.GRAY));
            return false;
        }
        SENT.put(player.getUUID(), target.key());
        CwpPayloads.send(player, new QuestNetworking.GuidePayload(target.dimension(), target.x(), target.y(), target.z(),
                target.label()));
        return true;
    }

    /** With auto guide on: guides to the tracked quest's goal when it is a new one. */
    static void autoGuide(ServerPlayer player) {
        QuestLog log = QuestService.view(player);
        if (!auto(log) || log.tracked().isEmpty() || !log.active(log.tracked())) return;
        Target target = target(player, log.tracked());
        if (target == null || target.key().equals(SENT.get(player.getUUID()))) return;
        guide(player, log.tracked(), false);
    }
}
