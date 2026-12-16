package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.portals.TrackedSection;
import it.unimi.dsi.fastutil.shorts.ShortOpenHashSet;
import it.unimi.dsi.fastutil.shorts.ShortSet;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Remembers where blocks changed in sections an instance build wrote (see {@link TrackedSection}). Every block change
 * goes through this method; for sections that are not tracked (nearly all of them) it costs one field read.
 */
@Mixin(LevelChunkSection.class)
public abstract class LevelChunkSectionMixin implements TrackedSection {
    @Unique
    private boolean cwp$tracked;
    @Unique
    private boolean cwp$overflowed;
    @Unique
    private ShortOpenHashSet cwp$changes;
    @Unique
    private Object cwp$content;

    @Override
    public void cwp$track(Object content) {
        cwp$tracked = true;
        cwp$overflowed = false;
        cwp$changes = null;
        cwp$content = content;
    }

    @Override
    public Object cwp$content() {
        return cwp$content;
    }

    @Override
    public boolean cwp$tracked() {
        return cwp$tracked;
    }

    @Override
    public boolean cwp$overflowed() {
        return cwp$overflowed;
    }

    @Override
    public ShortSet cwp$changes() {
        return cwp$changes;
    }

    @Inject(method = "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At("HEAD"))
    private void cwp$changed(int x, int y, int z, BlockState state, boolean checkThreading,
                             CallbackInfoReturnable<BlockState> result) {
        if (!cwp$tracked || cwp$overflowed) return;
        if (cwp$changes == null) cwp$changes = new ShortOpenHashSet();
        if (cwp$changes.size() >= TrackedSection.MAX_CHANGES) {
            cwp$overflowed = true;
            cwp$changes = null;
            return;
        }
        cwp$changes.add((short) ((y & 15) << 8 | (z & 15) << 4 | x & 15));
    }
}
