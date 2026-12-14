package ekuzo.crazyworldprogression.roads;

import java.math.BigDecimal;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.npc.Npcs;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Roads, from config/cwp/roads.yml (read when the server starts and on /cwp reload):
 * <pre>
 * default_speed: 100      # mount speed in percent on every block not listed below
 * blocks:                 # the blocks that count as road, each with the mount speed on it in percent
 *   minecraft:dirt_path: 130
 *   minecraft:gravel: 115
 * detection:              # what counts as a real road (shown on maps and used for routes)
 *   min_length: 24        # a road must stretch at least this many blocks (its longer side)
 *   min_blocks: 24        # and have at least this many road blocks
 *   bridge_gap: 2         # gaps of up to this many blocks (a door, a bridge, a missing block) still connect
 * routing:
 *   offroad_penalty: 2.0  # how much worse walking off-road is than its speed alone says (higher: roads preferred more)
 *   reroute_distance: 12  # blocks off the route before it is planned again
 *   entry_range: 256      # how far from the start and the goal roads are looked for
 * </pre>
 * Only mounts (a living vehicle the player steers) get the speed; players on foot do not.
 */
public final class RoadSettings {
    public static final String TEMPLATE = """
            # Roads: which blocks count as road, how fast mounts are on them, and what the map and route planner treat
            # as a real road. Read when the server starts and on /cwp reload.

            # Mount speed in percent on every block that is not listed under blocks (100: unchanged).
            default_speed: 100

            # The blocks that count as road, each with the mount speed on it in percent.
            blocks:
              minecraft:dirt_path: 130
              minecraft:gravel: 115
              minecraft:cobblestone: 120
              minecraft:stone_bricks: 125
              minecraft:mossy_stone_bricks: 120
              minecraft:cracked_stone_bricks: 120
              minecraft:polished_andesite: 125
              minecraft:packed_mud: 115
              minecraft:mud_bricks: 120

            # What counts as a real road: single road blocks, small patches and squares are not shown or routed over.
            detection:
              # A road must stretch at least this many blocks along its longer side ...
              min_length: 24
              # ... and consist of at least this many road blocks.
              min_blocks: 24
              # Gaps of up to this many blocks (a door, a bridge of other blocks) still connect road pieces.
              bridge_gap: 2

            # The route planner (the guide arrow and the route on the map).
            routing:
              # How much worse walking off-road is than its speed alone says. Higher: routes keep to roads more.
              offroad_penalty: 2.0
              # Blocks away from the route before it is planned again.
              reroute_distance: 12
              # How far around the start and the goal roads are looked for.
              entry_range: 256
            """;

    /** The values; {@link #DEFAULT} until the file was read. */
    public record Values(int defaultSpeed, Map<String, Integer> blocks, int minLength, int minBlocks, int bridgeGap,
                         double offroadPenalty, int rerouteDistance, int entryRange) {
        public Values {
            blocks = Map.copyOf(blocks);
        }

        /** Mount speed in percent on this block id. */
        public int speed(String blockId) { return blocks.getOrDefault(blockId, defaultSpeed); }

        public boolean road(String blockId) { return blocks.containsKey(blockId); }
    }

    public static final Values DEFAULT = parse(TEMPLATE);
    private static volatile Values values = DEFAULT;
    private static int version;

    private RoadSettings() { }

    public static Values get() { return values; }

    /** Changes on every reload, so the road network is checked again. */
    public static int version() { return version; }

    public static Path file() { return Npcs.configDir().resolve("roads.yml"); }

    /** Reads roads.yml, writing the explained default when it is missing. Keeps the old values when it cannot be read. */
    public static void reload() {
        Path file = file();
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, TEMPLATE, StandardCharsets.UTF_8);
            }
            values = parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Could not read {} (roads keep their previous settings): {}", file, exception.getMessage());
        }
        version++;
    }

    public static Values parse(String yaml) {
        Map<String, Object> fields = DefinitionFolder.map(new Yaml().load(yaml), "roads.yml");
        int defaultSpeed = DefinitionFolder.integer(fields, "default_speed", 100);
        if (defaultSpeed < 1 || defaultSpeed > 1000) throw new IllegalArgumentException("default_speed must be 1 to 1000");
        Map<String, Integer> blocks = new LinkedHashMap<>();
        DefinitionFolder.map(fields.get("blocks"), "blocks").forEach((block, value) -> {
            String id = block.trim().toLowerCase(Locale.ROOT);
            if (!id.contains(":")) id = "minecraft:" + id;
            if (!(value instanceof Number number)) throw new IllegalArgumentException("blocks " + id + " needs a speed in percent");
            int speed = number.intValue();
            if (speed < 1 || speed > 1000) throw new IllegalArgumentException("blocks " + id + ": speed must be 1 to 1000");
            blocks.put(id, speed);
        });
        Map<String, Object> detection = DefinitionFolder.map(fields.get("detection"), "detection");
        Map<String, Object> routing = DefinitionFolder.map(fields.get("routing"), "routing");
        int minLength = clamp(DefinitionFolder.integer(detection, "min_length", 24), 1, 4096);
        int minBlocks = clamp(DefinitionFolder.integer(detection, "min_blocks", 24), 1, 1_000_000);
        int bridgeGap = clamp(DefinitionFolder.integer(detection, "bridge_gap", 2), 0, 4);
        double penalty = Math.max(1.0, Math.min(20.0, DefinitionFolder.decimal(routing, "offroad_penalty", 2.0)));
        int reroute = clamp(DefinitionFolder.integer(routing, "reroute_distance", 12), 4, 128);
        int entry = clamp(DefinitionFolder.integer(routing, "entry_range", 256), 16, 2048);
        return new Values(defaultSpeed, blocks, minLength, minBlocks, bridgeGap, penalty, reroute, entry);
    }

    private static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }

    /** The values as roads.yml (with the same explanations as the default file); {@link #parse} reads it back. */
    public static String render(Values values) {
        StringBuilder blocks = new StringBuilder();
        values.blocks().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> blocks.append("  ").append(entry.getKey()).append(": ").append(entry.getValue()).append('\n'));
        if (values.blocks().isEmpty()) blocks.append("  {}\n");
        String penalty = BigDecimal.valueOf(values.offroadPenalty()).stripTrailingZeros().toPlainString();
        if (!penalty.contains(".")) penalty += ".0";
        return TEMPLATE.substring(0, TEMPLATE.indexOf("# Mount speed"))
                + "# Mount speed in percent on every block that is not listed under blocks (100: unchanged).\n"
                + "default_speed: " + values.defaultSpeed() + "\n\n"
                + "# The blocks that count as road, each with the mount speed on it in percent.\n"
                + "blocks:" + (values.blocks().isEmpty() ? " {}\n" : "\n" + blocks)
                + "\n"
                + "# What counts as a real road: single road blocks, small patches and squares are not shown or routed over.\n"
                + "detection:\n"
                + "  # A road must stretch at least this many blocks along its longer side ...\n"
                + "  min_length: " + values.minLength() + "\n"
                + "  # ... and consist of at least this many road blocks.\n"
                + "  min_blocks: " + values.minBlocks() + "\n"
                + "  # Gaps of up to this many blocks (a door, a bridge of other blocks) still connect road pieces.\n"
                + "  bridge_gap: " + values.bridgeGap() + "\n\n"
                + "# The route planner (the guide arrow and the route on the map).\n"
                + "routing:\n"
                + "  # How much worse walking off-road is than its speed alone says. Higher: routes keep to roads more.\n"
                + "  offroad_penalty: " + penalty + "\n"
                + "  # Blocks away from the route before it is planned again.\n"
                + "  reroute_distance: " + values.rerouteDistance() + "\n"
                + "  # How far around the start and the goal roads are looked for.\n"
                + "  entry_range: " + values.entryRange() + "\n";
    }

    /**
     * Writes the values to roads.yml (checked by reading them back first) and applies them at once, as a reload
     * would: the road network is checked again and players get the new settings.
     */
    public static Values save(Values changed) throws IOException {
        String yaml = render(changed);
        Values checked = parse(yaml);
        Path file = file();
        Files.createDirectories(file.getParent());
        Files.writeString(file, yaml, StandardCharsets.UTF_8);
        values = checked;
        version++;
        return checked;
    }
}
