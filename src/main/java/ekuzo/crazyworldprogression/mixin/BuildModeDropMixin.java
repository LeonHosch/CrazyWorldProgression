package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.build.BuildMode;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** In build mode, items can only be dropped where the player may move items (BuildMode). */
@Mixin(ServerPlayer.class)
public abstract class BuildModeDropMixin {
    @Inject(method = "drop(Z)V", at = @At("HEAD"), cancellable = true)
    private void cwp$noBuildModeDropKey(boolean fullStack, CallbackInfo info) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (BuildMode.dropBlocked(player)) {
            info.cancel();
            player.inventoryMenu.sendAllDataToRemote();
        }
    }

    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZZ)Lnet/minecraft/world/entity/item/ItemEntity;",
            at = @At("HEAD"), cancellable = true)
    private void cwp$noBuildModeDrop(ItemStack stack, boolean randomly, boolean thrower,
                                     CallbackInfoReturnable<ItemEntity> info) {
        if (BuildMode.dropBlocked((ServerPlayer) (Object) this)) info.setReturnValue(null);
    }
}
