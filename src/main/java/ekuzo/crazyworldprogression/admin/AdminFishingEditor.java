package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.loot.FishingLootData;
import ekuzo.crazyworldprogression.loot.FishingLootService;
import ekuzo.crazyworldprogression.loot.LootPoolData;
import ekuzo.crazyworldprogression.loot.LootPoolService;
import ekuzo.crazyworldprogression.portals.PocketEditorService;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.card;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.tab;

/**
 * Fishing: a biome or pocket is added once and has one fishing pool. Its page is that pool's builder: the catches as
 * a list with their weights and resulting odds and their rank, nested pools (each with one condition: day, night, clear
 * or rain) that open in place, and rows to add catches directly. Fishing in lava is the page's Lava tab. One catch gives exactly one entry, picked by weight.
 */
final class AdminFishingEditor {
    static final String ROOT = "fishing_loot";
    private static final String NEW_LOCATION = ROOT + "/new";
    private static final String LOCATION = ROOT + "/location/";
    private static final String ENTRY = ROOT + "/entry/";
    private static final String LEGACY_ANY = "~";
    /** The admin list files cards under "📁 <name>" sections; the page shows each as a tab next to All. */
    private static final String CATEGORY = "📁 ";
    private static final String BIOME = "Biome", WORKSHOP = "Workshop";

    private AdminFishingEditor() { }

    static boolean owns(String pageId) { return pageId.equals(ROOT) || pageId.startsWith(ROOT + "/"); }

    static AdminPanelRegistry.AdminPage page(ServerPlayer player, String pageId,
            List<AdminPanelRegistry.AdminTab> tabs) {
        MinecraftServer server = player.level().getServer();
        if (pageId.equals(NEW_LOCATION)) return newLocation(server, tabs);
        if (pageId.startsWith(LOCATION)) {
            String location = decodeLocation(pageId.substring(LOCATION.length()));
            if (FishingLootService.locations(server).contains(location)) return location(player, server, location, tabs);
        }
        if (pageId.startsWith(ENTRY)) {
            String suffix = pageId.substring(ENTRY.length());
            int separator = suffix.lastIndexOf('/');
            Identifier id = separator < 0 ? null : Identifier.tryParse(suffix.substring(0, separator));
            LootPoolData.Pool pool = id == null ? null : LootPoolService.get(server, id);
            int index = -1;
            try { index = Integer.parseInt(suffix.substring(separator + 1)); } catch (RuntimeException ignored) { }
            if (pool != null && AdminLootPoolEditor.inFishing(server, id) && index >= 0 && index < pool.entries().size())
                return AdminLootPoolEditor.entry(server, pool, index, tabs, ENTRY);
        }
        return root(server, tabs);
    }

    /** The fishing page that shows this pool, or null when it is not a location's fishing pool. */
    static String pageOfPool(MinecraftServer server, Identifier pool) {
        return FishingLootService.all(server).stream().filter(rule -> rule.pool().equals(pool)).findFirst()
                .map(rule -> LOCATION + route(rule.biome())).orElse(null);
    }

    private static AdminPanelRegistry.AdminPage root(MinecraftServer server,
            List<AdminPanelRegistry.AdminTab> tabs) {
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(CwpAdminModule.in("Create", new AdminPanelRegistry.AdminEntry("Add biome or pocket",
                "Every biome and workshop is listed below; set one up to give it catches.", AdminPanelRegistry.Tone.GOOD,
                List.of(), List.of(AdminPanelRegistry.AdminAction.navigate("Create", NEW_LOCATION)), null)));
        Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
        java.util.Set<String> configured = new java.util.HashSet<>(FishingLootService.locations(server));
        java.util.Set<String> workshops = new java.util.TreeSet<>();
        PocketEditorService.pockets(server).forEach(pocket -> workshops.add(pocket.toString()));
        java.util.Set<String> biomes = new java.util.TreeSet<>();
        server.registryAccess().lookupOrThrow(Registries.BIOME).listElementIds()
                .forEach(key -> biomes.add(key.identifier().toString()));
        // Every biome and workshop is listed: the ones with fishing first, the rest after them, marked as not set up.
        for (String category : List.of(BIOME, WORKSHOP)) {
            java.util.Set<String> all = new java.util.TreeSet<>(category.equals(WORKSHOP) ? workshops : biomes);
            // Places with fishing that are neither (older data) stay with the biomes.
            if (category.equals(BIOME))
                configured.stream().filter(location -> !workshops.contains(location)).forEach(all::add);
            String section = CATEGORY + category;
            all.stream().filter(configured::contains).forEach(location -> {
                LootPoolData.Pool pool = FishingLootService.rulesAt(server, location).stream().findFirst()
                        .map(rule -> pools.get(rule.pool().toString())).orElse(null);
                int count = pool == null ? 0 : (int) pool.entries().stream()
                        .filter(entry -> !(entry.kind().equals("pool") && entry.liquid().equals("lava"))).count();
                var first = pool == null ? java.util.Optional.<LootPoolData.Entry>empty()
                        : pool.entries().stream().filter(entry -> entry.kind().equals("item")).findFirst();
                rows.add(new AdminPanelRegistry.AdminEntry(locationLabel(location),
                        count + (count == 1 ? " catch" : " catches"), AdminPanelRegistry.Tone.GOOD,
                        List.of(), List.of(AdminPanelRegistry.AdminAction.navigate("Open", LOCATION + route(location)),
                                new AdminPanelRegistry.AdminAction("fishing.location.delete|" + route(location),
                                        "Delete", true)), section,
                        new AdminPanelRegistry.EntryPreview("item",
                                first.map(entry -> entry.target().toString()).orElse("minecraft:fishing_rod"), 0)));
            });
            all.stream().filter(location -> !configured.contains(location)).forEach(location ->
                    rows.add(new AdminPanelRegistry.AdminEntry(locationLabel(location),
                            "Not set up · nothing can be caught here", AdminPanelRegistry.Tone.WARNING, List.of(),
                            List.of(new AdminPanelRegistry.AdminAction("fishing.location.add|" + location, "Set up",
                                    false)), section,
                            new AdminPanelRegistry.EntryPreview("item", "minecraft:gray_stained_glass_pane", 0))));
        }
        int missing = (int) Stream.concat(biomes.stream(), workshops.stream()).filter(id -> !configured.contains(id)).count();
        return new AdminPanelRegistry.AdminPage(ROOT, "Fishing loot",
                configured.size() + " set up · " + missing + " biomes and workshops without fishing (nothing is caught "
                        + "there)", tabs, rows, AdminPanelRegistry.PageLayout.PREVIEW_CARDS);
    }

    private static AdminPanelRegistry.AdminPage newLocation(MinecraftServer server,
            List<AdminPanelRegistry.AdminTab> tabs) {
        List<Identifier> known = locationIds(server);
        // Only places that don't have fishing yet; an existing one is opened instead of added twice.
        List<Identifier> available = known.stream()
                .filter(id -> !FishingLootService.locations(server).contains(id.toString())).toList();
        List<String> suggestions = available.stream()
                .map(id -> known.stream().filter(other -> displaySelector(other).equals(displaySelector(id)))
                        .count() > 1 ? id.toString() : displaySelector(id))
                .distinct().sorted().toList();
        return new AdminPanelRegistry.AdminPage(NEW_LOCATION, "Add biome or pocket",
                "Each biome or pocket can be added once.", tabs,
                List.of(AdminPanelRegistry.AdminEntry.editor("Location", "Biome or pocket",
                        "Choose a biome or pocket without fishing yet. One that already has it opens instead.",
                        List.of(new AdminPanelRegistry.AdminField("biome", "Biome or pocket",
                                "dark_forest or my_pocket", "", 128, suggestions)),
                        List.of(new AdminPanelRegistry.AdminAction("fishing.location.create", "Create", false),
                                AdminPanelRegistry.AdminAction.navigate("Back", ROOT)))),
                AdminPanelRegistry.PageLayout.EDITOR);
    }

    private static AdminPanelRegistry.AdminPage location(ServerPlayer player, MinecraftServer server, String location,
            List<AdminPanelRegistry.AdminTab> tabs) {
        Identifier poolId = FishingLootService.ensurePool(server, location);
        Identifier lavaId = FishingLootService.ensureLavaPool(server, location);
        Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
        LootPoolData.Pool pool = pools.get(poolId.toString());
        LootPoolData.Pool lava = pools.get(lavaId.toString());
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(AdminPanelRegistry.AdminEntry.editor("Location", locationLabel(location),
                "One catch gives exactly one entry, picked by weight among the entries that can bite right now: "
                        + "their conditions (nested pools: day, night, clear, rain) match and the player has their "
                        + "rank. The % shows the odds when every entry can bite. The Catches tab is fishing in water, "
                        + "the Lava tab fishing in lava. When nothing can bite, nothing is caught: vanilla fishing "
                        + "loot is off. Night is world ticks 13000–22999.",
                List.of(), List.of()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Actions", "Back", "", List.of(),
                List.of(AdminPanelRegistry.AdminAction.navigate("Back", ROOT))));
        rows.addAll(AdminLootPoolEditor.treeRows(player, pools, pool,
                new AdminLootPoolEditor.Tree(LOCATION + route(location), ENTRY, true, true), "Catches"));
        rows.addAll(AdminLootPoolEditor.treeRows(player, pools, lava,
                new AdminLootPoolEditor.Tree(LOCATION + route(location), ENTRY, true), "Lava catches"));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Danger zone", "Delete fishing here",
                "Removes this biome or pocket and its catches; fishing here gives the normal catch again.", List.of(),
                List.of(new AdminPanelRegistry.AdminAction("fishing.location.delete|" + route(location),
                        "Delete", true))));
        return new AdminPanelRegistry.AdminPage(LOCATION + route(location), "Fishing · " + locationLabel(location),
                "", tabs, rows, AdminPanelRegistry.PageLayout.EDITOR).withEditorTabs(
                tab("catches", "Catches (" + pool.entries().stream()
                        .filter(entry -> !(entry.kind().equals("pool") && entry.liquid().equals("lava"))).count() + ")", card("Location", 0, 0, 4, 6),
                        card("Danger zone", 4, 0, 2, 6), card("Catches", 0, 6, 6, 14)),
                tab("lava", "Lava (" + lava.entries().size() + ")", card("Lava catches", 0, 0, 6, 20)));
    }

    static AdminPanelRegistry.ActionResult action(ServerPlayer player, String actionId, Map<String, String> values) {
        MinecraftServer server = player.level().getServer();
        if (actionId.equals("fishing.location.create")) {
            Identifier id = AdminIds.reference(values.get("biome"), locationIds(server));
            if (FishingLootService.locations(server).contains(id.toString()))
                return AdminPanelRegistry.ActionResult.success(locationLabel(id.toString())
                        + " already has fishing; opened it", LOCATION + id);
            FishingLootService.createLocation(server, id);
            return AdminPanelRegistry.ActionResult.success("Added " + locationLabel(id.toString()),
                    LOCATION + id);
        }
        if (actionId.startsWith("fishing.location.add|")) {
            Identifier id = Identifier.tryParse(actionId.substring("fishing.location.add|".length()));
            if (id == null) throw new IllegalArgumentException("Unknown biome or workshop");
            if (!FishingLootService.locations(server).contains(id.toString())) FishingLootService.createLocation(server, id);
            return AdminPanelRegistry.ActionResult.success("Added " + locationLabel(id.toString()), LOCATION + id);
        }
        if (actionId.startsWith("fishing.location.delete|")) {
            String location = decodeLocation(actionId.substring("fishing.location.delete|".length()));
            FishingLootService.deleteLocation(server, location);
            return AdminPanelRegistry.ActionResult.success("Deleted fishing in " + locationLabel(location), ROOT);
        }
        throw new IllegalArgumentException("Unknown fishing action");
    }

    private static List<Identifier> locationIds(MinecraftServer server) {
        return Stream.concat(server.registryAccess().lookupOrThrow(Registries.BIOME)
                        .listElementIds().map(key -> key.identifier()), PocketEditorService.pockets(server).stream())
                .toList();
    }

    private static String route(String location) { return location.isEmpty() ? LEGACY_ANY : location; }
    private static String decodeLocation(String route) { return route.equals(LEGACY_ANY) ? "" : route; }
    private static String locationLabel(String value) {
        if (value.isEmpty()) return "Any biome (legacy)";
        if (value.startsWith("#")) return "Biome tag " + value + " (legacy)";
        Identifier id = Identifier.tryParse(value);
        return id == null ? value : displaySelector(id);
    }
    private static String displaySelector(Identifier id) {
        return id.getNamespace().equals("minecraft") ? id.getPath() : AdminIds.display(id);
    }

    /** Unused but kept so older code paths that ask for a rule's location label still compile. */
    static String label(FishingLootData.Rule rule) { return locationLabel(rule.biome()); }
}
