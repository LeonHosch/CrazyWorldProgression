package ekuzo.crazyworldprogression.mixin;

import net.minecraft.world.entity.Interaction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Interaction (click box) setters (quest props, QuestProps). */
@Mixin(Interaction.class)
public interface InteractionInvoker {
    @Invoker("setWidth") void cwp$setWidth(float width);

    @Invoker("setHeight") void cwp$setHeight(float height);

    @Invoker("setResponse") void cwp$setResponse(boolean response);
}
