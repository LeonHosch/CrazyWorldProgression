package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.encounter.BossEncounters;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Boss encounter bosses and their adds refuse targets outside the arena the moment they are chosen. */
@Mixin(Mob.class)
abstract class BossEncounterTargetMixin {
    @Inject(method = "setTarget", at = @At("HEAD"), cancellable = true)
    private void cwp$arenaTargetsOnly(LivingEntity target, CallbackInfo ci) {
        if (target != null && BossEncounters.blocksTarget((Mob) (Object) this, target)) ci.cancel();
    }
}
