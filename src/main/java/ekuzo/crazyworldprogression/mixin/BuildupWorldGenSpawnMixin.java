package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.build.BuildupMode;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Buildup mode: new chunks get no mobs (animals of the biome, structure mobs such as villagers). */
@Mixin(WorldGenRegion.class)
abstract class BuildupWorldGenSpawnMixin {
    @Inject(method = "addFreshEntity", at = @At("HEAD"), cancellable = true)
    private void cwp$noChunkMobsInBuildup(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (BuildupMode.blocksSpawn(entity)) cir.setReturnValue(false);
    }
}
