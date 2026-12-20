package ekuzo.crazyworldprogression.encounter;

import ekuzo.crazyworldprogression.admin.AdminPanelRegistry;
import ekuzo.crazyworldprogression.loot.LootPoolService;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Area;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Boss;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Encounter;
import ekuzo.crazyworldprogression.worldboundary.restriction.Restriction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.DANGER;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.GOOD;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.NORMAL;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.card;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.tab;

/**
 * The Boss encounters page of the admin panel: create and manage every encounter (the same settings as
 * {@code /cwp encounter}). Each encounter's area is set here directly; the restriction behind it follows.
 */
public final class BossEncounterAdmin {
    public static final String PAGE = "encounters";
    private static final String NEW = PAGE + "/new";
    private static final String EDIT = PAGE + "/edit/";
    private static final List<String> SHAPES = List.of("sphere", "cylinder", "cube", "pyramid");

    private BossEncounterAdmin() { }

    public static boolean owns(String pageId) { return pageId.equals(PAGE) || pageId.equals(NEW) || pageId.startsWith(EDIT); }

    public static AdminPanelRegistry.AdminPage page(ServerPlayer player, String pageId, List<AdminPanelRegistry.AdminTab> tabs) {
        if (pageId.equals(NEW)) return creator(player, tabs);
        if (pageId.startsWith(EDIT)) return editor(player, Identifier.parse(pageId.substring(EDIT.length())), tabs);
        MinecraftServer server = player.level().getServer();
        List<AdminPanelRegistry.AdminEntry> entries = new ArrayList<>();
        entries.add(AdminPanelRegistry.AdminEntry.editor("Create", "New boss encounter",
                "Set its area, bosses and loot.", List.of(),
                List.of(AdminPanelRegistry.AdminAction.navigate("Create", NEW))));
        for (Encounter encounter : BossEncounters.list(server)) {
            entries.add(AdminPanelRegistry.AdminEntry.editor("Encounters", encounter.displayName(),
                    encounter.id + " · " + BossEncounters.state(server, encounter.id).serializedName() + " · "
                            + encounter.bosses.size() + " boss(es) · " + BossEncounterCommands.describe(encounter.area), List.of(),
                    List.of(AdminPanelRegistry.AdminAction.navigate("Edit", EDIT + encounter.id))));
        }
        return new AdminPanelRegistry.AdminPage(PAGE, "Boss encounters", BossEncounters.list(server).size() + " encounter(s)",
                tabs, entries, AdminPanelRegistry.PageLayout.EDITOR);
    }

    private static AdminPanelRegistry.AdminPage creator(ServerPlayer player, List<AdminPanelRegistry.AdminTab> tabs) {
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        // Only the name (the ID is made from it): area (a sphere around you to start), bosses and loot are set in its editor.
        rows.add(AdminPanelRegistry.AdminEntry.editor("Encounter", "New boss encounter",
                "Its ID is made from the name and never changes; the name can. Everything else is set on the next page.",
                List.of(text("name", "Name", "The Ember Hall", 64)),
                List.of(AdminPanelRegistry.AdminAction.wide("encounter.create", "Create encounter", false),
                        AdminPanelRegistry.AdminAction.navigate("Back", PAGE))));
        return new AdminPanelRegistry.AdminPage(NEW, "Create boss encounter", "", tabs, rows,
                AdminPanelRegistry.PageLayout.EDITOR);
    }

    /** Shape, size and center fields (sphere and cylinder use X as their radius). */
    private static List<AdminPanelRegistry.AdminEntry> areaRows(String dimension, String shape, Vec3 center,
                                                               double sizeX, double sizeY, double sizeZ, boolean here,
                                                               List<String> worlds) {
        return List.of(
                AdminPanelRegistry.AdminEntry.editor("Area", "Shape and center", "Players inside this area take part in the fight.",
                        List.of(AdminPanelRegistry.AdminField.select("shape", "Shape", shape, SHAPES),
                                new AdminPanelRegistry.AdminField("dimension", "World", "", dimension, 128, worlds),
                                text("center_x", "X", format(center.x), 32), text("center_y", "Y", format(center.y), 32),
                                text("center_z", "Z", format(center.z), 32)),
                        here ? List.of(new AdminPanelRegistry.AdminAction("encounter.here", "Use my position", false)) : List.of()),
                AdminPanelRegistry.AdminEntry.editor("Area", "Size", "Sphere: radius. Cylinder: radius and height. Cube and pyramid: width, height, depth.",
                        List.of(text("size_x", "Radius / width", format(sizeX), 16), text("size_y", "Height", format(sizeY), 16),
                                text("size_z", "Depth", format(sizeZ), 16)), List.of()));
    }

    private static AdminPanelRegistry.AdminPage editor(ServerPlayer player, Identifier id, List<AdminPanelRegistry.AdminTab> tabs) {
        MinecraftServer server = player.level().getServer();
        Encounter encounter = BossEncounters.get(server, id);
        if (encounter == null) throw new IllegalArgumentException("Unknown encounter: " + id);
        Area area = encounter.area;
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(AdminPanelRegistry.AdminEntry.editor("Encounter", BossEncounters.state(server, id).serializedName(),
                BossEncounters.present(id) + " in the fight · " + BossEncounters.locked(id) + " locked out",
                List.of(AdminPanelRegistry.AdminField.readOnly("encounter_id", "ID", id.toString()),
                        text("name", "Display name", encounter.name, 64)),
                List.of()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Timers and radii", "Timers and radii",
                "Aggro: blocks from a boss. Protection: extra blocks around the area without block damage or mob "
                        + "spawns. Respawn: seconds after a clear.",
                List.of(text("aggro", "Aggro radius", format(encounter.aggroRadius), 10),
                        text("protection", "Protection radius", format(encounter.protectionMargin), 10),
                        text("respawn", "Respawn after clear (s)", Integer.toString(encounter.respawnSeconds), 10)),
                List.of()));
        rows.addAll(areaRows(area.dimension().toString(), area.shape().serializedName(),
                new Vec3(area.x(), area.y(), area.z()), area.sizeX(), area.sizeY(), area.sizeZ(), true, worlds(player)));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Encounter", "Save", "Saves the name, timers and area (changing the area resets a fight).",
                List.of(), List.of(AdminPanelRegistry.AdminAction.wide("encounter.save", "Save", false))));
        for (int i = 0; i < encounter.bosses.size(); i++) {
            Boss boss = encounter.bosses.get(i);
            rows.add(AdminPanelRegistry.AdminEntry.editor("Bosses", (i + 1) + ". " + BossEncounters.bossName(boss.type()),
                    String.format(Locale.ROOT, "%.1f %.1f %.1f", boss.x(), boss.y(), boss.z()), List.of(),
                    List.of(new AdminPanelRegistry.AdminAction("encounter.boss.remove|" + i, "Remove", true))));
        }
        rows.add(AdminPanelRegistry.AdminEntry.editor("Bosses", "Add boss", "Spawns where you stand, facing your way.",
                List.of(new AdminPanelRegistry.AdminField("boss_type", "Boss: monster or MobForge mob (type to search)", "",
                        "minecraft:zombie", 128, BossEncounters.bossSuggestions())),
                List.of(new AdminPanelRegistry.AdminAction("encounter.boss.add", "Add at my position", false))));
        for (Identifier pool : encounter.lootPools) {
            boolean exists = LootPoolService.get(server, pool) != null;
            String poolName = exists ? LootPoolService.get(server, pool).name() : pool.toString();
            rows.add(new AdminPanelRegistry.AdminEntry(poolName, exists ? pool + " · rolled for every player inside when all bosses die"
                    : "This loot pool no longer exists", exists ? GOOD : DANGER, List.of(),
                    List.of(new AdminPanelRegistry.AdminAction("encounter.loot.remove|" + pool, "Remove", true)), "Loot pools", null));
        }
        List<String> pools = ekuzo.crazyworldprogression.admin.AdminSuggestions.lootPools(server, false);
        rows.add(AdminPanelRegistry.AdminEntry.editor("Loot pools", "Attach loot pool", pools.isEmpty()
                        ? "No loot pools exist yet: make them in the loot pool editor." : "Each attached pool is rolled once per player.",
                List.of(new AdminPanelRegistry.AdminField("loot_pool", "Loot pool (type to search)", "my_mod:boss_chest", "",
                        128, pools)),
                List.of(new AdminPanelRegistry.AdminAction("encounter.loot.add", "Attach", false))));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Actions", "Reset", "Fresh bosses now, lockouts lifted (also ends a cleared wait).",
                List.of(), List.of(new AdminPanelRegistry.AdminAction("encounter.reset", "Reset", true),
                        AdminPanelRegistry.AdminAction.navigate("Back", PAGE))));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Actions", "Delete", "Removes the encounter, its area and its bosses.",
                List.of(), List.of(new AdminPanelRegistry.AdminAction("encounter.delete", "Delete encounter", true))));
        return new AdminPanelRegistry.AdminPage(EDIT + id, "Edit boss encounter", encounter.displayName(), tabs, rows,
                AdminPanelRegistry.PageLayout.EDITOR).withEditorTabs(
                tab("general", "General", card("Encounter", 0, 0, 6, 5), card("Timers and radii", 0, 5, 6, 6),
                        card("Danger zone", 3, 14, 3, 6)),
                tab("area", "Area", card("Area", 0, 0, 6, 8)),
                tab("bosses", "Bosses (" + encounter.bosses.size() + ")", card("Bosses", 0, 0, 6, 20)),
                tab("loot", "Loot (" + encounter.lootPools.size() + ")", card("Loot pools", 0, 0, 6, 20)));
    }

    public static AdminPanelRegistry.ActionResult action(ServerPlayer player, String pageId, String actionId,
                                                        Map<String, String> values) {
        MinecraftServer server = player.level().getServer();
        if (actionId.equals("encounter.create")) {
            String name = ekuzo.crazyworldprogression.config.Ids.requireName(values.get("name"));
            java.util.Set<String> taken = new java.util.HashSet<>();
            for (Encounter existing : BossEncounters.list(server)) taken.add(existing.id.getPath());
            Identifier id = BossEncounterCommands.parseId(ekuzo.crazyworldprogression.config.Ids.unique(name, taken::contains));
            Map<String, String> created = new java.util.HashMap<>(values);
            created.putIfAbsent("dimension", player.level().dimension().identifier().toString());
            created.putIfAbsent("shape", "sphere");
            created.putIfAbsent("center_x", Double.toString(player.getBlockX() + 0.5));
            created.putIfAbsent("center_y", Double.toString(player.getBlockY()));
            created.putIfAbsent("center_z", Double.toString(player.getBlockZ() + 0.5));
            created.putIfAbsent("size_x", "24");
            created.putIfAbsent("size_y", "16");
            created.putIfAbsent("size_z", "24");
            BossEncounters.create(server, id, name, area(created,
                    Identifier.parse(created.get("dimension").trim()), center(created)));
            return AdminPanelRegistry.ActionResult.success("Created encounter " + id, EDIT + id);
        }
        if (!pageId.startsWith(EDIT)) return AdminPanelRegistry.ActionResult.failure("Unknown encounter action: " + actionId);
        Identifier id = Identifier.parse(pageId.substring(EDIT.length()));
        Encounter encounter = BossEncounters.get(server, id);
        if (encounter == null) return AdminPanelRegistry.ActionResult.failure("Unknown encounter " + id);
        switch (actionId) {
            case "encounter.save", "encounter.here" -> {
                BossEncounters.setName(server, encounter, values.getOrDefault("name", encounter.name));
                double aggro = number(values, "aggro");
                int respawn = Integer.parseInt(values.getOrDefault("respawn", Integer.toString(encounter.respawnSeconds)).trim());
                double protection = values.containsKey("protection") ? number(values, "protection") : encounter.protectionMargin;
                if (aggro < 0 || respawn < 0 || protection < 0 || protection > 256)
                    return AdminPanelRegistry.ActionResult.failure("Aggro radius and respawn time cannot be negative, protection radius is 0 to 256");
                BossEncounters.setAggroRadius(server, encounter, aggro);
                BossEncounters.setProtectionMargin(server, encounter, protection);
                BossEncounters.setRespawn(server, encounter, respawn);
                boolean here = actionId.equals("encounter.here");
                BossEncounters.setArea(server, encounter, area(values, here ? player.level().dimension().identifier()
                        : Identifier.parse(values.get("dimension").trim()), here ? player.position() : center(values)));
                return AdminPanelRegistry.ActionResult.success(here ? "Moved the area to you" : "Saved encounter " + id);
            }
            case "encounter.boss.add" -> {
                String raw = values.getOrDefault("boss_type", "").trim();
                // A template can be named by its ID alone ("deer" for mobforge:deer) when no entity type has it.
                Identifier type = Identifier.tryParse(raw);
                if (type != null && !raw.contains(":") && !BossEncounters.bossType(type))
                    type = Identifier.tryBuild(BossEncounters.TEMPLATE_NAMESPACE, raw);
                if (type == null || !BossEncounters.bossType(type))
                    return AdminPanelRegistry.ActionResult.failure("A boss must be a monster or a MobForge mob: " + raw
                            + " is neither (mounts, pets, animals and other entities can't be bosses)");
                BossEncounters.addBoss(server, encounter, new Boss(type, player.getX(), player.getY(), player.getZ(), player.getYRot()));
                return AdminPanelRegistry.ActionResult.success("Added " + BossEncounters.bossName(type) + " as boss "
                        + encounter.bosses.size());
            }
            case "encounter.loot.add" -> {
                String raw = values.getOrDefault("loot_pool", "").trim();
                if (raw.isEmpty()) return AdminPanelRegistry.ActionResult.failure("Type a loot pool");
                // A pool can be named by its path alone when only one pool has it.
                List<Identifier> named = raw.contains(":") ? List.of() : LootPoolService.all(server).keySet().stream()
                        .map(Identifier::tryParse).filter(poolId -> poolId != null && poolId.getPath().equals(raw)).toList();
                Identifier pool = named.size() == 1 ? named.getFirst() : Identifier.tryParse(raw);
                if (pool == null || LootPoolService.get(server, pool) == null)
                    return AdminPanelRegistry.ActionResult.failure(named.size() > 1 ? "Several loot pools are called " + raw
                            + ": type mod:name" : "Unknown loot pool " + raw);
                return BossEncounters.addLootPool(server, encounter, pool)
                        ? AdminPanelRegistry.ActionResult.success("Attached loot pool " + pool)
                        : AdminPanelRegistry.ActionResult.failure(pool + " is already attached");
            }
            case "encounter.reset" -> {
                BossEncounters.forceReset(server, encounter);
                return AdminPanelRegistry.ActionResult.success("Reset encounter " + id);
            }
            case "encounter.delete" -> {
                BossEncounters.delete(server, id);
                return AdminPanelRegistry.ActionResult.success("Deleted encounter " + id, PAGE);
            }
            default -> {
                if (actionId.startsWith("encounter.boss.remove|")) {
                    int index = Integer.parseInt(actionId.substring(actionId.indexOf('|') + 1));
                    return BossEncounters.removeBoss(server, encounter, index)
                            ? AdminPanelRegistry.ActionResult.success("Removed boss " + (index + 1))
                            : AdminPanelRegistry.ActionResult.failure("No such boss");
                }
                if (actionId.startsWith("encounter.loot.remove|")) {
                    Identifier pool = Identifier.parse(actionId.substring(actionId.indexOf('|') + 1));
                    BossEncounters.removeLootPool(server, encounter, pool);
                    return AdminPanelRegistry.ActionResult.success("Removed loot pool " + pool);
                }
                return AdminPanelRegistry.ActionResult.failure("Unknown encounter action: " + actionId);
            }
        }
    }

    private static Area area(Map<String, String> values, Identifier dimension, Vec3 center) {
        return new Area(dimension, Restriction.Shape.parse(values.get("shape")), center.x, center.y, center.z,
                number(values, "size_x"), number(values, "size_y"), sizeZ(values));
    }

    private static Vec3 center(Map<String, String> values) {
        return new Vec3(number(values, "center_x"), number(values, "center_y"), number(values, "center_z"));
    }

    /** Sphere and cylinder are round: their depth is their radius. */
    private static double sizeZ(Map<String, String> values) {
        String shape = values.getOrDefault("shape", "sphere");
        return shape.equals("sphere") || shape.equals("cylinder") ? number(values, "size_x") : number(values, "size_z");
    }

    private static double number(Map<String, String> values, String key) {
        double value = Double.parseDouble(values.getOrDefault(key, "").trim());
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Not a number: " + key);
        return value;
    }

    /** Every loaded world, as suggestions for the World field. */
    private static List<String> worlds(ServerPlayer player) {
        return player.level().getServer().levelKeys().stream().map(key -> key.identifier().toString()).sorted().toList();
    }

    private static AdminPanelRegistry.AdminField text(String id, String label, String value, int length) {
        return new AdminPanelRegistry.AdminField(id, label, "", value, length, List.of());
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
