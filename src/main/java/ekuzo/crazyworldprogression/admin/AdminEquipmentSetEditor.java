package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.progression.equipment.EquipmentSetRegistry;
import ekuzo.crazyworldprogression.progression.skilltrees.SkillStatRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.GOOD;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.NORMAL;

/**
 * Balancing of equipment sets. The sets come from the mods (their pieces too); here their name and bonuses can be
 * changed without a rebuild: saved as config/cwp/equipment-sets/NAMESPACE/ID.yml over the mod's values, used at once.
 * The list is built like Pockets (categories as tabs); an editor per set has a Bonuses tab and a File tab.
 */
final class AdminEquipmentSetEditor {
    static final String ROOT = "equipment_sets";
    private static final String EDIT = ROOT + "/edit/";
    private static final String CATEGORY_KIND = "equipment_set";
    /** Empty bonus rows offered below the existing ones, to add bonuses. */
    private static final int NEW_ROWS = 1;

    private AdminEquipmentSetEditor() { }

    static boolean owns(String pageId) { return pageId.equals(ROOT) || pageId.startsWith(ROOT + "/"); }

    static AdminPanelRegistry.AdminPage page(ServerPlayer player, String pageId, List<AdminPanelRegistry.AdminTab> tabs) {
        if (pageId.startsWith(EDIT)) {
            Identifier id = Identifier.tryParse(pageId.substring(EDIT.length()));
            if (id != null && EquipmentSetRegistry.get(id) != null) return editor(id, tabs);
        }
        return list(player.level().getServer(), tabs);
    }

    private static AdminPanelRegistry.AdminPage list(MinecraftServer server, List<AdminPanelRegistry.AdminTab> tabs) {
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(CwpAdminModule.in("About", AdminPanelRegistry.AdminEntry.info("Balancing",
                "Sets and their pieces come from the mods. Their name and bonuses can be balanced here; the changes are "
                        + "used at once and saved in config/cwp/equipment-sets.")));
        Map<String, AdminPanelRegistry.AdminEntry> cards = new LinkedHashMap<>();
        for (EquipmentSetRegistry.EquipmentSet set : EquipmentSetRegistry.sets().stream()
                .sorted(java.util.Comparator.comparing(EquipmentSetRegistry.EquipmentSet::name, String.CASE_INSENSITIVE_ORDER)).toList()) {
            boolean balanced = EquipmentSetRegistry.overridden(set.id());
            cards.put(set.id().toString(), new AdminPanelRegistry.AdminEntry(set.name(),
                    set.pieces().size() + " pieces · " + summary(set) + (balanced ? " · balanced here" : ""),
                    balanced ? GOOD : NORMAL, List.of(),
                    List.of(AdminPanelRegistry.AdminAction.navigate("Edit", EDIT + set.id())),
                    new AdminPanelRegistry.EntryPreview("item", set.pieces().getFirst().toString(), 0)));
        }
        if (cards.isEmpty()) rows.add(CwpAdminModule.in("Sets", AdminPanelRegistry.AdminEntry.info("No equipment sets",
                "No mod registers equipment sets.")));
        rows.addAll(AdminCategories.sectioned(server, CATEGORY_KIND, "All sets", cards, ROOT));
        return new AdminPanelRegistry.AdminPage(ROOT, "Equipment sets", EquipmentSetRegistry.sets().size() + " set(s)",
                tabs, rows, AdminPanelRegistry.PageLayout.PREVIEW_CARDS);
    }

    private static String summary(EquipmentSetRegistry.EquipmentSet set) {
        List<String> parts = new ArrayList<>();
        for (EquipmentSetRegistry.Bonus bonus : set.bonuses()) parts.add(bonus.pieces() + ": " + String.join(", ", bonus.stats()));
        return String.join(" · ", parts);
    }

    private static AdminPanelRegistry.AdminPage editor(Identifier id, List<AdminPanelRegistry.AdminTab> tabs) {
        EquipmentSetRegistry.EquipmentSet set = EquipmentSetRegistry.get(id);
        EquipmentSetRegistry.EquipmentSet shipped = EquipmentSetRegistry.shipped(id);
        boolean balanced = EquipmentSetRegistry.overridden(id);
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        List<String> pieces = set.pieces().stream().map(Identifier::toString).toList();
        rows.add(AdminPanelRegistry.AdminEntry.editor("Set", "Set",
                "Pieces (from the mod): " + String.join(", ", pieces) + (balanced ? "" : ". These are still the mod's values."),
                List.of(AdminPanelRegistry.AdminField.readOnly("set_id", "ID (never changes)", id.toString()),
                        new AdminPanelRegistry.AdminField("set_name", "Name", shipped == null ? "" : shipped.name(),
                                set.name(), 120, List.of())),
                List.of()));
        List<String> stats = statSuggestions();
        int index = 0;
        for (EquipmentSetRegistry.Bonus bonus : set.bonuses()) {
            rows.add(bonusRow(index, String.valueOf(bonus.pieces()), String.join("; ", bonus.stats()), set.pieces().size(), stats));
            index++;
        }
        for (int extra = 0; extra < NEW_ROWS; extra++, index++)
            rows.add(bonusRow(index, "", "", set.pieces().size(), stats));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Bonuses", "", "", List.of(),
                List.of(AdminPanelRegistry.AdminAction.wide("eqset.save|" + id, "Save", false),
                        AdminPanelRegistry.AdminAction.navigate("Back to sets", ROOT))));
        if (shipped != null) rows.add(AdminPanelRegistry.AdminEntry.editor("Mod values", "As the mod ships it",
                shipped.name() + " · " + summary(shipped), List.of(),
                balanced ? List.of(new AdminPanelRegistry.AdminAction("eqset.reset|" + id, "Reset to the mod's values", true))
                        : List.of()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("File", "config/cwp/equipment-sets/" + id.getNamespace() + "/"
                        + id.getPath() + ".yml",
                (balanced ? "" : "Not balanced yet: this is the mod's text; saving makes the file. ")
                        + "Only name and bonuses count; the pieces always stay the mod's.",
                List.of(new AdminPanelRegistry.AdminField("yaml_source", "Source", "", source(id, set), 32768, List.of())),
                List.of(AdminPanelRegistry.AdminAction.wide("eqset.file_save|" + id, "Save", false))));
        return new AdminPanelRegistry.AdminPage(EDIT + id, "Balance equipment set", set.name()
                + (balanced ? " · balanced here" : " · mod values"), tabs, rows, AdminPanelRegistry.PageLayout.EDITOR)
                .withEditorTabs(
                        AdminPanelRegistry.tab("bonuses", "Bonuses", AdminPanelRegistry.card("Set", 0, 0, 3, 6),
                                AdminPanelRegistry.card("Mod values", 3, 0, 3, 6),
                                AdminPanelRegistry.card("Bonuses", 0, 6, 6, 14)),
                        AdminPanelRegistry.EditorTab.code("file", "File", "File"));
    }

    private static AdminPanelRegistry.AdminEntry bonusRow(int index, String pieces, String stats, int pieceCount,
                                                          List<String> statNames) {
        return AdminPanelRegistry.AdminEntry.editor("Bonuses", pieces.isEmpty() ? "New bonus" : "Bonus " + (index + 1),
                pieces.isEmpty() ? "Fill in to add a bonus." : "Stats separated by ; (like skill tree nodes, e.g. addMovementSpeed(20)).",
                List.of(new AdminPanelRegistry.AdminField("pieces_" + index, "Pieces worn (1-" + pieceCount + ")", "4",
                                pieces, 2, List.of()),
                        new AdminPanelRegistry.AdminField("stats_" + index, "Stats (empty removes the bonus)",
                                "addMaxHealth(4); addArmor(2)", stats, 500, statNames)),
                List.of());
    }

    private static String source(Identifier id, EquipmentSetRegistry.EquipmentSet set) {
        try {
            if (EquipmentSetRegistry.overridden(id))
                return java.nio.file.Files.readString(EquipmentSetRegistry.overrideFile(id));
        } catch (IOException ignored) {
            // Shown from the set's values instead.
        }
        return EquipmentSetRegistry.overrideYaml(set);
    }

    /** Stat functions as typed in skill trees ("addMovementSpeed(" …), for the stats field. */
    private static List<String> statSuggestions() {
        try {
            return SkillStatRegistry.registeredFunctions().stream().map(name -> name + "(").sorted().toList();
        } catch (RuntimeException | LinkageError unavailable) {
            return List.of();
        }
    }

    static AdminPanelRegistry.ActionResult action(ServerPlayer player, String actionId, Map<String, String> values) {
        MinecraftServer server = player.level().getServer();
        String[] parts = actionId.split("\\|", 2);
        if (parts.length < 2) throw new IllegalArgumentException("Unknown equipment set action");
        Identifier id = Identifier.parse(parts[1]);
        EquipmentSetRegistry.EquipmentSet set = EquipmentSetRegistry.get(id);
        if (set == null) throw new IllegalArgumentException("Unknown equipment set " + id);
        try {
            switch (parts[0]) {
                case "eqset.save" -> {
                    List<EquipmentSetRegistry.Bonus> bonuses = new ArrayList<>();
                    for (int index = 0; values.containsKey("pieces_" + index) || values.containsKey("stats_" + index); index++) {
                        String pieces = values.getOrDefault("pieces_" + index, "").trim();
                        String stats = values.getOrDefault("stats_" + index, "").trim();
                        if (stats.isEmpty()) continue;
                        int count;
                        try {
                            count = Integer.parseInt(pieces);
                        } catch (NumberFormatException exception) {
                            throw new IllegalArgumentException("Bonus " + (index + 1) + ": pieces must be a number");
                        }
                        List<String> list = java.util.Arrays.stream(stats.split(";")).map(String::trim)
                                .filter(stat -> !stat.isEmpty()).toList();
                        bonuses.add(new EquipmentSetRegistry.Bonus(count, list));
                    }
                    if (bonuses.isEmpty()) throw new IllegalArgumentException("A set needs at least one bonus");
                    String name = values.getOrDefault("set_name", set.name()).trim();
                    EquipmentSetRegistry.EquipmentSet balanced = new EquipmentSetRegistry.EquipmentSet(id,
                            name.isEmpty() ? set.name() : name, set.pieces(), bonuses);
                    EquipmentSetRegistry.saveOverride(id, EquipmentSetRegistry.overrideYaml(balanced));
                }
                case "eqset.file_save" -> EquipmentSetRegistry.saveOverride(id, values.getOrDefault("yaml_source", ""));
                case "eqset.reset" -> EquipmentSetRegistry.resetOverride(id);
                default -> throw new IllegalArgumentException("Unknown equipment set action");
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Could not save the balancing: " + exception.getMessage(), exception);
        }
        SkillStatRegistry.refreshAll(server.getPlayerList().getPlayers());
        return AdminPanelRegistry.ActionResult.success(parts[0].equals("eqset.reset")
                ? "Back to the mod's values" : "Saved; online players' stats are updated");
    }
}
