package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.build.BuildMode;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Every player teleport into a workshop (vanilla /tp included) goes through {@link BuildMode#allowWorkshopTeleport}:
 * players without access to that workshop stay where they are, everyone else enters build mode first.
 */
@Mixin(ServerPlayer.class)
public abstract class WorkshopTeleportMixin {
    @Inject(method = "teleport", at = @At("HEAD"), cancellable = true)
    private void crazyworldprogression$workshopNeedsBuildMode(TeleportTransition transition,
                                                             CallbackInfoReturnable<ServerPlayer> cir) {
        if (!BuildMode.allowWorkshopTeleport((ServerPlayer) (Object) this, transition.newLevel())) cir.setReturnValue(null);
    }
}
