package ekuzo.crazyworldprogression.smithing;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentSection;

import java.util.List;

/** Smithing tiers as a content pack section. */
public final class SmithingContent {
    private SmithingContent() { }

    public static ContentSection tiers() {
        return new CodecSection<>("smithing_tier", "smithing tiers", CwpModule.SMITHING::enabled,
                SmithingData.Tier.CODEC, SmithingService::tiers, tier -> tier.id().toString(),
                CodecSection.Writer.each(SmithingService::saveTier, tier -> tier.id().toString()), List.of());
    }
}
