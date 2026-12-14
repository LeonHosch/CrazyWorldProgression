package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.roads.RoadSettings;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.GOOD;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.NORMAL;

/**
 * Roads in the World workspace: the mount speed off roads, the road blocks with their speed (add, change, remove) and
 * what counts as a road and how routes are planned. Saving writes config/cwp/roads.yml (with its explanations) and
 * applies it at once: the road network is checked again and players get the new settings.
 */
final class AdminRoadsEditor {
    static final String ROOT = "roads";

    private AdminRoadsEditor() { }

    static boolean owns(String pageId) { return pageId.equals(ROOT); }

    static AdminPanelRegistry.AdminPage page(ServerPlayer viewer, List<AdminPanelRegistry.AdminTab> tabs) {
        RoadSettings.Values values = RoadSettings.get();
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(CwpAdminModule.in("Speed", new AdminPanelRegistry.AdminEntry("Default speed",
                "Mount speed in percent on every block that is not a road block (100: unchanged). Players on foot "
                        + "are never changed.", NORMAL,
                List.of(new AdminPanelRegistry.AdminField("speed", "Percent", "100", String.valueOf(values.defaultSpeed()), 4, List.of())),
                List.of(new AdminPanelRegistry.AdminAction("roads.default", "Save", false)), null)));
        String blocks = "Road blocks (" + values.blocks().size() + ")";
        List<String> suggestions = BuiltInRegistries.BLOCK.keySet().stream().map(Object::toString)
                .filter(id -> !values.blocks().containsKey(id)).sorted().toList();
        rows.add(CwpAdminModule.in(blocks, new AdminPanelRegistry.AdminEntry("Add a road block",
                "Blocks that count as road, each with the mount speed on it in percent.", NORMAL,
                List.of(new AdminPanelRegistry.AdminField("block", "Block", "minecraft:dirt_path", 64, suggestions),
                        AdminPanelRegistry.AdminField.text("speed", "Percent", "125", 4)),
                List.of(new AdminPanelRegistry.AdminAction("roads.add", "Add", false)), null)));
        values.blocks().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                rows.add(CwpAdminModule.in(blocks, new AdminPanelRegistry.AdminEntry(entry.getKey(),
                        entry.getValue() + "% mount speed", entry.getValue() > values.defaultSpeed() ? GOOD : NORMAL,
                        List.of(new AdminPanelRegistry.AdminField("speed", "Percent", "100", String.valueOf(entry.getValue()), 4, List.of())),
                        List.of(new AdminPanelRegistry.AdminAction("roads.set|" + entry.getKey(), "Save", false),
                                new AdminPanelRegistry.AdminAction("roads.remove|" + entry.getKey(), "Remove", true)), null))));
        rows.add(CwpAdminModule.in("Detection", new AdminPanelRegistry.AdminEntry("What counts as a road",
                "Single road blocks, small patches and squares are not shown on maps or used for routes.", NORMAL,
                List.of(new AdminPanelRegistry.AdminField("min_length", "Min length", "24", String.valueOf(values.minLength()), 5, List.of()),
                        new AdminPanelRegistry.AdminField("min_blocks", "Min blocks", "24", String.valueOf(values.minBlocks()), 7, List.of()),
                        new AdminPanelRegistry.AdminField("bridge_gap", "Bridge gap (0-4)", "2", String.valueOf(values.bridgeGap()), 1, List.of())),
                List.of(new AdminPanelRegistry.AdminAction("roads.detection", "Save", false)), null)));
        rows.add(CwpAdminModule.in("Routing", new AdminPanelRegistry.AdminEntry("Route planner",
                "Off-road penalty: higher keeps routes to roads more (1-20). Reroute distance: blocks off the route "
                        + "before it is planned again. Entry range: how far around start and goal roads are looked for.", NORMAL,
                List.of(new AdminPanelRegistry.AdminField("offroad_penalty", "Off-road penalty", "2.0",
                                String.valueOf(values.offroadPenalty()), 6, List.of()),
                        new AdminPanelRegistry.AdminField("reroute_distance", "Reroute distance", "12",
                                String.valueOf(values.rerouteDistance()), 4, List.of()),
                        new AdminPanelRegistry.AdminField("entry_range", "Entry range", "256", String.valueOf(values.entryRange()), 5, List.of())),
                List.of(new AdminPanelRegistry.AdminAction("roads.routing", "Save", false)), null)));
        return new AdminPanelRegistry.AdminPage(ROOT, "Roads", "Road blocks, mount speed and routes (config/cwp/roads.yml)",
                tabs, rows);
    }

    static AdminPanelRegistry.ActionResult action(ServerPlayer viewer, String actionId, Map<String, String> values) {
        RoadSettings.Values now = RoadSettings.get();
        try {
            RoadSettings.Values changed;
            String done;
            if (actionId.equals("roads.default")) {
                changed = with(now, percent(values, "speed"), now.blocks());
                done = "Default speed " + changed.defaultSpeed() + "%";
            } else if (actionId.equals("roads.add") || actionId.startsWith("roads.set|")) {
                String id = actionId.startsWith("roads.set|") ? actionId.substring(actionId.indexOf('|') + 1)
                        : blockId(values.getOrDefault("block", ""));
                Map<String, Integer> blocks = new LinkedHashMap<>(now.blocks());
                int speed = percent(values, "speed");
                blocks.put(id, speed);
                changed = with(now, now.defaultSpeed(), blocks);
                done = id + ": " + speed + "%";
            } else if (actionId.startsWith("roads.remove|")) {
                String id = actionId.substring(actionId.indexOf('|') + 1);
                Map<String, Integer> blocks = new LinkedHashMap<>(now.blocks());
                if (blocks.remove(id) == null) return AdminPanelRegistry.ActionResult.failure(id + " is no road block");
                changed = with(now, now.defaultSpeed(), blocks);
                done = "Removed " + id;
            } else if (actionId.equals("roads.detection")) {
                changed = new RoadSettings.Values(now.defaultSpeed(), now.blocks(), whole(values, "min_length", 1, 4096),
                        whole(values, "min_blocks", 1, 1_000_000), whole(values, "bridge_gap", 0, 4),
                        now.offroadPenalty(), now.rerouteDistance(), now.entryRange());
                done = "Road detection saved";
            } else if (actionId.equals("roads.routing")) {
                double penalty;
                try {
                    penalty = Double.parseDouble(values.getOrDefault("offroad_penalty", "").trim().replace(',', '.'));
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException("The off-road penalty must be a number");
                }
                if (!(penalty >= 1 && penalty <= 20)) throw new IllegalArgumentException("The off-road penalty must be 1 to 20");
                changed = new RoadSettings.Values(now.defaultSpeed(), now.blocks(), now.minLength(), now.minBlocks(), now.bridgeGap(),
                        penalty, whole(values, "reroute_distance", 4, 128), whole(values, "entry_range", 16, 2048));
                done = "Routing saved";
            } else {
                throw new IllegalArgumentException("Unknown roads action");
            }
            RoadSettings.save(changed);
            ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.info("{} changed the roads: {}", viewer.getName().getString(), done);
            return AdminPanelRegistry.ActionResult.success(done + " (saved to roads.yml, applied)");
        } catch (IllegalArgumentException exception) {
            return AdminPanelRegistry.ActionResult.failure(exception.getMessage());
        } catch (IOException exception) {
            return AdminPanelRegistry.ActionResult.failure("Could not write roads.yml: " + exception.getMessage());
        }
    }

    private static RoadSettings.Values with(RoadSettings.Values now, int defaultSpeed, Map<String, Integer> blocks) {
        return new RoadSettings.Values(defaultSpeed, blocks, now.minLength(), now.minBlocks(), now.bridgeGap(),
                now.offroadPenalty(), now.rerouteDistance(), now.entryRange());
    }

    /** A block id from the field (minecraft: added), which must be a known block. */
    static String blockId(String text) {
        String id = text.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty()) throw new IllegalArgumentException("Pick a block");
        if (!id.contains(":")) id = "minecraft:" + id;
        var key = net.minecraft.resources.Identifier.tryParse(id);
        if (key == null || !BuiltInRegistries.BLOCK.containsKey(key)) throw new IllegalArgumentException("Unknown block " + id);
        return id;
    }

    private static int percent(Map<String, String> values, String key) { return whole(values, key, 1, 1000); }

    private static int whole(Map<String, String> values, String key, int min, int max) {
        int value;
        try {
            value = Integer.parseInt(values.getOrDefault(key, "").trim().replace("%", ""));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(key.replace('_', ' ') + " must be a whole number");
        }
        if (value < min || value > max) throw new IllegalArgumentException(key.replace('_', ' ') + " must be " + min + " to " + max);
        return value;
    }
}
