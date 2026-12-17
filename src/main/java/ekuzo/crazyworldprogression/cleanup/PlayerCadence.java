package ekuzo.crazyworldprogression.cleanup;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Spreads per-player checks over the ticks. A check that runs "every 20 ticks for every player" on the same tick puts
 * all players' work into one tick; with 100 players that is a small spike once a second. With this, each player is
 * still checked exactly every {@code interval} ticks, only on a tick of their own (offset by their entity id), so
 * nothing reacts later or less often than before.
 */
public final class PlayerCadence {
    private PlayerCadence() { }

    /** True on this player's tick of every {@code interval} ticks. */
    public static boolean due(MinecraftServer server, ServerPlayer player, int interval) {
        return Math.floorMod(server.getTickCount() + player.getId(), interval) == 0;
    }
}
