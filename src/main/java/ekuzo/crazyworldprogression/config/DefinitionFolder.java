package ekuzo.crazyworldprogression.config;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * One folder of YAML definitions, one per file (config/cwp/npcs/guard.yml): NPCs, quests and dialogs. A file whose
 * id is missing takes its file name. Broken files are skipped and their problem is kept for the admin pages and the
 * reload message, so one typo never takes the others down.
 */
public final class DefinitionFolder<T> {
    /** Lowercase letters, digits, _ - . and / (folders are not read, but ids may look like paths). */
    public static final Pattern SAFE_ID = Pattern.compile("[a-z0-9_.\\-/]{1,64}");

    private final String kind;
    private final Path directory;
    private final Function<Map<String, Object>, T> parser;
    private final Function<T, String> idOf;
    private volatile Map<String, T> definitions = Map.of();
    private volatile List<String> problems = List.of();
    private volatile Map<String, Path> files = Map.of();

    public DefinitionFolder(String kind, Path directory, Function<Map<String, Object>, T> parser, Function<T, String> idOf) {
        this.kind = kind;
        this.directory = directory;
        this.parser = parser;
        this.idOf = idOf;
    }

    /** Reads every .yml/.yaml file again; returns how many loaded. */
    public synchronized int reload() {
        Map<String, T> loaded = new LinkedHashMap<>();
        Map<String, Path> loadedFiles = new LinkedHashMap<>();
        List<String> failed = new ArrayList<>();
        try {
            Files.createDirectories(directory);
            List<Path> files;
            try (var stream = Files.list(directory)) {
                files = stream.filter(Files::isRegularFile).filter(DefinitionFolder::isYaml).sorted().toList();
            }
            for (Path file : files) {
                try {
                    T definition = parse(Files.readString(file, StandardCharsets.UTF_8), baseName(file));
                    String id = idOf.apply(definition);
                    if (loaded.putIfAbsent(id, definition) != null) throw new IllegalArgumentException("duplicate id " + id);
                    loadedFiles.put(id, file);
                } catch (RuntimeException exception) {
                    failed.add(file.getFileName() + ": " + message(exception));
                }
            }
        } catch (IOException exception) {
            failed.add("Could not read " + directory + ": " + exception.getMessage());
        }
        definitions = Map.copyOf(loaded);
        this.files = Map.copyOf(loadedFiles);
        problems = List.copyOf(failed);
        for (String problem : failed) ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.warn("Could not load {} {}", kind, problem);
        return loaded.size();
    }

    /** Parses one file's text; {@code fallbackId} is used when the file names no id. */
    public T parse(String text, String fallbackId) {
        Object root = new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
        if (root == null) root = new LinkedHashMap<String, Object>();
        if (!(root instanceof Map<?, ?> map)) throw new IllegalArgumentException("the file must be a map of fields");
        Map<String, Object> fields = new LinkedHashMap<>();
        map.forEach((key, value) -> fields.put(String.valueOf(key), value));
        fields.putIfAbsent("id", fallbackId);
        return parser.apply(fields);
    }

    public T get(String id) { return id == null ? null : definitions.get(id); }

    public Collection<T> all() { return definitions.values(); }

    public List<String> ids() { return definitions.keySet().stream().sorted().toList(); }

    /** Files that failed at the last reload, with their reason. */
    public List<String> problems() { return problems; }

    public Path directory() { return directory; }

    /** The file a definition was loaded from at the last reload, or null (also for definitions made in code). */
    public Path file(String id) { return id == null ? null : files.get(id); }

    /** For tests and content mods that build definitions in code. */
    public synchronized void put(T definition) {
        Map<String, T> copy = new LinkedHashMap<>(definitions);
        copy.put(idOf.apply(definition), definition);
        definitions = Map.copyOf(copy);
    }

    private static boolean isYaml(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".yml") || name.endsWith(".yaml");
    }

    private static String baseName(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return (dot < 0 ? name : name.substring(0, dot)).toLowerCase(Locale.ROOT);
    }

    private static String message(Throwable exception) {
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getMessage() == null) cause = cause.getCause();
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    // ---- field readers shared by the definition parsers ----

    public static String id(Map<String, Object> fields) {
        String id = string(fields, "id", "").trim().toLowerCase(Locale.ROOT);
        if (!SAFE_ID.matcher(id).matches()) throw new IllegalArgumentException("invalid id '" + id + "'");
        return id;
    }

    public static String string(Map<String, Object> fields, String key, String fallback) {
        Object value = fields.get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    public static int integer(Map<String, Object> fields, String key, int fallback) {
        Object value = fields.get(key);
        if (value == null) return fallback;
        if (value instanceof Number number) return number.intValue();
        try {
            return Integer.parseInt(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(key + " must be a whole number");
        }
    }

    public static double decimal(Map<String, Object> fields, String key, double fallback) {
        Object value = fields.get(key);
        if (value == null) return fallback;
        if (value instanceof Number number) return number.doubleValue();
        try {
            return Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(key + " must be a number");
        }
    }

    public static boolean bool(Map<String, Object> fields, String key, boolean fallback) {
        Object value = fields.get(key);
        if (value == null) return fallback;
        if (value instanceof Boolean flag) return flag;
        return switch (String.valueOf(value).trim().toLowerCase(Locale.ROOT)) {
            case "true", "yes", "on", "1" -> true;
            case "false", "no", "off", "0" -> false;
            default -> throw new IllegalArgumentException(key + " must be true or false");
        };
    }

    /** A list of texts; a single text counts as a list of one. */
    public static List<String> strings(Map<String, Object> fields, String key) {
        Object value = fields.get(key);
        if (value == null) return List.of();
        if (value instanceof List<?> list) return list.stream().map(String::valueOf).toList();
        return List.of(String.valueOf(value));
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object value, String what) {
        if (value == null) return Map.of();
        if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException(what + " must be a map of fields");
        Map<String, Object> out = new LinkedHashMap<>();
        ((Map<Object, Object>) map).forEach((key, item) -> out.put(String.valueOf(key), item));
        return out;
    }

    public static List<Object> list(Object value, String what) {
        if (value == null) return List.of();
        if (!(value instanceof List<?> list)) throw new IllegalArgumentException(what + " must be a list");
        return new ArrayList<>(list);
    }
}
