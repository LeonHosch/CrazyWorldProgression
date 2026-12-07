package ekuzo.crazyworldprogression.loot;

import ekuzo.crazyworldprogression.currency.CurrencyService;
import ekuzo.crazyworldprogression.portals.PocketEditorService;
import ekuzo.crazyworldprogression.portals.PortalService;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.material.FluidState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Fishing: every biome or pocket added here has one pick-one loot pool (its "fishing pool"). A catch picks exactly
 * one of the pool's entries by weight. Items have no conditions: a nested pool carries one condition (lava, time or
 * weather) for everything inside it, and a pool nested in it adds the next. Everything is water fishing unless a
 * lava pool is around it. Only what can bite right now (all conditions on the way match, the player has the
 * proficiency rank) is picked. Vanilla fishing loot is never used.
 */
public final class FishingLootService {
    private FishingLootService() { }

    /** The location's data, with rules from before format 2 merged into one rule per location. */
    private static FishingLootData data(MinecraftServer server) {
        FishingLootData data = FishingLootData.get(server);
        if (data.format < FishingLootData.FORMAT) migrate(server, data);
        return data;
    }

    public static List<FishingLootData.Rule> all(MinecraftServer server) {
        return data(server).rules();
    }

    public static FishingLootData.Rule get(MinecraftServer server, Identifier id) {
        return all(server).stream().filter(rule -> rule.id().equals(id)).findFirst().orElse(null);
    }

    public static List<String> locations(MinecraftServer server) {
        return data(server).locations();
    }

    /** True for pools that belong to a fishing location (they are edited on the Fishing page). */
    public static boolean isFishingPool(MinecraftServer server, Identifier pool) {
        return all(server).stream().anyMatch(rule -> rule.pool().equals(pool));
    }

    /** The location's fishing pool, created (with its rule) when the location has none yet. */
    public static Identifier ensurePool(MinecraftServer server, String location) {
        if (!locations(server).contains(location))
            throw new IllegalArgumentException("Unknown biome or pocket " + location);
        FishingLootData.Rule rule = rulesAt(server, location).stream().findFirst().orElse(null);
        if (rule != null && LootPoolService.get(server, rule.pool()) != null) return rule.pool();
        Identifier pool = rule != null ? rule.pool() : poolId(location, LootPoolService.all(server).keySet());
        LootPoolService.save(server, new LootPoolData.Pool(pool, poolName(location), "one", List.of()));
        Identifier ruleId = rule != null ? rule.id() : nextRuleId(server);
        FishingLootData.get(server).put(new FishingLootData.Rule(ruleId, pool, location, "", "any", "any", 100));
        return pool;
    }

    /**
     * The location's lava pool, created when it has none: a nested pool of the fishing pool whose entry carries the
     * lava condition, so everything in it bites in lava only. The editor shows it as the location's Lava tab.
     */
    public static Identifier ensureLavaPool(MinecraftServer server, String location) {
        Identifier poolId = ensurePool(server, location);
        LootPoolData.Pool pool = LootPoolService.get(server, poolId);
        for (LootPoolData.Entry entry : pool.entries())
            if (entry.kind().equals("pool") && entry.liquid().equals("lava")
                    && LootPoolService.get(server, entry.target()) != null) return entry.target();
        Identifier lava = LootPoolService.nestedId(LootPoolService.all(server), poolId);
        LootPoolService.save(server, new LootPoolData.Pool(lava, "Lava", "one", List.of()));
        List<LootPoolData.Entry> entries = new ArrayList<>(pool.entries());
        entries.add(new LootPoolData.Entry("pool", lava, 100, 1, 1, 1).when("lava", LootPoolData.Entry.ANY,
                LootPoolData.Entry.ANY));
        LootPoolService.save(server, new LootPoolData.Pool(pool.id(), pool.name(), pool.mode(), entries));
        return lava;
    }

    private static Identifier nextRuleId(MinecraftServer server) {
        for (int index = 1; index <= 4096; index++) {
            Identifier candidate = ekuzo.crazyworldprogression.CrazyWorldProgression.id("fishing_rule_" + index);
            if (get(server, candidate) == null) return candidate;
        }
        throw new IllegalArgumentException("Too many fishing locations");
    }

    /** "crazy-world-progression:fishing/minecraft/river" for minecraft:river; a free ID in {@code taken}. */
    static Identifier poolId(String location, java.util.Collection<String> taken) {
        String path = location.isEmpty() ? "any"
                : location.startsWith("#") ? "tag/" + location.substring(1).replace(':', '/')
                : location.replace(':', '/');
        path = "fishing/" + path.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9/._-]", "_");
        Identifier id = ekuzo.crazyworldprogression.CrazyWorldProgression.id(path);
        for (int index = 2; taken.contains(id.toString()); index++)
            id = ekuzo.crazyworldprogression.CrazyWorldProgression.id(path + "_" + index);
        return id;
    }

    static String poolName(String location) {
        String name = "Fishing: " + (location.isEmpty() ? "any biome" : location);
        return name.length() > 80 ? name.substring(0, 80) : name;
    }

    public static List<FishingLootData.Rule> rulesAt(MinecraftServer server, String location) {
        return all(server).stream().filter(rule -> rule.biome().equals(location)).toList();
    }

    public static void createLocation(MinecraftServer server, Identifier location) {
        String value = location.toString();
        if (locations(server).contains(value))
            throw new IllegalArgumentException("Biome or pocket already exists: " + location);
        if (!PocketEditorService.exists(server, location)
                && server.registryAccess().lookupOrThrow(Registries.BIOME)
                .get(ResourceKey.create(Registries.BIOME, location)).isEmpty())
            throw new IllegalArgumentException("Unknown biome or pocket " + location);
        FishingLootData.get(server).addLocation(value);
        ensurePool(server, value);
    }

    /** Removes the location and its fishing pool (unless a script still uses that pool). */
    public static void deleteLocation(MinecraftServer server, String location) {
        if (!locations(server).contains(location))
            throw new IllegalArgumentException("Unknown biome or pocket " + location);
        List<Identifier> pools = rulesAt(server, location).stream().map(FishingLootData.Rule::pool).toList();
        FishingLootData.get(server).removeLocation(location);
        for (Identifier pool : pools) {
            if (isFishingPool(server, pool) || LootPoolService.get(server, pool) == null) continue;
            if (!pool.getPath().startsWith("fishing/")) continue;
            try {
                LootPoolService.delete(server, pool);
            } catch (IllegalArgumentException ignored) {
                // Still used elsewhere (a script or another pool), so it stays as a normal loot pool.
            }
        }
    }

    public static void save(MinecraftServer server, FishingLootData.Rule rule) {
        if (all(server).size() >= 256 && get(server, rule.id()) == null)
            throw new IllegalArgumentException("At most 256 fishing rules are allowed");
        if (LootPoolService.get(server, rule.pool()) == null)
            throw new IllegalArgumentException("Unknown loot pool " + rule.pool());
        validateSelector(rule.biome(), "biome");
        validateSelector(rule.liquid(), "liquid");
        if (!rule.biome().isEmpty() && !rule.biome().startsWith("#")
                && !PocketEditorService.exists(server, Identifier.parse(rule.biome()))
                && server.registryAccess().lookupOrThrow(Registries.BIOME)
                .get(ResourceKey.create(Registries.BIOME, Identifier.parse(rule.biome()))).isEmpty())
            throw new IllegalArgumentException("Unknown biome or pocket " + rule.biome());
        if (!List.of("any", "clear", "rain", "thunder").contains(rule.weather()))
            throw new IllegalArgumentException("Weather must be any, clear, rain, or thunder");
        if (!List.of("any", "day", "night").contains(rule.time()))
            throw new IllegalArgumentException("Time must be any, day, or night");
        if (rule.weight() < 1 || rule.weight() > 10000)
            throw new IllegalArgumentException("Ruleset weight must be between 1 and 10000");
        FishingLootData.get(server).put(rule);
    }

    public static void delete(MinecraftServer server, Identifier id) {
        FishingLootData.get(server).remove(id);
    }

    private static void validateSelector(String value, String label) {
        if (value.startsWith("#")) throw new IllegalArgumentException("Fishing rules no longer use # tags");
        if (value.length() > 128 || (!value.isEmpty() && Identifier.tryParse(value) == null))
            throw new IllegalArgumentException("Invalid " + label + " ID: " + value);
        if (!value.isEmpty() && !value.startsWith("#")) {
            Identifier id = Identifier.parse(value);
            if (label.equals("liquid") && BuiltInRegistries.FLUID.getOptional(id).isEmpty())
                throw new IllegalArgumentException("Unknown fluid " + id);
        }
    }

    /** Pure selection function, also usable by content mods with their own fishing mechanics. */
    public static List<FishingLootData.Rule> matching(List<FishingLootData.Rule> rules,
            Identifier biome, Predicate<Identifier> biomeTag, Identifier liquid, Predicate<Identifier> liquidTag,
            String weather, String time) {
        return matching(rules, biome, biomeTag, null, liquid, liquidTag, weather, time);
    }

    public static List<FishingLootData.Rule> matching(List<FishingLootData.Rule> rules,
            Identifier biome, Predicate<Identifier> biomeTag, Identifier pocket,
            Identifier liquid, Predicate<Identifier> liquidTag, String weather, String time) {
        List<FishingLootData.Rule> result = new ArrayList<>();
        for (FishingLootData.Rule rule : rules) {
            if ((selectorMatches(rule.biome(), biome, biomeTag)
                    || pocketMatches(rule.biome(), pocket))
                    && selectorMatches(rule.liquid(), liquid, liquidTag)
                    && weatherMatches(rule.weather(), weather)
                    && (rule.time().equals("any") || rule.time().equals(time))) result.add(rule);
        }
        if (pocket != null && result.stream().anyMatch(rule -> rule.biome().equals(pocket.toString())))
            return result.stream().filter(rule -> rule.biome().equals(pocket.toString())).toList();
        return result;
    }

    /** Rain rules also bite in thunderstorms (it rains then too); thunder rules only in thunderstorms. */
    static boolean weatherMatches(String rule, String weather) {
        return rule.equals("any") || rule.equals(weather) || (rule.equals("rain") && weather.equals("thunder"));
    }

    private static boolean pocketMatches(String selector, Identifier pocket) {
        return pocket != null && !selector.isEmpty() && !selector.startsWith("#")
                && selector.equals(pocket.toString());
    }

    /** The current pocket in either its workshop or a running instance. */
    public static Identifier pocketAt(ServerLevel level) {
        MinecraftServer server = level.getServer();
        Identifier dimension = level.dimension().identifier();
        Identifier workshop = PocketEditorService.pocketForDimension(server, dimension);
        if (workshop != null) return workshop;
        return PortalService.activeInstances(server).stream()
                .filter(instance -> instance.slotDimension().equals(dimension))
                .map(PortalService.ActiveInstance::templateId).findFirst().orElse(null);
    }

    private static boolean selectorMatches(String selector, Identifier id, Predicate<Identifier> tag) {
        if (selector.isEmpty()) return true;
        if (selector.startsWith("#")) {
            Identifier tagId = Identifier.tryParse(selector.substring(1));
            return tagId != null && tag.test(tagId);
        }
        return id != null && selector.equals(id.toString());
    }

    /** Picks one of the matching rules. Weights are relative among the rules that match this catch. */
    public static FishingLootData.Rule choose(List<FishingLootData.Rule> rules, LootPoolService.Roller random) {
        long total = 0;
        for (FishingLootData.Rule rule : rules) if (rule.weight() > 0) total += rule.weight();
        if (total == 0 || total > Integer.MAX_VALUE) return null;
        int roll = random.nextInt((int) total);
        for (FishingLootData.Rule rule : rules) {
            if (rule.weight() <= 0) continue;
            roll -= rule.weight();
            if (roll < 0) return rule;
        }
        return null;
    }

    /** The liquid a bobber is in, as fishing conditions see it. */
    public record Liquid(String kind, boolean source) {
        public static Liquid of(FluidState fluid) {
            if (fluid.is(FluidTags.WATER)) return new Liquid("water", fluid.isSource());
            if (fluid.is(FluidTags.LAVA)) return new Liquid("lava", fluid.isSource());
            return new Liquid(fluid.isEmpty() ? "" : String.valueOf(BuiltInRegistries.FLUID.getKey(fluid.getType())),
                    fluid.isSource());
        }
    }

    /** Whether a nested pool's time and weather condition holds (its liquid is handled along the way, see bites). */
    public static boolean conditionsMatch(LootPoolData.Entry entry, String weather, String time) {
        return weatherMatches(entry.weather(), weather)
                && (entry.time().equals(LootPoolData.Entry.ANY) || entry.time().equals(time));
    }

    /** Whether the entry makes everything inside it lava fishing. Without it everything is water fishing. */
    private static boolean lava(LootPoolData.Entry entry) {
        return entry.liquid().equals("lava");
    }

    /**
     * What may bite right now, {@code inLava} being whether a lava pool is around the entry: an item the player's
     * rank allows and that suits the liquid (lava pools bite in lava, everything else in water), or a nested pool
     * whose time and weather match and that has something below it that may bite. All conditions on the way down
     * have to hold.
     */
    private static boolean bites(LootPoolData.Entry entry, boolean inLava, Map<String, LootPoolData.Pool> pools,
            Liquid liquid, String weather, String time, Predicate<LootPoolData.Entry> allowed, int depth) {
        if (entry.chance() <= 0) return false;
        if (!entry.kind().equals("pool"))
            return liquid.kind().equals(inLava ? "lava" : "water") && allowed.test(entry);
        if (depth > LootPoolService.MAX_DEPTH || !conditionsMatch(entry, weather, time)) return false;
        LootPoolData.Pool pool = pools.get(entry.target().toString());
        boolean lavaInside = inLava || lava(entry);
        return pool != null && pool.entries().stream()
                .anyMatch(inner -> bites(inner, lavaInside, pools, liquid, weather, time, allowed, depth + 1));
    }

    /** What may bite right now among the top entries of a fishing pool (see {@link #bites}). */
    public static Predicate<LootPoolData.Entry> usable(Map<String, LootPoolData.Pool> pools, Liquid liquid,
            String weather, String time, Predicate<LootPoolData.Entry> allowed) {
        return entry -> bites(entry, false, pools, liquid, weather, time, allowed, 0);
    }

    /**
     * What one catch gives: one of the matching rules' top entries that may bite, by weight; a nested pool then
     * picks from its own entries the same way (all of them roll in an every-entry pool). Empty when nothing can bite.
     */
    public static List<LootPoolData.Entry> catchRewards(List<FishingLootData.Rule> rules,
            Map<String, LootPoolData.Pool> pools, Liquid liquid, String weather, String time,
            Predicate<LootPoolData.Entry> allowed, LootPoolService.Roller random) {
        List<LootPoolData.Entry> candidates = new ArrayList<>();
        java.util.Set<Identifier> seen = new java.util.HashSet<>();
        for (FishingLootData.Rule rule : rules) {
            LootPoolData.Pool pool = pools.get(rule.pool().toString());
            if (pool == null || !seen.add(pool.id())) continue;
            candidates.addAll(pool.entries());
        }
        List<LootPoolData.Entry> rewards = new ArrayList<>();
        choose(candidates, true, false, pools, liquid, weather, time, allowed, random, rewards, 0);
        return rewards;
    }

    private static void choose(List<LootPoolData.Entry> entries, boolean pickOne, boolean inLava,
            Map<String, LootPoolData.Pool> pools, Liquid liquid, String weather, String time,
            Predicate<LootPoolData.Entry> allowed, LootPoolService.Roller random, List<LootPoolData.Entry> rewards,
            int depth) {
        List<LootPoolData.Entry> open = entries.stream()
                .filter(entry -> bites(entry, inLava, pools, liquid, weather, time, allowed, depth)).toList();
        if (pickOne) {
            long total = 0;
            for (LootPoolData.Entry entry : open) total += entry.chance();
            if (total <= 0 || total > Integer.MAX_VALUE) return;
            int roll = random.nextInt((int) total);
            for (LootPoolData.Entry entry : open) {
                roll -= entry.chance();
                if (roll < 0) {
                    take(entry, inLava, pools, liquid, weather, time, allowed, random, rewards, depth);
                    return;
                }
            }
        } else {
            for (LootPoolData.Entry entry : open)
                if (random.nextInt(10000) < entry.chance())
                    take(entry, inLava, pools, liquid, weather, time, allowed, random, rewards, depth);
        }
    }

    private static void take(LootPoolData.Entry entry, boolean inLava, Map<String, LootPoolData.Pool> pools,
            Liquid liquid, String weather, String time, Predicate<LootPoolData.Entry> allowed,
            LootPoolService.Roller random, List<LootPoolData.Entry> rewards, int depth) {
        if (!entry.kind().equals("pool")) {
            rewards.add(entry);
            return;
        }
        LootPoolData.Pool nested = pools.get(entry.target().toString());
        if (nested != null) choose(nested.entries(), nested.mode().equals("one"), inLava || lava(entry), pools, liquid,
                weather, time, allowed, random, rewards, depth + 1);
    }

    /**
     * What a catch gives. Vanilla fishing is off: a place nobody set up, or one where nothing can bite right now,
     * catches nothing (an empty list). Only content mods call this with other rods; null never comes back.
     */
    public static ObjectArrayList<ItemStack> catchAt(ServerLevel level, ServerPlayer player,
            BlockPos pos, FluidState fluid) {
        MinecraftServer server = level.getServer();
        List<FishingLootData.Rule> rules = all(server);
        Holder<Biome> biome = level.getBiome(pos);
        Identifier biomeId = biome.unwrapKey().map(key -> key.identifier()).orElse(null);
        Identifier fluidId = fluid.isEmpty() ? null : BuiltInRegistries.FLUID.getKey(fluid.getType());
        // Vanilla flowing fluids use separate registry IDs. Treat them as their source liquid.
        if (fluid.is(FluidTags.WATER)) fluidId = Identifier.withDefaultNamespace("water");
        else if (fluid.is(FluidTags.LAVA)) fluidId = Identifier.withDefaultNamespace("lava");
        String weather = level.isRainingAt(pos) ? (level.isThundering() ? "thunder" : "rain") : "clear";
        long dayTick = Math.floorMod(level.getDefaultClockTime(), 24000L);
        String time = dayTick >= 13000L && dayTick < 23000L ? "night" : "day";
        List<FishingLootData.Rule> matches = matching(rules, biomeId,
                id -> biome.is(TagKey.create(Registries.BIOME, id)), pocketAt(level), fluidId,
                id -> fluid.is(TagKey.create(Registries.FLUID, id)), weather, time);
        Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
        matches = matches.stream().filter(rule -> pools.containsKey(rule.pool().toString())).toList();
        if (matches.isEmpty()) return new ObjectArrayList<>();
        // Fish above the player's fishing level cannot bite yet.
        int fishingLevel = FishingJournal.level(player);
        // A mount or pet the player already has cannot be caught again.
        java.util.function.Predicate<LootPoolData.Entry> allowed = entry -> entry.level() <= fishingLevel
                && !((entry.kind().equals("mount") || entry.kind().equals("pet"))
                && ekuzo.crazyworldprogression.collectibles.Collectibles.unlocked(player, entry.kind(), entry.target()));
        // Nothing can bite here right now (no entry for these conditions): nothing is caught.
        List<LootPoolData.Entry> rewards = catchRewards(matches, pools, Liquid.of(fluid), weather, time, allowed,
                player.getRandom()::nextInt);
        ObjectArrayList<ItemStack> catchItems = new ObjectArrayList<>();
        // The rank each caught item needed, for its fishing XP.
        Map<Item, Integer> ranks = new java.util.HashMap<>();
        for (LootPoolData.Entry reward : rewards) {
                int amount = reward.min() + player.getRandom().nextInt(reward.max() - reward.min() + 1);
                if (reward.kind().equals("currency")) {
                    CurrencyService.credit(server, player.getUUID(), reward.target(), amount);
                    continue;
                }
                // Mounts and pets are unlocked, never caught as items (they were skipped here before).
                if (reward.kind().equals("mount") || reward.kind().equals("pet")) {
                    ekuzo.crazyworldprogression.collectibles.Collectibles.unlock(player, reward.kind(), reward.target());
                    continue;
                }
                Item item = BuiltInRegistries.ITEM.getOptional(reward.target()).orElse(null);
                if (item == null) continue;
                ranks.merge(item, reward.level(), Math::max);
                if (reward.showInChat()) server.getPlayerList().broadcastSystemMessage(
                        LootPoolService.announcement(player, new ItemStack(item, amount)), false);
                while (amount > 0) {
                    int count = Math.min(amount, Math.max(1, item.getDefaultMaxStackSize()));
                    ItemStack stack = new ItemStack(item, count);
                    catchItems.add(stack);
                    amount -= count;
                }
            }
        // Caught fish get a quality from the fishing score, or slip off the hook (other catches stay).
        List<ItemStack> graded = ekuzo.crazyworldprogression.farming.ProduceQuality.harvest(player, catchItems,
                ekuzo.crazyworldprogression.farming.ProduceQuality.FISH);
        catchItems = new ObjectArrayList<>(graded);
        FishingJournal.record(player, catchItems);
        awardXp(player, catchItems, ranks);
        return catchItems;
    }

    /** Result of merging format-1 rules: one rule and one new fishing pool per location, plus what changed. */
    record Merge(List<FishingLootData.Rule> rules, List<LootPoolData.Pool> pools, List<String> notes) { }

    /** Merges the rules of an older world once and logs what was merged. */
    private static void migrate(MinecraftServer server, FishingLootData data) {
        List<FishingLootData.Rule> rules = data.rules();
        if (data.format < 2) {
            Merge merge = merge(data.rules(), LootPoolService.all(server));
            for (LootPoolData.Pool pool : merge.pools()) LootPoolData.get(server).put(pool);
            rules = merge.rules();
            for (String note : merge.notes())
                ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.info("Fishing rules merged: {}", note);
        }
        // Conditions only on nested pools, one each: older conditions on items become nested pools of their own.
        List<LootPoolData.Pool> split = LootPoolService.splitConditions(LootPoolService.all(server));
        for (LootPoolData.Pool pool : split) LootPoolData.get(server).put(pool);
        if (!split.isEmpty()) ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.info(
                "Fishing conditions moved onto nested pools: {} pools changed or created", split.size());
        data.replaceRules(rules);
    }

    /**
     * One rule per location: each location gets a new pick-one fishing pool holding the entries of all its old
     * rules' pools, with the old rule's conditions on each entry. Weights keep the old odds: with one rule a
     * pick-one pool keeps its weights and an every-entry pool turns 25% into weight 25; with several rules each
     * entry's weight is the rule's weight times its share of the rule's pool. The old pools stay as they are.
     */
    static Merge merge(List<FishingLootData.Rule> rules, Map<String, LootPoolData.Pool> pools) {
        Map<String, List<FishingLootData.Rule>> byLocation = new java.util.LinkedHashMap<>();
        for (FishingLootData.Rule rule : rules) byLocation.computeIfAbsent(rule.biome(), ignored -> new ArrayList<>()).add(rule);
        List<FishingLootData.Rule> merged = new ArrayList<>();
        List<LootPoolData.Pool> created = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        java.util.Set<String> taken = new java.util.HashSet<>(pools.keySet());
        for (Map.Entry<String, List<FishingLootData.Rule>> location : byLocation.entrySet()) {
            List<FishingLootData.Rule> group = location.getValue();
            boolean single = group.size() == 1;
            List<LootPoolData.Entry> entries = new ArrayList<>();
            for (FishingLootData.Rule rule : group) {
                LootPoolData.Pool pool = pools.get(rule.pool().toString());
                if (pool == null) {
                    notes.add(location.getKey() + ": rule " + rule.id() + " pointed to a missing pool " + rule.pool());
                    continue;
                }
                if (pool.mode().equals("all") && pool.entries().size() > 1)
                    notes.add(location.getKey() + ": " + pool.id() + " gave several drops per catch; now one by weight");
                long total = pool.entries().stream().mapToLong(LootPoolData.Entry::chance).sum();
                String liquid = liquid(rule.liquid());
                if (liquid == null) {
                    notes.add(location.getKey() + ": liquid " + rule.liquid() + " is not a fishing option; now any");
                    liquid = LootPoolData.Entry.ANY;
                }
                for (LootPoolData.Entry entry : pool.entries()) {
                    long weight = single ? entry.chance()
                            : total <= 0 ? 0 : Math.round(rule.weight() * 100.0 * entry.chance() / total);
                    weight = Math.min(LootPoolService.MAX_WEIGHT, entry.chance() > 0 ? Math.max(1, weight) : 0);
                    entries.add(entry.withChance((int) weight).when(liquid, rule.time(), rule.weather()));
                }
            }
            if (entries.size() > 128) {
                notes.add(location.getKey() + ": only the first 128 of " + entries.size() + " entries were kept");
                entries = new ArrayList<>(entries.subList(0, 128));
            }
            Identifier poolId = poolId(location.getKey(), taken);
            taken.add(poolId.toString());
            created.add(new LootPoolData.Pool(poolId, poolName(location.getKey()), "one", entries));
            merged.add(new FishingLootData.Rule(group.getFirst().id(), poolId, location.getKey(), "", "any", "any", 100));
            if (!single) notes.add(location.getKey() + ": merged " + group.size() + " rules into " + poolId);
        }
        return new Merge(merged, created, notes);
    }

    /** An old rule's liquid as an entry condition; null when it has no equivalent. */
    private static String liquid(String old) {
        return switch (old) {
            case "", "#minecraft:water", "#c:water", "minecraft:water" -> LootPoolData.Entry.ANY;
            case "minecraft:lava", "minecraft:flowing_lava", "#minecraft:lava" -> "lava";
            default -> null;
        };
    }

    /**
     * Fishing XP for a catch: per item, the rank its pool entry needs (vanilla catches: Novice) times its quality
     * ({@link ekuzo.crazyworldprogression.skills.Skills#xpFor}); items without a quality, such as treasure, count as
     * Fine. Fish that slipped off the hook give nothing.
     */
    public static void awardXp(ServerPlayer player, List<ItemStack> caught, Map<Item, Integer> ranks) {
        long xp = 0;
        for (ItemStack stack : caught) {
            if (stack.isEmpty()) continue;
            var quality = ekuzo.crazyworldprogression.farming.ProduceQuality.get(stack);
            xp += (long) stack.getCount() * ekuzo.crazyworldprogression.skills.Skills.xpFor(
                    ranks.getOrDefault(stack.getItem(), 0),
                    quality == null ? ekuzo.crazyworldprogression.skills.Skills.FINE : quality.ordinal());
        }
        ekuzo.crazyworldprogression.skills.Skills.add(player, ekuzo.crazyworldprogression.skills.Skills.Skill.FISHING,
                (int) Math.min(Integer.MAX_VALUE, xp));
    }
}
