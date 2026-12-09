package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.CwpPermissions;
import ekuzo.crazyworldprogression.build.BuildAccess;
import ekuzo.crazyworldprogression.portals.PortalDefinition;
import ekuzo.crazyworldprogression.portals.PortalService;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What builders who aren't admins may do in CWP's admin panel: the Build pages for pockets, portals, buildings, mobs,
 * scripts and loot pools, and there only with objects they may edit ({@link BuildAccess}). Mob drops, fishing and boss
 * encounters need the world rank; every Moderate and Logs page stays admin-only. Actions that change the world where the builder
 * stands (spawning a mob, running a script, placing or moving a portal) only work where they may build.
 */
final class CwpBuilderGate implements AdminPanelRegistry.BuilderGate {
    static final String BUILD_PAGES_ONLY = "Builders can only use the Build pages.";
    static final String NOT_YOURS = "That belongs to another builder. Ask them to trust you with /build trust.";
    static final String IN_WORKSHOP = "Do this inside one of your workshops.";
    static final String WORLD_RANK = "This needs the world builder rank.";

    /** Pages builders may open, exactly or (ending in "/") as a prefix. */
    private static final List<String> PAGES = List.of("pockets", "pockets/new", "pockets/edit/",
            "portals", "portals/new", "portals/edit/", "buildings", "buildings/new", "buildings/edit/", "kits",
            "mobforge/mobs", "mobforge/mobs/edit/", "mobforge/script-list", "mobforge/scripts/",
            AdminLootPoolEditor.ROOT, AdminLootPoolEditor.ROOT + "/new", AdminLootPoolEditor.ROOT + "/edit/",
            AdminLootPoolEditor.ROOT + "/entry/", AdminCategories.PAGE);
    /** Category kinds (AdminCategories) and the owner kind they stand for. */
    private static final Map<String, String> CATEGORY_KINDS = Map.of("pocket", BuildAccess.POCKET,
            "portal", BuildAccess.PORTAL, "mob", BuildAccess.MOB, "script", BuildAccess.SCRIPT,
            "loot_pool", BuildAccess.LOOT);
    /** Actions that stay admin-only whatever the page. */
    private static final List<String> ADMIN_ACTIONS = List.of("logs.", "player.", "skills.", "event.", "currency.",
            "instance.", "reforge.", "smithing.", "crossbreeding.", "cooking.", "fletching.", "fishing.", "loot.mob_");
    /** Actions that change the world at the builder's position. */
    private static final List<String> WORLD_ACTIONS = List.of("mob.template.spawn|", "mob.api.spawn|",
            "mob.script.run|", "portal.move", "portal.position|", "portal.location.add|", "portal.create");

    /** Server-wide tables only builders with the world rank may edit. */
    static boolean worldPage(String pageId) {
        return pageId.equals(AdminLootPoolEditor.MOBS) || AdminFishingEditor.owns(pageId)
                || ekuzo.crazyworldprogression.encounter.BossEncounterAdmin.owns(pageId);
    }

    private static boolean worldAction(String actionId) {
        return actionId.startsWith("loot.mob_") || actionId.startsWith("fishing.") || actionId.startsWith("encounter.");
    }

    /** Loot actions on a fishing page that change a fishing pool (or a pool nested in one) need the world rank. */
    private static boolean fishingLootAction(ServerPlayer player, String pageId, String actionId) {
        if (!AdminFishingEditor.owns(pageId) || !actionId.startsWith("loot.")) return false;
        String[] parts = actionId.split("\\|", -1);
        if (parts.length < 2) return false;
        Identifier pool = Identifier.tryParse(parts[1]);
        return pool != null && AdminLootPoolEditor.inFishing(player.level().getServer(), pool);
    }

    @Override
    public String page(ServerPlayer player, String pageId) {
        if (worldPage(pageId)) return CwpPermissions.isWorldBuilder(player) ? null : WORLD_RANK;
        if (!allowedPage(pageId)) return BUILD_PAGES_ONLY;
        return editable(player, pageTargets(pageId)) ? null : NOT_YOURS;
    }

    @Override
    public String action(ServerPlayer player, String pageId, String actionId, Map<String, String> values) {
        if (worldAction(actionId) || fishingLootAction(player, pageId, actionId))
            return CwpPermissions.isWorldBuilder(player) ? null : WORLD_RANK;
        if (actionId.equals("reload") || ADMIN_ACTIONS.stream().anyMatch(actionId::startsWith)) return BUILD_PAGES_ONLY;
        List<Target> targets = new ArrayList<>(actionTargets(actionId));
        String portal = values.getOrDefault("portal_id", "").trim();
        if (!portal.isEmpty() && !actionId.equals("portal.create")) {
            MinecraftServer server = player.level().getServer();
            try {
                Identifier id = AdminIds.reference(portal, PortalService.portals(server).stream()
                        .map(PortalDefinition::id).toList());
                targets.add(new Target(BuildAccess.PORTAL, id.toString()));
            } catch (RuntimeException ignored) {
                // An unknown portal: the action reports it itself.
            }
        }
        if (!editable(player, targets)) return NOT_YOURS;
        if (WORLD_ACTIONS.stream().anyMatch(actionId::startsWith) && !BuildAccess.canEditHere(player)) return IN_WORKSHOP;
        return null;
    }

    @Override
    public Runnable around(ServerPlayer player, String pageId, String actionId) {
        Set<String> before = BuildAccess.snapshot(player.level().getServer());
        return () -> BuildAccess.recordChanges(player, before);
    }

    record Target(String kind, String id) { }

    static boolean allowedPage(String pageId) {
        if (pageId.equals(AdminLootPoolEditor.MOBS)) return false;
        if (pageId.startsWith(AdminCategories.PAGE)) {
            String[] parts = pageId.substring(AdminCategories.PAGE.length()).split("\\|", 3);
            return parts.length == 3 && CATEGORY_KINDS.containsKey(parts[0]);
        }
        for (String page : PAGES) if (page.endsWith("/") ? pageId.startsWith(page) : pageId.equals(page)) return true;
        return false;
    }

    /** The objects a page edits (none for lists and create pages). */
    static List<Target> pageTargets(String pageId) {
        List<Target> targets = new ArrayList<>();
        if (pageId.startsWith("pockets/edit/")) {
            String rest = pageId.substring("pockets/edit/".length());
            int scripts = rest.indexOf("/scripts/");
            targets.add(new Target(BuildAccess.POCKET, scripts < 0 ? rest : rest.substring(0, scripts)));
            if (scripts >= 0) script(targets, rest.substring(scripts + "/scripts/".length()));
        } else if (pageId.startsWith("portals/edit/")) {
            targets.add(new Target(BuildAccess.PORTAL, pageId.substring("portals/edit/".length())));
        } else if (pageId.startsWith("buildings/edit/")) {
            targets.add(new Target(BuildAccess.BUILDING, pageId.substring("buildings/edit/".length())));
        } else if (pageId.startsWith("mobforge/mobs/edit/")) {
            String id = pageId.substring("mobforge/mobs/edit/".length());
            if (!id.startsWith("@")) targets.add(new Target(BuildAccess.MOB, id));
        } else if (pageId.startsWith("mobforge/scripts/")) {
            script(targets, pageId.substring("mobforge/scripts/".length()));
        } else if (pageId.startsWith(AdminLootPoolEditor.ROOT + "/edit/")) {
            targets.add(new Target(BuildAccess.LOOT, pageId.substring((AdminLootPoolEditor.ROOT + "/edit/").length())));
        } else if (pageId.startsWith(AdminLootPoolEditor.ROOT + "/entry/")) {
            String rest = pageId.substring((AdminLootPoolEditor.ROOT + "/entry/").length());
            int slash = rest.lastIndexOf('/');
            targets.add(new Target(BuildAccess.LOOT, slash < 0 ? rest : rest.substring(0, slash)));
        } else if (pageId.startsWith(AdminCategories.PAGE)) {
            String[] parts = pageId.substring(AdminCategories.PAGE.length()).split("\\|", 3);
            if (parts.length == 3 && CATEGORY_KINDS.containsKey(parts[0]))
                targets.add(new Target(CATEGORY_KINDS.get(parts[0]), parts[1]));
        }
        return targets;
    }

    private static void script(List<Target> targets, String id) {
        if (id.endsWith("/source")) id = id.substring(0, id.length() - "/source".length());
        if (!id.isBlank() && !id.startsWith("@")) targets.add(new Target(BuildAccess.SCRIPT, id));
    }

    /** The objects an action names after "|" (the page's own objects are checked with the page). */
    static List<Target> actionTargets(String actionId) {
        String[] parts = actionId.split("\\|", -1);
        if (parts.length < 2) return List.of();
        String action = parts[0], id = parts[1];
        if (action.startsWith("pocket.") && !action.startsWith("pocket.script."))
            return List.of(new Target(BuildAccess.POCKET, id));
        if (action.startsWith("portal.")) return List.of(new Target(BuildAccess.PORTAL, id));
        if (action.startsWith("building.")) return List.of(new Target(BuildAccess.BUILDING, id));
        if (action.startsWith("mob.template.")) return List.of(new Target(BuildAccess.MOB, id));
        if (action.startsWith("mob.script.")) return List.of(new Target(BuildAccess.SCRIPT, id));
        if (action.startsWith("loot.") && !action.startsWith("loot.mob_")) return List.of(new Target(BuildAccess.LOOT, id));
        return List.of();
    }

    /** Existing objects must be editable; IDs that don't exist yet are new and free to create. */
    private static boolean editable(ServerPlayer player, List<Target> targets) {
        if (targets.isEmpty()) return true;
        Set<String> existing = BuildAccess.snapshot(player.level().getServer());
        for (Target target : targets) {
            if (!existing.contains(target.kind() + "|" + target.id())) continue;
            if (!BuildAccess.canEdit(player, target.kind(), target.id())) return false;
        }
        return true;
    }
}
