package ekuzo.crazyworldprogression.portals;

import com.mojang.serialization.Codec;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Remembers which pocket's workshop a player last went into. Workshops are given to other pockets once closed, so a
 * player who logged out in one is only put back there if it still holds that pocket. (Own class so that the
 * attachment is only registered at mod startup, not when tests load PortalService.)
 */
final class WorkshopVisits {
    private static final AttachmentType<String> WORKSHOP_POCKET = AttachmentRegistry.create(
            CrazyWorldProgression.id("workshop_pocket"), builder -> builder.persistent(Codec.STRING));

    private WorkshopVisits() { }

    /** Registers the attachment; call during mod initialization, before players load. */
    static void initialize() { }

    static void entered(ServerPlayer player, Identifier pocket) {
        player.setAttached(WORKSHOP_POCKET, pocket.toString());
    }

    /** True when the workshop the player is in still holds the pocket they went in for. */
    static boolean inOwnWorkshop(MinecraftServer server, ServerPlayer player, Identifier workshop) {
        Identifier pocket = PocketEditorService.pocketForDimension(server, workshop);
        return pocket != null && pocket.toString().equals(player.getAttached(WORKSHOP_POCKET));
    }
}
