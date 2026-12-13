package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.npc.NpcDefinition;
import ekuzo.crazyworldprogression.npc.NpcEntity;
import ekuzo.crazyworldprogression.npc.NpcSettings;
import ekuzo.crazyworldprogression.npc.Npcs;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.GOOD;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.NORMAL;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.WARNING;

/**
 * NPCs in the Moderate workspace: the definitions from config/cwp/npcs (spawn one where you stand) and every NPC in
 * a loaded chunk with where it is, its mode and state (teleport there, set its mode, revive, remove).
 */
final class AdminNpcEditor {
    static final String ROOT = "npcs";

    private AdminNpcEditor() { }

    static boolean owns(String pageId) { return pageId.equals(ROOT) || pageId.startsWith(ROOT + "/"); }

    static AdminPanelRegistry.AdminPage page(ServerPlayer player, String pageId, List<AdminPanelRegistry.AdminTab> tabs) {
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        var problems = Npcs.DEFINITIONS.problems();
        rows.add(CwpAdminModule.in("Files", new AdminPanelRegistry.AdminEntry("config/cwp/npcs",
                Npcs.DEFINITIONS.all().size() + " definition(s) loaded"
                        + (problems.isEmpty() ? "" : " · " + problems.size() + " file(s) failed: " + String.join("; ", problems)),
                problems.isEmpty() ? GOOD : WARNING, List.of(),
                List.of(new AdminPanelRegistry.AdminAction("npc.reload", "Reload", false)), null)));
        List<NpcDefinition> definitions = Npcs.DEFINITIONS.all().stream()
                .sorted(java.util.Comparator.comparing(NpcDefinition::id)).toList();
        String definitionSection = "Definitions (" + definitions.size() + ")";
        if (definitions.isEmpty()) rows.add(CwpAdminModule.in(definitionSection, AdminPanelRegistry.AdminEntry.info(
                "No NPCs yet", "Add config/cwp/npcs/ID.yml with id, name, skin, dialog, mode, health and equipment, then Reload.")));
        for (NpcDefinition definition : definitions) {
            String detail = definition.id() + " · mode " + definition.mode() + " · " + (int) definition.health() + " health"
                    + (definition.dialog().isEmpty() ? "" : " · dialog " + definition.dialog())
                    + (definition.skin().isEmpty() ? " · default skin" : " · " + definition.skin());
            rows.add(CwpAdminModule.in(definitionSection, new AdminPanelRegistry.AdminEntry(definition.name(), detail, NORMAL,
                    List.of(), List.of(new AdminPanelRegistry.AdminAction("npc.spawn|" + definition.id(), "Spawn here", false)), null)));
        }
        List<NpcEntity> loaded = Npcs.loaded(player.level().getServer());
        String loadedSection = "Loaded NPCs (" + loaded.size() + ")";
        if (loaded.isEmpty()) rows.add(CwpAdminModule.in(loadedSection, AdminPanelRegistry.AdminEntry.info(
                "No NPC in a loaded chunk", "Spawn one with Spawn here or /cwp npc spawn ID.")));
        for (NpcEntity npc : loaded) {
            String mode = npc.settings().modeName();
            String detail = npc.level().dimension().identifier() + " " + npc.blockPosition().toShortString() + " · "
                    + npc.settings().describe() + " · " + npc.state()
                    + (npc.scriptTag().isEmpty() ? "" : " · tag " + npc.scriptTag());
            String id = npc.getUUID().toString();
            List<AdminPanelRegistry.AdminAction> actions = new ArrayList<>();
            actions.add(new AdminPanelRegistry.AdminAction("npc.tp|" + id, "Teleport to", false));
            actions.add(new AdminPanelRegistry.AdminAction("npc.mode|" + id, "Set mode", false));
            if (npc.downed()) actions.add(new AdminPanelRegistry.AdminAction("npc.revive|" + id, "Revive", false));
            actions.add(new AdminPanelRegistry.AdminAction("npc.remove|" + id, "Remove", true));
            rows.add(CwpAdminModule.in(loadedSection, new AdminPanelRegistry.AdminEntry(npc.label(), detail,
                    npc.downed() ? WARNING : NORMAL,
                    List.of(AdminPanelRegistry.AdminField.select("mode", "Mode", NpcSettings.MODES.contains(mode) ? mode : "normal",
                            NpcSettings.MODES)), actions, null)));
        }
        return new AdminPanelRegistry.AdminPage(ROOT, "NPCs",
                definitions.size() + " definition(s) · " + loaded.size() + " loaded · escort walks to you, follow follows you",
                tabs, rows);
    }

    static AdminPanelRegistry.ActionResult action(ServerPlayer player, String actionId, Map<String, String> values) {
        var server = player.level().getServer();
        if (actionId.equals("npc.reload")) {
            int count = Npcs.reload(server);
            return AdminPanelRegistry.ActionResult.success("Loaded " + count + " NPC definition(s)");
        }
        String[] parts = actionId.split("\\|", 2);
        if (parts.length < 2) throw new IllegalArgumentException("Unknown NPC action");
        if (parts[0].equals("npc.spawn")) {
            NpcEntity npc = Npcs.spawn((ServerLevel) player.level(), Npcs.definition(parts[1]), player.position(),
                    player.getYRot() + 180, null, null);
            return AdminPanelRegistry.ActionResult.success("Spawned " + npc.label());
        }
        NpcEntity npc;
        try {
            npc = Npcs.find(server, UUID.fromString(parts[1]));
        } catch (IllegalArgumentException exception) {
            npc = null;
        }
        if (npc == null) return AdminPanelRegistry.ActionResult.failure("That NPC is no longer loaded");
        switch (parts[0]) {
            case "npc.tp" -> {
                player.teleportTo((ServerLevel) npc.level(), npc.getX(), npc.getY(), npc.getZ(), java.util.Set.of(),
                        player.getYRot(), player.getXRot(), false);
                return AdminPanelRegistry.ActionResult.success("Teleported to " + npc.label());
            }
            case "npc.mode" -> {
                NpcSettings settings = NpcSettings.preset(values.getOrDefault("mode", "normal"), npc.settings());
                npc.configure(settings, settings.movement() == NpcSettings.Movement.GOTO ? player.position() : null,
                        settings.movement() == NpcSettings.Movement.FOLLOW ? player.getUUID() : null);
                return AdminPanelRegistry.ActionResult.success(npc.label() + " is now " + settings.modeName());
            }
            case "npc.revive" -> {
                npc.revive(false);
                return AdminPanelRegistry.ActionResult.success("Revived " + npc.label());
            }
            case "npc.remove" -> {
                Npcs.remove(npc);
                return AdminPanelRegistry.ActionResult.success("Removed " + npc.label());
            }
            default -> throw new IllegalArgumentException("Unknown NPC action");
        }
    }
}
