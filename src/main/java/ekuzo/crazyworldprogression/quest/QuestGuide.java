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

    /** The goal of the player's current step of the quest, or null (not active, or the step points nowhere now). */
    public static Target target(ServerPlayer player, String questId) {
        QuestDefinition quest = QuestService.DEFINITIONS.get(questId);
        String stepId = QuestService.view(player).step(questId);
        QuestDefinition.Step step = quest == null || stepId == null ? null : quest.step(stepId);
        if (step == null) return null;
        if (step.location() != null) {
            QuestDefinition.Location location = step.location();
            // Without a height the arrow points at the player's own height there.
            double y = Double.isNaN(location.y()) ? player.getY() : location.y();
            return new Target(location.dimension(), location.x(), y, location.z(), step.text());
        }
        if (!step.npc().isEmpty()) {
            NpcEntity nearest = null;
            double best = Double.MAX_VALUE;
            for (NpcEntity npc : Npcs.loaded(player.level().getServer())) {
                if (!npc.definitionId().equals(step.npc())) continue;
                double distance = npc.level() == player.level() ? npc.distanceToSqr(player) : Double.MAX_VALUE / 2;
                if (distance < best) {
                    best = distance;
                    nearest = npc;
                }
            }
            if (nearest != null) return new Target(nearest.level().dimension().identifier().toString(), nearest.getX(),
                    nearest.getY(), nearest.getZ(), nearest.getName().getString());
        }
        return null;
    }

    /** Points the player's coordinate guide at the quest's goal; false (with a note when {@code tell}) when there is none. */
    public static boolean guide(ServerPlayer player, String questId, boolean tell) {
        Target target = target(player, questId);
        if (target == null) {
            if (tell) player.sendOverlayMessage(Component.literal("This step has no place to guide you to right now.")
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
