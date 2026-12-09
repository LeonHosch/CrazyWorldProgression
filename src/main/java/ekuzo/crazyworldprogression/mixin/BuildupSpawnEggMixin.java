package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.build.BuildupMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Buildup mode: builders in build mode may still place mobs with spawn eggs. */
@Mixin(SpawnEggItem.class)
abstract class BuildupSpawnEggMixin {
    @Inject(method = "useOn", at = @At("HEAD"))
    private void cwp$builderEggStart(UseOnContext context, CallbackInfoReturnable<InteractionResult> cir) {
        BuildupMode.builderSpawnEgg(context.getPlayer(), true);
    }

    @Inject(method = "useOn", at = @At("RETURN"))
    private void cwp$builderEggEnd(UseOnContext context, CallbackInfoReturnable<InteractionResult> cir) {
        BuildupMode.builderSpawnEgg(null, false);
    }

    @Inject(method = "use", at = @At("HEAD"))
    private void cwp$builderEggUseStart(Level level, Player player, InteractionHand hand,
                                        CallbackInfoReturnable<InteractionResult> cir) {
        BuildupMode.builderSpawnEgg(player, true);
    }

    @Inject(method = "use", at = @At("RETURN"))
    private void cwp$builderEggUseEnd(Level level, Player player, InteractionHand hand,
                                      CallbackInfoReturnable<InteractionResult> cir) {
        BuildupMode.builderSpawnEgg(null, false);
    }
}
