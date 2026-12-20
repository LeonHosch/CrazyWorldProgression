package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.mobforge.MobForge;
import ekuzo.crazyworldprogression.mobforge.script.MobScript;
import ekuzo.crazyworldprogression.mobforge.script.MobScriptCode;
import ekuzo.crazyworldprogression.buildings.BuildingService;
import ekuzo.crazyworldprogression.currency.CurrencyDefinition;
import ekuzo.crazyworldprogression.currency.CurrencyRegistry;
import ekuzo.crazyworldprogression.loot.LootPoolService;
import ekuzo.crazyworldprogression.portals.PocketEditorService;
import ekuzo.crazyworldprogression.portals.PortalService;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** MobForge's script editor in the CWP admin panel: the script's .mfs source in a text editor. */
final class AdminScriptEditor {
    private static final MobScriptCode CODE = new MobScriptCode();
    private static final int MAX_SOURCE_LENGTH = 65_536;
    private static final String NEW_SCRIPT = "@new";

    private AdminScriptEditor() { }

    static AdminPanelRegistry.AdminPage page(ServerPlayer player, String pageId, String backPage,
                                              Identifier pocketId, String scriptId,
                                              List<AdminPanelRegistry.AdminTab> tabs) {
        requirePocket(player, pocketId);
        if (scriptId.equals(NEW_SCRIPT))
            return new AdminPanelRegistry.AdminPage(pageId, "New MobForge script",
                    (pocketId == null ? "MobForge" : "Pocket " + pocketId) + " · its ID is made from the name", tabs,
                    List.of(row("Script", "New script", "Give it a name; its ID (the first line of the script) is made "
                                    + "from it and never changes. The script opens in the code editor right after.",
                            List.of(new AdminPanelRegistry.AdminField("script_name", "Name", "Ember Hall waves", "", 64, List.of())),
                            List.of(AdminPanelRegistry.AdminAction.wide("script.create", "Create script", false),
                                    AdminPanelRegistry.AdminAction.navigate("Back", backPage)))),
                    AdminPanelRegistry.PageLayout.EDITOR);
        // Python-style scripts are saved with tabs; the editor shows them as four spaces.
        String source = ekuzo.crazyworldprogression.mobforge.script.ScriptEditorText.tabsToSpaces(source(scriptId));
        String subtitle = (pocketId == null ? "MobForge" : "Pocket " + pocketId) + " · "
                + (scriptId.equals(NEW_SCRIPT) ? "new script" : scriptId + ".mfs");
        if (source.length() > MAX_SOURCE_LENGTH)
            return new AdminPanelRegistry.AdminPage(pageId, "MobForge script",
                    "Source exceeds the 65,536-character in-game limit", tabs,
                    List.of(row("Script", "Source too large", "Edit this .mfs file on the server.", List.of(),
                            List.of(AdminPanelRegistry.AdminAction.navigate("Back", backPage)))));
        List<AdminPanelRegistry.AdminAction> actions = new ArrayList<>();
        if (!scriptId.equals(NEW_SCRIPT))
            actions.add(new AdminPanelRegistry.AdminAction("script.delete", "Delete script", true));
        actions.add(AdminPanelRegistry.AdminAction.wide("script.save", "Save script", false));
        actions.add(AdminPanelRegistry.AdminAction.navigate("Back", backPage));
        List<AdminPanelRegistry.AdminEntry> rows = List.of(
                row("Script", "Source code", "Tab completes commands and their inputs; an unmatched Tab indents. "
                                + "Scripts are saved with tabs.",
                        List.of(new AdminPanelRegistry.AdminField("script_source", "Source", "", source,
                                MAX_SOURCE_LENGTH, valueLists(player.level().getServer()))), List.of()),
                row("Actions", "Save", "The server validates every command before saving. The ID in the first line "
                        + "never changes.", List.of(), actions));
        return new AdminPanelRegistry.AdminPage(pageId, scriptId.equals(NEW_SCRIPT) ? "New MobForge script"
                : "Edit MobForge script", subtitle, tabs, rows, AdminPanelRegistry.PageLayout.CODE);
    }

    static AdminPanelRegistry.ActionResult action(ServerPlayer player, String pageId, String actionId,
                                                   Map<String, String> values, String backPage,
                                                   Identifier pocketId, String scriptId) {
        requirePocket(player, pocketId);
        if (actionId.equals("script.create")) {
            String name = ekuzo.crazyworldprogression.config.Ids.requireName(values.get("script_name"));
            String id = ekuzo.crazyworldprogression.config.Ids.unique(name, existing -> MobForge.SCRIPTS.get(existing).isPresent());
            if (pocketId != null) PocketEditorService.ensureEditor(player.level().getServer(), pocketId);
            try { MobForge.SCRIPTS.saveSource(CODE.encode(new MobScript(id, List.of()))); }
            catch (IOException exception) { throw new IllegalStateException("Could not save script: " + exception.getMessage(), exception); }
            if (pocketId != null) PocketEditorService.attachScript(player.level().getServer(), pocketId, id);
            AdminNames.set(player.level().getServer(), "script", id, name);
            return AdminPanelRegistry.ActionResult.success("Created script " + name + " (" + id + ")",
                    pageId.substring(0, pageId.length() - NEW_SCRIPT.length()) + id);
        }
        if (actionId.equals("script.save")) {
            String source = values.get("script_source");
            if (source == null || source.length() > MAX_SOURCE_LENGTH)
                throw new IllegalArgumentException("Script source is missing or too large");
            MobScript script = CODE.decode(source);
            if (scriptId.equals(NEW_SCRIPT)) throw new IllegalArgumentException("Create the script with a name first");
            if (!script.id().equals(scriptId))
                throw new IllegalArgumentException("The ID in the first line never changes: keep " + scriptId);
            boolean copy = false;
            if (pocketId != null) PocketEditorService.ensureEditor(player.level().getServer(), pocketId);
            String saved = source;
            String tabbed = ekuzo.crazyworldprogression.mobforge.script.ScriptEditorText.spacesToTabs(source);
            try { if (!tabbed.equals(source)) { CODE.decode(tabbed); saved = tabbed; } }
            catch (IllegalArgumentException keepSpaces) { /* save as written */ }
            try { MobForge.SCRIPTS.saveSource(saved); }
            catch (IOException exception) { throw new IllegalStateException("Could not save script: " + exception.getMessage(), exception); }
            if (pocketId != null) PocketEditorService.attachScript(player.level().getServer(), pocketId, script.id());
            return AdminPanelRegistry.ActionResult.success((copy ? "Saved a copy as MobForge script "
                    : "Saved MobForge script ") + script.id(), backPage);
        }
        if (actionId.equals("script.delete")) {
            if (scriptId.equals(NEW_SCRIPT) || MobForge.SCRIPTS.get(scriptId).isEmpty())
                throw new IllegalArgumentException("Only a saved script can be deleted");
            MobForge.SCRIPT_EXECUTOR.cancel(scriptId);
            try { MobForge.SCRIPTS.delete(scriptId); }
            catch (IOException exception) { throw new IllegalStateException("Could not delete script: " + exception.getMessage(), exception); }
            PocketEditorService.detachScriptEverywhere(player.level().getServer(), scriptId);
            return AdminPanelRegistry.ActionResult.success("Deleted script " + scriptId, backPage);
        }
        throw new IllegalArgumentException("Unknown script action");
    }

    /**
     * IDs only the server knows, suggested while typing script inputs, as "list<TAB>id". Sounds, effects,
     * particles, items and entity types come from the client's own registries instead.
     */
    private static List<String> valueLists(MinecraftServer server) {
        List<String> values = new ArrayList<>();
        // "list<TAB>id" or, for things with a name, "list<TAB>id<US>name" (Named): the code editor shows the names.
        AdminSuggestions.mobs().forEach(entry -> values.add("template	" + entry));
        java.util.Map<String, String> mobs = new java.util.TreeMap<>();
        MobForge.mobs().all().keySet().forEach(id -> mobs.put(id.toString(), ""));
        BuiltInRegistries.ENTITY_TYPE.keySet().forEach(id -> mobs.put(id.toString(), ""));
        MobForge.TEMPLATES.all().forEach(template -> mobs.put(MobForge.id(template.id()).toString(),
                template.name() == null ? "" : template.name()));
        ekuzo.crazyworldprogression.config.Named.list(mobs).forEach(entry -> values.add("mob	" + entry));
        MobForge.abilities().all().keySet().forEach(id -> values.add("ability	" + id));
        AdminSuggestions.lootPools(server, false).forEach(entry -> values.add("loot_pool	" + entry));
        AdminSuggestions.buildings(server).forEach(entry -> values.add("building	" + entry));
        AdminSuggestions.portals(server).forEach(entry -> values.add("portal	" + entry));
        CurrencyRegistry.values().stream().filter(currency -> currency.scope() == CurrencyDefinition.CurrencyScope.PLAYER)
                .forEach(currency -> values.add("currency	" + ekuzo.crazyworldprogression.config.Named.of(
                        currency.id().toString(), currency.displayName())));
        for (AdvancementHolder advancement : server.getAdvancements().getAllAdvancements())
            if (!advancement.id().getPath().startsWith("recipes/")) values.add("advancement	" + advancement.id());
        server.reloadableRegistries().lookup().lookupOrThrow(Registries.LOOT_TABLE).listElementIds()
                .forEach(key -> values.add("loot_table	" + key.identifier()));
        return values;
    }

    /** The saved .mfs text, or a starting file for a new script. */
    private static String source(String scriptId) {
        if (scriptId.equals(NEW_SCRIPT)) return CODE.encode(new MobScript("new_script", List.of()));
        if (MobForge.SCRIPTS.get(scriptId).isEmpty()) throw new IllegalArgumentException("Unknown MobForge script: " + scriptId);
        try { return MobForge.SCRIPTS.source(scriptId); }
        catch (IOException exception) { throw new IllegalStateException("Could not read script source: " + exception.getMessage(), exception); }
    }

    private static void requirePocket(ServerPlayer player, Identifier pocketId) {
        if (pocketId != null && !PocketEditorService.exists(player.level().getServer(), pocketId)) {
            throw new IllegalArgumentException("Unknown pocket: " + pocketId);
        }
    }

    private static AdminPanelRegistry.AdminEntry row(String section, String title, String detail,
                                                      List<AdminPanelRegistry.AdminField> fields,
                                                      List<AdminPanelRegistry.AdminAction> actions) {
        return AdminPanelRegistry.AdminEntry.editor(section, title, detail, fields, actions);
    }
}
