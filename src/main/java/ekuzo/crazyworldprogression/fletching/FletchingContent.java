package ekuzo.crazyworldprogression.fletching;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentSection;

import java.util.List;

/** Fletching recipes as a content pack section. */
public final class FletchingContent {
    private FletchingContent() { }

    public static ContentSection recipes() {
        return new CodecSection<>("fletching_recipe", "fletching recipes", CwpModule.FLETCHING::enabled,
                FletchingData.Recipe.CODEC, FletchingService::recipes, recipe -> recipe.id().toString(),
                CodecSection.Writer.each(FletchingService::save, recipe -> recipe.id().toString()), List.of());
    }
}
