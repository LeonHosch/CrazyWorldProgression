package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.worldboundary.restriction.AreaProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Explosions (creepers, TNT, ghasts, withers ...) still hurt, but break no blocks in protected areas. */
@Mixin(ServerExplosion.class)
abstract class ProtectedAreaExplosionMixin {
    @Shadow @Final private ServerLevel level;

    @Inject(method = "calculateExplodedPositions", at = @At("RETURN"), cancellable = true)
    private void cwp$keepProtectedBlocks(CallbackInfoReturnable<List<BlockPos>> cir) {
        List<BlockPos> positions = cir.getReturnValue();
        if (positions.isEmpty()) return;
        List<BlockPos> kept = positions.stream().filter(pos -> !AreaProtection.protects(level, pos)).toList();
        if (kept.size() != positions.size()) cir.setReturnValue(new java.util.ArrayList<>(kept));
    }
}
