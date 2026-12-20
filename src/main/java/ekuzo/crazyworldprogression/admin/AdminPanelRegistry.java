package ekuzo.crazyworldprogression.admin;

import ekuzo.crazyworldprogression.api.CwpIdentifiers;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Public, data-driven extension point for modules displayed by CWP's admin panel. */
public final class AdminPanelRegistry {
    private static final Map<Identifier, AdminModule> MODULES = new LinkedHashMap<>();

    // Prevent construction of the process-wide module registry.
    private AdminPanelRegistry() {
    }

    // Register one uniquely identified module during common mod initialization.
    public static synchronized AdminModule register(AdminModule module) {
        CwpIdentifiers.requireCustomRegistration(module.id());
        if (MODULES.putIfAbsent(module.id(), module) != null) {
            throw new IllegalArgumentException("Duplicate CWP admin module: " + module.id());
        }
        return module;
    }

    // Return registered modules in deterministic registration order.
    public static synchronized List<AdminModule> modules() {
        return List.copyOf(MODULES.values());
    }

    // Resolve an optional module selected by a client request.
    public static synchronized AdminModule module(Identifier id) {
        return MODULES.get(id);
    }

    /** One top-level mod button and its server-owned page and action providers. */
    public record AdminModule(Identifier id, String displayName, String description, String icon,
                              String defaultPage, PageProvider pages, ActionHandler actions,
                              List<AdminTab> navigation) {
        // Validate extension metadata early so a broken integration cannot break the admin screen later.
        public AdminModule {
            if (id == null || displayName == null || displayName.isBlank() || description == null
                    || icon == null || icon.isBlank() || defaultPage == null || defaultPage.isBlank()
                    || pages == null || actions == null) {
                throw new IllegalArgumentException("CWP admin module fields must be complete");
            }
            navigation = navigation == null ? List.of() : List.copyOf(navigation);
        }

        // A module without navigation entries gets one Build entry for its default page.
        public AdminModule(Identifier id, String displayName, String description, String icon,
                           String defaultPage, PageProvider pages, ActionHandler actions) {
            this(id, displayName, description, icon, defaultPage, pages, actions,
                    List.of(new AdminTab(defaultPage, displayName, BUILD)));
        }
    }

    /** Complete generic page rendered by CWP, including navigation, information, and controls. */
    public record AdminPage(String id, String title, String subtitle, List<AdminTab> tabs,
                            List<AdminEntry> entries, PageLayout layout, String autoAction,
                            List<EditorTab> editorTabs) {
        // Freeze extension-owned collections before they cross the network boundary.
        public AdminPage {
            tabs = List.copyOf(tabs);
            entries = List.copyOf(entries);
            if (layout == null) layout = PageLayout.STANDARD;
            if (autoAction == null) autoAction = "";
            editorTabs = editorTabs == null ? List.of() : List.copyOf(editorTabs);
        }

        // Pages without a hand-placed editor layout (see EditorTab).
        public AdminPage(String id, String title, String subtitle, List<AdminTab> tabs, List<AdminEntry> entries,
                         PageLayout layout, String autoAction) {
            this(id, title, subtitle, tabs, entries, layout, autoAction, List.of());
        }

        /** This page with a hand-placed editor layout: tabs whose cards sit on the editor grid. */
        public AdminPage withEditorTabs(EditorTab... editorTabs) {
            return new AdminPage(id, title, subtitle, tabs, entries, layout, autoAction, List.of(editorTabs));
        }

        // Preserve the original page constructor for existing admin-module integrations.
        public AdminPage(String id, String title, String subtitle, List<AdminTab> tabs, List<AdminEntry> entries) {
            this(id, title, subtitle, tabs, entries, PageLayout.STANDARD, "");
        }

        // Preserve layout-aware page construction for integrations that do not use automatic field actions.
        public AdminPage(String id, String title, String subtitle, List<AdminTab> tabs, List<AdminEntry> entries,
                         PageLayout layout) {
            this(id, title, subtitle, tabs, entries, layout, "");
        }
    }

    /**
     * One tab of an EDITOR page. Its cards are placed by hand on the editor grid: {@link #EDITOR_COLUMNS} equal
     * columns across the content area and {@link #EDITOR_ROWS} rows of {@link #EDITOR_ROW_UNIT} design units
     * (the whole grid fits the panel without scrolling). The label may carry a count, such as "Locations (3)".
     */
    public record EditorTab(String id, String label, List<EditorCard> cards, String view) {
        public EditorTab {
            if (id == null || id.isBlank() || label == null) throw new IllegalArgumentException("Invalid editor tab");
            cards = cards == null ? List.of() : List.copyOf(cards);
            if (view == null) view = VIEW_CARDS;
        }

        // Tabs of cards on the editor grid.
        public EditorTab(String id, String label, List<EditorCard> cards) {
            this(id, label, cards, VIEW_CARDS);
        }

        public static EditorTab of(String id, String label, EditorCard... cards) {
            return new EditorTab(id, label, List.of(cards));
        }

        /**
         * A tab that is one code editor filling the tab: the source field (script_source, or an id ending in
         * yaml_source) of the page's entries in {@code section}. The section's other actions show under the editor;
         * its Save action becomes the panel's Save while the tab is open.
         */
        public static EditorTab code(String id, String label, String section) {
            return new EditorTab(id, label, List.of(EditorCard.at(section, 0, 0, EDITOR_COLUMNS, EDITOR_ROWS)), VIEW_CODE);
        }

        /**
         * A tab that is a visual node graph filling the tab (quests): the field {@link #GRAPH_FIELD} of the entries
         * in {@code section} holds the JSON the graph edits; its suggestions carry lists as "list\tvalue".
         */
        public static EditorTab graph(String id, String label, String section) {
            return new EditorTab(id, label, List.of(EditorCard.at(section, 0, 0, EDITOR_COLUMNS, EDITOR_ROWS)), VIEW_GRAPH);
        }
    }

    /** How an editor tab shows its content: cards on the grid, one code editor, or a node graph. */
    public static final String VIEW_CARDS = "cards", VIEW_CODE = "code", VIEW_GRAPH = "graph";
    /** The field a graph tab edits. */
    public static final String GRAPH_FIELD = "graph_json";

    public static final int EDITOR_COLUMNS = 6;
    public static final int EDITOR_ROWS = 20;
    /** Height of one grid row in design units; a card's height is rowSpan rows minus the gap between cards. */
    public static final int EDITOR_ROW_UNIT = 20;

    /**
     * A card on the editor grid. It shows every entry of the page whose section equals {@code section}, top to
     * bottom; content that doesn't fit scrolls inside the card.
     */
    public record EditorCard(String section, int column, int row, int columnSpan, int rowSpan) {
        public EditorCard {
            if (section == null || column < 0 || row < 0 || columnSpan < 1 || rowSpan < 1
                    || column + columnSpan > EDITOR_COLUMNS || row + rowSpan > EDITOR_ROWS)
                throw new IllegalArgumentException("Editor card outside the grid: " + section);
        }

        public static EditorCard at(String section, int column, int row, int columnSpan, int rowSpan) {
            return new EditorCard(section, column, row, columnSpan, rowSpan);
        }
    }

    /** Shorthand for {@link EditorTab#of}. */
    public static EditorTab tab(String id, String label, EditorCard... cards) {
        return EditorTab.of(id, label, cards);
    }

    /** Shorthand for {@link EditorCard#at}: the card of {@code section} at column, row, width and height in cells. */
    public static EditorCard card(String section, int column, int row, int columnSpan, int rowSpan) {
        return EditorCard.at(section, column, row, columnSpan, rowSpan);
    }

    /** Optional layout hints interpreted by CWP without coupling extensions to client classes. */
    public enum PageLayout {
        STANDARD,
        PREVIEW_CARDS,
        EDITOR,
        CODE
    }

    /** Workspaces the panel's navigation is split into. */
    public static final String MODERATE = "moderate";
    public static final String BUILD = "build";
    public static final String LOGS = "logs";

    /**
     * One page in the panel's navigation; workspace is MODERATE, BUILD or LOGS. group is the heading the page is
     * listed under in the sidebar (blank: the module's name).
     */
    public record AdminTab(String id, String label, String workspace, String group) {
        /**
         * Labels looked up each time the panel is built, by tab ID. Kept outside the record because tabs are sent
         * to the client as JSON, which cannot carry a Supplier.
         */
        private static final Map<String, java.util.function.Supplier<String>> DYNAMIC_LABELS =
                new java.util.concurrent.ConcurrentHashMap<>();

        public AdminTab {
            if (workspace == null || workspace.isBlank()) workspace = BUILD;
            if (group == null) group = "";
        }

        // Tabs registered without a sidebar group are listed under their module's name.
        public AdminTab(String id, String label, String workspace) {
            this(id, label, workspace, "");
        }

        // Tabs registered without a workspace go to Build.
        public AdminTab(String id, String label) {
            this(id, label, BUILD, "");
        }

        /** A tab whose label is looked up each time the panel is built, for names a content mod can change. */
        public static AdminTab dynamic(String id, java.util.function.Supplier<String> label, String workspace) {
            return dynamic(id, label, workspace, "");
        }

        /** A dynamic tab listed under the given sidebar group. */
        public static AdminTab dynamic(String id, java.util.function.Supplier<String> label, String workspace,
                                       String group) {
            DYNAMIC_LABELS.put(id, label);
            return new AdminTab(id, label.get(), workspace, group);
        }

        @Override
        public String label() {
            var dynamic = DYNAMIC_LABELS.get(id);
            return dynamic == null ? label : dynamic.get();
        }
    }

    /** One status card with optional server-authoritative action buttons. */
    public record AdminEntry(String title, String detail, Tone tone, List<AdminField> fields,
                             List<AdminAction> actions, String section, EntryPreview preview) {
        // Freeze the action list supplied by an extension.
        public AdminEntry {
            fields = List.copyOf(fields);
            actions = List.copyOf(actions);
            if (section == null) section = "";
        }

        // Preserve the concise constructor used by informational and button-only rows.
        public AdminEntry(String title, String detail, Tone tone, List<AdminAction> actions) {
            this(title, detail, tone, List.of(), actions, "", null);
        }

        // Preserve the original field-bearing constructor for existing admin-module integrations.
        public AdminEntry(String title, String detail, Tone tone, List<AdminField> fields,
                          List<AdminAction> actions) {
            this(title, detail, tone, fields, actions, "", null);
        }

        // Preserve preview-card construction while allowing editors to use explicit sections.
        public AdminEntry(String title, String detail, Tone tone, List<AdminField> fields,
                          List<AdminAction> actions, EntryPreview preview) {
            this(title, detail, tone, fields, actions, "", preview);
        }

        // Create an informational entry without controls.
        public static AdminEntry info(String title, String detail) {
            return new AdminEntry(title, detail, Tone.NORMAL, List.of(), List.of(), "", null);
        }

        // Create one compact form row under an explicit reusable editor section.
        public static AdminEntry editor(String section, String title, String detail, List<AdminField> fields,
                                        List<AdminAction> actions) {
            return new AdminEntry(title, detail, Tone.NORMAL, fields, actions, section, null);
        }
    }

    /** Small server-described visual shown beside an entry, such as a portal shape and color. */
    public record EntryPreview(String kind, String shape, int colorRgb) {
        // Reject incomplete preview metadata before it reaches the client renderer.
        public EntryPreview {
            if (kind == null || kind.isBlank() || shape == null || shape.isBlank()) {
                throw new IllegalArgumentException("Invalid CWP admin entry preview");
            }
        }
    }

    /** One reusable text field whose optional suggestions are rendered and completed by CWP. */
    public record AdminField(String id, String label, String placeholder, String initialValue,
                             int maxLength, List<String> suggestions, FieldType type) {
        // Validate field identity and freeze its server-provided completion candidates.
        public AdminField {
            if (id == null || id.isBlank() || label == null || placeholder == null || initialValue == null
                    || maxLength < 1 || type == null) throw new IllegalArgumentException("Invalid CWP admin field");
            suggestions = List.copyOf(suggestions);
            if (type == FieldType.SELECT && (suggestions.isEmpty() || suggestions.stream().noneMatch(option ->
                    ekuzo.crazyworldprogression.config.Named.id(option).equals(initialValue)))) {
                throw new IllegalArgumentException("Select fields need options and an initial value from that list");
            }
        }

        // Preserve the original full text-field constructor for existing admin-module integrations.
        public AdminField(String id, String label, String placeholder, String initialValue,
                          int maxLength, List<String> suggestions) {
            this(id, label, placeholder, initialValue, maxLength, suggestions, FieldType.TEXT);
        }

        // Create an empty suggested field whose example is displayed as placeholder text.
        public AdminField(String id, String label, String placeholder, int maxLength, List<String> suggestions) {
            this(id, label, placeholder, "", maxLength, suggestions, FieldType.TEXT);
        }

        // Create an empty ordinary field without completion candidates.
        public static AdminField text(String id, String label, String placeholder, int maxLength) {
            return new AdminField(id, label, placeholder, "", maxLength, List.of(), FieldType.TEXT);
        }

        // Create a constrained dropdown whose submitted value must come from the supplied option list.
        public static AdminField select(String id, String label, String initialValue, List<String> options) {
            int maxLength = options.stream().mapToInt(String::length).max().orElse(1);
            return new AdminField(id, label, "", initialValue, maxLength, options, FieldType.SELECT);
        }

        // Create an immutable value display for identifiers and other non-editable form context.
        public static AdminField readOnly(String id, String label, String value) {
            return new AdminField(id, label, "", value, Math.max(1, value.length()), List.of(), FieldType.READ_ONLY);
        }
    }

    /** Generic input presentation understood by CWP's shared administration screen. */
    public enum FieldType {
        TEXT,
        SELECT,
        READ_ONLY
    }

    /** One action sent back to the owning module; dangerous actions require a second click. */
    public record AdminAction(String id, String label, boolean dangerous, String targetPage, boolean wide) {
        // Preserve the original server-action constructor used by existing integrations.
        public AdminAction(String id, String label, boolean dangerous) {
            this(id, label, dangerous, "", false);
        }

        // Preserve direct navigation-action construction for source-compatible integrations.
        public AdminAction(String id, String label, boolean dangerous, String targetPage) {
            this(id, label, dangerous, targetPage, false);
        }

        // Create a client navigation control that opens another server-provided page.
        public static AdminAction navigate(String label, String targetPage) {
            return new AdminAction("", label, false, targetPage, false);
        }

        // Create a full-row editor action suited to position pickers and similar primary controls.
        public static AdminAction wide(String id, String label, boolean dangerous) {
            return new AdminAction(id, label, dangerous, "", true);
        }
    }

    /** Result shown in the panel header after a module action is handled. */
    public record ActionResult(String message, boolean error, String targetPage, boolean refresh) {
        // Preserve the original result constructor for existing module integrations.
        public ActionResult(String message, boolean error) {
            this(message, error, "", true);
        }

        // Preserve redirecting result construction while defaulting to a refreshed page response.
        public ActionResult(String message, boolean error, String targetPage) {
            this(message, error, targetPage, true);
        }

        // Create a successful action result.
        public static ActionResult success(String message) {
            return new ActionResult(message, false, "", true);
        }

        // Create a successful result that continues on another server-provided page.
        public static ActionResult success(String message, String targetPage) {
            return new ActionResult(message, false, targetPage, true);
        }

        /** The page this result sends the player to while they pick something in the world (see pickInWorld). */
        public static final String IN_WORLD = "@world";

        /**
         * Closes the panel so the player can select an area in the world; once the selection is complete the panel
         * reopens on the same page.
         */
        public static ActionResult pickInWorld(String message) {
            return new ActionResult(message, false, IN_WORLD, true);
        }

        // Acknowledge a high-frequency automatic field patch without rebuilding the client's open form.
        public static ActionResult silentSuccess() {
            return new ActionResult("", false, "", false);
        }

        // Create a rejected or failed action result.
        public static ActionResult failure(String message) {
            return new ActionResult(message, true, "", true);
        }
    }

    /** Visual severity used by CWP without exposing client-only rendering classes to extensions. */
    public enum Tone {
        NORMAL,
        GOOD,
        WARNING,
        DANGER
    }

    /** Produces a fresh page from authoritative server state for one administrator. */
    @FunctionalInterface
    public interface PageProvider {
        // Build the requested page, falling back to the module default when appropriate.
        AdminPage create(ServerPlayer player, String pageId);
    }

    private static final Map<Identifier, BuilderGate> BUILDER_GATES = new LinkedHashMap<>();

    /**
     * Lets builders who aren't admins use this module's Build pages. Modules without a gate stay admin-only. The
     * gate decides per page and per action; the panel hides tabs, buttons and cards a builder may not use.
     */
    public static synchronized void registerBuilderGate(Identifier moduleId, BuilderGate gate) {
        if (moduleId == null || gate == null || BUILDER_GATES.putIfAbsent(moduleId, gate) != null)
            throw new IllegalArgumentException("Invalid or duplicate builder gate for " + moduleId);
    }

    public static synchronized BuilderGate builderGate(Identifier moduleId) {
        return BUILDER_GATES.get(moduleId);
    }

    /** What builders who aren't admins may do in one module. Every method returns null to allow, or the reason. */
    public interface BuilderGate {
        /** Whether the builder may open this page. */
        String page(ServerPlayer player, String pageId);

        /** Whether the builder may run this action on this page (values are empty when the panel only asks). */
        String action(ServerPlayer player, String pageId, String actionId, Map<String, String> values);

        /** Called before every action of anyone (admins too); the returned task runs after it, e.g. to note creators. */
        default Runnable around(ServerPlayer player, String pageId, String actionId) { return () -> { }; }
    }

    /** Executes an opaque action owned by the module that published it. */
    @FunctionalInterface
    public interface ActionHandler {
        // Validate and apply one action, then return concise operator feedback.
        ActionResult execute(ServerPlayer player, String pageId, String actionId, Map<String, String> values);
    }
}
