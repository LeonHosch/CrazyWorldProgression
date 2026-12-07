package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.worldboundary.restriction.AreaProtection;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerLevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** No mob spawns by itself (naturally, with new chunks, patrols, reinforcements) where a spawn guard says so. */
@Mixin(Mob.class)
abstract class ProtectedAreaSpawnMixin {
    @Inject(method = "checkSpawnRules", at = @At("HEAD"), cancellable = true)
    private void cwp$noSpawnsInProtectedAreas(LevelAccessor level, EntitySpawnReason reason,
                                              CallbackInfoReturnable<Boolean> cir) {
        if (reason != EntitySpawnReason.NATURAL && reason != EntitySpawnReason.CHUNK_GENERATION
                && reason != EntitySpawnReason.PATROL && reason != EntitySpawnReason.REINFORCEMENT) return;
        if (!(level instanceof ServerLevelAccessor accessor)) return;
        Mob mob = (Mob) (Object) this;
        if (AreaProtection.blocksSpawn(accessor.getLevel(), mob.getX(), mob.getY(), mob.getZ())) cir.setReturnValue(false);
    }
}
