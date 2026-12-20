package ekuzo.crazyworldprogression.progression.equipment;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.progression.skilltrees.SkillStatRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Equipment sets: wearing enough pieces of a set (armor and accessories) adds its skill stats (the same functions
 * skill trees use, such as addMovementSpeed(20)) to the player's totals. A set can have several bonuses that switch
 * on at different piece counts; they add up. Content mods register a resource directory of YAML files:
 *
 * <pre>
 * name: Wanderer's Set
 * pieces: [mymod:wanderer_helmet, mymod:wanderer_ring, ...]
 * bonuses:
 *   - pieces: 2
 *     stats: [addMovementSpeed(20)]
 *   - pieces: 4
 *     stats: [addMiningSpeed(500)]
 * </pre>
 *
 * The older single-bonus form ({@code required: 4} plus {@code stats:}) still works.
 *
 * The file name is the set ID inside the registering namespace.
 */
public final class EquipmentSetRegistry {
    private static final List<Source> SOURCES = new ArrayList<>();
    private static volatile List<EquipmentSet> sets;
    /** The sets as the mods ship them, before balancing overrides. */
    private static volatile Map<Identifier, EquipmentSet> defaults = Map.of();

    private EquipmentSetRegistry() { }

    /** Register a mod's resource directory of equipment-set YAML files. */
    public static synchronized void registerSource(String namespace, String modId, String resourceDirectory) {
        Source source = new Source(namespace, modId, resourceDirectory);
        if (SOURCES.contains(source)) throw new IllegalArgumentException("Duplicate equipment-set source: " + source);
        SOURCES.add(source);
        sets = null;
    }

    public static synchronized List<Source> sources() { return List.copyOf(SOURCES); }

    /** Every loaded set; loads the registered sources the first time (the client reads them from the mod jars). */
    public static List<EquipmentSet> sets() {
        List<EquipmentSet> current = sets;
        if (current == null) {
            synchronized (EquipmentSetRegistry.class) {
                if (sets == null) reload();
                current = sets;
            }
        }
        return current;
    }

    /** Parse every registered source again; a broken file is logged and skipped, the others still load. */
    public static synchronized void reload() {
        List<EquipmentSet> loaded = new ArrayList<>();
        Map<Identifier, EquipmentSet> shipped = new java.util.LinkedHashMap<>();
        Set<Identifier> ids = new HashSet<>();
        for (Source source : SOURCES) {
            Path directory = FabricLoader.getInstance().getModContainer(source.modId())
                    .flatMap(container -> container.findPath(source.resourceDirectory())).orElse(null);
            if (directory == null) {
                CrazyWorldProgression.LOGGER.warn("Missing equipment-set directory '{}' in mod {}",
                        source.resourceDirectory(), source.modId());
                continue;
            }
            try (Stream<Path> files = Files.list(directory)) {
                for (Path file : files.filter(EquipmentSetRegistry::isYaml).sorted().toList()) {
                    try {
                        EquipmentSet set = read(file, source.namespace());
                        if (!ids.add(set.id())) throw new IllegalArgumentException("duplicate set id " + set.id());
                        shipped.put(set.id(), set);
                        loaded.add(withOverride(set));
                    } catch (IOException | RuntimeException exception) {
                        CrazyWorldProgression.LOGGER.error("Skipped equipment set {}: {}", file.getFileName(),
                                exception.getMessage());
                    }
                }
            } catch (IOException exception) {
                CrazyWorldProgression.LOGGER.error("Could not list equipment sets of {}", source.modId(), exception);
            }
        }
        sets = List.copyOf(loaded);
        defaults = Map.copyOf(shipped);
        CrazyWorldProgression.LOGGER.info("Loaded {} equipment set(s)", loaded.size());
    }

    // ---- balancing: config/cwp/equipment-sets/NAMESPACE/ID.yml overrides the name and bonuses of a shipped set ----

    /** Where balancing overrides live: config/cwp/equipment-sets. */
    public static Path overrideDirectory() {
        return ekuzo.crazyworldprogression.config.ConfigData.folder().getParent().resolve("equipment-sets");
    }

    public static Path overrideFile(Identifier id) {
        return overrideDirectory().resolve(id.getNamespace()).resolve(id.getPath() + ".yml");
    }

    public static boolean overridden(Identifier id) { return Files.isRegularFile(overrideFile(id)); }

    /** The set as its mod ships it (null for an unknown ID). */
    public static EquipmentSet shipped(Identifier id) {
        sets();
        return defaults.get(id);
    }

    /** The set as it is used now (with its override). */
    public static EquipmentSet get(Identifier id) {
        for (EquipmentSet set : sets()) if (set.id().equals(id)) return set;
        return null;
    }

    private static EquipmentSet withOverride(EquipmentSet set) {
        Path file = overrideFile(set.id());
        if (!Files.isRegularFile(file)) return set;
        try {
            return applyOverride(set, Files.readString(file));
        } catch (IOException | RuntimeException exception) {
            CrazyWorldProgression.LOGGER.error("Ignored the balancing of equipment set {} ({}): {}", set.id(), file,
                    exception.getMessage());
            return set;
        }
    }

    /** The shipped set with the name and bonuses of an override's YAML (its pieces always stay the mod's). */
    public static EquipmentSet applyOverride(EquipmentSet set, String yaml) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Object loaded = new Yaml(new SafeConstructor(options)).load(yaml);
        if (!(loaded instanceof Map<?, ?> root)) throw new IllegalArgumentException("the root must be a mapping");
        String name = root.get("name") instanceof String value && !value.isBlank() ? value : set.name();
        if (!(root.get("bonuses") instanceof List<?> rawBonuses) || rawBonuses.isEmpty())
            throw new IllegalArgumentException("bonuses must list at least one bonus");
        List<Bonus> bonuses = new ArrayList<>();
        for (Object raw : rawBonuses) {
            if (!(raw instanceof Map<?, ?> bonus)) throw new IllegalArgumentException("each bonus needs pieces and stats");
            int count = bonus.get("pieces") instanceof Number number ? number.intValue() : -1;
            bonuses.add(new Bonus(count, stats(bonus.get("stats"), set.pieces().size(), count)));
        }
        bonuses.sort(java.util.Comparator.comparingInt(Bonus::pieces));
        return new EquipmentSet(set.id(), name, set.pieces(), List.copyOf(bonuses));
    }

    /** YAML of a set's name and bonuses, the form an override file has. */
    public static String overrideYaml(EquipmentSet set) {
        StringBuilder text = new StringBuilder();
        text.append("# Balancing of ").append(set.id()).append(": overrides the name and bonuses the mod ships.\n");
        text.append("# Pieces stay the mod's: ").append(set.pieces()).append("\n");
        text.append("name: ").append(quoted(set.name())).append("\n");
        text.append("bonuses:\n");
        for (Bonus bonus : set.bonuses()) {
            text.append("  - pieces: ").append(bonus.pieces()).append("\n");
            text.append("    stats:\n");
            for (String stat : bonus.stats()) text.append("      - ").append(quoted(stat)).append("\n");
        }
        return text.toString();
    }

    private static String quoted(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** Saves an override (checked first: a broken one is not written) and loads the sets again. */
    public static synchronized EquipmentSet saveOverride(Identifier id, String yaml) throws IOException {
        EquipmentSet base = shipped(id);
        if (base == null) throw new IllegalArgumentException("Unknown equipment set " + id);
        EquipmentSet balanced = applyOverride(base, yaml);
        Path file = overrideFile(id);
        Files.createDirectories(file.getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, yaml);
        Files.move(temporary, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        reload();
        return balanced;
    }

    /** Removes an override: the set goes back to the mod's values. */
    public static synchronized void resetOverride(Identifier id) throws IOException {
        Files.deleteIfExists(overrideFile(id));
        reload();
    }

    private static EquipmentSet read(Path file, String namespace) throws IOException {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Object loaded;
        try (InputStream input = Files.newInputStream(file)) {
            loaded = new Yaml(new SafeConstructor(options)).load(input);
        }
        if (!(loaded instanceof Map<?, ?> root)) throw new IllegalArgumentException("the root must be a mapping");
        String fileName = file.getFileName().toString();
        String path = fileName.substring(0, fileName.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        Identifier id = Identifier.fromNamespaceAndPath(namespace, path);
        String name = root.get("name") instanceof String value ? value : path;
        if (!(root.get("pieces") instanceof List<?> rawPieces) || rawPieces.isEmpty())
            throw new IllegalArgumentException("pieces must list the set's item IDs");
        List<Identifier> pieces = new ArrayList<>();
        for (Object piece : rawPieces) {
            Identifier item = Identifier.tryParse(String.valueOf(piece));
            if (item == null) throw new IllegalArgumentException("invalid item ID " + piece);
            pieces.add(item);
        }
        List<Bonus> bonuses = new ArrayList<>();
        if (root.get("bonuses") instanceof List<?> rawBonuses) {
            for (Object raw : rawBonuses) {
                if (!(raw instanceof Map<?, ?> bonus)) throw new IllegalArgumentException("each bonus needs pieces and stats");
                int count = bonus.get("pieces") instanceof Number number ? number.intValue() : -1;
                bonuses.add(new Bonus(count, stats(bonus.get("stats"), pieces.size(), count)));
            }
        } else {
            int required = root.get("required") instanceof Number number ? number.intValue() : pieces.size();
            bonuses.add(new Bonus(required, stats(root.get("stats"), pieces.size(), required)));
        }
        if (bonuses.isEmpty()) throw new IllegalArgumentException("bonuses must list at least one bonus");
        bonuses.sort(java.util.Comparator.comparingInt(Bonus::pieces));
        return new EquipmentSet(id, name, List.copyOf(pieces), List.copyOf(bonuses));
    }

    private static List<String> stats(Object raw, int pieceCount, int required) {
        if (required < 1 || required > pieceCount)
            throw new IllegalArgumentException("a bonus needs pieces from 1 to " + pieceCount);
        if (!(raw instanceof List<?> rawStats) || rawStats.isEmpty())
            throw new IllegalArgumentException("stats must list at least one stat, e.g. addMovementSpeed(20)");
        List<String> stats = new ArrayList<>();
        for (Object stat : rawStats) {
            String expression = String.valueOf(stat);
            SkillStatRegistry.parse(expression);
            stats.add(expression);
        }
        return List.copyOf(stats);
    }

    private static boolean isYaml(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return Files.isRegularFile(path) && (name.endsWith(".yml") || name.endsWith(".yaml"));
    }

    public record Source(String namespace, String modId, String resourceDirectory) { }

    /** pieces: item IDs that count towards the set; each bonus applies with at least its piece count worn. */
    public record EquipmentSet(Identifier id, String name, List<Identifier> pieces, List<Bonus> bonuses) { }

    /** Stats that switch on once {@code pieces} pieces of the set are worn. */
    public record Bonus(int pieces, List<String> stats) { }
}
