package ekuzo.crazyworldprogression.content;

import net.minecraft.server.MinecraftServer;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Content kept as one YAML file per entry in a config folder (quests, NPCs, dialogs, MobForge templates). The file
 * travels exactly as written; an import changes only the lines that hold a renamed ID.
 */
public class YamlSection extends ContentSection {
    /** A key whose value holds IDs of the given kinds (tried in order); {@code beforeDot}: only the part before a dot. */
    public record Link(String key, List<String> kinds, boolean beforeDot) {
        public static Link of(String key, String... kinds) { return new Link(key, List.of(kinds), false); }
    }

    /** Quoted IDs in script code after a call that starts with {@code prefix}, such as quest_start("id"). */
    public record CallLink(String prefix, String kind) { }

    private final BooleanSupplier enabled;
    private final Supplier<Path> directory;
    private final Supplier<Map<String, Path>> files;
    private final BiFunction<String, String, String> parseId;
    private final List<Link> links;
    private final List<CallLink> calls;
    private final Consumer<MinecraftServer> reload;

    /**
     * @param files   every loaded entry's ID with its file
     * @param parseId reads a file's text (with its file name for files without an id) and gives its ID, throwing
     *                IllegalArgumentException when it would not load
     * @param reload  loads the folder again after new files were written
     */
    public YamlSection(String kind, String label, BooleanSupplier enabled, Supplier<Path> directory,
                       Supplier<Map<String, Path>> files, BiFunction<String, String, String> parseId, List<Link> links,
                       List<CallLink> calls, Consumer<MinecraftServer> reload) {
        super(kind, label);
        this.enabled = enabled;
        this.directory = directory;
        this.files = files;
        this.parseId = parseId;
        this.links = List.copyOf(links);
        this.calls = List.copyOf(calls);
        this.reload = reload;
    }

    /** Every file a folder loaded, by ID, using an ID lookup per loaded entry. */
    public static Supplier<Map<String, Path>> filesOf(Supplier<List<String>> ids, Function<String, Path> file) {
        return () -> {
            Map<String, Path> result = new LinkedHashMap<>();
            for (String id : ids.get()) {
                Path path = file.apply(id);
                if (path != null) result.put(id, path);
            }
            return result;
        };
    }

    @Override public boolean enabled() { return enabled.getAsBoolean(); }

    @Override public List<ContentEntry> exportAll(MinecraftServer server, List<String> notes) throws IOException {
        List<ContentEntry> entries = new ArrayList<>();
        for (var file : files.get().entrySet()) {
            if (!Files.isRegularFile(file.getValue())) {
                notes.add("Skipped " + kind() + " " + file.getKey() + ": its file is gone");
                continue;
            }
            entries.add(ContentEntry.text(kind(), file.getKey(), "yml", Files.readString(file.getValue(), StandardCharsets.UTF_8)));
        }
        return entries;
    }

    @Override public ContentEntry export(MinecraftServer server, String id) throws IOException {
        Path file = files.get().get(id);
        if (file == null || !Files.isRegularFile(file)) return null;
        return ContentEntry.text(kind(), id, "yml", Files.readString(file, StandardCharsets.UTF_8));
    }

    @Override public String readId(String baseName, ContentEntry entry) {
        return parseId.apply(text(entry), baseName);
    }

    @Override public ContentEntry rewrite(ContentEntry entry, String newId, ContentRefs.Mapper mapper) {
        String text = text(entry);
        Map<String, UnaryOperator<String>> rules = new LinkedHashMap<>();
        for (Link link : links) rules.put(link.key(), value -> {
            if (!link.beforeDot()) return mapper.mapAny(value, link.kinds().toArray(String[]::new));
            int dot = value.indexOf('.');
            String head = dot < 0 ? value : value.substring(0, dot);
            return mapper.mapAny(head, link.kinds().toArray(String[]::new)) + (dot < 0 ? "" : value.substring(dot));
        });
        text = YamlRefs.rewrite(text, rules);
        for (CallLink call : calls) text = YamlRefs.rewriteCalls(text, call.prefix(), value -> mapper.map(call.kind(), value));
        if (!newId.equals(entry.id())) text = YamlRefs.renameTopId(text, newId);
        return entry.with(newId, "yml", text);
    }

    @Override public void check(MinecraftServer server, ContentEntry entry) {
        String id = parseId.apply(text(entry), fileName(entry.id()));
        if (!id.equals(entry.id())) throw new IllegalArgumentException("its ID reads as " + id + " instead of " + entry.id());
    }

    @Override public void write(MinecraftServer server, List<ContentEntry> entries, List<String> notes) throws IOException {
        if (entries.isEmpty()) return;
        Path folder = directory.get();
        Files.createDirectories(folder);
        for (ContentEntry entry : entries) {
            Path file = folder.resolve(fileName(entry.id()) + ".yml");
            for (int number = 2; Files.exists(file); number++)
                file = folder.resolve(fileName(entry.id()) + "-imported-" + number + ".yml");
            Files.writeString(file, text(entry), StandardCharsets.UTF_8);
        }
        reload.accept(server);
        Map<String, Path> loaded = files.get();
        for (ContentEntry entry : entries)
            if (!loaded.containsKey(entry.id())) notes.add(kind() + " " + entry.id() + " was written but did not load; see the server log");
    }

    @Override public boolean same(ContentEntry a, ContentEntry b) {
        try {
            Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
            return Objects.equals(yaml.load(text(a)), yaml.load(text(b)));
        } catch (RuntimeException exception) {
            return a.sameBytes(b);
        }
    }

    private static String text(ContentEntry entry) {
        String text = entry.text("yml");
        if (text == null) throw new IllegalArgumentException("has no .yml file");
        return text;
    }

    static String fileName(String id) {
        return id.replaceAll("[^a-z0-9_.-]", "_");
    }
}
