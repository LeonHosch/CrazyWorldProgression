package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.worldboundary.restriction.AreaProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fire does not burn away blocks of a protected area (it still burns out by itself). */
@Mixin(FireBlock.class)
abstract class ProtectedAreaFireMixin {
    @Inject(method = "checkBurnOut", at = @At("HEAD"), cancellable = true)
    private void cwp$noBurningProtectedBlocks(Level level, BlockPos pos, int chance, RandomSource random, int age,
                                              CallbackInfo info) {
        if (level instanceof ServerLevel server && AreaProtection.protects(server, pos)) info.cancel();
    }
}
