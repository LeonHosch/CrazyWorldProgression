package ekuzo.crazyworldprogression.quest;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.WritableBookContent;
import net.minecraft.world.item.component.WrittenBookContent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Quest items: what a placed find (QuestDefinition.Placed) gives the player who right-clicks it. The item carries
 * which quest, step and find it belongs to (custom data {@value #KEY}) and:
 * <ul>
 *   <li>cannot be dropped, put into a container or onto a lectern, item frame or armor stand (it counts as half
 *       locked for ItemLocks, which handles the drop key, menus and hoppers; the rest is refused here);</li>
 *   <li>stays in the inventory on death;</li>
 *   <li>when it is lost anyway while the player is still on its search step (a bug, an admin clearing the
 *       inventory), the whole step starts over: its finds are forgotten and the player is told
 *       ({@link #checkLost});</li>
 *   <li>leaves the inventory (and ender chest) when its quest is completed, failed or reset, unless the find says
 *       {@code keep: true}.</li>
 * </ul>
 * Every quest item a player got is also kept in their collection ({@link QuestService#COLLECTION}, per quest, newest find of a
 * name replacing an older one), which the journal shows.
 */
public final class QuestItems {
    public static final String KEY = "cwp_quest_item";

    /** What a quest item belongs to. */
    public record Tag(String quest, String step, String find, boolean keep) {
        public CompoundTag write() {
            CompoundTag tag = new CompoundTag();
            tag.putString("quest", quest);
            tag.putString("step", step);
            tag.putString("find", find);
            if (keep) tag.putBoolean("keep", true);
            return tag;
        }

        /** The tag read back, or null when it is no quest item tag. */
        public static Tag read(CompoundTag tag) {
            if (tag == null) return null;
            String quest = tag.getStringOr("quest", ""), step = tag.getStringOr("step", ""), find = tag.getStringOr("find", "");
            if (quest.isEmpty() || step.isEmpty() || find.isEmpty()) return null;
            return new Tag(quest, step, find, tag.getBooleanOr("keep", false));
        }

        /** Whether this item leaves the inventory when quest {@code questId} ends. */
        public boolean removedWhenEnded(String questId) { return quest.equals(questId) && !keep; }
    }

    /** Quest items taken out of a dead player's inventory, given back when they respawn. */
    private static final Map<UUID, List<ItemStack>> PENDING = new ConcurrentHashMap<>();

    private QuestItems() { }

    static void initialize() {
        ServerPlayerEvents.COPY_FROM.register((previous, player, alive) -> {
            List<ItemStack> kept = PENDING.remove(previous.getUUID());
            if (kept == null) return;
            for (ItemStack stack : kept) if (!player.getInventory().add(stack)) PENDING.computeIfAbsent(player.getUUID(), id -> new ArrayList<>()).add(stack);
            player.containerMenu.broadcastChanges();
        });
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!is(player.getItemInHand(hand))) return net.minecraft.world.InteractionResult.PASS;
            if (entity instanceof net.minecraft.world.entity.decoration.ItemFrame
                    || entity instanceof net.minecraft.world.entity.decoration.ArmorStand
                    || entity instanceof net.minecraft.world.entity.animal.allay.Allay) return refuse(player);
            return net.minecraft.world.InteractionResult.PASS;
        });
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!is(player.getItemInHand(hand))) return net.minecraft.world.InteractionResult.PASS;
            var block = level.getBlockState(hit.getBlockPos()).getBlock();
            if (block instanceof net.minecraft.world.level.block.LecternBlock
                    || block instanceof net.minecraft.world.level.block.ChiseledBookShelfBlock
                    || block instanceof net.minecraft.world.level.block.DecoratedPotBlock
                    || block instanceof net.minecraft.world.level.block.ShelfBlock) return refuse(player);
            return net.minecraft.world.InteractionResult.PASS;
        });
    }

    private static net.minecraft.world.InteractionResult refuse(net.minecraft.world.entity.player.Player player) {
        player.sendOverlayMessage(Component.literal("Quest items stay with you.").withStyle(ChatFormatting.GRAY));
        return net.minecraft.world.InteractionResult.FAIL;
    }

    public static Tag tag(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        CompoundTag tag = data.copyTag();
        return tag.getCompound(KEY).map(Tag::read).orElse(null);
    }

    public static boolean is(ItemStack stack) { return tag(stack) != null; }

    /** The quest item a placed find gives: its item, named after the find, with the book text and the quest tag. */
    public static ItemStack make(QuestDefinition quest, QuestDefinition.Step step, QuestDefinition.Find find) {
        QuestDefinition.Placed placed = find.placed();
        var item = BuiltInRegistries.ITEM.getOptional(Identifier.tryParse(find.target())).orElse(null);
        if (item == null) throw new IllegalArgumentException("unknown item " + find.target());
        ItemStack stack = new ItemStack(item);
        stack.set(DataComponents.ITEM_NAME, Component.literal(find.name()));
        stack.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("Quest item: " + quest.title())
                .withStyle(ChatFormatting.GOLD, ChatFormatting.ITALIC))));
        if (placed != null && !placed.pages().isEmpty()) {
            if (find.target().equals("minecraft:written_book")) {
                stack.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough(find.name()),
                        placed.author().isEmpty() ? "?" : placed.author(), 0,
                        placed.pages().stream().map(page -> Filterable.passThrough((Component) Component.literal(page))).toList(), true));
            } else {
                stack.set(DataComponents.WRITABLE_BOOK_CONTENT, new WritableBookContent(
                        placed.pages().stream().map(Filterable::passThrough).toList()));
            }
        }
        boolean keep = placed != null && placed.keep();
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag ->
                tag.put(KEY, new Tag(quest.id(), step.id(), find.name(), keep).write()));
        return stack;
    }

    /** Adds the item to the player's collection for its quest (replacing an older one of the same find). */
    static void collect(ServerPlayer player, ItemStack stack) {
        Tag tag = tag(stack);
        if (tag == null) return;
        Map<String, List<ItemStack>> all = new LinkedHashMap<>(player.getAttachedOrCreate(QuestService.COLLECTION));
        List<ItemStack> items = new ArrayList<>(all.getOrDefault(tag.quest(), List.of()));
        items.removeIf(old -> {
            Tag oldTag = tag(old);
            return oldTag != null && oldTag.find().equals(tag.find());
        });
        items.add(stack.copyWithCount(1));
        all.put(tag.quest(), List.copyOf(items));
        player.setAttached(QuestService.COLLECTION, Map.copyOf(all));
    }

    /** The player's collected quest items of one quest (empty if none). */
    public static List<ItemStack> collected(ServerPlayer player, String quest) {
        return player.getAttachedOrCreate(QuestService.COLLECTION).getOrDefault(quest, List.of());
    }

    /** Takes the player's quest items out of the inventory for the respawn (they died). */
    public static void keepForRespawn(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        List<ItemStack> kept = new ArrayList<>();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!is(stack)) continue;
            kept.add(stack.copy());
            inventory.setItem(slot, ItemStack.EMPTY);
        }
        if (!kept.isEmpty()) PENDING.computeIfAbsent(player.getUUID(), id -> new ArrayList<>()).addAll(kept);
    }

    /** Removes the quest's items (but not keep ones) from the player's inventory, the cursor and ender chest. */
    static int removeEnded(ServerPlayer player, String questId) {
        int removed = 0;
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            Tag tag = tag(inventory.getItem(slot));
            if (tag == null || !tag.removedWhenEnded(questId)) continue;
            inventory.setItem(slot, ItemStack.EMPTY);
            removed++;
        }
        Tag carried = tag(player.containerMenu.getCarried());
        if (carried != null && carried.removedWhenEnded(questId)) {
            player.containerMenu.setCarried(ItemStack.EMPTY);
            removed++;
        }
        var ender = player.getEnderChestInventory();
        for (int slot = 0; slot < ender.getContainerSize(); slot++) {
            Tag tag = tag(ender.getItem(slot));
            if (tag == null || !tag.removedWhenEnded(questId)) continue;
            ender.setItem(slot, ItemStack.EMPTY);
            removed++;
        }
        if (removed > 0) player.containerMenu.broadcastChanges();
        return removed;
    }

    /** The names of the quest items of (quest, step) the player carries (inventory, cursor, kept for a respawn). */
    static Set<String> carried(ServerPlayer player, String quest, String step) {
        Set<String> names = new java.util.HashSet<>();
        List<ItemStack> stacks = new ArrayList<>();
        Inventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) stacks.add(inventory.getItem(slot));
        stacks.add(player.containerMenu.getCarried());
        stacks.addAll(PENDING.getOrDefault(player.getUUID(), List.of()));
        for (ItemStack stack : stacks) {
            Tag tag = tag(stack);
            if (tag != null && tag.quest().equals(quest) && tag.step().equals(step)) names.add(tag.find());
        }
        return names;
    }

    /**
     * The found finds of a search step that gave a quest item the player no longer carries (pure, for tests):
     * {@code found} the finds' numbers, {@code carried} the names of the step's quest items they have.
     */
    public static List<String> lost(List<QuestDefinition.Find> finds, Set<Integer> found, Set<String> carried) {
        List<String> lost = new ArrayList<>();
        for (int index : found) {
            if (index < 0 || index >= finds.size()) continue;
            QuestDefinition.Find find = finds.get(index);
            if (find.placed() != null && !carried.contains(find.name())) lost.add(find.name());
        }
        return lost;
    }

    /**
     * A player on a search step (of their own quest) who lost a quest item of it: the step starts over (its finds
     * forgotten, progress 0) and they are told. Clan quests are left alone (the clan shares the finds).
     */
    static void checkLost(ServerPlayer player) {
        if (!player.isAlive()) return;
        QuestLog log = QuestService.log(player);
        for (var entry : log.quests().entrySet()) {
            if (!entry.getValue().active()) continue;
            QuestDefinition quest = QuestService.DEFINITIONS.get(entry.getKey());
            QuestDefinition.Step step = quest == null || quest.clan() ? null : quest.step(entry.getValue().step());
            if (step == null || step.type() != QuestDefinition.Type.SEARCH) continue;
            Set<Integer> found = log.found(quest.id(), step.id());
            if (found.isEmpty()) continue;
            List<String> lost = lost(step.finds(), found, carried(player, quest.id(), step.id()));
            if (lost.isEmpty()) continue;
            // The step starts over: other quest items of it go too, so they are found again with it.
            Inventory inventory = player.getInventory();
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                Tag tag = tag(inventory.getItem(slot));
                if (tag != null && tag.quest().equals(quest.id()) && tag.step().equals(step.id())) inventory.setItem(slot, ItemStack.EMPTY);
            }
            QuestService.restartStep(player, quest, step);
            player.sendSystemMessage(Component.literal("You lost " + String.join(", ", lost) + ". ").withStyle(ChatFormatting.RED)
                    .append(Component.literal("Search again: " + step.text()).withStyle(ChatFormatting.GOLD)));
            QuestProps.refresh(player);
            return;
        }
    }
}
