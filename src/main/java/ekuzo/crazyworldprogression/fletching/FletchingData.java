package ekuzo.crazyworldprogression.fletching;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.ConfigData;
import ekuzo.crazyworldprogression.reforge.ReforgeData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Fletching recipes for the fletching table (config/cwp/data/fletching.json), in the order the window lists them. A
 * default recipe is added for each ArrowType the first time it is seen; after that recipes only change in the admin
 * panel (deleted ones stay deleted).
 */
public final class FletchingData extends ConfigData {
    static final Codec<FletchingData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Recipe.CODEC.listOf().optionalFieldOf("recipes", List.of()).forGetter(data -> data.recipes),
            Codec.STRING.listOf().optionalFieldOf("known_arrows", List.of()).forGetter(data -> data.known)
    ).apply(instance, FletchingData::new));
    private static final Type<FletchingData> TYPE = new Type<>("fletching", CODEC, FletchingData::new);

    private final List<Recipe> recipes = new ArrayList<>();
    /** Arrow types whose default recipe was already added: a new arrow type gets one, a deleted one does not. */
    private final List<String> known = new ArrayList<>();

    private FletchingData() { }

    private FletchingData(List<Recipe> recipes, List<String> known) {
        this.recipes.addAll(recipes);
        this.known.addAll(known);
    }

    static FletchingData get(MinecraftServer server) {
        FletchingData data = ConfigData.get(TYPE);
        for (ArrowType type : ArrowType.values()) {
            if (data.known.contains(type.name())) continue;
            data.recipes.add(defaultRecipe(type));
            data.known.add(type.name());
            data.setDirty();
        }
        return data;
    }

    /** Four normal arrows plus the type's materials make four of it. */
    static Recipe defaultRecipe(ArrowType type) {
        List<ReforgeData.Cost> costs = new ArrayList<>();
        costs.add(new ReforgeData.Cost("item", Identifier.withDefaultNamespace("arrow"), 4));
        for (String material : type.defaultMaterials()) {
            int split = material.lastIndexOf(':');
            costs.add(new ReforgeData.Cost("item", Identifier.parse(material.substring(0, split)),
                    Integer.parseInt(material.substring(split + 1))));
        }
        return new Recipe(CrazyWorldProgression.id(type.path()), CrazyWorldProgression.id(type.path()), 4,
                type.defaultRank(), costs);
    }

    List<Recipe> recipes() { return Collections.unmodifiableList(new ArrayList<>(recipes)); }

    void put(Recipe recipe) {
        for (int index = 0; index < recipes.size(); index++)
            if (recipes.get(index).id().equals(recipe.id())) { recipes.set(index, recipe); setDirty(); return; }
        recipes.add(recipe);
        setDirty();
    }

    void remove(Identifier id) {
        if (recipes.removeIf(recipe -> recipe.id().equals(id))) setDirty();
    }

    void move(Identifier id, int direction) {
        for (int index = 0; index < recipes.size(); index++) {
            if (!recipes.get(index).id().equals(id)) continue;
            int target = index + direction;
            if (target < 0 || target >= recipes.size()) return;
            Collections.swap(recipes, index, target);
            setDirty();
            return;
        }
    }

    /** What one craft makes (output × count), the Craftsmanship rank it needs, and its item and currency costs. */
    public record Recipe(Identifier id, Identifier output, int count, int rank, List<ReforgeData.Cost> costs) {
        static final Codec<Recipe> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("id").forGetter(Recipe::id),
                Identifier.CODEC.fieldOf("output").forGetter(Recipe::output),
                Codec.INT.optionalFieldOf("count", 1).forGetter(Recipe::count),
                Codec.INT.optionalFieldOf("rank", 1).forGetter(Recipe::rank),
                ReforgeData.Cost.CODEC.listOf().optionalFieldOf("costs", List.of()).forGetter(Recipe::costs)
        ).apply(instance, Recipe::new));

        public Recipe { costs = List.copyOf(costs); }
    }
}
