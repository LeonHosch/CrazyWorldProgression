package ekuzo.crazyworldprogression.mixin;

import net.minecraft.world.entity.Display;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Item display setters (quest props, QuestProps). */
@Mixin(Display.ItemDisplay.class)
public interface ItemDisplayInvoker {
    @Invoker("setItemStack") void cwp$setItemStack(ItemStack stack);

    @Invoker("setItemTransform") void cwp$setItemTransform(ItemDisplayContext context);
}
