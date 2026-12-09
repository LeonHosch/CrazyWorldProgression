package ekuzo.crazyworldprogression.farming;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentSection;

import java.util.List;

/** Crossbreeding recipes as a content pack section. */
public final class CrossbreedingContent {
    private CrossbreedingContent() { }

    public static ContentSection recipes() {
        return new CodecSection<>("crossbreeding_recipe", "crossbreeding recipes", CwpModule.FARMING::enabled,
                CrossbreedingData.Recipe.CODEC, CrossbreedingService::recipes, recipe -> recipe.id().toString(),
                CodecSection.Writer.each(CrossbreedingService::save, recipe -> recipe.id().toString()), List.of());
    }
}
