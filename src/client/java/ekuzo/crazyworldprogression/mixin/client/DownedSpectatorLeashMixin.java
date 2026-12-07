package ekuzo.crazyworldprogression.mixin.client;

import ekuzo.crazyworldprogression.client.RaidLeashClient;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Downed raid players hit a solid wall at the leash radius instead of being pulled back by the server. */
@Mixin(Entity.class)
public abstract class DownedSpectatorLeashMixin {
    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true)
    private Vec3 crazyworldprogression$stayOnLeash(Vec3 movement) {
        if (!((Object) this instanceof LocalPlayer player)) return movement;
        return RaidLeashClient.limit(player, movement);
    }
}
