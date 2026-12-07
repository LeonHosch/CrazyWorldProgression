package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.build.BuildAccess;
import ekuzo.crazyworldprogression.build.BuildMode;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** In build mode, items are only picked up in workshops the player may edit (BuildMode). Silent, it fires often. */
@Mixin(ItemEntity.class)
public abstract class BuildModePickupMixin {
    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void cwp$noBuildModePickup(Player player, CallbackInfo info) {
        if (player instanceof ServerPlayer serverPlayer && BuildMode.active(serverPlayer)
                && !BuildAccess.canMoveItemsHere(serverPlayer)) info.cancel();
    }
}
