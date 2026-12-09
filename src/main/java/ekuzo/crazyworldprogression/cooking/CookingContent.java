package ekuzo.crazyworldprogression.cooking;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentSection;

import java.util.List;

/** Cooking recipes as a content pack section. */
public final class CookingContent {
    private CookingContent() { }

    public static ContentSection recipes() {
        return new CodecSection<>("cooking_recipe", "cooking recipes", CwpModule.COOKING::enabled,
                CookingData.Recipe.CODEC, CookingService::recipes, recipe -> recipe.id().toString(),
                CodecSection.Writer.each(CookingService::save, recipe -> recipe.id().toString()), List.of());
    }
}
