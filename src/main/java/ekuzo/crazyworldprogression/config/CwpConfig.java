package ekuzo.crazyworldprogression.config;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.CustomValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * CWP's one config file, config/crazy-world-progression.yml: which parts of the framework are on, how many instance
 * and workshop worlds exist, and the tick time budget for block work. Read once at startup (changes need a restart)
 * and written back every time, so new settings show up in the file with their explanation.
 * <p>
 * Another mod can keep parts on that it needs, in its fabric.mod.json:
 * {@code "custom": {"crazy-world-progression": {"requires_modules": ["skill_trees", "portals"]}}}.
 * <p>
 * Plain Java and Fabric Loader only: the mixin plugin reads this before Minecraft is loaded.
 */
public final class CwpConfig {
    public static final String FILE = "crazy-world-progression.yml";
    private static final Logger LOGGER = LoggerFactory.getLogger("crazy-world-progression");
    public static final int MAX_WORLDS = 256;
    private static CwpConfig instance;

    private final Map<CwpModule, Boolean> modules = new EnumMap<>(CwpModule.class);
    /** Parts other mods need, with those mods' ids; they stay on whatever the file says. */
    private final Map<CwpModule, TreeSet<String>> requiredBy = new EnumMap<>(CwpModule.class);
    private int instances = 20;
    private int workshops = 4;
    private double tickBufferMs = 10.0, minBudgetMs = 2.0, maxBudgetMs = 30.0, scriptMaxMs = 30.0, cleanupFloorMs = 1.0;
    private boolean replaceBuildings = false;
    private boolean copyPocketLight = true;
    private int builderLevel = 2;
    private int contentBackupsKept = 10;
    private int mapPlayerRadius = 128;

    private CwpConfig() {
        for (CwpModule module : CwpModule.values()) modules.put(module, true);
    }

    public static synchronized CwpConfig get() {
        if (instance == null) {
            instance = new CwpConfig();
            Path configDir;
            try {
                configDir = FabricLoader.getInstance().getConfigDir();
            } catch (RuntimeException outsideTheGame) {
                // Unit tests run without Fabric Loader: everything stays at its default.
                return instance;
            }
            instance.load(configDir);
        }
        return instance;
    }

    /** True when the part is switched on in the file, or another mod needs it. */
    public boolean enabled(CwpModule module) {
        return modules.get(module) || requiredBy.containsKey(module);
    }

    /** Instance worlds portals copy pockets into (0 while portals are off). */
    public int instances() { return enabled(CwpModule.PORTALS) ? instances : 0; }

    /** Workshop worlds pockets are built in (0 while portals are off). */
    public int workshops() { return enabled(CwpModule.PORTALS) ? workshops : 0; }

    public double tickBufferMs() { return tickBufferMs; }

    public double minBudgetMs() { return minBudgetMs; }

    public double maxBudgetMs() { return maxBudgetMs; }

    public double scriptMaxMs() { return scriptMaxMs; }

    public double cleanupFloorMs() { return cleanupFloorMs; }

    /**
     * True when instances built from a pocket take the light its workshop had, section by section, instead of having
     * the light engine work it out again block by block.
     */
    public boolean copyPocketLight() { return copyPocketLight; }

    /**
     * True when building steps without their own mode replace everything in the building's box (the old behaviour);
     * false (the default) when they place only the building's own blocks and leave the air out.
     */
    public boolean replaceBuildings() { return replaceBuildings; }

    /** content.keep_backups: how many backups made before content imports are kept (older ones are deleted). */
    public int contentBackupsKept() { return contentBackupsKept; }

    /** How far away (in blocks) other players show on the map; friends and clan members use the same radius. */
    public int mapPlayerRadius() { return mapPlayerRadius; }

    /** permissions.builder: 1 when level-1 operators also get the builder role (op1), else 2 (op2, the default). */
    public int builderLevel() { return builderLevel; }

    private void load(Path configDir) {
        Path file = configDir.resolve(FILE);
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                Object root = new Yaml().load(reader);
                if (root instanceof Map<?, ?> map) read(map);
            } catch (IOException | RuntimeException exception) {
                LOGGER.error("Could not read {}; using the defaults for anything it could not read", file, exception);
            }
        }
        collectRequirements();
        try {
            Files.createDirectories(configDir);
            Files.writeString(file, render(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            LOGGER.warn("Could not write {}", file, exception);
        }
        StringBuilder off = new StringBuilder();
        for (CwpModule module : CwpModule.values()) if (!enabled(module)) off.append(' ').append(module.key());
        if (!off.isEmpty()) LOGGER.info("CWP parts switched off:{}", off);
    }

    private void read(Map<?, ?> root) {
        if (root.get("modules") instanceof Map<?, ?> values) {
            for (Map.Entry<?, ?> entry : values.entrySet()) {
                CwpModule module = CwpModule.byKey(String.valueOf(entry.getKey()));
                if (module == null) LOGGER.warn("Unknown CWP part in {}: {}", FILE, entry.getKey());
                else if (entry.getValue() instanceof Boolean on) modules.put(module, on);
                else LOGGER.warn("CWP part {} in {} must be true or false, not {}", module.key(), FILE, entry.getValue());
            }
        }
        if (root.get("worlds") instanceof Map<?, ?> worlds) {
            instances = count(worlds.get("instances"), instances, "worlds.instances");
            workshops = count(worlds.get("workshops"), workshops, "worlds.workshops");
        }
        if (root.get("performance") instanceof Map<?, ?> performance) {
            tickBufferMs = millis(performance.get("tick_buffer_ms"), tickBufferMs);
            minBudgetMs = millis(performance.get("min_budget_ms"), minBudgetMs);
            maxBudgetMs = millis(performance.get("max_budget_ms"), maxBudgetMs);
            scriptMaxMs = millis(performance.get("script_max_ms"), scriptMaxMs);
            cleanupFloorMs = millis(performance.get("cleanup_floor_ms"), cleanupFloorMs);
            Object copyLight = performance.get("copy_pocket_light");
            if (copyLight instanceof Boolean on) copyPocketLight = on;
            else if (copyLight != null)
                LOGGER.warn("performance.copy_pocket_light in {} must be true or false, not {}", FILE, copyLight);
        }
        if (root.get("permissions") instanceof Map<?, ?> permissions && permissions.get("builder") != null) {
            String builder = String.valueOf(permissions.get("builder")).trim().toLowerCase(Locale.ROOT);
            if (builder.equals("op1") || builder.equals("op2")) builderLevel = builder.equals("op1") ? 1 : 2;
            else LOGGER.warn("permissions.builder in {} must be op1 or op2, not {}", FILE, builder);
        }
        if (root.get("content") instanceof Map<?, ?> content) {
            if (content.get("keep_backups") instanceof Number keep) contentBackupsKept = Math.max(1, Math.min(1000, keep.intValue()));
        }
        if (root.get("map") instanceof Map<?, ?> map && map.get("player_radius") instanceof Number radius)
            mapPlayerRadius = Math.max(0, Math.min(4096, radius.intValue()));
        if (root.get("buildings") instanceof Map<?, ?> buildings && buildings.get("placement_mode") != null) {
            String mode = String.valueOf(buildings.get("placement_mode")).trim().toLowerCase(Locale.ROOT);
            if (mode.equals("replace") || mode.equals("skip_air")) replaceBuildings = mode.equals("replace");
            else LOGGER.warn("buildings.placement_mode in {} must be skip_air or replace, not {}", FILE, mode);
        }
    }

    private static int count(Object value, int fallback, String name) {
        if (!(value instanceof Number number)) return fallback;
        int wanted = number.intValue();
        int clamped = Math.max(0, Math.min(MAX_WORLDS, wanted));
        if (clamped != wanted) LOGGER.warn("{} in {} must be between 0 and {}; using {}", name, FILE, MAX_WORLDS, clamped);
        return clamped;
    }

    private static double millis(Object value, double fallback) {
        return value instanceof Number number ? Math.max(0.0, number.doubleValue()) : fallback;
    }

    private void collectRequirements() {
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            CustomValue value = mod.getMetadata().getCustomValue("crazy-world-progression");
            if (value == null || value.getType() != CustomValue.CvType.OBJECT) continue;
            CustomValue list = value.getAsObject().get("requires_modules");
            if (list == null || list.getType() != CustomValue.CvType.ARRAY) continue;
            for (CustomValue entry : list.getAsArray()) {
                if (entry.getType() != CustomValue.CvType.STRING) continue;
                CwpModule module = CwpModule.byKey(entry.getAsString().toLowerCase(Locale.ROOT));
                if (module == null) {
                    LOGGER.warn("{} needs an unknown CWP part: {}", mod.getMetadata().getId(), entry.getAsString());
                    continue;
                }
                requiredBy.computeIfAbsent(module, ignored -> new TreeSet<>()).add(mod.getMetadata().getId());
                if (!modules.get(module))
                    LOGGER.warn("CWP part {} is switched off in {}, but {} needs it, so it stays on",
                            module.key(), FILE, mod.getMetadata().getId());
            }
        }
    }

    private String render() {
        StringBuilder out = new StringBuilder();
        out.append("""
                # Crazy World Progression configuration.
                # Changes take effect after a restart. On a server, players' games use their own copy of this file for
                # their screens, so ship the same file with your modpack.

                # Every part of the framework, on (true) or off (false). A part that is off does nothing: no events,
                # commands, screens, admin pages or game changes. Its items and saved data stay known to the game, so a
                # world that used it still loads, and switching it back on brings everything back.
                modules:
                """);
        for (CwpModule module : CwpModule.values()) {
            out.append("  # ").append(module.description()).append('\n');
            TreeSet<String> mods = requiredBy.get(module);
            if (mods != null) out.append("  # Needed by ").append(String.join(", ", mods)).append(", so it stays on.\n");
            out.append("  ").append(module.key()).append(": ").append(modules.get(module)).append('\n');
        }
        out.append(String.format(Locale.ROOT, """

                # How many worlds of each kind are made at startup (0 to %d). Each is a loaded world, so only make as
                # many as you need. Without the portals part there are none.
                worlds:
                  # Instance worlds: each running instance (a dungeon run, a raid) uses one, so this is how many can run at once.
                  instances: %d
                  # Workshop worlds: how many pockets can be open for building at once. Any number of pockets can be saved;
                  # opening one builds it into a free workshop from its saved blocks, and a workshop closes (saved, emptied,
                  # free again) 5 minutes after the last person left it.
                  workshops: %d

                # Time budget per server tick for block work (building and clearing instances, scripts), in milliseconds.
                # Budget = tick length - the server's own load - tick_buffer_ms, kept between min_budget_ms and max_budget_ms.
                performance:
                  # Kept free for the rest of the server each tick.
                  tick_buffer_ms: %s
                  # Building new instances always gets at least this much.
                  min_budget_ms: %s
                  # Never more than this for building and clearing.
                  max_budget_ms: %s
                  # Scripts may always use up to this, however busy the server is, so raid and dungeon mechanics never stall.
                  script_max_ms: %s
                  # Clearing finished instances always gets at least this much.
                  cleanup_floor_ms: %s
                  # Instances copy the light their pocket's workshop had instead of working it out block by block
                  # (much faster for big pockets). Set to false if an instance ever shows wrong light.
                  copy_pocket_light: %s

                # Saved buildings pasted by scripts (building steps without their own mode).
                buildings:
                  # skip_air: place only the building's own blocks and keep what stands in its empty space; removing it
                  # removes only those blocks. replace: also write its air, clearing its whole box (the old behaviour);
                  # removing it clears the whole box. A step's own mode (mode="replace" or "skip_air") always wins.
                  placement_mode: %s

                # Builders get the role with /cwp builder add <player> and build in build mode (/build), in their own
                # workshops. Admins (operator level 2 or higher) are always builders and may use the real creative and
                # spectator modes; nobody else may (downed raid players inside instances stay spectators).
                # op2 (the default): only the role and admins. op1: operators of level 1 get the builder role too.
                permissions:
                  builder: op%d

                # Content packs (/cwp content): everything built for the server, without player progress, as .cwppack files.
                # Exports go to config/cwp/export; files dropped into config/cwp/import are imported with /cwp content import.
                # Before an import writes anything, everything is saved into config/cwp/export/backups.
                content:
                  # How many of those backups to keep; older ones are deleted.
                  keep_backups: %d

                # The map (JourneyMap): other players show as dots, orange for clan members, blue for friends, grey for
                # everyone else, if they are at most this many blocks away (0: no other players on the map).
                map:
                  player_radius: %d
                """, MAX_WORLDS, instances, workshops, tickBufferMs, minBudgetMs, maxBudgetMs, scriptMaxMs, cleanupFloorMs,
                copyPocketLight,
                replaceBuildings ? "replace" : "skip_air", builderLevel, contentBackupsKept, mapPlayerRadius));
        return out.toString();
    }

    /** For the admin panel: every part with whether it is on and which mods need it. */
    public Map<CwpModule, String> describe() {
        Map<CwpModule, String> result = new LinkedHashMap<>();
        for (CwpModule module : CwpModule.values()) {
            TreeSet<String> mods = requiredBy.get(module);
            result.put(module, (enabled(module) ? "on" : "off") + (mods == null ? "" : " (needed by " + String.join(", ", mods) + ")"));
        }
        return result;
    }
}
