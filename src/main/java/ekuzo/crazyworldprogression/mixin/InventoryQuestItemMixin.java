package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.quest.QuestItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A dead player's quest items are kept for the respawn instead of dropping (QuestItems). */
@Mixin(Inventory.class)
public abstract class InventoryQuestItemMixin {
    @Inject(method = "dropAll", at = @At("HEAD"))
    private void cwp$keepQuestItems(CallbackInfo info) {
        if (((Inventory) (Object) this).player instanceof ServerPlayer player && player.isDeadOrDying())
            QuestItems.keepForRespawn(player);
    }
}
