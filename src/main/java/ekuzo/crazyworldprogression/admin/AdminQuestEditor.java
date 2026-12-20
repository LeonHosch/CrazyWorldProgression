package ekuzo.crazyworldprogression.admin;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.dialog.DialogDefinition;
import ekuzo.crazyworldprogression.dialog.DialogService;
import ekuzo.crazyworldprogression.quest.QuestDefinition;
import ekuzo.crazyworldprogression.quest.QuestFiles;
import ekuzo.crazyworldprogression.quest.QuestLog;
import ekuzo.crazyworldprogression.quest.QuestService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.DANGER;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.GOOD;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.NORMAL;
import static ekuzo.crazyworldprogression.admin.AdminPanelRegistry.Tone.WARNING;

/**
 * Quests: the list (built like Pockets: your categories as tabs at the top, a plus to create, quests of one chain
 * together in their order) and per online player their progress, with set step, start, complete, fail and reset.
 * Each quest opens in an editor with tabs: General (the quest's fields as a form), Graph (the visual node editor, drawn
 * right in the tab, with the quests it needs and the quests that follow it), Quest file (the YAML text in the code
 * editor) and Scripts (the MobForge scripts that use the quest, editable here). The panel's Save saves the open tab.
 */
final class AdminQuestEditor {
    static final String ROOT = "quests";
    static final String CATEGORY_KIND = "quest";
    private static final String PLAYER = ROOT + "/player/";
    private static final String EDIT = ROOT + "/edit/";
    private static final String NEW = ROOT + "/new";
    private static final String SCRIPT_SEGMENT = "/scripts/";
    private static final String NEW_SCRIPT = "@new";
    private static final List<String> YES_NO = List.of("No", "Yes");
    private static final List<String> SCOPES = List.of("player", "clan");
    private static final List<String> START_KINDS = List.of("none", "npc", "location", "dungeon");
    private static final int MAX_GRAPH_JSON = 262_144;
    private static final Gson GSON = new Gson();
    private static final Pattern QUEST_START = Pattern.compile("quest_start\\(\\s*[\"']([a-z0-9_.\\-]+)[\"']");

    private AdminQuestEditor() { }

    static boolean owns(String pageId) { return pageId.equals(ROOT) || pageId.startsWith(ROOT + "/"); }

    static AdminPanelRegistry.AdminPage page(ServerPlayer viewer, String pageId, List<AdminPanelRegistry.AdminTab> tabs) {
        if (pageId.equals(NEW)) return newPage(tabs);
        if (pageId.startsWith(EDIT)) {
            Route route = route(pageId);
            if (route != null && QuestFiles.exists(route.quest())) {
                if (route.script() != null) return AdminScriptEditor.page(viewer, pageId, EDIT + route.quest(), null,
                        route.script(), tabs);
                return editPage(viewer, route.quest(), tabs);
            }
        }
        if (pageId.startsWith(PLAYER)) {
            ServerPlayer player = player(viewer, pageId.substring(PLAYER.length()));
            if (player != null) return playerPage(player, tabs);
        }
        return list(viewer, tabs);
    }

    private static List<QuestDefinition> quests() {
        return QuestService.DEFINITIONS.all().stream().sorted(Comparator.comparing(QuestDefinition::id)).toList();
    }

    // ---- the list ----

    private static AdminPanelRegistry.AdminPage list(ServerPlayer viewer, List<AdminPanelRegistry.AdminTab> tabs) {
        MinecraftServer server = viewer.level().getServer();
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        rows.add(CwpAdminModule.in("Create", new AdminPanelRegistry.AdminEntry("Create quest",
                "Makes config/cwp/quests/ID.yml with one step and opens it in the editor.", GOOD,
                List.of(AdminPanelRegistry.AdminAction.navigate("Create", NEW)))));
        var problems = QuestService.DEFINITIONS.problems();
        var dialogs = DialogService.DEFINITIONS;
        rows.add(CwpAdminModule.in("Files", new AdminPanelRegistry.AdminEntry("Quest files",
                QuestService.DEFINITIONS.all().size() + " quest(s) in config/cwp/quests"
                        + (problems.isEmpty() ? "" : " · " + problems.size() + " failed: " + String.join("; ", problems)),
                problems.isEmpty() ? NORMAL : WARNING, List.of(),
                List.of(new AdminPanelRegistry.AdminAction("quest.reload", "Reload", false)), null)));
        rows.add(CwpAdminModule.in("Files", new AdminPanelRegistry.AdminEntry("Dialog files",
                dialogs.all().size() + " dialog(s) in config/cwp/dialogs"
                        + (dialogs.problems().isEmpty() ? "" : " · " + dialogs.problems().size() + " failed: "
                        + String.join("; ", dialogs.problems())),
                dialogs.problems().isEmpty() ? NORMAL : WARNING, List.of(),
                List.of(new AdminPanelRegistry.AdminAction("quest.dialogs", "Reload", false)), null)));
        rows.addAll(questCards(server));
        var players = server.getPlayerList().getPlayers();
        String playerSection = "Quest progress of players online (" + players.size() + ")";
        for (ServerPlayer player : players) {
            QuestLog log = QuestService.view(player);
            long active = log.quests().values().stream().filter(QuestLog.Entry::active).count();
            long done = log.quests().values().stream().filter(entry -> entry.completions() > 0).count();
            rows.add(CwpAdminModule.in(playerSection, new AdminPanelRegistry.AdminEntry(player.getName().getString(),
                    active + " active · " + done + " done", NORMAL, List.of(),
                    List.of(AdminPanelRegistry.AdminAction.navigate("Progress", PLAYER + player.getUUID())), null)));
        }
        return new AdminPanelRegistry.AdminPage(ROOT, "Quests", quests().size() + " quest(s) · "
                + players.size() + " player(s) online", tabs, rows, AdminPanelRegistry.PageLayout.PREVIEW_CARDS);
    }

    /**
     * One card per quest, filed under its category (the tabs at the top) and, inside it, grouped by chain in the
     * chain's order; quests without a chain come after the chains.
     */
    private static List<AdminPanelRegistry.AdminEntry> questCards(MinecraftServer server) {
        List<QuestDefinition> quests = quests();
        boolean anyCategory = !AdminCategories.categories(server, CATEGORY_KIND).isEmpty();
        // category ("" last) -> chain ("" last) -> quests by order.
        Map<String, Map<String, List<QuestDefinition>>> groups = new TreeMap<>(categoryOrder());
        for (QuestDefinition quest : quests) {
            String category = AdminCategories.get(server, CATEGORY_KIND, quest.id());
            groups.computeIfAbsent(category, ignored -> new TreeMap<>(categoryOrder()))
                    .computeIfAbsent(quest.journal().chain(), ignored -> new ArrayList<>()).add(quest);
        }
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        if (quests.isEmpty()) rows.add(CwpAdminModule.in("Quests", AdminPanelRegistry.AdminEntry.info("No quests yet",
                "Press + to make one, or add config/cwp/quests/ID.yml and Reload.")));
        groups.forEach((category, chains) -> chains.forEach((chain, members) -> {
            members.sort(Comparator.comparingInt((QuestDefinition quest) -> quest.journal().order())
                    .thenComparing(QuestDefinition::id));
            String section;
            if (anyCategory) {
                section = category.isEmpty() ? "Uncategorized" : "📁 " + category;
                if (!chain.isEmpty()) section += " › " + chain;
            } else section = chain.isEmpty() ? "Single quests" : "Quest chain › " + chain;
            for (QuestDefinition quest : members) rows.add(card(quest, chain, section));
        }));
        return rows;
    }

    /** Names alphabetically, the empty name (no category, no chain) last. */
    private static Comparator<String> categoryOrder() {
        return Comparator.comparing(String::isEmpty).thenComparing(String.CASE_INSENSITIVE_ORDER).thenComparing(Comparator.naturalOrder());
    }

    private static AdminPanelRegistry.AdminEntry card(QuestDefinition quest, String chain, String section) {
        String title = (!chain.isEmpty() && quest.journal().order() > 0 ? quest.journal().order() + ". " : "") + quest.title();
        StringBuilder detail = new StringBuilder(quest.id()).append(" · ").append(quest.steps().size()).append(" step(s)");
        if (quest.repeatable()) detail.append(" · repeatable");
        if (quest.isDaily()) detail.append(" · daily");
        if (quest.clan()) detail.append(" · clan");
        if (!quest.requires().isEmpty()) detail.append(" · after ").append(String.join(", ", quest.requires()));
        List<AdminPanelRegistry.AdminAction> actions = List.of(
                AdminPanelRegistry.AdminAction.navigate("Category", AdminCategories.PAGE + CATEGORY_KIND + "|" + quest.id() + "|" + ROOT),
                AdminPanelRegistry.AdminAction.navigate("Edit", EDIT + quest.id()),
                new AdminPanelRegistry.AdminAction("quest.delete|" + quest.id(), "Delete", true));
        return new AdminPanelRegistry.AdminEntry(title, detail.toString(), NORMAL, List.of(), actions, section,
                new AdminPanelRegistry.EntryPreview("item", quest.journal().chain().isEmpty() ? "minecraft:paper"
                        : "minecraft:writable_book", 0));
    }

    private static AdminPanelRegistry.AdminPage newPage(List<AdminPanelRegistry.AdminTab> tabs) {
        List<String> chains = new ArrayList<>(new TreeSet<>(QuestService.DEFINITIONS.all().stream()
                .map(quest -> quest.journal().chain()).filter(chain -> !chain.isBlank()).toList()));
        List<AdminPanelRegistry.AdminEntry> rows = List.of(
                AdminPanelRegistry.AdminEntry.editor("Quest", "New quest",
                        "Makes config/cwp/quests/ID.yml with one step and opens it in the editor. A chain groups the quest "
                                + "with the other quests of that chain (journal and this list).",
                        List.of(AdminPanelRegistry.AdminField.text("new_quest_id", "Quest id", "the_missing_miller", 64),
                                new AdminPanelRegistry.AdminField("new_quest_title", "Title", "The Missing Miller", "", 120, List.of()),
                                new AdminPanelRegistry.AdminField("new_quest_chain", "Chain (optional)", "Shadows over the town",
                                        "", 120, chains)),
                        List.of(AdminPanelRegistry.AdminAction.wide("quest.create", "Create quest", false),
                                AdminPanelRegistry.AdminAction.navigate("Back to quests", ROOT))));
        return new AdminPanelRegistry.AdminPage(NEW, "Create quest", "Choose an id; you can change everything else later.",
                tabs, rows, AdminPanelRegistry.PageLayout.EDITOR);
    }

    private static AdminPanelRegistry.AdminPage playerPage(ServerPlayer player, List<AdminPanelRegistry.AdminTab> tabs) {
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        String base = player.getUUID().toString();
        rows.add(CwpAdminModule.in("Player", new AdminPanelRegistry.AdminEntry(player.getName().getString(),
                "Changes apply at once and the player sees them in chat and in their tracker.", NORMAL, List.of(),
                List.of(AdminPanelRegistry.AdminAction.navigate("Back", ROOT)), null)));
        QuestLog log = QuestService.view(player);
        for (QuestDefinition quest : quests()) {
            QuestLog.Entry entry = log.entry(quest.id());
            String status;
            AdminPanelRegistry.Tone tone = NORMAL;
            if (entry == null) status = "not started";
            else if (entry.active()) {
                QuestDefinition.Step step = quest.step(entry.step());
                status = "on step " + entry.step() + (step != null && step.count() > 1 ? " (" + entry.progress() + "/" + step.count() + ")" : "");
                tone = WARNING;
            } else if (entry.status() == QuestLog.Status.FAILED) {
                status = "failed";
                tone = DANGER;
            } else {
                status = "completed";
                tone = GOOD;
            }
            if (entry != null && entry.completions() > 0) status += " · done " + entry.completions() + "×";
            String current = entry != null && entry.active() && quest.step(entry.step()) != null ? entry.step() : quest.steps().getFirst().id();
            String target = base + "|" + quest.id();
            List<AdminPanelRegistry.AdminAction> actions = new ArrayList<>();
            actions.add(new AdminPanelRegistry.AdminAction("quest.step|" + target, "Set step", false));
            if (entry == null || !entry.active()) actions.add(new AdminPanelRegistry.AdminAction("quest.start|" + target, "Start", false));
            actions.add(new AdminPanelRegistry.AdminAction("quest.complete|" + target, "Complete", false));
            if (entry != null && entry.active()) actions.add(new AdminPanelRegistry.AdminAction("quest.fail|" + target, "Fail", true));
            if (entry != null) actions.add(new AdminPanelRegistry.AdminAction("quest.reset|" + target, "Reset", true));
            rows.add(CwpAdminModule.in("Quests", new AdminPanelRegistry.AdminEntry(quest.title(), quest.id() + " · " + status, tone,
                    List.of(AdminPanelRegistry.AdminField.select("step", "Step", current, quest.stepIds())), actions, null)));
        }
        return new AdminPanelRegistry.AdminPage(PLAYER + base, "Quests of " + player.getName().getString(),
                log.quests().size() + " quest(s) in their log", tabs, rows);
    }

    static AdminPanelRegistry.ActionResult action(ServerPlayer viewer, String pageId, String actionId,
                                                   Map<String, String> values) {
        Route route = pageId.startsWith(EDIT) ? route(pageId) : null;
        if (actionId.startsWith("script.")) {
            if (route == null || route.script() == null) throw new IllegalArgumentException("Unknown script action");
            return AdminScriptEditor.action(viewer, pageId, actionId, values, EDIT + route.quest(), null, route.script());
        }
        AdminPanelRegistry.ActionResult edited = editAction(viewer, actionId, values);
        if (edited != null) return edited;
        if (actionId.equals("quest.reload")) {
            int count = QuestService.reload(viewer.level().getServer());
            return AdminPanelRegistry.ActionResult.success("Loaded " + count + " quest(s)");
        }
        if (actionId.equals("quest.dialogs")) {
            int count = DialogService.reload(viewer.level().getServer());
            return AdminPanelRegistry.ActionResult.success("Loaded " + count + " dialog(s)");
        }
        String[] parts = actionId.split("\\|");
        if (parts.length < 3) throw new IllegalArgumentException("Unknown quest action");
        ServerPlayer player = player(viewer, parts[1]);
        if (player == null) return AdminPanelRegistry.ActionResult.failure("That player is no longer online");
        String quest = parts[2];
        QuestDefinition definition = QuestService.definition(quest);
        String name = player.getName().getString();
        switch (parts[0]) {
            case "quest.step" -> {
                String step = values.getOrDefault("step", definition.steps().getFirst().id());
                QuestService.setStep(player, quest, step);
                return AdminPanelRegistry.ActionResult.success(name + " is on " + quest + "/" + step);
            }
            case "quest.start" -> {
                if (!QuestService.start(player, quest, false))
                    return AdminPanelRegistry.ActionResult.failure(name + " cannot start " + definition.title()
                            + ": " + QuestService.cannotStart(player, definition));
                return AdminPanelRegistry.ActionResult.success("Started " + definition.title() + " for " + name);
            }
            case "quest.complete" -> {
                QuestService.complete(player, quest);
                return AdminPanelRegistry.ActionResult.success("Completed " + definition.title() + " for " + name);
            }
            case "quest.fail" -> {
                QuestService.fail(player, quest);
                return AdminPanelRegistry.ActionResult.success("Failed " + definition.title() + " for " + name);
            }
            case "quest.reset" -> {
                QuestService.reset(player, quest);
                return AdminPanelRegistry.ActionResult.success("Reset " + definition.title() + " for " + name);
            }
            default -> throw new IllegalArgumentException("Unknown quest action");
        }
    }

    // ---- quest editor (General, Graph, Quest file, Scripts) ----

    /** quests/edit/ID or quests/edit/ID/scripts/SCRIPT. */
    private record Route(String quest, String script) { }

    private static Route route(String pageId) {
        String rest = pageId.substring(EDIT.length());
        int scripts = rest.indexOf(SCRIPT_SEGMENT);
        if (scripts >= 0) {
            String quest = rest.substring(0, scripts), script = rest.substring(scripts + SCRIPT_SEGMENT.length());
            if (script.endsWith("/source")) script = script.substring(0, script.length() - "/source".length());
            return QuestFiles.validId(quest) && !script.isBlank() && !script.contains("/") ? new Route(quest, script) : null;
        }
        // Older links to the separate file page open the editor.
        if (rest.endsWith("/file")) rest = rest.substring(0, rest.length() - "/file".length());
        return QuestFiles.validId(rest) ? new Route(rest, null) : null;
    }

    private static AdminPanelRegistry.AdminPage editPage(ServerPlayer viewer, String questId,
                                                         List<AdminPanelRegistry.AdminTab> tabs) {
        Map<String, Object> fields = QuestFiles.fields(questId);
        QuestDefinition quest = QuestService.DEFINITIONS.get(questId);
        List<AdminPanelRegistry.AdminEntry> rows = new ArrayList<>();
        List<String> npcs = ekuzo.crazyworldprogression.npc.Npcs.DEFINITIONS.ids();
        List<String> otherQuests = QuestService.DEFINITIONS.ids().stream().filter(id -> !id.equals(questId)).toList();
        List<String> chains = new ArrayList<>(new TreeSet<>(QuestService.DEFINITIONS.all().stream()
                .map(other -> other.journal().chain()).filter(chain -> !chain.isBlank()).toList()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Quest", "Quest",
                (quest == null ? "This file does not load right now; fix it under Quest file. " : "")
                        + "Saving here rewrites the file from its fields, so comments in it are dropped.",
                List.of(AdminPanelRegistry.AdminField.readOnly("quest_id", "Id", questId),
                        field("title", "Title", text(fields, "title"), "The Missing Miller", 120, List.of()),
                        field("description", "Description", text(fields, "description"), "What the journal says", 1000, List.of()),
                        field("chain", "Chain", text(fields, "chain"), "Shadows over the town", 120, chains),
                        field("order", "Order in chain", text(fields, "order"), "1", 6, List.of()),
                        field("giver", "Giver (journal)", text(fields, "giver"), "Gate guard at the north gate", 120, List.of()),
                        field("requires", "Requires quests (comma separated)", String.join(", ", strings(fields.get("requires"))),
                                "", 500, otherQuests)),
                List.of()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Quest", "", "",
                List.of(), List.of(AdminPanelRegistry.AdminAction.wide("quest.save|" + questId, "Save", false),
                        AdminPanelRegistry.AdminAction.navigate("Back to quests", ROOT))));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Options", "Options", "Daily: a pool name (or true), empty for none.",
                List.of(AdminPanelRegistry.AdminField.select("repeatable", "Repeatable", yesNo(fields.get("repeatable")), YES_NO),
                        AdminPanelRegistry.AdminField.select("hidden", "Hidden until started", yesNo(fields.get("hidden")), YES_NO),
                        AdminPanelRegistry.AdminField.select("scope", "Scope", SCOPES.contains(text(fields, "scope"))
                                ? text(fields, "scope") : "player", SCOPES),
                        field("daily", "Daily pool", text(fields, "daily").equals("false") ? "" : text(fields, "daily"),
                                "", 64, List.of())),
                List.of()));
        Map<String, Object> start = map(fields.get("start"));
        String kind = start.containsKey("npc") ? "npc" : start.containsKey("location") ? "location"
                : start.containsKey("dungeon") || start.containsKey("pocket") ? "dungeon" : "none";
        Map<String, Object> startLocation = map(start.get("location"));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Start", "Start",
                "Who or what starts the quest. Location: x y z radius (radius optional). A box start is kept as it is "
                        + "while the kind stays none; edit it in the file.",
                List.of(AdminPanelRegistry.AdminField.select("start_kind", "Starts by", kind, START_KINDS),
                        field("start_npc", "NPC", text(start, "npc"), "gate_guard", 64, npcs),
                        AdminPanelRegistry.AdminField.select("start_by_dialog", "Dialog starts it itself",
                                yesNo(start.get("by_dialog")), YES_NO),
                        field("start_location", "Location", location(startLocation), "10 64 20 6", 80, List.of()),
                        AdminPanelRegistry.AdminField.select("start_offer", "Ask before starting (location)",
                                yesNo(start.get("offer")), YES_NO),
                        field("start_dungeon", "Dungeon (portal or pocket)", text(start, start.containsKey("pocket") ? "pocket" : "dungeon"),
                                "miller_cave", 120, dungeons(viewer.level().getServer()))),
                List.of(new AdminPanelRegistry.AdminAction("quest.start_here|" + questId, "Use my position", false))));
        // Graph: the whole quest as JSON for the node editor, with the lists its fields suggest and the linked quests.
        Links links = links(questId, quest, fields);
        List<String> graphLists = new ArrayList<>();
        graphLists.add("@open\t" + EDIT);
        npcs.forEach(id -> graphLists.add("npcs\t" + id));
        otherQuests.forEach(id -> graphLists.add("quests\t" + id));
        dungeons(viewer.level().getServer()).forEach(id -> graphLists.add("dungeons\t" + id));
        if (CwpModule.MOBFORGE.enabled())
            ekuzo.crazyworldprogression.mobforge.MobForge.TEMPLATES.all().forEach(template -> graphLists.add("templates\t" + template.id()));
        links.before().forEach((id, why) -> graphLists.add("before\t" + id + "\t" + title(id) + "\t" + why));
        links.after().forEach((id, why) -> graphLists.add("after\t" + id + "\t" + title(id) + "\t" + why));
        String graphJson = GSON.toJson(QuestFiles.toJson(fields));
        if (graphJson.length() <= MAX_GRAPH_JSON)
            rows.add(AdminPanelRegistry.AdminEntry.editor("Graph", "Visual quest graph", "",
                    List.of(new AdminPanelRegistry.AdminField(AdminPanelRegistry.GRAPH_FIELD, "Graph", "", graphJson,
                            MAX_GRAPH_JSON, graphLists)),
                    List.of(AdminPanelRegistry.AdminAction.wide("quest.graph_save|" + questId, "Save", false))));
        else rows.add(AdminPanelRegistry.AdminEntry.editor("Graph", "Quest too large",
                "This quest is too large for the graph; edit it under Quest file.", List.of(), List.of()));
        // Quest file: the YAML text, comments included.
        String source = QuestFiles.source(questId);
        if (source.length() <= QuestFiles.MAX_SOURCE_LENGTH)
            rows.add(AdminPanelRegistry.AdminEntry.editor("Quest file", "config/cwp/quests/" + QuestFiles.file(questId).getFileName(),
                    "YAML of the quest. Ctrl+P inserts your position. The server loads the quest from the text before saving; "
                            + "a broken quest is not saved.",
                    List.of(new AdminPanelRegistry.AdminField("yaml_source", "Source", "", source,
                            QuestFiles.MAX_SOURCE_LENGTH, List.of())),
                    List.of(AdminPanelRegistry.AdminAction.wide("quest.file_save|" + questId, "Save", false))));
        else rows.add(AdminPanelRegistry.AdminEntry.editor("Quest file", "File too large",
                "Edit this quest file on the server.", List.of(), List.of()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Scripts", "New script",
                "Write a MobForge script for this quest. Scripts show here when they name the quest (such as "
                        + "quest_progress(\"" + questId + "\", ...)) or when a dialog of the quest runs them.",
                List.of(), List.of(AdminPanelRegistry.AdminAction.navigate("New script", EDIT + questId + SCRIPT_SEGMENT + NEW_SCRIPT))));
        Map<String, String> scripts = linkedScripts(questId);
        if (scripts.isEmpty()) rows.add(AdminPanelRegistry.AdminEntry.editor("Scripts", "No scripts yet",
                "No script or dialog names this quest.", List.of(), List.of()));
        scripts.forEach((script, why) -> rows.add(AdminPanelRegistry.AdminEntry.editor("Scripts", script + ".mfs", why,
                List.of(), List.of(AdminPanelRegistry.AdminAction.navigate("Edit", EDIT + questId + SCRIPT_SEGMENT + script)))));
        List<String> dialogs = linkedDialogs(questId);
        if (!dialogs.isEmpty()) rows.add(AdminPanelRegistry.AdminEntry.editor("Scripts", "Dialogs",
                "Dialogs that use this quest (config/cwp/dialogs, editable in the NPC editor): " + String.join(", ", dialogs),
                List.of(), List.of()));
        rows.add(AdminPanelRegistry.AdminEntry.editor("Actions", "Delete quest", "Deletes the quest file. Players keep their log entries.",
                List.of(), List.of(new AdminPanelRegistry.AdminAction("quest.delete|" + questId, "Delete quest", true))));
        int steps = quest == null ? 0 : quest.steps().size();
        return new AdminPanelRegistry.AdminPage(EDIT + questId, "Edit quest",
                (quest == null ? questId : quest.title()) + " · " + steps + " step(s)", tabs, rows,
                AdminPanelRegistry.PageLayout.EDITOR).withEditorTabs(
                AdminPanelRegistry.tab("general", "General", AdminPanelRegistry.card("Quest", 0, 0, 3, 15),
                        AdminPanelRegistry.card("Options", 3, 0, 3, 7), AdminPanelRegistry.card("Start", 3, 7, 3, 13),
                        AdminPanelRegistry.card("Danger zone", 0, 15, 3, 5)),
                AdminPanelRegistry.EditorTab.graph("graph", "Graph", "Graph"),
                AdminPanelRegistry.EditorTab.code("file", "Quest file", "Quest file"),
                AdminPanelRegistry.tab("scripts", "Scripts (" + scripts.size() + ")", AdminPanelRegistry.card("Scripts", 0, 0, 6, 20)));
    }

    /** Quests needed before this one and quests following it, each with why. */
    private record Links(Map<String, String> before, Map<String, String> after) { }

    private static Links links(String questId, QuestDefinition quest, Map<String, Object> fields) {
        Map<String, String> before = new LinkedHashMap<>();
        for (String id : strings(fields.get("requires"))) before.put(id.trim(), "must be done first");
        Map<String, String> after = new LinkedHashMap<>();
        for (QuestDefinition other : quests())
            if (!other.id().equals(questId) && other.requires().contains(questId)) after.put(other.id(), "needs this quest");
        // Dialogs and scripts of this quest that start another quest.
        String quoted = "\"" + questId + "\"";
        for (DialogDefinition dialog : DialogService.DEFINITIONS.all()) {
            if (!mentions(dialog, quoted)) continue;
            for (String source : sources(dialog)) startedQuests(source, questId, "started by the dialog " + dialog.id(), after);
        }
        if (CwpModule.MOBFORGE.enabled())
            for (String script : linkedScripts(questId).keySet()) {
                try {
                    startedQuests(ekuzo.crazyworldprogression.mobforge.MobForge.SCRIPTS.source(script), questId,
                            "started by the script " + script, after);
                } catch (java.io.IOException ignored) { }
            }
        // A quest that is needed and follows at once (a loop) shows only as needed.
        after.keySet().removeAll(before.keySet());
        return new Links(before, after);
    }

    private static void startedQuests(String source, String questId, String why, Map<String, String> into) {
        Matcher matcher = QUEST_START.matcher(source);
        while (matcher.find()) {
            String started = matcher.group(1);
            if (!started.equals(questId) && QuestService.DEFINITIONS.get(started) != null) into.putIfAbsent(started, why);
        }
    }

    private static List<String> sources(DialogDefinition dialog) {
        List<String> sources = new ArrayList<>();
        for (DialogDefinition.Entry entry : dialog.entries()) add(sources, entry.condition());
        for (DialogDefinition.Node node : dialog.nodes().values())
            for (DialogDefinition.Option option : node.options()) {
                add(sources, option.condition());
                add(sources, option.action());
            }
        return sources;
    }

    private static void add(List<String> sources, DialogDefinition.Code code) {
        if (code != null && code.source() != null) sources.add(code.source());
    }

    private static String title(String questId) {
        QuestDefinition quest = QuestService.DEFINITIONS.get(questId);
        return quest == null ? "(missing quest)" : quest.title();
    }

    private static List<String> dungeons(MinecraftServer server) {
        TreeSet<String> dungeons = new TreeSet<>();
        if (CwpModule.PORTALS.enabled())
            ekuzo.crazyworldprogression.portals.PortalService.portals(server).forEach(portal -> {
                dungeons.add(portal.id().toString());
                dungeons.add(portal.id().getPath());
            });
        return List.copyOf(dungeons);
    }

    /** Editor actions (create, the three saves, start here, delete), or null for the other quest actions. */
    private static AdminPanelRegistry.ActionResult editAction(ServerPlayer viewer, String actionId, Map<String, String> values) {
        var server = viewer.level().getServer();
        if (actionId.equals("quest.create")) {
            String id = values.getOrDefault("new_quest_id", "").trim().toLowerCase(Locale.ROOT).replace(' ', '_');
            if (!QuestFiles.validId(id)) throw new IllegalArgumentException("Use lowercase letters, digits, _ - and . for the id");
            if (QuestFiles.exists(id)) throw new IllegalArgumentException("A quest " + id + " already exists");
            Map<String, Object> fields = QuestFiles.load(QuestFiles.starter(id));
            String title = values.getOrDefault("new_quest_title", "").trim();
            if (!title.isEmpty()) fields.put("title", title);
            String chain = values.getOrDefault("new_quest_chain", "").trim();
            if (!chain.isEmpty()) {
                fields.put("chain", chain);
                int last = QuestService.DEFINITIONS.all().stream().filter(quest -> quest.journal().chain().equals(chain))
                        .mapToInt(quest -> quest.journal().order()).max().orElse(0);
                fields.put("order", last + 1);
            }
            QuestFiles.save(server, id, fields);
            return AdminPanelRegistry.ActionResult.success("Created quest " + id, EDIT + id);
        }
        int bar = actionId.indexOf('|');
        if (bar < 0) return null;
        String kind = actionId.substring(0, bar), questId = actionId.substring(bar + 1);
        if (!List.of("quest.save", "quest.file_save", "quest.graph_save", "quest.start_here", "quest.delete").contains(kind)) return null;
        if (!QuestFiles.validId(questId) || !QuestFiles.exists(questId)) throw new IllegalArgumentException("Unknown quest: " + questId);
        switch (kind) {
            case "quest.file_save" -> {
                QuestDefinition saved = QuestFiles.save(server, questId, values.get("yaml_source"));
                return AdminPanelRegistry.ActionResult.success("Saved " + saved.title());
            }
            case "quest.graph_save" -> {
                String json = values.get(AdminPanelRegistry.GRAPH_FIELD);
                if (json == null || json.length() > MAX_GRAPH_JSON) throw new IllegalArgumentException("The graph is missing or too large");
                if (!(QuestFiles.fromJson(JsonParser.parseString(json)) instanceof Map<?, ?> raw))
                    throw new IllegalArgumentException("The quest must be a map of fields");
                Map<String, Object> fields = new LinkedHashMap<>();
                raw.forEach((key, value) -> fields.put(String.valueOf(key), value));
                QuestDefinition saved = QuestFiles.save(server, questId, fields);
                return AdminPanelRegistry.ActionResult.success("Saved " + saved.title() + " (" + saved.steps().size() + " steps)");
            }
            case "quest.delete" -> {
                QuestFiles.delete(server, questId);
                AdminCategories.set(server, CATEGORY_KIND, questId, "");
                return AdminPanelRegistry.ActionResult.success("Deleted quest " + questId, ROOT);
            }
            case "quest.start_here" -> {
                Map<String, Object> fields = formFields(questId, values);
                Map<String, Object> start = new LinkedHashMap<>();
                Map<String, Object> location = new LinkedHashMap<>();
                location.put("x", viewer.blockPosition().getX());
                location.put("y", viewer.blockPosition().getY());
                location.put("z", viewer.blockPosition().getZ());
                String dimension = viewer.level().dimension().identifier().toString();
                if (!dimension.equals("minecraft:overworld")) location.put("dimension", dimension);
                location.put("radius", 5);
                start.put("location", location);
                if (values.getOrDefault("start_offer", "No").equals("Yes")) start.put("offer", true);
                fields.put("start", start);
                QuestFiles.save(server, questId, fields);
                return AdminPanelRegistry.ActionResult.success("The quest now starts where you stand");
            }
            default -> {
                QuestDefinition saved = QuestFiles.save(server, questId, formFields(questId, values));
                return AdminPanelRegistry.ActionResult.success("Saved " + saved.title());
            }
        }
    }

    /** The file's fields with the General tab's values put in (fields the form doesn't show stay as they are). */
    private static Map<String, Object> formFields(String questId, Map<String, String> values) {
        Map<String, Object> fields = QuestFiles.fields(questId);
        put(fields, "title", values.get("title"));
        put(fields, "description", values.get("description"));
        put(fields, "chain", values.get("chain"));
        String order = values.getOrDefault("order", "").trim();
        if (order.isEmpty()) fields.remove("order");
        else try { fields.put("order", Integer.parseInt(order)); }
        catch (NumberFormatException exception) { throw new IllegalArgumentException("Order must be a whole number"); }
        put(fields, "giver", values.get("giver"));
        List<String> requires = new ArrayList<>();
        for (String part : values.getOrDefault("requires", "").split(",")) if (!part.isBlank()) requires.add(part.trim());
        if (requires.isEmpty()) fields.remove("requires");
        else fields.put("requires", requires);
        flag(fields, "repeatable", values.get("repeatable"));
        flag(fields, "hidden", values.get("hidden"));
        String scope = values.getOrDefault("scope", "player");
        if (scope.equals("player")) fields.remove("scope");
        else fields.put("scope", scope);
        put(fields, "daily", values.get("daily"));
        String kind = values.getOrDefault("start_kind", "none");
        Map<String, Object> old = map(fields.get("start"));
        Map<String, Object> start = new LinkedHashMap<>();
        switch (kind) {
            case "npc" -> {
                String npc = values.getOrDefault("start_npc", "").trim();
                if (npc.isEmpty()) throw new IllegalArgumentException("Fill in the NPC that starts the quest");
                start.put("npc", npc);
                if (values.getOrDefault("start_by_dialog", "No").equals("Yes")) start.put("by_dialog", true);
            }
            case "location" -> {
                String[] parts = values.getOrDefault("start_location", "").trim().split("[\\s,]+");
                if (parts.length < 3) throw new IllegalArgumentException("Location needs x y z (and a radius)");
                Map<String, Object> location = new LinkedHashMap<>();
                try {
                    location.put("x", number(parts[0]));
                    location.put("y", number(parts[1]));
                    location.put("z", number(parts[2]));
                    Object dimension = map(old.get("location")).get("dimension");
                    if (dimension != null) location.put("dimension", dimension);
                    if (parts.length > 3) location.put("radius", number(parts[3]));
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException("Location must be numbers: x y z radius");
                }
                start.put("location", location);
                if (values.getOrDefault("start_offer", "No").equals("Yes")) start.put("offer", true);
            }
            case "dungeon" -> {
                String dungeon = values.getOrDefault("start_dungeon", "").trim();
                if (dungeon.isEmpty()) throw new IllegalArgumentException("Fill in the dungeon that starts the quest");
                start.put("dungeon", dungeon);
            }
            default -> {
                if (old.containsKey("box")) start.putAll(old);
            }
        }
        if (start.isEmpty()) fields.remove("start");
        else fields.put("start", start);
        return fields;
    }

    /**
     * Scripts that name the quest in quotes, and scripts that dialogs naming the quest run or call, with why they
     * are listed.
     */
    private static Map<String, String> linkedScripts(String questId) {
        Map<String, String> found = new java.util.TreeMap<>();
        if (!ekuzo.crazyworldprogression.config.CwpModule.MOBFORGE.enabled()) return found;
        String quoted = "\"" + questId + "\"";
        for (var script : ekuzo.crazyworldprogression.mobforge.MobForge.SCRIPTS.all()) {
            try {
                if (ekuzo.crazyworldprogression.mobforge.MobForge.SCRIPTS.source(script.id()).contains(quoted))
                    found.put(script.id(), "Names this quest");
            } catch (java.io.IOException ignored) { }
        }
        for (DialogDefinition dialog : DialogService.DEFINITIONS.all()) {
            if (!mentions(dialog, quoted)) continue;
            for (DialogDefinition.Node node : dialog.nodes().values())
                for (DialogDefinition.Option option : node.options()) {
                    String script = !option.runScript().isEmpty() ? option.runScript()
                            : option.call().contains(".") ? option.call().substring(0, option.call().indexOf('.')) : "";
                    if (!script.isEmpty() && ekuzo.crazyworldprogression.mobforge.MobForge.SCRIPTS.get(script).isPresent())
                        found.putIfAbsent(script, "Run by the dialog " + dialog.id());
                }
        }
        return found;
    }

    private static List<String> linkedDialogs(String questId) {
        String quoted = "\"" + questId + "\"";
        List<String> found = new ArrayList<>();
        for (DialogDefinition dialog : DialogService.DEFINITIONS.all()) if (mentions(dialog, quoted)) found.add(dialog.id());
        found.sort(String::compareTo);
        return found;
    }

    private static boolean mentions(DialogDefinition dialog, String quoted) {
        for (DialogDefinition.Entry entry : dialog.entries()) if (has(entry.condition(), quoted)) return true;
        for (DialogDefinition.Node node : dialog.nodes().values())
            for (DialogDefinition.Option option : node.options())
                if (has(option.condition(), quoted) || has(option.action(), quoted)) return true;
        return false;
    }

    private static boolean has(DialogDefinition.Code code, String quoted) {
        return code != null && code.source() != null && code.source().contains(quoted);
    }

    private static AdminPanelRegistry.AdminField field(String id, String label, String value, String placeholder,
                                                        int maxLength, List<String> suggestions) {
        return new AdminPanelRegistry.AdminField(id, label, placeholder, value.length() > maxLength
                ? value.substring(0, maxLength) : value, maxLength, suggestions);
    }

    private static String text(Map<String, Object> fields, String key) {
        Object value = fields.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    private static List<String> strings(Object value) {
        if (value instanceof List<?> list) return list.stream().map(String::valueOf).toList();
        return value == null || String.valueOf(value).isBlank() ? List.of() : List.of(String.valueOf(value));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        if (!(value instanceof Map<?, ?> raw)) return new LinkedHashMap<>();
        Map<String, Object> copy = new LinkedHashMap<>();
        raw.forEach((key, item) -> copy.put(String.valueOf(key), item));
        return copy;
    }

    private static String yesNo(Object value) {
        return value instanceof Boolean flag ? (flag ? "Yes" : "No")
                : String.valueOf(value).equalsIgnoreCase("true") ? "Yes" : "No";
    }

    private static String location(Map<String, Object> location) {
        if (location.isEmpty()) return "";
        StringBuilder text = new StringBuilder();
        for (String axis : List.of("x", "y", "z")) if (location.get(axis) != null) text.append(location.get(axis)).append(' ');
        if (location.get("radius") != null) text.append(location.get("radius"));
        return text.toString().trim();
    }

    private static Object number(String text) {
        double value = Double.parseDouble(text);
        return value == Math.rint(value) ? (Object) (int) value : (Object) value;
    }

    private static void put(Map<String, Object> fields, String key, String value) {
        if (value == null) return;
        if (value.isBlank()) fields.remove(key);
        else fields.put(key, value.trim());
    }

    private static void flag(Map<String, Object> fields, String key, String value) {
        if (value == null) return;
        if (value.equals("Yes")) fields.put(key, true);
        else fields.remove(key);
    }

    private static ServerPlayer player(ServerPlayer viewer, String uuid) {
        try {
            return viewer.level().getServer().getPlayerList().getPlayer(UUID.fromString(uuid));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
