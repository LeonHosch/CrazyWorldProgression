package ekuzo.crazyworldprogression.currency;

import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pretend wallets for players in build mode or a test run: their player currencies start at the real balance,
 * everything they earn or spend there changes only this copy, and the copy is wiped when build mode or the test
 * ends (or they log out). Kept in memory only, so a restart wipes them too. Global currencies are untouched.
 */
public final class SandboxWallets {
    private static final Map<UUID, Map<Identifier, Long>> WALLETS = new ConcurrentHashMap<>();

    private SandboxWallets() { }

    public static void initialize() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> wipe(handler.player.getUUID()));
    }

    /** True while this player's currency should go to the pretend wallet. */
    public static boolean active(MinecraftServer server, UUID playerId) {
        if (playerId == null) return false;
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        return player != null && (ekuzo.crazyworldprogression.creative.TestKits.testing(player)
                || ekuzo.crazyworldprogression.build.BuildMode.active(player));
    }

    static Long get(UUID playerId, Identifier currency) {
        Map<Identifier, Long> wallet = WALLETS.get(playerId);
        return wallet == null ? null : wallet.get(currency);
    }

    static void set(UUID playerId, Identifier currency, long amount) {
        WALLETS.computeIfAbsent(playerId, ignored -> new HashMap<>()).put(currency, amount);
    }

    /** Forgets the pretend wallet: the real balances count again. */
    public static void wipe(UUID playerId) { WALLETS.remove(playerId); }
}
