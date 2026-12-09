package ekuzo.crazyworldprogression.loot;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentSection;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Loot pools, fishing places and rules, and mobs' loot pools as content pack sections. */
public final class LootContent {
    private LootContent() { }

    /** Every loot pool, nested ones included; a pool's nested pools travel as their own entries. */
    public static ContentSection pools() {
        return new CodecSection<>("loot_pool", "loot pools", () -> true, LootPoolData.Pool.CODEC,
                server -> LootPoolService.all(server).values(), pool -> pool.id().toString(),
                (server, pools, notes) -> {
                    Map<String, LootPoolData.Pool> proposed = new HashMap<>(LootPoolService.all(server));
                    for (LootPoolData.Pool pool : pools) proposed.put(pool.id().toString(), pool);
                    // All pools are checked together, so nested pools may come in any order.
                    LootPoolService.validateCatalogue(proposed);
                    LootPoolData data = LootPoolData.get(server);
                    for (LootPoolData.Pool pool : pools) data.put(pool);
                },
                List.of(new CodecSection.Link("entries[kind=pool].target", "loot_pool")));
    }

    /** A fishing place without rules (a biome, a biome tag or a pocket); places with rules come with their rules. */
    record FishingPlace(String id) {
        static final Codec<FishingPlace> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("id").forGetter(FishingPlace::id)
        ).apply(instance, FishingPlace::new));
    }

    /** The loot pool a mob drops (id: the mob's entity type). */
    record MobPool(String id, String pool) {
        static final Codec<MobPool> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("id").forGetter(MobPool::id),
                Codec.STRING.fieldOf("pool").forGetter(MobPool::pool)
        ).apply(instance, MobPool::new));
    }

    /** Fishing places, fishing rules and mob loot, which point to pools (and pockets), so they come after them. */
    public static List<ContentSection> fishingAndMobs() {
        ContentSection places = new CodecSection<>("fishing_place", "fishing places",
                () -> ekuzo.crazyworldprogression.config.CwpModule.FISHING.enabled(), FishingPlace.CODEC,
                server -> FishingLootService.locations(server).stream().map(FishingPlace::new).toList(), FishingPlace::id,
                (server, values, notes) -> {
                    for (FishingPlace place : values) FishingLootData.get(server).addLocation(place.id());
                }, List.of()).fixedIds();
        ContentSection rules = new CodecSection<>("fishing_rule", "fishing rules",
                () -> ekuzo.crazyworldprogression.config.CwpModule.FISHING.enabled(), FishingLootData.Rule.CODEC,
                FishingLootService::all, rule -> rule.id().toString(),
                CodecSection.Writer.each(FishingLootService::save, rule -> rule.id().toString()),
                List.of(new CodecSection.Link("pool", "loot_pool"), new CodecSection.Link("biome", "pocket")));
        ContentSection mobs = new CodecSection<>("mob_loot", "mob loot assignments",
                () -> ekuzo.crazyworldprogression.config.CwpModule.MOB_LOOT.enabled(), MobPool.CODEC,
                server -> MobLoot.attached(server).entrySet().stream()
                        .map(entry -> new MobPool(entry.getKey(), entry.getValue())).toList(), MobPool::id,
                CodecSection.Writer.each((server, value) -> MobLoot.attach(server, Identifier.parse(value.id()),
                        Identifier.parse(value.pool())), MobPool::id),
                List.of(new CodecSection.Link("pool", "loot_pool"))).fixedIds();
        return List.of(places, rules, mobs);
    }
}
