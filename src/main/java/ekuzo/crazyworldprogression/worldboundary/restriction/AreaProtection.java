package ekuzo.crazyworldprogression.worldboundary.restriction;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Protected areas beyond player block interaction: explosions and fire do not harm their blocks, and other mods can
 * add areas of their own (Echelon: boss arenas with their protection radius) and areas where no mob spawns naturally.
 * Every restriction whose current state protects blocks counts as protected here too.
 */
public final class AreaProtection {
    /** True when the block at this position must not be changed by the world (explosions, fire, players). */
    @FunctionalInterface
    public interface BlockGuard { boolean protects(ServerLevel level, BlockPos pos); }

    /** True when no mob may spawn naturally at this point. */
    @FunctionalInterface
    public interface SpawnGuard { boolean blocks(ServerLevel level, double x, double y, double z); }

    private static final List<BlockGuard> BLOCK_GUARDS = new CopyOnWriteArrayList<>();
    private static final List<SpawnGuard> SPAWN_GUARDS = new CopyOnWriteArrayList<>();

    private AreaProtection() { }

    public static void registerBlockGuard(BlockGuard guard) { BLOCK_GUARDS.add(guard); }

    public static void registerSpawnGuard(SpawnGuard guard) { SPAWN_GUARDS.add(guard); }

    /** Protected by a restriction or a registered guard, or everywhere while the server buildup mode is on. */
    public static boolean protects(ServerLevel level, BlockPos pos) {
        // Server buildup mode: explosions and fire change no block anywhere.
        if (ekuzo.crazyworldprogression.build.BuildupMode.active()) return true;
        if (RestrictionService.protectsBlock(level, pos)) return true;
        for (BlockGuard guard : BLOCK_GUARDS) if (guard.protects(level, pos)) return true;
        return false;
    }

    /** Only the registered guards (restrictions are checked separately where a player is involved). */
    static boolean guarded(ServerLevel level, BlockPos pos) {
        for (BlockGuard guard : BLOCK_GUARDS) if (guard.protects(level, pos)) return true;
        return false;
    }

    public static boolean blocksSpawn(ServerLevel level, double x, double y, double z) {
        for (SpawnGuard guard : SPAWN_GUARDS) if (guard.blocks(level, x, y, z)) return true;
        return false;
    }
}
