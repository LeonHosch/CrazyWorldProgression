package ekuzo.crazyworldprogression.loot;

import ekuzo.crazyworldprogression.currency.CurrencyDefinition;
import ekuzo.crazyworldprogression.currency.CurrencyRegistry;
import ekuzo.crazyworldprogression.currency.CurrencyService;
import ekuzo.crazyworldprogression.mobforge.MobForge;
import ekuzo.crazyworldprogression.mobforge.script.MobScript;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates and rolls editable pools. Each entry in an all-mode pool rolls its chance independently.
 * A one-mode pool (used for nested pools) picks exactly one entry, using the entries' chances as shares.
 */
public final class LootPoolService {
    public static final int MAX_DEPTH = 16;
    /** Highest weight of a pick-one pool entry, in hundredths (weight 10000). */
    public static final int MAX_WEIGHT = 1_000_000;
    private LootPoolService() { }

    /** Random source used by rolling; a parameter so tests can roll deterministically. */
    @FunctionalInterface
    public interface Roller {
        int nextInt(int bound);
    }

    public static Map<String, LootPoolData.Pool> all(MinecraftServer server) {
        return LootPoolData.get(server).values();
    }

    public static LootPoolData.Pool get(MinecraftServer server, Identifier id) {
        return all(server).get(id.toString());
    }

    public static void save(MinecraftServer server, LootPoolData.Pool pool) {
        Map<String, LootPoolData.Pool> proposed = new java.util.HashMap<>(all(server));
        proposed.put(pool.id().toString(), pool);
        validateCatalogue(proposed);
        LootPoolData.get(server).put(pool);
    }

    static void validateCatalogue(Map<String, LootPoolData.Pool> pools) {
        for (LootPoolData.Pool value : pools.values()) validate(value.id(), pools, new HashSet<>(), 0);
    }

    /** Pools that contain the given pool as a nested entry. */
    public static List<LootPoolData.Pool> parents(Map<String, LootPoolData.Pool> pools, Identifier id) {
        return pools.values().stream().filter(pool -> pool.entries().stream()
                .anyMatch(entry -> entry.kind().equals("pool") && entry.target().equals(id))).toList();
    }

    /** True when a pool is nested inside another pool, so the top-level list hides it. */
    public static boolean nested(Map<String, LootPoolData.Pool> pools, Identifier id) {
        return !parents(pools, id).isEmpty();
    }

    /** Free ID for a new nested pool owned by the given parent. */
    public static Identifier nestedId(Map<String, LootPoolData.Pool> pools, Identifier parent) {
        for (int index = 1; ; index++) {
            Identifier candidate = Identifier.fromNamespaceAndPath(parent.getNamespace(),
                    parent.getPath() + "/nested_" + index);
            if (!pools.containsKey(candidate.toString())) return candidate;
        }
    }

    /** Deletes a pool plus the nested pools only it uses, so no orphaned nested pools stay behind. */
    public static void delete(MinecraftServer server, Identifier id) {
        Map<String, LootPoolData.Pool> pools = all(server);
        if (!pools.containsKey(id.toString())) throw new IllegalArgumentException("Unknown loot pool " + id);
        LootPoolData.Pool parent = parents(pools, id).stream().findFirst().orElse(null);
        if (parent != null) throw new IllegalArgumentException("Loot pool is used by " + parent.id());
        Set<String> removed = new java.util.LinkedHashSet<>();
        collectOwned(id, pools, removed);
        for (String value : removed) {
            Identifier removedId = Identifier.parse(value);
            requireUnusedByScripts(removedId);
            if (FishingLootService.all(server).stream().anyMatch(rule -> rule.pool().equals(removedId)))
                throw new IllegalArgumentException("Loot pool " + removedId + " is used by a fishing rule");
        }
        for (String value : removed) LootPoolData.get(server).remove(Identifier.parse(value));
    }

    /** After a nested entry was removed, deletes that nested pool when nothing else uses it. */
    public static void deleteIfUnused(MinecraftServer server, Identifier nestedId) {
        Map<String, LootPoolData.Pool> pools = all(server);
        if (!pools.containsKey(nestedId.toString()) || !parents(pools, nestedId).isEmpty()) return;
        try {
            delete(server, nestedId);
        } catch (IllegalArgumentException ignored) {
            // Still referenced by a script, so it stays available as a top-level pool.
        }
    }

    static void collectOwned(Identifier id, Map<String, LootPoolData.Pool> pools, Set<String> removed) {
        if (!removed.add(id.toString())) return;
        LootPoolData.Pool pool = pools.get(id.toString());
        if (pool == null) return;
        for (LootPoolData.Entry entry : pool.entries()) {
            if (!entry.kind().equals("pool")) continue;
            boolean usedElsewhere = parents(pools, entry.target()).stream()
                    .anyMatch(other -> !removed.contains(other.id().toString()));
            if (!usedElsewhere) collectOwned(entry.target(), pools, removed);
        }
    }

    /**
     * Moves fishing conditions to where they belong: items lose theirs, and a nested pool keeps only one. Each
     * extra condition becomes a nested pool of its own, so the odds stay the same. Returns every pool that changed
     * or is new, ready to be stored.
     */
    static List<LootPoolData.Pool> splitConditions(Map<String, LootPoolData.Pool> pools) {
        Map<String, LootPoolData.Pool> result = new java.util.LinkedHashMap<>();
        Set<String> taken = new HashSet<>(pools.keySet());
        for (LootPoolData.Pool pool : pools.values()) {
            List<LootPoolData.Entry> entries = new java.util.ArrayList<>();
            boolean changed = false;
            for (LootPoolData.Entry entry : pool.entries()) {
                List<String[]> conditions = entry.conditions();
                if (conditions.isEmpty() || entry.kind().equals("pool") && conditions.size() == 1) {
                    entries.add(entry);
                    continue;
                }
                changed = true;
                LootPoolData.Entry current = entry.when(LootPoolData.Entry.ANY, LootPoolData.Entry.ANY,
                        LootPoolData.Entry.ANY).withChance(10000);
                for (int index = conditions.size() - 1; index >= 0; index--) {
                    String[] condition = conditions.get(index);
                    Identifier id = freeId(pool.id(), taken);
                    String name = pool.name() + " · " + condition[1];
                    result.put(id.toString(), new LootPoolData.Pool(id, name.length() > 80 ? name.substring(0, 80) : name,
                            "one", List.of(current)));
                    LootPoolData.Entry reference = new LootPoolData.Entry("pool", id,
                            index == 0 ? entry.chance() : 10000, 1, 1, 1);
                    current = switch (condition[0]) {
                        case "liquid" -> reference.when(condition[1], LootPoolData.Entry.ANY, LootPoolData.Entry.ANY);
                        case "time" -> reference.when(LootPoolData.Entry.ANY, condition[1], LootPoolData.Entry.ANY);
                        default -> reference.when(LootPoolData.Entry.ANY, LootPoolData.Entry.ANY, condition[1]);
                    };
                }
                entries.add(current);
            }
            if (changed) result.put(pool.id().toString(), new LootPoolData.Pool(pool.id(), pool.name(), pool.mode(), entries));
        }
        return List.copyOf(result.values());
    }

    private static Identifier freeId(Identifier base, Set<String> taken) {
        for (int index = 1; ; index++) {
            Identifier id = Identifier.parse(base.getNamespace() + ":" + base.getPath() + "/c" + index);
            if (taken.add(id.toString())) return id;
        }
    }

    private static void requireUnusedByScripts(Identifier id) {
        for (MobScript script : MobForge.SCRIPTS.all()) {
            if (script.steps().stream().anyMatch(step -> step instanceof MobScript.LootPoolStep loot
                    && loot.lootPoolId().equals(id)))
                throw new IllegalArgumentException("Loot pool " + id + " is used by script " + script.id());
        }
    }

    private static void validate(Identifier id, Map<String, LootPoolData.Pool> pools,
                                 Set<String> path, int depth) {
        LootPoolData.Pool pool = pools.get(id.toString());
        if (pool == null) throw new IllegalArgumentException("Unknown nested loot pool " + id);
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("Loot pools can nest at most " + MAX_DEPTH + " levels");
        if (!path.add(id.toString())) throw new IllegalArgumentException("Circular loot pool reference: " + id);
        if (pool.name().isBlank() || pool.name().length() > 80) throw new IllegalArgumentException("Pool name must be 1–80 characters");
        if (!pool.mode().equals("all") && !pool.mode().equals("one")) throw new IllegalArgumentException("Unknown loot pool mode");
        if (pool.entries().size() > 128) throw new IllegalArgumentException("Pool has more than 128 rewards");
        for (LootPoolData.Entry entry : pool.entries()) {
            if (entry.xpPerItem() < 0 || entry.xpPerItem() > 1_000_000
                    || (entry.xpPerItem() != 0 && !entry.kind().equals("item")))
                throw new IllegalArgumentException("Item XP must be between 0 and 1000000");
            if (entry.level() < 0 || entry.level() > 1_000_000
                    || (entry.level() != 0 && !entry.kind().equals("item")))
                throw new IllegalArgumentException("Item level must be between 0 and 1000000");
            if (entry.showInChat() && !entry.kind().equals("item"))
                throw new IllegalArgumentException("Chat announcements are available for item rewards only");
            // Pick-one pools keep a weight (hundredths, up to 10000) in chance; other pools a chance up to 100%.
            int maxChance = pool.mode().equals("one") ? MAX_WEIGHT : 10000;
            if (entry.chance() < 0 || entry.chance() > maxChance || entry.weight() < 1 || entry.weight() > 10000)
                throw new IllegalArgumentException(pool.mode().equals("one") ? "Weight must be between 0 and 10000"
                        : "Chance must be between 0% and 100%");
            if (!LootPoolData.Entry.LIQUIDS.contains(entry.liquid()) || !LootPoolData.Entry.TIMES.contains(entry.time())
                    || !LootPoolData.Entry.WEATHERS.contains(entry.weather()))
                throw new IllegalArgumentException("Unknown fishing condition on " + entry.target());
            // Fishing conditions live on nested pools only, one each; more are made by nesting a pool in a pool.
            if (!entry.kind().equals("pool") && !entry.always())
                throw new IllegalArgumentException("Only nested pools can have a fishing condition: " + entry.target());
            if (entry.conditions().size() > 1)
                throw new IllegalArgumentException("A nested pool takes one condition; nest another pool inside it for more");
            if (entry.min() < 1 || entry.max() < entry.min() || entry.max() > 2304)
                throw new IllegalArgumentException("Reward amount must be between 1 and 2304");
            switch (entry.kind()) {
                case "item" -> {
                    Item item = BuiltInRegistries.ITEM.getOptional(entry.target()).orElse(null);
                    if (item == null || item == Items.AIR) throw new IllegalArgumentException("Unknown item " + entry.target());
                }
                case "currency" -> {
                    CurrencyDefinition currency = CurrencyRegistry.require(entry.target());
                    if (currency.scope() != CurrencyDefinition.CurrencyScope.PLAYER)
                        throw new IllegalArgumentException("Currency must be player scoped: " + entry.target());
                }
                case "pool" -> validate(entry.target(), pools, path, depth + 1);
                case MobLoot.VANILLA -> {
                    if (!entry.target().getPath().startsWith("entities/"))
                        throw new IllegalArgumentException("Vanilla drops need a mob loot table, such as minecraft:entities/zombie");
                }
                case "mount", "pet" -> {
                    if (!ekuzo.crazyworldprogression.collectibles.Collectibles.exists(entry.kind(), entry.target()))
                        throw new IllegalArgumentException("Unknown " + entry.kind() + " " + entry.target());
                }
                default -> throw new IllegalArgumentException("Unknown reward type " + entry.kind());
            }
        }
        path.remove(id.toString());
    }

    public static void roll(MinecraftServer server, ServerPlayer player, Identifier id) {
        roll(server, player, id, java.util.function.UnaryOperator.identity());
    }

    /**
     * Rolls a pool for the player; {@code adjust} may change each rewarded item stack before it is given (amount,
     * quality), or empty it.
     */
    public static void roll(MinecraftServer server, ServerPlayer player, Identifier id,
                            java.util.function.UnaryOperator<ItemStack> adjust) {
        Map<String, LootPoolData.Pool> pools = all(server);
        validate(id, pools, new HashSet<>(), 0);
        List<LootPoolData.Entry> rewards = pick(id, pools, player.getRandom()::nextInt);
        FishingJournal.recordLoot(player, id, rewards);
        int postmasterItems = 0;
        int droppedItems = 0;
        for (LootPoolData.Entry reward : rewards) {
            if (reward.kind().equals(MobLoot.VANILLA)) {
                // The mob's vanilla loot table, rolled with the kill; every stack is given like an item reward.
                List<ItemStack> drops = MobLoot.rollVanilla(player, reward.target());
                FishingJournal.recordLootItems(player, id, drops);
                for (ItemStack drop : drops) {
                    ItemStack adjusted = adjust.apply(drop);
                    if (adjusted.isEmpty()) continue;
                    Delivery delivery = deliver(player, adjusted);
                    postmasterItems += delivery.postmasterItems();
                    droppedItems += delivery.droppedItems();
                }
                continue;
            }
            Delivery delivery = grant(server, player, reward, adjust);
            postmasterItems += delivery.postmasterItems();
            droppedItems += delivery.droppedItems();
        }
        notifyDelivery(player, postmasterItems, droppedItems);
    }

    /** One message per roll for postmaster deliveries, a half-full warning, and items dropped on the ground. */
    private static void notifyDelivery(ServerPlayer player, int postmasterItems, int droppedItems) {
        if (postmasterItems > 0) player.sendSystemMessage(Component.translatableWithFallback(
                "message.crazy-world-progression.postmaster.delivered",
                "Your inventory was full, so %s loot item(s) were sent to your postmaster. %s",
                postmasterItems, postmasterLink()).withStyle(ChatFormatting.YELLOW));
        int used = PostmasterService.usedSlots(player);
        if (used > PostmasterService.SLOTS / 2) player.sendSystemMessage(Component.translatableWithFallback(
                "message.crazy-world-progression.postmaster.half_full",
                "Your postmaster is more than half full (%s/%s slots). Please clear it soon. %s",
                used, PostmasterService.SLOTS, postmasterLink()).withStyle(ChatFormatting.GOLD));
        if (droppedItems > 0) player.sendSystemMessage(Component.translatableWithFallback(
                "message.crazy-world-progression.postmaster.dropped",
                "Your postmaster is full! %s loot item(s) dropped on the ground at your feet. Anyone can pick them up.",
                droppedItems).withStyle(ChatFormatting.RED));
    }

    private static MutableComponent postmasterLink() {
        return Component.translatableWithFallback("message.crazy-world-progression.postmaster.open",
                        "[Open postmaster]")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                        .withClickEvent(new ClickEvent.RunCommand("/postmaster"))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("/postmaster"))));
    }

    /** Rolls a validated pool and returns the item and currency rewards it produced. */
    public static List<LootPoolData.Entry> pick(Identifier id, Map<String, LootPoolData.Pool> pools, Roller random) {
        return pick(id, pools, random, entry -> true);
    }

    /**
     * Like {@link #pick(Identifier, Map, Roller)}, but entries that fail {@code allowed} are left out, as if they were
     * not in the pool (a pick-one pool shares its odds among the rest). Used for level requirements.
     */
    public static List<LootPoolData.Entry> pick(Identifier id, Map<String, LootPoolData.Pool> pools, Roller random,
                                                java.util.function.Predicate<LootPoolData.Entry> allowed) {
        List<LootPoolData.Entry> rewards = new ArrayList<>();
        choose(id, pools, random, rewards, 0, allowed);
        return rewards;
    }

    private static void choose(Identifier id, Map<String, LootPoolData.Pool> pools, Roller random,
                               List<LootPoolData.Entry> rewards, int depth,
                               java.util.function.Predicate<LootPoolData.Entry> allowed) {
        LootPoolData.Pool pool = pools.get(id.toString());
        if (pool == null || pool.entries().isEmpty() || depth > MAX_DEPTH) return;
        List<LootPoolData.Entry> entries = pool.entries().stream()
                .filter(allowed).toList();
        if (pool.mode().equals("one")) {
            int total = entries.stream().mapToInt(LootPoolData.Entry::chance).sum();
            if (total <= 0) return;
            int pick = random.nextInt(total);
            for (LootPoolData.Entry entry : entries) {
                pick -= entry.chance();
                if (pick < 0) { select(entry, pools, random, rewards, depth, allowed); break; }
            }
        } else {
            for (LootPoolData.Entry entry : entries) {
                if (random.nextInt(10000) < entry.chance()) select(entry, pools, random, rewards, depth, allowed);
            }
        }
    }

    private static void select(LootPoolData.Entry entry, Map<String, LootPoolData.Pool> pools,
                               Roller random, List<LootPoolData.Entry> rewards, int depth,
                               java.util.function.Predicate<LootPoolData.Entry> allowed) {
        if (entry.kind().equals("pool")) choose(entry.target(), pools, random, rewards, depth + 1, allowed);
        else rewards.add(entry);
    }

    private static Delivery grant(MinecraftServer server, ServerPlayer player, LootPoolData.Entry reward,
                                  java.util.function.UnaryOperator<ItemStack> adjust) {
        int amount = reward.min() + player.getRandom().nextInt(reward.max() - reward.min() + 1);
        if (reward.kind().equals("currency")) {
            CurrencyService.credit(server, player.getUUID(), reward.target(), amount);
            return new Delivery(0, 0);
        }
        // Mounts and pets are unlocked, never given as items.
        if (reward.kind().equals("mount") || reward.kind().equals("pet")) {
            ekuzo.crazyworldprogression.collectibles.Collectibles.unlock(player, reward.kind(), reward.target());
            return new Delivery(0, 0);
        }
        Item item = BuiltInRegistries.ITEM.getValue(reward.target());
        ItemStack template = adjust.apply(new ItemStack(item, amount));
        if (template.isEmpty()) return new Delivery(0, 0);
        Delivery delivery = deliver(player, template);
        if (reward.showInChat()) server.getPlayerList().broadcastSystemMessage(announcement(player, template), false);
        return delivery;
    }

    /** Gives the items to the player: inventory, then the postmaster, then the ground at their feet. */
    private static Delivery deliver(ServerPlayer player, ItemStack template) {
        int amount = template.getCount();
        int stackSize = Math.max(1, template.getItem().getDefaultMaxStackSize());
        int stored = 0;
        int dropped = 0;
        while (amount > 0) {
            int count = Math.min(amount, stackSize);
            ItemStack stack = template.copyWithCount(count);
            // Only offer what really fits: in creative mode, Inventory.add deletes items that do not fit.
            int fits = Math.min(count, roomFor(player.getInventory().getNonEquipmentItems(), stack));
            if (fits > 0) {
                ItemStack given = stack.split(fits);
                player.getInventory().add(given);
                if (!given.isEmpty()) stack.grow(given.getCount());
            }
            if (!stack.isEmpty()) {
                PostmasterService.DepositResult result = PostmasterService.deposit(player, stack);
                stored += result.stored();
                if (result.overflow() > 0) {
                    dropAtFeet(player, stack.copyWithCount(result.overflow()));
                    dropped += result.overflow();
                }
            }
            amount -= count;
        }
        player.containerMenu.broadcastChanges();
        return new Delivery(stored, dropped);
    }

    /** "Player just got [Item]" with the item's tooltip on hover; the count is shown when more than one. */
    static Component announcement(ServerPlayer player, ItemStack stack) {
        Component itemName = stack.getDisplayName();
        return stack.getCount() > 1
                ? Component.translatableWithFallback("message.crazy-world-progression.loot.announce_count",
                        "%s just got %sx %s", player.getDisplayName(), stack.getCount(), itemName)
                : Component.translatableWithFallback("message.crazy-world-progression.loot.announce",
                        "%s just got %s", player.getDisplayName(), itemName);
    }

    /** How many of this stack fit into the given inventory slots without anything being lost. */
    static int roomFor(List<ItemStack> slots, ItemStack stack) {
        int room = 0;
        for (ItemStack slot : slots) {
            if (slot.isEmpty()) room += stack.getMaxStackSize();
            else if (ItemStack.isSameItemSameComponents(slot, stack))
                room += Math.max(0, slot.getMaxStackSize() - slot.getCount());
        }
        return room;
    }

    /** Drops the item at the player's position, not thrown ahead like a Q drop. */
    private static void dropAtFeet(ServerPlayer player, ItemStack stack) {
        ItemEntity entity = new ItemEntity(player.level(), player.getX(), player.getY() + 0.25, player.getZ(),
                stack, 0.0, 0.1, 0.0);
        entity.setDefaultPickUpDelay();
        player.level().addFreshEntity(entity);
    }

    private record Delivery(int postmasterItems, int droppedItems) { }
}
