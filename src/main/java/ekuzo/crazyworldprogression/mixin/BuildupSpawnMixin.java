package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.build.BuildupMode;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Buildup mode: no new mob joins a world (natural spawns, spawners, breeding, raids, scripts, spawn eggs, /summon).
 * Mobs loaded with their chunks or moving between worlds do not pass here and stay.
 */
@Mixin(ServerLevel.class)
abstract class BuildupSpawnMixin {
    @Inject(method = {"addFreshEntity", "addWithUUID"}, at = @At("HEAD"), cancellable = true)
    private void cwp$noMobsInBuildup(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (BuildupMode.blocksSpawn(entity)) cir.setReturnValue(false);
    }
}
