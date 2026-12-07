package ekuzo.crazyworldprogression.mixin.client;

import ekuzo.crazyworldprogression.client.RaidLeashClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Downed raid players spectate with block collision: Player.tick switches physics off for every spectator just
 * before aiStep moves them, so it is switched back on here for the local player while they are downed.
 */
@Mixin(LocalPlayer.class)
public abstract class DownedSpectatorCollisionMixin {
    @Inject(method = "aiStep", at = @At("HEAD"))
    private void crazyworldprogression$collideWhileDowned(CallbackInfo ci) {
        LocalPlayer player = (LocalPlayer) (Object) this;
        if (RaidLeashClient.downed(player)) player.noPhysics = false;
    }
}
