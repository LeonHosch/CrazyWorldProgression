package ekuzo.crazyworldprogression.mixin;

import com.mojang.math.Transformation;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Display entity setters (quest props, QuestProps). */
@Mixin(Display.class)
public interface DisplayInvoker {
    @Invoker("setTransformation") void cwp$setTransformation(Transformation transformation);

    @Invoker("setViewRange") void cwp$setViewRange(float range);
}
