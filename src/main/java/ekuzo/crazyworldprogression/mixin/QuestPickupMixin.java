package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.quest.QuestService;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Collect quest steps: how many items a player picked up from the ground. The stack is remembered before the pickup;
 * afterwards what is left on the ground tells how many were taken (all of them when the item entity is gone, since
 * the game puts the count back on a fully picked up stack for the pickup animation).
 */
@Mixin(ItemEntity.class)
public abstract class QuestPickupMixin {
    @Unique private ItemStack cwp$questPickup;
    @Unique private int cwp$questPickupCount = -1;

    @Inject(method = "playerTouch", at = @At("HEAD"))
    private void cwp$beforeQuestPickup(Player player, CallbackInfo info) {
        ItemEntity self = (ItemEntity) (Object) this;
        if (!(player instanceof ServerPlayer) || self.getItem().isEmpty()) {
            cwp$questPickupCount = -1;
            return;
        }
        cwp$questPickup = self.getItem().copy();
        cwp$questPickupCount = self.getItem().getCount();
    }

    @Inject(method = "playerTouch", at = @At("RETURN"))
    private void cwp$afterQuestPickup(Player player, CallbackInfo info) {
        int before = cwp$questPickupCount;
        ItemStack stack = cwp$questPickup;
        cwp$questPickupCount = -1;
        cwp$questPickup = null;
        if (before < 0 || stack == null || !(player instanceof ServerPlayer serverPlayer)) return;
        ItemEntity self = (ItemEntity) (Object) this;
        int taken = self.isRemoved() ? before : before - self.getItem().getCount();
        if (taken > 0) QuestService.pickedUp(serverPlayer, stack, taken);
    }
}
