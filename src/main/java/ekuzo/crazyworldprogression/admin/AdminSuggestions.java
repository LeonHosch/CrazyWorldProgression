package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.config.Named;
import ekuzo.crazyworldprogression.loot.LootPoolData;
import ekuzo.crazyworldprogression.loot.LootPoolService;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Suggestion lists of things built in the panel, as ID + name pairs ({@link Named}): fields show the names and save
 * the IDs. One place per kind, so every field that refers to a loot pool, an NPC or a script offers the same list.
 */
public final class AdminSuggestions {
    private AdminSuggestions() { }

    /** Loot pools, sorted by name; {@code topLevelOnly} leaves out pools used inside other pools. */
    public static List<String> lootPools(MinecraftServer server, boolean topLevelOnly) {
        Map<String, LootPoolData.Pool> pools = LootPoolService.all(server);
        Map<String, String> names = new LinkedHashMap<>();
        pools.values().stream().filter(pool -> !topLevelOnly || !LootPoolService.nested(pools, pool.id()))
                .sorted(Comparator.comparing(pool -> pool.name().toLowerCase(java.util.Locale.ROOT)))
                .forEach(pool -> names.put(pool.id().toString(), pool.name()));
        return Named.list(names);
    }

    public static List<String> scripts() {
        Map<String, String> names = new LinkedHashMap<>();
        ekuzo.crazyworldprogression.mobforge.MobForge.SCRIPTS.all().forEach(script ->
                names.put(script.id(), AdminNames.get(null, "script", script.id(), script.id())));
        return sorted(names);
    }

    public static List<String> mobs() {
        Map<String, String> names = new LinkedHashMap<>();
        ekuzo.crazyworldprogression.mobforge.MobForge.TEMPLATES.all().forEach(template ->
                names.put(template.id(), template.name() == null ? template.id() : template.name()));
        return sorted(names);
    }

    public static List<String> npcs() {
        Map<String, String> names = new LinkedHashMap<>();
        ekuzo.crazyworldprogression.npc.Npcs.DEFINITIONS.all().forEach(npc -> names.put(npc.id(), npc.name()));
        return sorted(names);
    }

    public static List<String> quests() {
        Map<String, String> names = new LinkedHashMap<>();
        ekuzo.crazyworldprogression.quest.QuestService.DEFINITIONS.all().forEach(quest -> names.put(quest.id(), quest.title()));
        return sorted(names);
    }

    public static List<String> dialogs() {
        Map<String, String> names = new LinkedHashMap<>();
        ekuzo.crazyworldprogression.dialog.DialogService.DEFINITIONS.ids().forEach(id -> names.put(id, id));
        // A dialog is named after the NPC that speaks it.
        ekuzo.crazyworldprogression.npc.Npcs.DEFINITIONS.all().forEach(npc -> {
            if (names.containsKey(npc.dialog())) names.put(npc.dialog(), npc.name());
        });
        return sorted(names);
    }

    /** Pockets by their plain ID (as quests and portals refer to them). */
    public static List<String> pockets(MinecraftServer server) {
        Map<String, String> names = new LinkedHashMap<>();
        for (Identifier id : ekuzo.crazyworldprogression.portals.PocketEditorService.pockets(server))
            names.put(AdminIds.display(id), AdminNames.get(server, "pocket", id.toString(), AdminIds.display(id)));
        return sorted(names);
    }

    public static List<String> portals(MinecraftServer server) {
        Map<String, String> names = new LinkedHashMap<>();
        ekuzo.crazyworldprogression.portals.PortalService.portals(server).forEach(portal ->
                names.put(portal.id().toString(), portal.effectiveDisplayName()));
        return sorted(names);
    }

    public static List<String> buildings(MinecraftServer server) {
        Map<String, String> names = new LinkedHashMap<>();
        ekuzo.crazyworldprogression.buildings.BuildingService.buildings(server).forEach(building -> names.put(
                building.id().toString(), AdminNames.get(server, "building", building.id().toString(),
                        AdminIds.display(building.id()))));
        return sorted(names);
    }

    /** The name an ID of a kind has, for showing a reference (the ID when the kind has no name for it). */
    public static String nameOf(List<String> suggestions, String id) {
        return Named.nameOf(suggestions, id);
    }

    private static List<String> sorted(Map<String, String> names) {
        Map<String, String> ordered = new LinkedHashMap<>();
        names.entrySet().stream().sorted(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER))
                .forEach(entry -> ordered.put(entry.getKey(), entry.getValue()));
        return Named.list(ordered);
    }
}
