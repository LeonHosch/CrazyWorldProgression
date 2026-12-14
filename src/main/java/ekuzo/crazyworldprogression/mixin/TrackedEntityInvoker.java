package ekuzo.crazyworldprogression.mixin;

import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Lets QuestProps ask a tracked entity to check again whether a player may see it. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public interface TrackedEntityInvoker {
    @Invoker("updatePlayer") void cwp$updatePlayer(ServerPlayer player);
}
