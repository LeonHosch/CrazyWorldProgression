package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.quest.QuestProps;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Quest props (placed finds) are only sent to players on their step who have not found them yet (QuestProps). */
@Mixin(Entity.class)
public abstract class QuestPropVisibilityMixin {
    @Inject(method = "broadcastToPlayer", at = @At("HEAD"), cancellable = true)
    private void cwp$questProp(ServerPlayer player, CallbackInfoReturnable<Boolean> info) {
        Entity entity = (Entity) (Object) this;
        if (entity.entityTags().contains(QuestProps.TAG)) info.setReturnValue(QuestProps.visible(entity, player));
    }
}
