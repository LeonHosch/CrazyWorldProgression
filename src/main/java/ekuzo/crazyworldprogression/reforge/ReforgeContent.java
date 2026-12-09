package ekuzo.crazyworldprogression.reforge;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentSection;

import java.util.List;

/** Reforge pools and tiers as content pack sections; pools first, since tiers roll them. */
public final class ReforgeContent {
    private ReforgeContent() { }

    public static List<ContentSection> sections() {
        ContentSection pools = new CodecSection<>("reforge_pool", "reforge pools", CwpModule.REFORGE::enabled,
                ReforgeData.Pool.CODEC, server -> ReforgeService.pools(server).values(), pool -> pool.id().toString(),
                CodecSection.Writer.each(ReforgeService::savePool, pool -> pool.id().toString()),
                List.of(new CodecSection.Link("entries[kind=pool].target", "reforge_pool")));
        ContentSection tiers = new CodecSection<>("reforge_tier", "reforge tiers", CwpModule.REFORGE::enabled,
                ReforgeData.Tier.CODEC, ReforgeService::tiers, tier -> tier.id().toString(),
                CodecSection.Writer.each(ReforgeService::saveTier, tier -> tier.id().toString()),
                List.of(new CodecSection.Link("pool", "reforge_pool")));
        return List.of(pools, tiers);
    }
}
