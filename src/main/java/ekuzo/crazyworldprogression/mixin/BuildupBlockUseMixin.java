package ekuzo.crazyworldprogression.mixin;

import ekuzo.crazyworldprogression.build.BuildupMode;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Buildup mode, outside build mode: right-clicking a block with an item only does what an empty hand would (chests,
 * doors and buttons still work), and the item itself is not used on the block (no placing, buckets, flint and steel,
 * bone meal, hoes, axes, ...).
 */
@Mixin(ServerPlayerGameMode.class)
abstract class BuildupBlockUseMixin {
    @Shadow @Final protected ServerPlayer player;

    @Redirect(method = "useItemOn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;"
            + "useItemOn(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;"
            + "Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;"
            + "Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult cwp$emptyHandInBuildup(BlockState state, ItemStack stack, Level level, Player user,
                                                     InteractionHand hand, BlockHitResult hit) {
        if (BuildupMode.locksBlocks(player)) return InteractionResult.TRY_WITH_EMPTY_HAND;
        return state.useItemOn(stack, level, user, hand, hit);
    }

    @Redirect(method = "useItemOn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;"
            + "useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult cwp$noItemUseInBuildup(ItemStack stack, UseOnContext context) {
        if (BuildupMode.locksBlocks(player)) return InteractionResult.PASS;
        return stack.useOn(context);
    }
}
