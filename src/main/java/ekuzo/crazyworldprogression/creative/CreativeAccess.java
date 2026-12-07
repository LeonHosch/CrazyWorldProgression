package ekuzo.crazyworldprogression.creative;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.accessory.Accessories;
import ekuzo.crazyworldprogression.accessory.BuffFood;
import ekuzo.crazyworldprogression.ammo.AmmoPouch;
import ekuzo.crazyworldprogression.config.CwpModule;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * The second inventory a builder has: {@link ekuzo.crazyworldprogression.build.BuildMode} swaps it in when they enter
 * build mode and out when they leave. It holds inventory (armor and offhand included), accessories, buff food and
 * ammo. Outside build mode the stored stash is the build inventory; inside it is the player's normal one.
 * <p>
 * Game mode changes no longer swap anything: an admin in the real creative mode keeps their normal inventory.
 */
public final class CreativeAccess {
    /** What a player carries. */
    public record Stash(List<ItemStack> inventory, List<ItemStack> accessories, ItemStack food, List<ItemStack> ammo) {
        /** Kept in the record so building CODEC does not load CreativeAccess first. */
        private static final Codec<List<ItemStack>> ITEMS = ItemStack.OPTIONAL_CODEC.listOf();
        public static final Codec<Stash> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ITEMS.optionalFieldOf("inventory", List.of()).forGetter(Stash::inventory),
                ITEMS.optionalFieldOf("accessories", List.of()).forGetter(Stash::accessories),
                ItemStack.OPTIONAL_CODEC.optionalFieldOf("food", ItemStack.EMPTY).forGetter(Stash::food),
                ITEMS.optionalFieldOf("ammo", List.of()).forGetter(Stash::ammo)
        ).apply(instance, Stash::new));
        public static final Stash EMPTY = new Stash(List.of(), List.of(), ItemStack.EMPTY, List.of());
    }

    /**
     * The inventory the player is not using right now. The ID is kept from when creative mode had its own
     * inventory, so those inventories become build inventories ({@code BuildMode} converts them once).
     */
    public static final AttachmentType<Stash> OTHER_MODE = AttachmentRegistry.create(
            CrazyWorldProgression.id("other_mode_inventory"), builder -> builder.persistent(Stash.CODEC).copyOnDeath());

    private CreativeAccess() { }

    /** Puts the stored stash on the player and stores what they carried. */
    public static void swap(ServerPlayer player) {
        Stash current = take(player);
        Stash other = player.getAttached(OTHER_MODE);
        player.setAttached(OTHER_MODE, current);
        give(player, other == null ? Stash.EMPTY : other);
        player.inventoryMenu.broadcastChanges();
        player.containerMenu.broadcastChanges();
        if (CwpModule.ACCESSORIES.enabled())
            ekuzo.crazyworldprogression.progression.equipment.EquipmentSetService.refreshIfChanged(player);
    }

    /** A copy of everything the player carries. */
    public static Stash take(ServerPlayer player) {
        List<ItemStack> inventory = new ArrayList<>();
        var items = player.getInventory();
        for (int slot = 0; slot < items.getContainerSize(); slot++) inventory.add(items.getItem(slot).copy());
        List<ItemStack> accessories = CwpModule.ACCESSORIES.enabled()
                ? Accessories.worn(player).stream().map(ItemStack::copy).toList() : List.of();
        ItemStack food = CwpModule.ACCESSORIES.enabled() ? BuffFood.get(player).copy() : ItemStack.EMPTY;
        List<ItemStack> ammo = new ArrayList<>();
        if (CwpModule.ACCESSORIES.enabled()) {
            Container pouch = AmmoPouch.container(player);
            for (int slot = 0; slot < AmmoPouch.SLOTS; slot++) ammo.add(pouch.getItem(slot).copy());
        }
        return new Stash(inventory, accessories, food, ammo);
    }

    /** Replaces everything the player carries with a copy of the stash. */
    public static void give(ServerPlayer player, Stash stash) {
        var items = player.getInventory();
        for (int slot = 0; slot < items.getContainerSize(); slot++)
            items.setItem(slot, slot < stash.inventory().size() ? stash.inventory().get(slot).copy() : ItemStack.EMPTY);
        if (!CwpModule.ACCESSORIES.enabled()) return;
        for (int slot = 0; slot < Accessories.SLOTS; slot++)
            Accessories.set(player, slot, slot < stash.accessories().size() ? stash.accessories().get(slot).copy() : ItemStack.EMPTY);
        BuffFood.set(player, stash.food().copy());
        Container pouch = AmmoPouch.container(player);
        for (int slot = 0; slot < AmmoPouch.SLOTS; slot++)
            pouch.setItem(slot, slot < stash.ammo().size() ? stash.ammo().get(slot).copy() : ItemStack.EMPTY);
    }
}
