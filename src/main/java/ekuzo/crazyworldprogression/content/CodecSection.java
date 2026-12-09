package ekuzo.crazyworldprogression.content;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * Content kept in a world store with a codec (loot pools, recipes, smithing tiers, ...), carried as one JSON file
 * per entry written by that same codec. The entry's ID is its "id" field; {@link Link}s name the fields that point
 * to other content.
 */
public class CodecSection<T> extends ContentSection {
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** A field (see {@link JsonPaths}) that holds the ID of content of another kind. */
    public record Link(String path, String kind) { }

    /** Saves decoded entries; problems with single entries go to the notes. */
    @FunctionalInterface
    public interface Writer<T> {
        void write(MinecraftServer server, List<T> values, List<String> notes) throws IOException;

        /** Saves the values one by one; one that is refused is noted and the rest still go ahead. */
        static <T> Writer<T> each(BiConsumer<MinecraftServer, T> save, Function<T, String> idOf) {
            return (server, values, notes) -> {
                for (T value : values) {
                    try {
                        save.accept(server, value);
                    } catch (RuntimeException exception) {
                        notes.add("Not imported " + idOf.apply(value) + ": " + exception.getMessage());
                    }
                }
            };
        }
    }

    private final Codec<T> codec;
    private final Function<MinecraftServer, Collection<T>> all;
    private final Function<T, String> idOf;
    private final Writer<T> writer;
    private final List<Link> links;
    private final BooleanSupplier enabled;
    private boolean renamable = true;

    public CodecSection(String kind, String label, BooleanSupplier enabled, Codec<T> codec,
                        Function<MinecraftServer, Collection<T>> all, Function<T, String> idOf, Writer<T> writer,
                        List<Link> links) {
        super(kind, label);
        this.enabled = enabled;
        this.codec = codec;
        this.all = all;
        this.idOf = idOf;
        this.writer = writer;
        this.links = List.copyOf(links);
    }

    @Override public boolean enabled() { return enabled.getAsBoolean(); }

    /** For content whose ID is not a name (a mob, a biome): a different entry is skipped, not renamed. */
    public CodecSection<T> fixedIds() {
        renamable = false;
        return this;
    }

    @Override public boolean renamable() { return renamable; }

    @Override public List<ContentEntry> exportAll(MinecraftServer server, List<String> notes) {
        List<ContentEntry> entries = new ArrayList<>();
        for (T value : all.apply(server)) entries.add(entry(value));
        return entries;
    }

    @Override public ContentEntry export(MinecraftServer server, String id) {
        for (T value : all.apply(server)) if (idOf.apply(value).equals(id)) return entry(value);
        return null;
    }

    private ContentEntry entry(T value) {
        JsonElement json = codec.encodeStart(JsonOps.INSTANCE, value).getOrThrow();
        return ContentEntry.text(kind(), idOf.apply(value), "json", GSON.toJson(json));
    }

    @Override public String readId(String baseName, ContentEntry files) {
        JsonObject json = json(files);
        if (json.get("id") == null) throw new IllegalArgumentException("has no id");
        return json.get("id").getAsString();
    }

    @Override public ContentEntry rewrite(ContentEntry entry, String newId, ContentRefs.Mapper mapper) {
        JsonObject json = json(entry);
        json.addProperty("id", newId);
        for (Link link : links) JsonPaths.replace(json, link.path(), id -> mapper.map(link.kind(), id));
        return entry.with(newId, "json", GSON.toJson(json));
    }

    @Override public void check(MinecraftServer server, ContentEntry entry) { decode(entry); }

    @Override public void write(MinecraftServer server, List<ContentEntry> entries, List<String> notes) throws IOException {
        List<T> values = new ArrayList<>();
        for (ContentEntry entry : entries) values.add(decode(entry));
        writer.write(server, values, notes);
    }

    @Override public boolean same(ContentEntry a, ContentEntry b) {
        try {
            return json(a).equals(json(b));
        } catch (RuntimeException exception) {
            return a.sameBytes(b);
        }
    }

    public T decode(ContentEntry entry) {
        try {
            return codec.parse(JsonOps.INSTANCE, json(entry)).getOrThrow();
        } catch (IllegalStateException exception) {
            throw new IllegalArgumentException(exception.getMessage(), exception);
        }
    }

    public static JsonObject json(ContentEntry entry) {
        String text = entry.text("json");
        if (text == null) throw new IllegalArgumentException("has no .json file");
        try {
            return JsonParser.parseString(text).getAsJsonObject();
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("is not valid JSON: " + exception.getMessage(), exception);
        }
    }
}
