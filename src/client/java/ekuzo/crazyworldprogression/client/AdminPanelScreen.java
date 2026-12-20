package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.admin.AdminPanelNetworking;
import ekuzo.crazyworldprogression.admin.AdminPanelRegistry;
import ekuzo.crazyworldprogression.mobforge.script.CodeFolds;
import ekuzo.crazyworldprogression.mobforge.script.MobScriptCode;
import ekuzo.crazyworldprogression.mobforge.script.ScriptEditorText;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Util;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.components.Whence;
import net.minecraft.client.gui.screens.Screen;
import ekuzo.crazyworldprogression.mixin.client.MultiLineEditBoxAccessor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.lwjgl.glfw.GLFW;

/** Responsive generic administration screen whose content and controls are supplied by server modules. */
public final class AdminPanelScreen extends Screen {
    private static String lastModule = "";
    private static String lastPage = "";
    private static int lastScroll;
    private static final int MAX_PANEL_WIDTH = 1320;
    private static final int PANEL_MARGIN = 12;
    private static final int SIDEBAR_WIDTH = 168;
    private static final int HEADER_HEIGHT = 46;
    private static final int FOOTER_HEIGHT = 30;
    /**
     * The panel is laid out once on this fixed canvas and scaled as a whole to the window, so every element stays
     * where it is and a smaller window only makes everything (text included) smaller instead of rearranging it.
     */
    private static final int DESIGN_WIDTH = 960;
    private static final int DESIGN_HEIGHT = 540;
    private static final double MAX_PIXEL_SCALE = 6.0;
    /** Width of the list column shown left of an object's editor (list + detail). */
    private static final int NAV_ROW_HEIGHT = 14;
    private static final int SAVE_WIDTH = 74;
    private static final int DISCARD_WIDTH = 66;
    private static final int SECTION_HEADING_HEIGHT = 14;
    private static final int ROW_HEIGHT = 30;
    private static final int FIELD_ROW_HEIGHT = 62;
    private static final int PORTAL_ROW_HEIGHT = 40;
    private static final List<String> WORKSPACES = List.of("moderate", "build", "logs");
    private static final int EDITOR_FIELD_ROW_HEIGHT = 35;
    private static final int EDITOR_ACTION_ROW_HEIGHT = 26;
    private static final int EDITOR_SECTION_HEIGHT = 16;
    private static final int ROW_GAP = 5;
    private final Screen parent;
    private final Map<String, ItemStack> iconCache = new HashMap<>();
    private final Map<String, String> formValues = new HashMap<>();
    private final Map<String, String> pendingAutoValues = new HashMap<>();
    private final Map<String, EditBox> editBoxes = new HashMap<>();
    private MultiLineEditBox codeBox;
    /** Inputs panel right of the source editor; zero width when the panel is too narrow for it. */
    private int codeHintX, codeHintY, codeHintWidth, codeHintHeight;
    /** Inner padding of MultiLineEditBox (AbstractTextAreaWidget.INNER_PADDING). */
    private static final int CODE_BOX_PADDING = 4;
    /** Space between the text cursor and the faded completion preview. */
    private static final int GHOST_GAP = 3;
    /** Folded blocks of the source editor. Kept across rebuilds while the source stays the same. */
    private final CodeFolds codeFolds = new CodeFolds();
    private boolean codeFoldUpdating;
    private int codeGutterX;
    private static final MobScriptCode CODE_CHECK = new MobScriptCode();
    /** Editor text, folds and cursor at one moment, for Ctrl+Z. */
    private record CodeSnapshot(CodeFolds.State folds, int cursor) { }
    private final List<CodeSnapshot> codeUndo = new ArrayList<>(), codeRedo = new ArrayList<>();
    private CodeSnapshot codeLastState;
    private long codeLastEditAt, codeChordUntil;
    private boolean codeBreakUndo, codeSwallowChar;
    private String codeSourceId = "script_source";
    /** The code editor's field on pages that edit a YAML file (quests) instead of a MobForge script. */
    private static final String YAML_SOURCE = "yaml_source";

    /** Whether the open code editor holds YAML: no script completion, checked as YAML, colored as YAML. */
    private boolean yamlCode() { return codeSourceId != null && codeSourceId.endsWith(YAML_SOURCE); }

    /** Whether a field is a code editor's source: a MobForge script, or YAML (an id ending in yaml_source). */
    private static boolean isSourceField(AdminPanelRegistry.AdminField field) {
        return field.id().equals("script_source") || field.id().endsWith(YAML_SOURCE);
    }
    private String codeLayoutValue;
    private List<List<ScriptEditorText.Span>> codeSpans = List.of();
    private int[] codeGuides = new int[0];
    private String codeProblemSource;
    private ScriptEditorText.Problem codeProblem;
    private EditBox codeFindBox;
    /** 0 closed, 1 find, 2 go to line. */
    private int codeFindMode;
    private String codeFindText = "";
    /** Values the server sent for script inputs (templates, loot pools, ...), by list name. */
    private final Map<String, List<String>> codeValues = new HashMap<>();
    private static final Map<String, List<String>> CLIENT_VALUE_CACHE = new HashMap<>();
    private List<String> codeMatches = List.of();
    private int codeMatchIndex;
    private String codeMatchKey = "";
    private String codeDismissedKey;
    private static final int CODE_MATCH_ROWS = 8;
    private final Map<String, AdminPanelRegistry.AdminField> fieldDefinitions = new HashMap<>();
    private AdminPanelNetworking.PanelSnapshot snapshot;
    /** The page as the server sent it, before the category tab filters its cards. */
    private AdminPanelNetworking.PanelSnapshot fullSnapshot;
    /** The open category tab ("" is All) and the page it belongs to; a new page starts on All. */
    private static String categoryTab = "";
    private static String categoryTabPage = "";
    private static final String CATEGORY_PREFIX = "📁 ";
    private static final String UNCATEGORIZED = "Uncategorized";
    private static final int CATEGORY_TABS_HEIGHT = 22;
    /** Content area right of the sidebar; the whole panel is shellLeft..shellLeft + shellWidth. */
    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private int shellLeft;
    private int shellWidth;
    private int scroll;
    private String pendingDangerousAction;
    private String expandedSelect;
    private SelectAnchor selectAnchor;
    private long autoSaveAtMillis;
    private float panelRenderScale = 1.0F;
    private final Map<String, String> itemNameCache = new HashMap<>();
    private String dropdownField;
    private List<String> dropdownMatches = List.of();
    private int dropdownIndex;
    private static final int DROPDOWN_ROWS = 8;
    private static final int DROPDOWN_ROW_HEIGHT = 18;
    /** The page's single Save action, shown at the bottom right instead of inside a row. */
    private AdminPanelRegistry.AdminAction footerSave;
    private Button discardButton;
    private int navScroll, navContentHeight;
    private boolean searchOpen;
    private String searchQuery = "";
    private EditBox searchBox;
    /** Everything search can find, from the server; null until it answered. */
    private List<AdminPanelNetworking.SearchItem> searchIndex;
    private List<AdminPanelNetworking.SearchItem> searchHits = List.of();
    private int searchSelected;
    private static final int SEARCH_WIDTH = 420;
    private static final int SEARCH_ROWS = 12;
    private static final int SEARCH_ROW_HEIGHT = 16;
    private record NavRow(int y, String heading, AdminPanelNetworking.NavTab tab) { }

    // Create a panel that returns to the screen from which the command opened it.
    public AdminPanelScreen(Screen parent, AdminPanelNetworking.PanelSnapshot snapshot) {
        super(Component.literal("CWP Administration"));
        this.parent = parent;
        this.snapshot = withoutBackActions(categoryFiltered(snapshot));
        if (!tabSaves.isEmpty()) footerSave = currentTabSave();
        if (snapshot.selectedModule().equals(lastModule) && pageId(snapshot).equals(lastPage)) {
            scroll = lastScroll;
        }
        seedFormValues();
    }

    // Apply authoritative refreshed state after navigation or a completed action.
    public void updateSnapshot(AdminPanelNetworking.PanelSnapshot snapshot) {
        boolean changedPage = this.snapshot == null
                || !this.snapshot.selectedModule().equals(snapshot.selectedModule())
                || !pageId(this.snapshot).equals(pageId(snapshot));
        snapshot = withoutBackActions(categoryFiltered(snapshot));
        this.snapshot = snapshot;
        if (changedPage) graphEditor = null;
        if (!tabSaves.isEmpty()) footerSave = currentTabSave();
        Runnable pendingLeave = afterSave;
        afterSave = null;
        if (!changedPage && snapshot.error() && snapshot.page() != null && codeView()) return;
        // "Save and leave": only leave when the save worked and the save itself did not already move on.
        if (pendingLeave != null && !snapshot.error() && !changedPage) {
            formValues.clear();
            seedFormValues();
            pendingLeave.run();
            return;
        }
        boolean successfulAction = snapshot.notice() != null && !snapshot.notice().isBlank() && !snapshot.error();
        if (changedPage) {
            scroll = 0;
            formValues.clear();
            pendingAutoValues.clear();
            autoSaveAtMillis = 0L;
            expandedSelect = null;
        }
        if (changedPage) seedFormValues();
        pendingDangerousAction = null;
        if (!changedPage && snapshot.page() != null
                && snapshot.page().layout() == AdminPanelRegistry.PageLayout.EDITOR
                && !snapshot.page().autoAction().isBlank()) return;
        if (successfulAction) {
            formValues.clear();
            seedFormValues();
        }
        rebuildWidgets();
    }

    // Lay out responsive module, navigation, row-action, refresh, and close buttons.
    @Override
    protected void init() {
        updatePanelScale();
        closeDropdown();
        editBoxes.clear();
        codeBox = null;
        codeFindBox = null;
        fieldDefinitions.clear();
        selectAnchor = null;
        // Fixed geometry: the same design canvas at every window size (see updatePanelScale).
        shellWidth = DESIGN_WIDTH - PANEL_MARGIN * 2;
        panelHeight = DESIGN_HEIGHT - PANEL_MARGIN * 2;
        shellLeft = (width - shellWidth) / 2;
        top = (height - panelHeight) / 2;
        left = shellLeft + SIDEBAR_WIDTH;
        panelWidth = shellWidth - SIDEBAR_WIDTH;
        // Tabbed editors save the open tab: its Save becomes the footer's Save.
        if (!tabSaves.isEmpty()) footerSave = currentTabSave();
        if (searchOpen) {
            buildSearchWidgets();
            return;
        }
        buildSidebar();
        if (isDashboard()) buildDashboardButtons();
        else buildModuleButtons();
        int right = left + panelWidth - 6;
        Button close = AdminStyle.button("✕", AdminStyle.Kind.SECONDARY, ignored -> onClose(),
                right - 18, top + 5, 18, 18);
        close.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Close")));
        addRenderableWidget(close);
        Button refresh = AdminStyle.button("⟳", AdminStyle.Kind.SECONDARY, ignored -> {
                    flushAutoSave();
                    request(snapshot.selectedModule(), pageId(snapshot));
                }, right - 40, top + 5, 18, 18);
        refresh.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Refresh")));
        addRenderableWidget(refresh);
        if (isDashboard()) return;
        buildCategoryTabs();
        buildEditorTabs();
        // Back always sits at the top left of the page, Discard and Save always at the bottom right.
        Button back = AdminStyle.button("< Back", AdminStyle.Kind.SECONDARY, ignored -> goBack(),
                left + 8, top + 13, 46, 20);
        back.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Back (side mouse button)")));
        back.active = backTarget != null;
        addRenderableWidget(back);
        int footerY = top + panelHeight - FOOTER_HEIGHT + (FOOTER_HEIGHT - 20) / 2;
        int saveX = left + panelWidth - 8 - SAVE_WIDTH;
        // Save and Discard only on pages with something to save (not on lists or auto-saving pages).
        discardButton = null;
        if (footerSave == null || autoSaves()) return;
        Button save = AdminStyle.button("Save", AdminStyle.Kind.PRIMARY, ignored -> save(),
                saveX, footerY, SAVE_WIDTH, 20);
        save.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "Save (Ctrl+S)")));
        addRenderableWidget(save);
        Button discard = AdminStyle.button("Discard", AdminStyle.Kind.SECONDARY, ignored -> discardChanges(),
                saveX - 4 - DISCARD_WIDTH, footerY, DISCARD_WIDTH, 20);
        discard.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "Undo every change since the last save")));
        discard.active = hasUnsavedChanges();
        discardButton = discard;
        addRenderableWidget(discard);
    }

    /** Leaves for the page the Back button leads to, or closes the panel when there is none. */
    private void goBack() {
        if (backTarget == null) return;
        String target = backTarget;
        leave(() -> {
            flushAutoSave();
            request(snapshot.selectedModule(), target);
        });
    }

    /** The footer's Save button and Ctrl+S. */
    private void save() {
        if (footerSave != null) activate(footerSave);
    }

    /** Save actions of a tabbed editor by the section they were in; the open tab's one is the footer's Save. */
    private final Map<String, AdminPanelRegistry.AdminAction> tabSaves = new java.util.LinkedHashMap<>();

    private AdminPanelRegistry.AdminAction currentTabSave() {
        AdminPanelRegistry.EditorTab tab = openEditorTab();
        if (tab == null) return null;
        for (AdminPanelRegistry.EditorCard card : tab.cards()) {
            AdminPanelRegistry.AdminAction action = tabSaves.get(card.section());
            if (action != null) return action;
        }
        return null;
    }

    /** The open tab of an editor page with tabs, or null. */
    private AdminPanelRegistry.EditorTab openEditorTab() {
        if (snapshot == null || isDashboard() || snapshot.page().layout() != AdminPanelRegistry.PageLayout.EDITOR) return null;
        return currentEditorTab(editorTabs());
    }

    /** Whether an entry belongs to the open tab (always, on pages without tabs). */
    private boolean inOpenTab(AdminPanelRegistry.AdminEntry entry) {
        AdminPanelRegistry.EditorTab tab = openEditorTab();
        if (tab == null) return true;
        String section = editorSection(entry);
        return tab.cards().stream().anyMatch(card -> card.section().equals(section));
    }

    /** The source field the open code editor edits: on a CODE page, or in the open tab of a code tab. */
    private AdminPanelRegistry.AdminField codeField() {
        if (snapshot == null || isDashboard()) return null;
        AdminPanelRegistry.AdminPage page = snapshot.page();
        boolean tab = page.layout() == AdminPanelRegistry.PageLayout.EDITOR && openEditorTab() != null
                && AdminPanelRegistry.VIEW_CODE.equals(openEditorTab().view());
        if (page.layout() != AdminPanelRegistry.PageLayout.CODE && !tab) return null;
        for (AdminPanelRegistry.AdminEntry entry : page.entries()) {
            if (tab && !inOpenTab(entry)) continue;
            for (AdminPanelRegistry.AdminField field : entry.fields()) if (isSourceField(field)) return field;
        }
        return null;
    }

    /** True while a code editor fills the page or the open tab. */
    private boolean codeView() {
        return codeField() != null;
    }

    /** The field the open graph tab edits, or null. */
    private AdminPanelRegistry.AdminField graphField() {
        AdminPanelRegistry.EditorTab tab = openEditorTab();
        if (tab == null || !AdminPanelRegistry.VIEW_GRAPH.equals(tab.view())) return null;
        for (AdminPanelRegistry.AdminEntry entry : snapshot.page().entries()) {
            if (!inOpenTab(entry)) continue;
            for (AdminPanelRegistry.AdminField field : entry.fields())
                if (field.id().equals(AdminPanelRegistry.GRAPH_FIELD)) return field;
        }
        return null;
    }

    /** True while the quest graph fills the open tab. */
    private boolean graphShown() {
        return graphEditor != null && graphField() != null;
    }

    // ---- The visual graph of a graph tab (quests) ----

    private QuestGraphEditor graphEditor;
    /** The tab a page opened by a link (another quest's graph) starts on. */
    private static String pendingEditorTab = "", pendingEditorTabPage = "";

    private final QuestGraphEditor.Host graphHost = new QuestGraphEditor.Host() {
        @Override
        public <T extends net.minecraft.client.gui.components.AbstractWidget> T add(T widget) {
            return addRenderableWidget(widget);
        }

        @Override
        public void rebuild() { rebuildWidgets(); }

        @Override
        public void changed(String json) { formValues.put(AdminPanelRegistry.GRAPH_FIELD, json); }

        @Override
        public void openQuest(String questId) {
            String prefix = graphLists().getOrDefault("@open", List.of()).stream().findFirst().orElse("");
            if (prefix.isEmpty()) return;
            String target = prefix + questId;
            String tab = editorTab;
            leave(() -> {
                flushAutoSave();
                pendingEditorTabPage = target;
                pendingEditorTab = tab;
                request(snapshot.selectedModule(), target);
            });
        }

        @Override
        public boolean typing() { return getFocused() instanceof EditBox; }

        @Override
        public void unfocus() { setFocused(null); }

        @Override
        public net.minecraft.client.gui.Font font() { return font; }
    };

    /** The graph field's suggestions as lists: "list\tvalue" entries by list name. */
    private Map<String, List<String>> graphLists() {
        Map<String, List<String>> lists = new java.util.LinkedHashMap<>();
        AdminPanelRegistry.AdminField field = graphField();
        if (field == null) return lists;
        for (String entry : field.suggestions()) {
            int tab = entry.indexOf('\t');
            if (tab > 0) lists.computeIfAbsent(entry.substring(0, tab), ignored -> new ArrayList<>()).add(entry.substring(tab + 1));
        }
        return lists;
    }

    private static List<QuestGraphEditor.Link> graphLinks(List<String> values) {
        List<QuestGraphEditor.Link> links = new ArrayList<>();
        for (String value : values) {
            String[] parts = value.split("\t", 3);
            links.add(new QuestGraphEditor.Link(parts[0], parts.length > 1 ? parts[1] : "", parts.length > 2 ? parts[2] : ""));
        }
        return links;
    }

    private void buildGraphWidgets() {
        AdminPanelRegistry.AdminField field = graphField();
        String value = formValues.getOrDefault(field.id(), field.initialValue());
        if (graphEditor == null || !graphEditor.questId().equals(snapshot.page().id())) {
            Map<String, List<String>> lists = graphLists();
            graphEditor = new QuestGraphEditor(graphHost, snapshot.page().id(), value, lists,
                    graphLinks(lists.getOrDefault("before", List.of())), graphLinks(lists.getOrDefault("after", List.of())));
        } else if (!value.equals(graphEditor.json())) graphEditor.load(value);
        int y = contentTop() + 4;
        graphEditor.init(left + 10, y, panelWidth - 20, top + panelHeight - FOOTER_HEIGHT - 6 - y);
    }

    /** Puts every field back to the value the page was opened with. */
    private void discardChanges() {
        formValues.clear();
        pendingAutoValues.clear();
        autoSaveAtMillis = 0L;
        expandedSelect = null;
        codeFolds.reset("");
        seedFormValues();
        rebuildWidgets();
    }

    private boolean autoSaves() {
        return !isDashboard() && snapshot.page().autoAction().contains("autosave");
    }

    /** Runs after the next successful snapshot once "Save and leave" was chosen. */
    private Runnable afterSave;

    /**
     * True when a field differs from what the page was opened with. Pages whose autoAction persists every
     * edit right away (named …autosave) never count as unsaved.
     */
    private boolean hasUnsavedChanges() {
        if (isDashboard() || snapshot.page().autoAction().contains("autosave")) return false;
        for (AdminPanelRegistry.AdminEntry entry : snapshot.page().entries())
            for (AdminPanelRegistry.AdminField field : entry.fields()) {
                if (field.type() == AdminPanelRegistry.FieldType.READ_ONLY) continue;
                String value = formValues.get(field.id());
                if (value != null && !value.equals(field.initialValue())) return true;
            }
        return false;
    }

    /** The page's own Save button, shown in the footer, used for "Save and leave" and Ctrl+S. */
    private AdminPanelRegistry.AdminAction saveAction() {
        return footerSave;
    }

    private static boolean isSaveAction(AdminPanelRegistry.AdminAction action) {
        return (action.label().equals("Save") || action.label().startsWith("Save ")) && !action.dangerous()
                && (action.targetPage() == null || action.targetPage().isBlank());
    }

    /** Leaving the page: asks first when there are unsaved changes. */
    private void leave(Runnable go) {
        if (!hasUnsavedChanges()) {
            go.run();
            return;
        }
        AdminPanelRegistry.AdminAction save = saveAction();
        minecraft.gui.setScreen(new UnsavedChangesScreen(this, save == null ? null : () -> {
            afterSave = go;
            activate(save);
        }, go));
    }

    /** Where the page's Back button leads, shown in the header instead of in the page's rows. */
    private String backTarget;

    /**
     * Takes every "Back" navigation button out of the page's rows; the first one becomes the header's Back
     * button. Rows that only held a Back button disappear.
     */
    private AdminPanelNetworking.PanelSnapshot withoutBackActions(AdminPanelNetworking.PanelSnapshot value) {
        backTarget = null;
        footerSave = null;
        if (value == null || value.page() == null) return value;
        AdminPanelRegistry.AdminPage page = value.page();
        // A single Save button of the page moves into the footer; pages with several keep them in their rows.
        long saves = page.entries().stream().flatMap(entry -> entry.actions().stream())
                .filter(AdminPanelScreen::isSaveAction).count();
        // Editors with several tabs that each save their own content (a form, a graph, a file): every Save leaves its
        // row, and the open tab's one becomes the footer's Save.
        tabSaves.clear();
        boolean saveByTab = saves > 1 && page.layout() == AdminPanelRegistry.PageLayout.EDITOR && !page.editorTabs().isEmpty();
        List<AdminPanelRegistry.AdminEntry> entries = new ArrayList<>();
        List<AdminPanelRegistry.AdminEntry> danger = new ArrayList<>();
        for (AdminPanelRegistry.AdminEntry entry : page.entries()) {
            List<AdminPanelRegistry.AdminAction> actions = new ArrayList<>();
            boolean changed = false;
            for (AdminPanelRegistry.AdminAction action : entry.actions()) {
                String label = action.label();
                boolean back = (label.equals("Back") || label.startsWith("Back to ") || label.equals("Cancel"))
                        && action.targetPage() != null && !action.targetPage().isBlank();
                if (saves == 1 && isSaveAction(action)) {
                    footerSave = action;
                    changed = true;
                    continue;
                }
                if (saveByTab && isSaveAction(action)) {
                    tabSaves.putIfAbsent(entry.section().isBlank() ? editorSection(entry) : entry.section(), action);
                    changed = true;
                    continue;
                }
                if (!back) { actions.add(action); continue; }
                changed = true;
                if (backTarget == null) backTarget = action.targetPage();
            }
            if (changed && actions.isEmpty() && entry.fields().isEmpty()) continue;
            AdminPanelRegistry.AdminEntry kept = changed ? new AdminPanelRegistry.AdminEntry(entry.title(),
                    entry.detail(), entry.tone(), entry.fields(), actions, entry.section(), entry.preview()) : entry;
            // Editors: page actions ("Actions" rows) that only hold dangerous buttons go to a "Danger zone" box at
            // the very end. Remove buttons of list rows (a cost, an ingredient) stay with their row.
            String section = kept.section().isBlank() ? editorSection(kept) : kept.section();
            if (page.layout() == AdminPanelRegistry.PageLayout.EDITOR && kept.fields().isEmpty()
                    && (section.equals("Actions") || section.equals("Danger zone"))
                    && !kept.actions().isEmpty() && kept.actions().stream().allMatch(AdminPanelRegistry.AdminAction::dangerous)) {
                danger.add(new AdminPanelRegistry.AdminEntry(editorRowName(kept.title()), kept.detail(), kept.tone(),
                        kept.fields(), kept.actions(), "Danger zone", kept.preview()));
                continue;
            }
            entries.add(kept);
        }
        entries.addAll(danger);
        return new AdminPanelNetworking.PanelSnapshot(value.modules(), value.selectedModule(),
                new AdminPanelRegistry.AdminPage(page.id(), page.title(), page.subtitle(), page.tabs(), entries,
                        page.layout(), page.autoAction(), page.editorTabs()), value.notice(), value.error(), value.navigation());
    }

    /** Moderate / Build / Logs switch and the pages of the current workspace, from every module. */
    private void buildSidebar() {
        List<AdminPanelNetworking.NavTab> navigation = snapshot.navigation();
        if (navigation == null || navigation.isEmpty()) return;
        String workspace = currentWorkspace();
        int x = shellLeft + 8;
        int inner = SIDEBAR_WIDTH - 16;
        int buttonWidth = (inner - 4) / 3;
        // Moderate / Build / Logs side by side; a workspace without pages leaves its slot empty.
        for (int index = 0; index < WORKSPACES.size(); index++) {
            String option = WORKSPACES.get(index);
            AdminPanelNetworking.NavTab first = navigation.stream().filter(tab -> tab.workspace().equals(option))
                    .findFirst().orElse(null);
            if (first == null) continue;
            Button button = AdminStyle.button(workspaceName(option), option.equals(workspace)
                    ? AdminStyle.Kind.WORKSPACE_SELECTED : AdminStyle.Kind.WORKSPACE, ignored -> leave(() -> {
                flushAutoSave();
                navScroll = 0;
                request(first.moduleId(), first.pageId());
            }), x + index * (buttonWidth + 2), top + 8, buttonWidth, 20);
            button.active = !option.equals(workspace);
            addRenderableWidget(button);
        }
        Button search = AdminStyle.button("Search…   Ctrl+F", AdminStyle.Kind.SEARCH, ignored -> openSearch(),
                x, top + 32, inner, 16);
        search.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(
                "Find any page, mob, kit, portal, loot pool, ...")));
        addRenderableWidget(search);
    }

    private int navTop() {
        return top + 56;
    }

    private int navBottom() {
        return top + panelHeight - 6;
    }

    /** The current workspace's pages under their group headings, in registration order. */
    private List<NavRow> navRows() {
        List<NavRow> rows = new ArrayList<>();
        List<AdminPanelNetworking.NavTab> navigation = snapshot.navigation();
        if (navigation == null || navigation.isEmpty()) return rows;
        String workspace = currentWorkspace();
        Map<String, List<AdminPanelNetworking.NavTab>> groups = new java.util.LinkedHashMap<>();
        for (AdminPanelNetworking.NavTab tab : navigation)
            if (tab.workspace().equals(workspace))
                groups.computeIfAbsent(tab.group().isBlank() ? "Other" : tab.group(), ignored -> new ArrayList<>()).add(tab);
        int y = navTop() - navScroll;
        for (Map.Entry<String, List<AdminPanelNetworking.NavTab>> group : groups.entrySet()) {
            rows.add(new NavRow(y, group.getKey().toUpperCase(java.util.Locale.ROOT), null));
            y += NAV_ROW_HEIGHT;
            for (AdminPanelNetworking.NavTab tab : group.getValue()) {
                rows.add(new NavRow(y, null, tab));
                y += NAV_ROW_HEIGHT;
            }
            y += 4;
        }
        navContentHeight = y + navScroll - navTop();
        return rows;
    }

    private void renderSidebar(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int x = shellLeft + 8, right = shellLeft + SIDEBAR_WIDTH - 8;
        AdminPanelNetworking.NavTab selected = selectedTab();
        for (NavRow row : navRows()) {
            if (row.y() < navTop() || row.y() + NAV_ROW_HEIGHT > navBottom()) continue;
            if (row.tab() == null) {
                graphics.text(font, Component.literal(row.heading()), x + 2, row.y() + 4, 0xFF9CA3AF, false);
                continue;
            }
            boolean isSelected = selected != null && row.tab().moduleId().equals(selected.moduleId())
                    && row.tab().pageId().equals(selected.pageId());
            boolean hover = mouseX >= x && mouseX < right && mouseY >= row.y() && mouseY < row.y() + NAV_ROW_HEIGHT;
            if (isSelected) {
                graphics.fill(x, row.y(), right, row.y() + NAV_ROW_HEIGHT, 0xFF2A2442);
                graphics.fill(x, row.y(), x + 2, row.y() + NAV_ROW_HEIGHT, 0xFFB79CFF);
            } else if (hover) {
                graphics.fill(x, row.y(), right, row.y() + NAV_ROW_HEIGHT, 0xFF1A1E26);
            }
            graphics.text(font, Component.literal(trim(row.tab().label(), right - x - 12)), x + 8, row.y() + 3,
                    isSelected ? 0xFFFFFFFF : 0xFFD6D9DF, false);
        }
        if (navContentHeight > navBottom() - navTop()) {
            if (navScroll > 0) graphics.text(font, Component.literal("▲"), right - 6, navTop() - 9, 0xFF7D8590, false);
            if (navScroll < navContentHeight - (navBottom() - navTop()))
                graphics.text(font, Component.literal("▼"), right - 6, navBottom() - 1, 0xFF7D8590, false);
        }
    }

    /** Opens the sidebar page under the mouse; true when the click was on one. */
    private boolean clickSidebar(double mouseX, double mouseY) {
        int x = shellLeft + 8, right = shellLeft + SIDEBAR_WIDTH - 8;
        if (mouseX < x || mouseX >= right || mouseY < navTop() || mouseY >= navBottom()) return false;
        for (NavRow row : navRows()) {
            if (row.tab() == null || mouseY < row.y() || mouseY >= row.y() + NAV_ROW_HEIGHT) continue;
            AdminPanelNetworking.NavTab tab = row.tab();
            leave(() -> {
                flushAutoSave();
                request(tab.moduleId(), tab.pageId());
            });
            return true;
        }
        return false;
    }

    // ---- Search (Ctrl+F) ----

    private void openSearch() {
        if (isDashboard() && (snapshot.navigation() == null || snapshot.navigation().isEmpty())) return;
        closeDropdown();
        expandedSelect = null;
        searchOpen = true;
        searchQuery = "";
        searchSelected = 0;
        ekuzo.crazyworldprogression.client.CwpClientPayloads.send(new AdminPanelNetworking.RequestSearchPayload(""));
        rebuildWidgets();
    }

    private void closeSearch() {
        searchOpen = false;
        searchBox = null;
        rebuildWidgets();
    }

    /** Called when the server sent everything search can find. */
    public void searchIndexReceived(List<AdminPanelNetworking.SearchItem> items) {
        searchIndex = items;
        if (searchOpen) updateSearchHits();
    }

    private int searchLeft() {
        return shellLeft + (shellWidth - SEARCH_WIDTH) / 2;
    }

    private int searchTop() {
        return top + 48;
    }

    private int searchRowsTop() {
        return searchTop() + 36;
    }

    private void buildSearchWidgets() {
        searchBox = new AdminStyle.FlatEditBox(font, searchLeft() + 8, searchTop() + 8, SEARCH_WIDTH - 16, 20,
                Component.literal("Search"));
        searchBox.setMaxLength(80);
        searchBox.setHint(Component.literal("Pages, mobs, kits, portals, loot pools…"));
        searchBox.setValue(searchQuery);
        searchBox.setResponder(value -> {
            searchQuery = value;
            searchSelected = 0;
            updateSearchHits();
        });
        addRenderableWidget(searchBox);
        setFocused(searchBox);
        updateSearchHits();
    }

    private void updateSearchHits() {
        List<AdminPanelNetworking.SearchItem> source = new ArrayList<>();
        if (searchIndex != null) source.addAll(searchIndex);
        else if (snapshot.navigation() != null)
            for (AdminPanelNetworking.NavTab tab : snapshot.navigation())
                source.add(new AdminPanelNetworking.SearchItem(tab.moduleId(), tab.pageId(), tab.label(),
                        workspaceName(tab.workspace()) + " › " + tab.group(), "Page"));
        String query = searchQuery.trim().toLowerCase(java.util.Locale.ROOT);
        List<AdminPanelNetworking.SearchItem> hits = new ArrayList<>();
        if (query.isEmpty()) {
            for (AdminPanelNetworking.SearchItem item : source) if (item.kind().equals("Page")) hits.add(item);
        } else {
            String[] words = query.split("\\s+");
            for (AdminPanelNetworking.SearchItem item : source) {
                String text = (item.title() + " " + item.detail() + " " + item.kind()).toLowerCase(java.util.Locale.ROOT);
                boolean all = true;
                for (String word : words) if (!text.contains(word)) { all = false; break; }
                if (all) hits.add(item);
            }
            hits.sort(java.util.Comparator
                    .comparingInt((AdminPanelNetworking.SearchItem item) ->
                            item.title().toLowerCase(java.util.Locale.ROOT).startsWith(query) ? 0
                                    : item.title().toLowerCase(java.util.Locale.ROOT).contains(query) ? 1 : 2)
                    .thenComparingInt(item -> item.title().length()));
        }
        searchHits = hits.size() > SEARCH_ROWS ? List.copyOf(hits.subList(0, SEARCH_ROWS)) : List.copyOf(hits);
        searchSelected = Math.max(0, Math.min(searchSelected, searchHits.size() - 1));
    }

    private void openSearchHit(int index) {
        if (index < 0 || index >= searchHits.size()) return;
        AdminPanelNetworking.SearchItem item = searchHits.get(index);
        closeSearch();
        leave(() -> {
            flushAutoSave();
            request(item.moduleId(), item.pageId());
        });
    }

    private void renderSearch(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.fill(0, 0, width, height, 0xA0000000);
        int x = searchLeft(), y = searchTop();
        int rows = Math.max(1, searchHits.size());
        int bottom = searchRowsTop() + rows * SEARCH_ROW_HEIGHT + 20;
        graphics.fill(x - 1, y - 1, x + SEARCH_WIDTH + 1, bottom + 1, 0xFF7C5CDA);
        graphics.fill(x, y, x + SEARCH_WIDTH, bottom, 0xFF12151B);
        if (searchHits.isEmpty()) {
            graphics.text(font, Component.literal(searchIndex == null ? "Loading…" : "Nothing found"), x + 10,
                    searchRowsTop() + 4, 0xFF8E96A3, false);
        }
        for (int index = 0; index < searchHits.size(); index++) {
            AdminPanelNetworking.SearchItem item = searchHits.get(index);
            int rowY = searchRowsTop() + index * SEARCH_ROW_HEIGHT;
            boolean hover = mouseX >= x && mouseX < x + SEARCH_WIDTH && mouseY >= rowY && mouseY < rowY + SEARCH_ROW_HEIGHT;
            if (index == searchSelected || hover)
                graphics.fill(x + 1, rowY, x + SEARCH_WIDTH - 1, rowY + SEARCH_ROW_HEIGHT,
                        index == searchSelected ? 0xFF2A2442 : 0xFF1A1E26);
            String kind = trim(item.kind(), 90);
            int kindX = x + SEARCH_WIDTH - 10 - font.width(kind);
            String title = trim(item.title(), (kindX - x - 20) / 2);
            graphics.text(font, Component.literal(title), x + 10, rowY + 4, 0xFFF2F2F5, false);
            int detailX = x + 10 + font.width(title) + 8;
            graphics.text(font, Component.literal(trim(item.detail(), kindX - 8 - detailX)), detailX, rowY + 4,
                    0xFF8E96A3, false);
            graphics.text(font, Component.literal(kind), kindX, rowY + 4, 0xFFB79CFF, false);
        }
        graphics.text(font, Component.literal("↑↓ choose · Enter open · Esc close"
                        + (searchIndex == null ? " · loading objects…" : "")), x + 10, bottom - 13, 0xFF7D8590, false);
    }

    /** Clicks while the search is open: a hit opens it, a click outside closes the search. */
    private boolean clickSearch(double mouseX, double mouseY) {
        int x = searchLeft();
        int bottom = searchRowsTop() + Math.max(1, searchHits.size()) * SEARCH_ROW_HEIGHT + 20;
        if (mouseX < x || mouseX >= x + SEARCH_WIDTH || mouseY < searchTop() || mouseY >= bottom) {
            closeSearch();
            return true;
        }
        if (mouseY >= searchRowsTop()) {
            int index = (int) ((mouseY - searchRowsTop()) / SEARCH_ROW_HEIGHT);
            if (index < searchHits.size()) openSearchHit(index);
            return true;
        }
        return false;
    }

    private static String workspaceName(String workspace) {
        return switch (workspace) {
            case "moderate" -> "Moderate";
            case "logs" -> "Logs";
            default -> "Build";
        };
    }

    /** The sidebar entry of the open page: same module, and the longest page ID the open page starts with. */
    private AdminPanelNetworking.NavTab selectedTab() {
        if (snapshot.navigation() == null || isDashboard()) return null;
        String page = snapshot.page().id();
        AdminPanelNetworking.NavTab best = null;
        for (AdminPanelNetworking.NavTab tab : snapshot.navigation()) {
            if (!tab.moduleId().equals(snapshot.selectedModule()) || !isSelectedTab(page, tab.pageId())) continue;
            if (best == null || tab.pageId().length() > best.pageId().length()) best = tab;
        }
        return best;
    }

    private static String lastWorkspace = "moderate";

    private String currentWorkspace() {
        AdminPanelNetworking.NavTab selected = selectedTab();
        if (selected != null) lastWorkspace = selected.workspace();
        return lastWorkspace;
    }

    // Add one full-width, readable button for every registered mod module.
    private void buildDashboardButtons() {
        int y = top + HEADER_HEIGHT;
        for (AdminPanelNetworking.ModuleSnapshot module : snapshot.modules()) {
            if (y + 30 > top + panelHeight - FOOTER_HEIGHT) break;
            addRenderableWidget(AdminStyle.button(module.displayName(), AdminStyle.Kind.SECONDARY,
                    ignored -> request(module.id(), ""), left + 14, y, panelWidth - 28, 26));
            y += 48;
        }
    }

    // Add Back, tab, and visible row action buttons for the selected module page.
    private void buildModuleButtons() {
        AdminPanelRegistry.AdminPage page = snapshot.page();
        List<AdminPanelRegistry.AdminEntry> entries = page.entries();
        if (codeView()) {
            buildCodeWidgets();
            return;
        }
        if (graphField() != null) {
            buildGraphWidgets();
            return;
        }
        if (page.layout() == AdminPanelRegistry.PageLayout.EDITOR) {
            buildEditorWidgets();
            addSelectOptions();
            return;
        }
        if (page.layout() == AdminPanelRegistry.PageLayout.PREVIEW_CARDS) {
            for (PreviewPlacement placement : previewPlacements()) {
                addActionButtons(placement.entry(), placement.y(), placement.x() + 8,
                        placement.x() + placement.width() - 8, false);
            }
            return;
        }
        int visible = visibleRows();
        scroll = Math.max(0, Math.min(scroll, Math.max(0, entries.size() - visible)));
        for (int visibleIndex = 0; visibleIndex < visible && scroll + visibleIndex < entries.size(); visibleIndex++) {
            int entryIndex = scroll + visibleIndex;
            AdminPanelRegistry.AdminEntry entry = entries.get(entryIndex);
            int y = contentTop() + visibleIndex * (rowHeight() + ROW_GAP);
            addFields(entry, y, left + 18, panelWidth - 36, false);
            addActionButtons(entry, y, left + 18, left + panelWidth - 14, false);
        }
        addSelectOptions();
    }

    // Editor pages: every section is a box, boxes fill the columns like a dashboard.
    private void buildEditorWidgets() {
        for (EditorPlacement placement : editorPlacements()) {
            if (!placement.visible()) continue;
            AdminPanelRegistry.AdminEntry entry = placement.entry();
            int rowLeft = placement.x() + 9, rowRight = placement.x() + placement.width() - 9;
            int textTop = rowText(entry, rowRight - rowLeft).top();
            addFields(entry, placement.y() + textTop, rowLeft, rowRight - rowLeft, true);
            addActionButtons(entry, placement.y() + (entry.fields().isEmpty() ? 0 : textTop), rowLeft, rowRight, true,
                    entry.fields().isEmpty() ? placement.height() : EDITOR_FIELD_ROW_HEIGHT);
        }
    }

    private void buildCodeWidgets() {
        AdminPanelRegistry.AdminField source = codeField();
        boolean yaml = source.id().endsWith(YAML_SOURCE);
        int x = left + 14;
        int y = contentTop() + 18;
        int areaWidth = panelWidth - 28;
        codeHintWidth = areaWidth >= 480 ? Math.max(160, Math.min(230, areaWidth / 3)) : 0;
        int editorWidth = areaWidth - (codeHintWidth > 0 ? codeHintWidth + 8 : 0);
        int editorHeight = Math.max(80, top + panelHeight - FOOTER_HEIGHT - 42 - y);
        codeHintX = x + editorWidth + 8;
        codeHintY = y;
        codeHintHeight = editorHeight;
        codeGutterX = x;
        int gutter = codeGutterWidth();
        codeBox = MultiLineEditBox.builder().setX(x + gutter).setY(y)
                .setPlaceholder(Component.literal(yaml ? "id: my_quest" : "script <id>"))
                .build(font, editorWidth - gutter, editorHeight, Component.literal(yaml ? "Quest file" : "MobForge script source"));
        codeBox.setCharacterLimit(source.maxLength());
        String full = formValues.getOrDefault(source.id(), source.initialValue());
        if (!full.equals(codeFolds.source())) {
            codeFolds.reset(full);
            codeUndo.clear();
            codeRedo.clear();
        }
        codeSourceId = source.id();
        codeBox.setValue(codeFolds.display());
        codeBox.setValueListener(value -> {
            if (!codeFoldUpdating) {
                codeFolds.edited(value);
                recordCodeEdit();
            }
            formValues.put(source.id(), codeFolds.source());
        });
        codeLastState = codeSnapshot();
        codeFindBox = new AdminStyle.FlatEditBox(font, x + editorWidth - 150, y - 16, 150, 14, Component.literal("Find"));
        codeFindBox.setMaxLength(200);
        codeFindBox.setValue(codeFindMode == 1 ? codeFindText : "");
        codeFindBox.setResponder(text -> {
            if (codeFindMode == 1) codeFindText = text;
        });
        codeFindBox.visible = codeFindMode != 0;
        addRenderableWidget(codeFindBox);
        codeValues.clear();
        for (String entry : source.suggestions()) {
            int tab = entry.indexOf('\t');
            if (tab > 0) codeValues.computeIfAbsent(entry.substring(0, tab), ignored -> new ArrayList<>())
                    .add(entry.substring(tab + 1));
        }
        addRenderableWidget(codeBox);
        int buttonY = y + editorHeight + 7;
        for (AdminPanelRegistry.AdminEntry entry : snapshot.page().entries()) {
            if (!inOpenTab(entry)) continue;
            for (AdminPanelRegistry.AdminAction action : entry.actions()) {
                int buttonWidth = 112;
                int buttonX = action.wide()
                        ? x + areaWidth - buttonWidth : x;
                String label = action.dangerous() && action.id().equals(pendingDangerousAction)
                        ? "Confirm" : action.label();
                addRenderableWidget(AdminStyle.button(label, kind(action), ignored -> activate(action),
                        buttonX, buttonY, buttonWidth, 20));
            }
        }
    }

    // Add generic text inputs and retain their values while the current page rebuilds its widgets.
    private void addFields(AdminPanelRegistry.AdminEntry entry, int y, int areaX, int areaWidth, boolean compact) {
        if (entry.fields().isEmpty()) return;
        int actionWidth = actionWidth(entry) + (compact ? previewWidth(entry) : 0);
        int available = Math.max(100, areaWidth - actionWidth);
        int dividedWidth = (available - (entry.fields().size() - 1) * 6) / entry.fields().size();
        int[] widths = compact ? fieldWidths(entry, Math.max(60, areaWidth - actionWidth)) : null;
        int x = areaX;
        int fieldY = y + (compact ? 13 : 35);
        for (int fieldIndex = 0; fieldIndex < entry.fields().size(); fieldIndex++) {
            AdminPanelRegistry.AdminField field = entry.fields().get(fieldIndex);
            int fieldWidth = compact ? widths[fieldIndex] : Math.max(72, Math.min(150, dividedWidth));
            fieldDefinitions.put(field.id(), field);
            if (field.type() == AdminPanelRegistry.FieldType.READ_ONLY) {
                formValues.put(field.id(), field.initialValue());
                Button display = AdminStyle.button(field.initialValue(), AdminStyle.Kind.READ_ONLY, ignored -> { },
                        x, fieldY, fieldWidth, 20);
                display.active = false;
                addRenderableWidget(display);
                x += fieldWidth + 6;
                continue;
            }
            if (field.type() == AdminPanelRegistry.FieldType.SELECT) {
                String value = formValues.computeIfAbsent(field.id(), ignored -> field.initialValue());
                Button select = addRenderableWidget(AdminStyle.button(ekuzo.crazyworldprogression.config.Named.nameOf(field.suggestions(), value) + " ▾",
                        AdminStyle.Kind.SELECT, ignored -> {
                    expandedSelect = field.id().equals(expandedSelect) ? null : field.id();
                    rebuildWidgets();
                }, x, fieldY, fieldWidth, 20));
                if (select instanceof AdminStyle.FlatButton flat) flat.changed = !value.equals(field.initialValue());
                if (field.id().equals(expandedSelect)) selectAnchor = new SelectAnchor(x, fieldY, fieldWidth, field);
                x += fieldWidth + 6;
                continue;
            }
            AdminStyle.FlatEditBox box = new AdminStyle.FlatEditBox(font, x, fieldY, fieldWidth, 20,
                    Component.literal(field.label()));
            box.setMaxLength(field.maxLength());
            box.setHint(Component.literal(field.placeholder()));
            // Names instead of IDs: the box shows a suggestion's name, the form keeps its ID.
            String stored = formValues.getOrDefault(field.id(), field.initialValue());
            String shownName = ekuzo.crazyworldprogression.config.Named.nameOf(field.suggestions(), stored);
            // A name longer than the box allows would be cut and no longer find its ID: then the ID shows.
            box.setValue(shownName.length() <= field.maxLength() ? shownName : stored);
            box.changed = !stored.equals(field.initialValue());
            box.setResponder(value -> {
                String id = ekuzo.crazyworldprogression.config.Named.idOf(field.suggestions(), value);
                box.changed = !id.equals(field.initialValue());
                formValues.put(field.id(), id);
                updateSuggestion(box, field, value);
                updateDropdown(field, value);
                queueAutoSave(field.id(), id, false);
            });
            updateSuggestion(box, field, box.getValue());
            editBoxes.put(field.id(), box);
            addRenderableWidget(box);
            x += fieldWidth + 6;
        }
    }

    // Render every option for the currently expanded dropdown above other row controls.
    private void addSelectOptions() {
        if (selectAnchor == null) return;
        int optionHeight = 20;
        // Options always open downward, below the field.
        int y = selectAnchor.y() + 20;
        for (String option : selectAnchor.field().suggestions()) {
            int optionY = y;
            String optionId = ekuzo.crazyworldprogression.config.Named.id(option);
            addRenderableWidget(AdminStyle.button(ekuzo.crazyworldprogression.config.Named.name(option), AdminStyle.Kind.OPTION, ignored -> {
                formValues.put(selectAnchor.field().id(), optionId);
                queueAutoSave(selectAnchor.field().id(), optionId, true);
                expandedSelect = null;
                rebuildWidgets();
            }, selectAnchor.x(), optionY, selectAnchor.width(), optionHeight));
            y += optionHeight;
        }
    }

    // Initialize fields on the entire page, including editor rows below the visible scroll area.
    private void seedFormValues() {
        if (snapshot == null || snapshot.page() == null) return;
        for (AdminPanelRegistry.AdminEntry entry : snapshot.page().entries()) {
            for (AdminPanelRegistry.AdminField field : entry.fields()) {
                formValues.putIfAbsent(field.id(), field.initialValue());
            }
        }
    }

    // Dropdown options take priority over inputs in rows beneath the opened menu.
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        event = panelMouseEvent(event);
        if (searchOpen) {
            if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && clickSearch(event.x(), event.y())) return true;
            if (event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return true;
            return super.mouseClicked(event, doubleClick);
        }
        // The side "back" mouse button goes to the previous page, like in a browser.
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_4) {
            goBack();
            return true;
        }
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && expandedSelect == null && !dropdownVisible()) {
            if (clickSidebar(event.x(), event.y())) return true;
        }
        if (graphShown() && !searchOpen) {
            if (graphEditor.menuOpen()) return graphEditor.clickMenu(event.x(), event.y());
            if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && graphEditor.clickDropdown(event.x(), event.y())) return true;
            if (dropdownVisible() && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                int row = dropdownRowAt(event.x(), event.y());
                if (row >= 0) {
                    acceptDropdown(row);
                    return true;
                }
            }
            if (super.mouseClicked(event, doubleClick)) return true;
            return graphEditor.mouseClicked(event.x(), event.y(), event.button());
        }
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (clickCodeGutter(event.x(), event.y())) return true;
            int codeRow = codeMatchRowAt(event.x(), event.y());
            if (codeRow >= 0) {
                acceptCodeMatch(codeRow);
                return true;
            }
            int row = dropdownRowAt(event.x(), event.y());
            if (row >= 0) {
                acceptDropdown(row);
                return true;
            }
        }
        if (selectAnchor != null && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            int count = selectAnchor.field().suggestions().size();
            int totalHeight = count * 20;
            int y = selectAnchor.y() + 20;
            if (event.x() >= selectAnchor.x() && event.x() < selectAnchor.x() + selectAnchor.width()
                    && event.y() >= y && event.y() < y + totalHeight) {
                int index = ((int) event.y() - y) / 20;
                String option = ekuzo.crazyworldprogression.config.Named.id(selectAnchor.field().suggestions().get(index));
                formValues.put(selectAnchor.field().id(), option);
                queueAutoSave(selectAnchor.field().id(), option, true);
                expandedSelect = null;
                rebuildWidgets();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        MouseButtonEvent panel = panelMouseEvent(event);
        if (graphShown() && graphEditor.mouseReleased(panel.x(), panel.y())) return true;
        return super.mouseReleased(panel);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        MouseButtonEvent panel = panelMouseEvent(event);
        if (graphShown() && graphEditor.dragging()
                && graphEditor.mouseDragged(panel.x(), panel.y(), dragX / panelRenderScale, dragY / panelRenderScale))
            return true;
        return super.mouseDragged(panel, dragX / panelRenderScale, dragY / panelRenderScale);
    }

    private MouseButtonEvent panelMouseEvent(MouseButtonEvent event) {
        return new MouseButtonEvent(event.x() / panelRenderScale, event.y() / panelRenderScale,
                event.buttonInfo());
    }

    private void updatePanelScale() {
        var window = minecraft.getWindow();
        // Window pixels per panel unit: the fixed design canvas always fits the window as a whole.
        double pixelScale = Math.min(window.getWidth() / (double) DESIGN_WIDTH,
                window.getHeight() / (double) DESIGN_HEIGHT);
        pixelScale = Math.max(0.25, Math.min(MAX_PIXEL_SCALE, pixelScale));
        panelRenderScale = (float) (pixelScale / window.getGuiScale());
        width = (int) Math.ceil(window.getWidth() / pixelScale);
        height = (int) Math.ceil(window.getHeight() / pixelScale);
    }

    @Override
    public void resize(int width, int height) {
        updatePanelScale();
        super.resize(this.width, this.height);
    }

    // Place an entry's compact controls from right to left while preserving room for its text.
    private void addActionButtons(AdminPanelRegistry.AdminEntry entry, int y, int areaX, int right, boolean compact) {
        addActionButtons(entry, y, areaX, right, compact, compact ? EDITOR_ACTION_ROW_HEIGHT : rowHeight());
    }

    private void addActionButtons(AdminPanelRegistry.AdminEntry entry, int y, int areaX, int right, boolean compact,
                                  int height) {
        if (compact && entry.fields().isEmpty() && entry.actions().size() == 1 && entry.actions().getFirst().wide()) {
            AdminPanelRegistry.AdminAction action = entry.actions().getFirst();
            String label = action.dangerous() && action.id().equals(pendingDangerousAction)
                    ? "Confirm" : action.label();
            addRenderableWidget(AdminStyle.button(label, kind(action), ignored -> activate(action),
                    areaX, y + (height - 20) / 2, right - areaX, 20));
            return;
        }
        int x = right;
        List<AdminPanelRegistry.AdminAction> actions = entry.actions();
        for (int index = actions.size() - 1; index >= 0; index--) {
            AdminPanelRegistry.AdminAction action = actions.get(index);
            boolean confirming = action.dangerous() && action.id().equals(pendingDangerousAction);
            String label = confirming ? "Confirm" : action.label();
            int buttonWidth = buttonWidth(label);
            x -= buttonWidth;
            int buttonY = compact ? y + (entry.fields().isEmpty() ? (height - 20) / 2 : 13)
                    : y + (entry.fields().isEmpty() ? (rowHeight() - 20) / 2 : 35);
            addRenderableWidget(AdminStyle.button(label, kind(action), ignored -> activate(action),
                    x, buttonY, buttonWidth, 20));
            x -= 4;
        }
    }

    /** Dangerous buttons are red, every other page button is a secondary button. */
    private static AdminStyle.Kind kind(AdminPanelRegistry.AdminAction action) {
        return action.dangerous() ? AdminStyle.Kind.DANGER : AdminStyle.Kind.SECONDARY;
    }

    // Return the total horizontal space reserved by an entry's action buttons.
    private int actionWidth(AdminPanelRegistry.AdminEntry entry) {
        return entry.actions().stream().mapToInt(action -> buttonWidth(action.label()) + 4).sum();
    }

    private int buttonWidth(String label) {
        return Math.max(38, Math.min(96, font.width(label) + 12));
    }

    // Require a deliberate second click for destructive controls before sending them to the server.
    private void activate(AdminPanelRegistry.AdminAction action) {
        // The graph checks its nodes first and shows what is wrong instead of sending a quest the server refuses.
        if (action == footerSave && graphShown() && graphEditor.problemBeforeSave() != null) {
            afterSave = null;
            return;
        }
        if (action.targetPage() != null && !action.targetPage().isBlank()) {
            leave(() -> {
                flushAutoSave();
                request(snapshot.selectedModule(), action.targetPage());
            });
            return;
        }
        if (action.dangerous()) {
            minecraft.gui.setScreen(new ConfirmActionScreen(this, confirmTitle(action), confirmDetail(action),
                    action.label().replace("…", "").trim(), () -> sendAction(action)));
            return;
        }
        sendAction(action);
    }

    /** "Delete mob?" for a button labelled "Delete mob". */
    private static String confirmTitle(AdminPanelRegistry.AdminAction action) {
        return action.label().replace("…", "").trim() + "?";
    }

    /** What the dangerous button acts on: the page's object and the row's own explanation. */
    private String confirmDetail(AdminPanelRegistry.AdminAction action) {
        String object = snapshot.page().title();
        String detail = "";
        for (AdminPanelRegistry.AdminEntry entry : snapshot.page().entries())
            if (entry.actions().contains(action)) {
                detail = entry.detail();
                if (!entry.fields().isEmpty() || entry.title().isBlank()) break;
                String row = editorRowName(entry.title());
                if (!row.equals(action.label()) && !row.equalsIgnoreCase("Danger zone")) object = object + " · " + row;
                break;
            }
        return object + "\n" + (detail.isBlank() ? "This can't be undone." : detail);
    }

    private void sendAction(AdminPanelRegistry.AdminAction action) {
        ekuzo.crazyworldprogression.client.CwpClientPayloads.send(new AdminPanelNetworking.ExecuteActionPayload(
                snapshot.selectedModule(), snapshot.page().id(), action.id(),
                AdminPanelNetworking.encodeValues(outgoing(formValues, action))));
    }

    // Debounce text edits while applying discrete dropdown choices immediately.
    private void queueAutoSave(String fieldId, String value, boolean immediate) {
        if (snapshot.page().autoAction() == null || snapshot.page().autoAction().isBlank()) return;
        pendingAutoValues.put(fieldId, value);
        autoSaveAtMillis = System.currentTimeMillis() + (immediate ? 0L : 650L);
        if (immediate) flushAutoSave();
    }

    // Send the accumulated changed fields as one small server-authoritative patch.
    private void flushAutoSave() {
        if (pendingAutoValues.isEmpty() || snapshot.page() == null
                || snapshot.page().autoAction() == null || snapshot.page().autoAction().isBlank()) return;
        Map<String, String> values = Map.copyOf(pendingAutoValues);
        pendingAutoValues.clear();
        autoSaveAtMillis = 0L;
        ekuzo.crazyworldprogression.client.CwpClientPayloads.send(new AdminPanelNetworking.ExecuteActionPayload(
                snapshot.selectedModule(), snapshot.page().id(), snapshot.page().autoAction(),
                AdminPanelNetworking.encodeValues(values)));
    }

    // Apply a pending automatic edit once the player pauses typing briefly.
    @Override
    public void tick() {
        super.tick();
        if (autoSaveAtMillis > 0L && System.currentTimeMillis() >= autoSaveAtMillis) flushAutoSave();
        updateCodeProblem();
        if (discardButton != null) discardButton.active = hasUnsavedChanges();
    }

    // Render the dark modular shell, current headings, status notice, cards, and scroll indicator.
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.pose().pushMatrix();
        graphics.pose().scale(panelRenderScale, panelRenderScale);
        graphics.fill(0, 0, width, height, 0xB0000000);
        graphics.fill(shellLeft, top, shellLeft + shellWidth, top + panelHeight, AdminStyle.PANEL);
        graphics.fill(shellLeft, top, left, top + panelHeight, AdminStyle.SIDEBAR);
        int panelMouseX = (int) (mouseX / panelRenderScale), panelMouseY = (int) (mouseY / panelRenderScale);
        scrollHint = null;
        graphics.fill(left, top, left + 1, top + panelHeight, 0xFF2A2F3A);
        graphics.fill(shellLeft + SIDEBAR_WIDTH - 1, top, shellLeft + SIDEBAR_WIDTH, top + panelHeight, 0xFF2A2F3A);
        graphics.fill(shellLeft, top, shellLeft + 2, top + panelHeight, 0xFF7C5CDA);
        renderSidebar(graphics, panelMouseX, panelMouseY);
        renderMouseX = panelMouseX;
        renderMouseY = panelMouseY;
        if (isDashboard()) renderDashboard(graphics);
        else renderEntries(graphics);
        renderHeader(graphics);
        renderFooter(graphics);
        if (searchOpen) renderSearch(graphics, panelMouseX, panelMouseY);
        super.extractRenderState(graphics, panelMouseX, panelMouseY, delta);
        if (!searchOpen && !isDashboard() && graphShown()) graphEditor.renderOverlay(graphics, panelMouseX, panelMouseY);
        if (!searchOpen) renderChangedFields(graphics);
        if (isDashboard() && !searchOpen) renderModuleIcons(graphics);
        renderCodeText(graphics);
        renderCodeGhost(graphics);
        renderCodeMatches(graphics, (int) (mouseX / panelRenderScale), (int) (mouseY / panelRenderScale));
        renderDropdown(graphics, (int) (mouseX / panelRenderScale), (int) (mouseY / panelRenderScale));
        graphics.pose().popMatrix();
    }

    /** The mouse in panel units while a frame is drawn. */
    private int renderMouseX, renderMouseY;

    /** Back (a widget) at the top left, then where the page lives, its title with a save-state chip, its subtitle. */
    private void renderHeader(GuiGraphicsExtractor graphics) {
        graphics.fill(left + 1, top, left + panelWidth, top + HEADER_HEIGHT, 0xFF12151B);
        graphics.fill(left + 1, top + HEADER_HEIGHT - 1, left + panelWidth, top + HEADER_HEIGHT, 0xFF2A2F3A);
        if (isDashboard()) {
            graphics.text(font, Component.literal("Administration"), left + 12, top + 10, 0xFFF2F2F5, false);
            return;
        }
        int textX = left + 62;
        int maxWidth = panelWidth - 62 - 52;
        AdminPanelNetworking.NavTab tab = selectedTab();
        String crumb = workspaceName(currentWorkspace())
                + (tab == null ? "" : (tab.group().isBlank() ? "" : " › " + tab.group()) + " › " + tab.label());
        graphics.text(font, Component.literal(trim(crumb, maxWidth)), textX, top + 6, 0xFF8E96A3, false);
        String chip = null;
        int chipColor = 0;
        if (footerSave != null && hasUnsavedChanges()) {
            int changes = changedFieldCount();
            chip = changes + (changes == 1 ? " change" : " changes");
            chipColor = 0xFFF0A64A;
        } else if (autoSaves()) {
            chip = "Auto-save";
            chipColor = 0xFF6FB8E8;
        } else if (footerSave != null) {
            chip = "Saved";
            chipColor = 0xFF72D69C;
        }
        int chipWidth = chip == null ? 0 : font.width(chip) + 8;
        String title = trim(snapshot.page().title(), maxWidth - chipWidth - 6);
        graphics.text(font, Component.literal(title), textX, top + 18, 0xFFF2F2F5, false);
        if (chip != null) {
            int chipX = textX + font.width(title) + 6;
            graphics.fill(chipX, top + 16, chipX + chipWidth, top + 28, chipColor);
            graphics.text(font, Component.literal(chip), chipX + 4, top + 18, 0xFF15110A, false);
        }
    }

    /** Status on the left of the footer; Discard and Save (widgets) on its right. */
    private void renderFooter(GuiGraphicsExtractor graphics) {
        int footerTop = top + panelHeight - FOOTER_HEIGHT;
        graphics.fill(left + 1, footerTop, left + panelWidth, top + panelHeight, 0xFF0F1217);
        graphics.fill(left + 1, footerTop, left + panelWidth, footerTop + 1, 0xFF2A2F3A);
        int room = panelWidth - 24 - SAVE_WIDTH - DISCARD_WIDTH - 8;
        if (scrollHint != null && !isDashboard()) {
            int hintX = left + panelWidth - 8 - SAVE_WIDTH - 4 - DISCARD_WIDTH - 10 - font.width(scrollHint);
            graphics.text(font, Component.literal(scrollHint), hintX, footerTop + 11, 0xFF9CA3AF, false);
            room -= font.width(scrollHint) + 12;
        }
        String text;
        int color;
        if (snapshot.notice() != null && !snapshot.notice().isBlank()) {
            text = (snapshot.error() ? "✕ " : "✓ ") + snapshot.notice();
            color = snapshot.error() ? 0xFFFF6B6B : 0xFF72D69C;
        } else if (!isDashboard() && hasUnsavedChanges()) {
            int changes = changedFieldCount();
            text = "● " + changes + (changes == 1 ? " unsaved change" : " unsaved changes")
                    + (footerSave != null ? " · Ctrl+S saves" : "");
            color = 0xFFF0A64A;
        } else {
            text = "Ctrl+F search · side mouse button goes back · F6 opens the panel";
            color = 0xFF6B7380;
        }
        graphics.text(font, Component.literal(trim(text, room)), left + 12, footerTop + 11, color, false);
    }

    /** "scroll for more ↓" or "3–12 / 40", drawn in the footer; set while the page renders. */
    private String scrollHint;

    private int changedFieldCount() {
        if (isDashboard()) return 0;
        int count = 0;
        for (AdminPanelRegistry.AdminEntry entry : snapshot.page().entries())
            for (AdminPanelRegistry.AdminField field : entry.fields()) {
                if (field.type() == AdminPanelRegistry.FieldType.READ_ONLY) continue;
                String value = formValues.get(field.id());
                if (value != null && !value.equals(field.initialValue())) count++;
            }
        return count;
    }

    /** An orange frame around every field that differs from what the page was opened with. */
    private void renderChangedFields(GuiGraphicsExtractor graphics) {
        if (isDashboard() || autoSaves()) return;
        for (Map.Entry<String, EditBox> entry : editBoxes.entrySet()) {
            AdminPanelRegistry.AdminField field = fieldDefinitions.get(entry.getKey());
            String value = formValues.get(entry.getKey());
            EditBox box = entry.getValue();
            if (field == null || value == null || value.equals(field.initialValue()) || !box.visible) continue;
            int x0 = box.getX() - 1, y0 = box.getY() - 1, x1 = box.getX() + box.getWidth() + 1,
                    y1 = box.getY() + box.getHeight() + 1;
            graphics.fill(x0, y0, x1, y0 + 1, 0xFFF0A64A);
            graphics.fill(x0, y1 - 1, x1, y1, 0xFFF0A64A);
            graphics.fill(x0, y0, x0 + 1, y1, 0xFFF0A64A);
            graphics.fill(x1 - 1, y0, x1, y1, 0xFFF0A64A);
        }
    }

    // Render descriptions beneath dashboard module buttons.
    private void renderDashboard(GuiGraphicsExtractor graphics) {
        int y = top + HEADER_HEIGHT;
        for (AdminPanelNetworking.ModuleSnapshot module : snapshot.modules()) {
            if (y + 30 > top + panelHeight - FOOTER_HEIGHT) break;
            graphics.text(font, Component.literal(trim(module.description(), panelWidth - 48)), left + 24, y + 30,
                    0xFF8E96A3, false);
            y += 48;
        }
    }

    // Draw extension-provided item icons above their module buttons after widgets have been extracted.
    private void renderModuleIcons(GuiGraphicsExtractor graphics) {
        int y = top + HEADER_HEIGHT;
        for (AdminPanelNetworking.ModuleSnapshot module : snapshot.modules()) {
            if (y + 30 > top + panelHeight - FOOTER_HEIGHT) break;
            graphics.item(icon(module.icon()), left + 20, y + 5);
            y += 48;
        }
    }

    // Render visible status entries with severity accents and concise secondary text.
    private void renderEntries(GuiGraphicsExtractor graphics) {
        if (graphShown()) {
            if (editorStripShown()) {
                int lineY = top + HEADER_HEIGHT + EDITOR_TAB_STRIP;
                graphics.fill(left + 10, lineY, left + panelWidth - 10, lineY + 1, AdminStyle.BORDER);
            }
            graphEditor.render(graphics, renderMouseX, renderMouseY);
            return;
        }
        if (codeView()) {
            if (editorStripShown()) {
                int lineY = top + HEADER_HEIGHT + EDITOR_TAB_STRIP;
                graphics.fill(left + 10, lineY, left + panelWidth - 10, lineY + 1, AdminStyle.BORDER);
            }
            int headerWidth = panelWidth - 32;
            if (codeFindMode != 0 && codeFindBox != null) {
                String label = codeFindMode == 1 ? "Find (Enter next, Shift+Enter back, Esc closes)" : "Go to line (Enter)";
                int labelX = codeFindBox.getX() - 6 - font.width(label);
                graphics.text(font, Component.literal(label), labelX, contentTop() + 4, 0xFFAEB6C2, false);
                headerWidth = labelX - 12 - (left + 16);
            }
            String header = codeProblem != null
                    ? "⚠ " + (codeProblem.line() > 0 ? "Line " + codeProblem.line() + ": " : "") + codeProblem.message()
                    : yamlCode() ? "Tab indents · Ctrl+K C / U comment · Ctrl+F find · Ctrl+G line · Ctrl+P position · Ctrl+Z undo"
                    : "Tab completes · Ctrl+K C / U comment · Ctrl+F find · Ctrl+G line · Ctrl+P position · Ctrl+Z undo";
            if (headerWidth > 20)
                graphics.text(font, Component.literal(trim(header, headerWidth)), left + 16, contentTop() + 4,
                        codeProblem != null ? 0xFFFF6B6B : 0xFFA7AFBA, false);
            renderCodeGutter(graphics);
            renderCodeHint(graphics);
            return;
        }
        if (snapshot.page().layout() == AdminPanelRegistry.PageLayout.EDITOR) {
            renderEditor(graphics);
            return;
        }
        if (snapshot.page().layout() == AdminPanelRegistry.PageLayout.PREVIEW_CARDS) {
            renderPreviewCards(graphics);
            return;
        }
        List<AdminPanelRegistry.AdminEntry> entries = snapshot.page().entries();
        int visible = visibleRows();
        for (int index = 0; index < visible && scroll + index < entries.size(); index++) {
            AdminPanelRegistry.AdminEntry entry = entries.get(scroll + index);
            int y = contentTop() + index * (rowHeight() + ROW_GAP);
            AdminStyle.card(graphics, left + 10, y, left + panelWidth - 10, y + rowHeight(), AdminStyle.CARD,
                    AdminStyle.CARD_BORDER);
            int actionWidth = actionWidth(entry);
            int previewWidth = entry.preview() == null ? 0 : 28;
            int textWidth = Math.max(80, panelWidth - 40 - actionWidth - previewWidth);
            int textX = left + 18 + previewWidth;
            if (entry.preview() != null) renderPreview(graphics, entry.preview(), left + 16, y + 3, 24, 24);
            String rowTitle = trim(entry.title(), textWidth);
            graphics.text(font, Component.literal(rowTitle), textX, y + 5, 0xFFF0F1F3, false);
            toneDot(graphics, entry.tone(), textX + font.width(rowTitle) + 5, y + 7);
            graphics.text(font, Component.literal(trim(entry.detail(), textWidth)),
                    textX, y + 17, AdminStyle.DETAIL, false);
        }
        if (entries.size() > visible) {
            String position = (scroll + 1) + "–" + Math.min(entries.size(), scroll + visible)
                    + " / " + entries.size();
            scrollHint = position;
        }
    }

    // Render preview entries in a responsive two-column grid with their key identity kept readable.
    private void renderPreviewCards(GuiGraphicsExtractor graphics) {
        List<PreviewPlacement> placements = previewPlacements();
        for (PreviewPlacement placement : placements) {
            AdminPanelRegistry.AdminEntry entry = placement.entry();
            int x = placement.x();
            int y = placement.y();
            int cardWidth = placement.width();
            AdminStyle.card(graphics, x, y, x + cardWidth, y + PORTAL_ROW_HEIGHT, AdminStyle.CARD,
                    AdminStyle.CARD_BORDER);
            int previewWidth = entry.preview() == null ? 0 : 36;
            if (entry.preview() != null) renderPreview(graphics, entry.preview(), x + 6, y + 4, 32, 32);
            int actions = actionWidth(entry);
            int textX = x + 8 + previewWidth;
            int textWidth = Math.max(45, cardWidth - 16 - previewWidth - actions);
            String cardTitle = trim(entry.title(), textWidth);
            graphics.text(font, Component.literal(cardTitle), textX, y + 9, 0xFFF0F1F3, false);
            toneDot(graphics, entry.tone(), textX + font.width(cardTitle) + 5, y + 11);
            graphics.text(font, Component.literal(trim(entry.detail(), textWidth)), textX, y + 22,
                    AdminStyle.DETAIL, false);
        }
        for (PreviewHeading heading : previewHeadings) {
            graphics.text(font, Component.literal(heading.title()), left + 12, heading.y() + 3, AdminStyle.HEADING, false);
            int lineX = left + 20 + font.width(heading.title());
            graphics.fill(lineX, heading.y() + 7, left + panelWidth - 10, heading.y() + 8, AdminStyle.BORDER);
        }
        if (scroll > 0 || previewHasMore) {
            String position = previewHasMore ? "scroll for more ↓" : "↑ scroll up";
            scrollHint = position;
        }
    }

    /** Section headings of the cards currently on screen. */
    private final List<PreviewHeading> previewHeadings = new ArrayList<>();
    private boolean previewHasMore;

    /** Card rows and section headings in order: a heading whenever the section changes, then rows of cards. */
    private List<List<Integer>> previewLines() {
        List<List<Integer>> lines = new ArrayList<>();
        List<AdminPanelRegistry.AdminEntry> entries = snapshot.page().entries();
        int columns = previewColumns();
        String section = null;
        List<Integer> row = null;
        for (int index = 0; index < entries.size(); index++) {
            String entrySection = entries.get(index).section();
            if (!entrySection.equals(section)) {
                section = entrySection;
                if (!section.isBlank()) lines.add(List.of(-1 - index)); // heading, carries the entry index
                row = null;
            }
            if (row == null || row.size() >= columns) {
                row = new ArrayList<>();
                lines.add(row);
            }
            row.add(index);
        }
        return lines;
    }

    // Calculate card positions line by line, with section headings between groups.
    private List<PreviewPlacement> previewPlacements() {
        List<PreviewPlacement> placements = new ArrayList<>();
        previewHeadings.clear();
        List<AdminPanelRegistry.AdminEntry> entries = snapshot.page().entries();
        List<List<Integer>> lines = previewLines();
        scroll = Math.max(0, Math.min(scroll, Math.max(0, lines.size() - 1)));
        int columns = previewColumns();
        int gap = 5;
        int available = panelWidth - 20;
        int cardWidth = (available - gap * (columns - 1)) / columns;
        int y = contentTop();
        int bottom = top + panelHeight - FOOTER_HEIGHT;
        int line = scroll;
        for (; line < lines.size(); line++) {
            List<Integer> indexes = lines.get(line);
            if (indexes.size() == 1 && indexes.getFirst() < 0) {
                if (y + SECTION_HEADING_HEIGHT + PORTAL_ROW_HEIGHT > bottom) break;
                previewHeadings.add(new PreviewHeading(entries.get(-1 - indexes.getFirst()).section(), y));
                y += SECTION_HEADING_HEIGHT;
                continue;
            }
            if (y + PORTAL_ROW_HEIGHT > bottom) break;
            for (int column = 0; column < indexes.size(); column++) {
                int index = indexes.get(column);
                placements.add(new PreviewPlacement(index, entries.get(index), left + 10 + column * (cardWidth + gap), y,
                        cardWidth));
            }
            y += PORTAL_ROW_HEIGHT + ROW_GAP;
        }
        previewHasMore = line < lines.size();
        return placements;
    }

    // Return the responsive preview-grid column count for the current scaled window width.
    private int previewColumns() {
        return panelWidth >= 1000 ? 3 : panelWidth >= 620 ? 2 : 1;
    }

    // Editor pages: the open tab's cards on the editor grid, rows inside, a card scrolls when too full.
    private void renderEditor(GuiGraphicsExtractor graphics) {
        List<EditorPlacement> placements = editorPlacements();
        int viewTop = contentTop();
        int viewBottom = top + panelHeight - FOOTER_HEIGHT;
        if (editorStripShown()) {
            int lineY = top + HEADER_HEIGHT + EDITOR_TAB_STRIP;
            graphics.fill(left + 10, lineY, left + panelWidth - 10, lineY + 1, AdminStyle.BORDER);
        }
        for (EditorBox box : editorBoxes) {
            int y0 = Math.max(viewTop, box.y()), y1 = Math.min(viewBottom, box.y() + box.height());
            if (y1 <= y0) continue;
            boolean danger = box.title().equalsIgnoreCase("Danger zone");
            int border = danger ? AdminStyle.DANGER_BORDER : AdminStyle.CARD_BORDER;
            int x0 = box.x(), x1 = box.x() + box.width();
            graphics.fill(x0, y0, x1, y1, danger ? AdminStyle.DANGER_CARD : AdminStyle.CARD);
            graphics.fill(x0, y0, x0 + 1, y1, border);
            graphics.fill(x1 - 1, y0, x1, y1, border);
            if (y0 == box.y()) graphics.fill(x0, y0, x1, y0 + 1, border);
            if (y1 == box.y() + box.height()) graphics.fill(x0, y1 - 1, x1, y1, border);
            if (box.y() >= viewTop && box.y() + 14 <= viewBottom)
                graphics.text(font, Component.literal(trim(box.title(), box.width() - 16)), box.x() + 9, box.y() + 6,
                        danger ? AdminStyle.DANGER_HEADING : AdminStyle.HEADING, false);
            // A card whose rows don't fit scrolls inside; a thin bar shows where.
            if (box.contentHeight() > box.innerHeight() && box.innerHeight() > 0) {
                int trackTop = box.y() + EDITOR_BOX_HEADER, trackHeight = box.innerHeight();
                int thumb = Math.max(12, trackHeight * trackHeight / box.contentHeight());
                int thumbTop = trackTop + (trackHeight - thumb) * box.scrolled()
                        / Math.max(1, box.contentHeight() - box.innerHeight());
                graphics.fill(x1 - 4, trackTop, x1 - 2, trackTop + trackHeight, 0xFF22262E);
                graphics.fill(x1 - 4, thumbTop, x1 - 2, thumbTop + thumb, 0xFF5A606C);
            }
        }
        for (EditorPlacement placement : placements) {
            if (!placement.visible()) continue;
            AdminPanelRegistry.AdminEntry entry = placement.entry();
            int rowLeft = placement.x() + 9, rowRight = placement.x() + placement.width() - 9;
            RowText text = rowText(entry, rowRight - rowLeft);
            if (entry.fields().isEmpty()) {
                // A single wide button fills the row, so its text would only peek out around the button.
                if (entry.actions().size() == 1 && entry.actions().getFirst().wide()) continue;
                if (bigEntityPreview(entry)) {
                    String target = previewTarget(entry);
                    int previewHeight = placement.height() - (text.hint().isEmpty() ? 0 : text.hint().size() * 10 + 2);
                    renderEntityPreview(graphics, target, rowLeft, placement.y(), rowRight - rowLeft, previewHeight);
                    int lineY = placement.y() + previewHeight + 2;
                    for (String line : text.hint()) {
                        int width = font.width(line);
                        graphics.text(font, Component.literal(line), rowLeft + (rowRight - rowLeft - width) / 2, lineY,
                                AdminStyle.DETAIL, false);
                        lineY += 10;
                    }
                    continue;
                }
                int textX = rowLeft;
                if (entry.preview() != null && entry.preview().kind().equals("item")) {
                    graphics.item(icon(entry.title().equals("Item preview")
                                    ? formValues.getOrDefault("target", entry.preview().shape())
                                    : previewTarget(entry)), rowLeft, placement.y() + (placement.height() - 16) / 2);
                    textX = rowLeft + 20;
                }
                int textRight = rowRight - actionWidth(entry) - 4;
                int lines = (text.title() ? 1 : 0) + text.hint().size();
                int lineY = placement.y() + (placement.height() - (lines * 10 + (text.title() ? 1 : 0))) / 2;
                if (text.title()) {
                    graphics.text(font, Component.literal(trim(editorRowName(entry.title()), Math.max(20, textRight - textX))),
                            textX, lineY, 0xFFF0F1F3, false);
                    lineY += 11;
                }
                for (String line : text.hint()) {
                    graphics.text(font, Component.literal(line), textX, lineY, AdminStyle.DETAIL, false);
                    lineY += 10;
                }
                continue;
            }
            int lineY = placement.y() + 1;
            if (text.title()) {
                graphics.text(font, Component.literal(trim(editorRowName(entry.title()), rowRight - rowLeft)), rowLeft, lineY,
                        0xFFF0F1F3, false);
                lineY += 11;
            }
            for (String line : text.hint()) {
                graphics.text(font, Component.literal(line), rowLeft, lineY, AdminStyle.HINT, false);
                lineY += 10;
            }
            int fieldsY = placement.y() + text.top();
            int actionWidth = actionWidth(entry) + previewWidth(entry);
            if (previewWidth(entry) > 0) {
                int iconX = rowRight - actionWidth + 2;
                String target = previewTarget(entry);
                if (entry.preview().kind().equals("entity"))
                    renderEntityPreview(graphics, target, iconX, fieldsY + 1, previewWidth(entry) - 4, 33);
                else if (!target.isBlank()) graphics.item(icon(target), iconX, fieldsY + 15);
            }
            int[] widths = fieldWidths(entry, Math.max(60, rowRight - rowLeft - actionWidth));
            int x = rowLeft;
            for (int index = 0; index < entry.fields().size(); index++) {
                graphics.text(font, Component.literal(trim(entry.fields().get(index).label(), widths[index])), x,
                        fieldsY + 2, AdminStyle.LABEL, false);
                x += widths[index] + 6;
            }
        }
        if (scroll > 0 || editorHasMore) {
            String position = editorHasMore ? "scroll for more ↓" : "↑ scroll up";
            scrollHint = position;
        }
    }

    private final List<EditorBox> editorBoxes = new ArrayList<>();
    private boolean editorHasMore;
    private static final int EDITOR_SCROLL_STEP = 24;
    private static final int EDITOR_BOX_HEADER = 20;
    /** Height of the editor's tab strip under the header. */
    private static final int EDITOR_TAB_STRIP = 22;
    private static final int GRID_PAD_X = 12, GRID_PAD_Y = 8, GRID_GAP = 10;
    /** The open editor tab and the page it belongs to; another page starts on its first tab. */
    private static String editorTab = "", editorTabPage = "";
    /** How far each card of the open tab is scrolled, by section. */
    private final Map<String, Integer> cardScroll = new HashMap<>();

    /** The page's editor tabs; sections that no tab places get an extra "More" tab so nothing is lost. */
    private List<AdminPanelRegistry.EditorTab> editorTabs() {
        if (snapshot == null || snapshot.page() == null) return List.of();
        AdminPanelRegistry.AdminPage page = snapshot.page();
        if (!editorTabPage.equals(page.id())) {
            editorTabPage = page.id();
            editorTab = page.id().equals(pendingEditorTabPage) ? pendingEditorTab : "";
            pendingEditorTabPage = "";
            cardScroll.clear();
        }
        // A tab none of whose cards has rows on this page is left out.
        java.util.Set<String> present = new java.util.HashSet<>();
        for (AdminPanelRegistry.AdminEntry entry : page.entries()) present.add(editorSection(entry));
        List<AdminPanelRegistry.EditorTab> tabs = new ArrayList<>(page.editorTabs().stream()
                .filter(tab -> tab.cards().stream().anyMatch(card -> present.contains(card.section()))).toList());
        if (tabs.isEmpty()) return tabs;
        List<String> missing = missingSections(tabs);
        if (!missing.isEmpty()) tabs.add(new AdminPanelRegistry.EditorTab("@more", "More", List.of()));
        return tabs;
    }

    private List<String> missingSections(List<AdminPanelRegistry.EditorTab> tabs) {
        java.util.Set<String> placed = new java.util.HashSet<>();
        for (AdminPanelRegistry.EditorTab tab : tabs)
            for (AdminPanelRegistry.EditorCard card : tab.cards()) placed.add(card.section());
        List<String> missing = new ArrayList<>();
        for (AdminPanelRegistry.AdminEntry entry : snapshot.page().entries()) {
            String section = editorSection(entry);
            if (!placed.contains(section) && !missing.contains(section)) missing.add(section);
        }
        return missing;
    }

    private AdminPanelRegistry.EditorTab currentEditorTab(List<AdminPanelRegistry.EditorTab> tabs) {
        if (tabs.isEmpty()) return null;
        for (AdminPanelRegistry.EditorTab tab : tabs) if (tab.id().equals(editorTab)) return tab;
        return tabs.getFirst();
    }

    /** The tab strip shows on editor pages with at least two tabs. */
    private boolean editorStripShown() {
        return !isDashboard() && snapshot.page().layout() == AdminPanelRegistry.PageLayout.EDITOR
                && editorTabs().size() >= 2;
    }

    /** Tabs as text under the header; the open one is white with a purple underline. */
    private void buildEditorTabs() {
        if (!editorStripShown()) return;
        List<AdminPanelRegistry.EditorTab> tabs = editorTabs();
        AdminPanelRegistry.EditorTab current = currentEditorTab(tabs);
        int x = left + 12, y = top + HEADER_HEIGHT + 2;
        for (AdminPanelRegistry.EditorTab tab : tabs) {
            boolean selected = tab == current;
            int width = font.width(tab.label()) + 20;
            addRenderableWidget(AdminStyle.button(tab.label(), selected ? AdminStyle.Kind.TAB_SELECTED : AdminStyle.Kind.TAB,
                    ignored -> {
                        if (tab == current) return;
                        Runnable open = () -> {
                            editorTab = tab.id();
                            cardScroll.clear();
                            scroll = 0;
                            expandedSelect = null;
                            closeDropdown();
                            rebuildWidgets();
                        };
                        // Tabs that save their own content (form, graph, file) show the same quest: unsaved changes in
                        // one are saved or dropped before another opens, so no tab shows an outdated copy.
                        if (tabSaves.isEmpty() || !hasUnsavedChanges()) {
                            open.run();
                            return;
                        }
                        leave(() -> {
                            formValues.clear();
                            pendingAutoValues.clear();
                            codeFolds.reset("");
                            seedFormValues();
                            open.run();
                        });
                    }, x, y, width, EDITOR_TAB_STRIP - 2));
            x += width + 2;
        }
    }

    /** Title and wrapped hint of a row, and how far below the row's top its fields start. */
    private record RowText(boolean title, List<String> hint, int top) { }

    private RowText rowText(AdminPanelRegistry.AdminEntry entry, int width) {
        boolean fields = !entry.fields().isEmpty();
        String name = editorRowName(entry.title());
        boolean title = !name.isBlank() && !name.equalsIgnoreCase(editorSection(entry))
                && !name.equals("Item preview") && !bigEntityPreview(entry)
                && !(entry.fields().size() == 1 && entry.fields().getFirst().label().equalsIgnoreCase(name));
        int textWidth = fields || bigEntityPreview(entry) ? width
                : width - actionWidth(entry) - (entry.preview() != null ? 20 : 0) - 4;
        List<String> hint = entry.detail().isBlank() ? List.of() : wrap(entry.detail(), Math.max(40, textWidth), 6);
        int top = fields ? (title ? 11 : 0) + hint.size() * 10 + (title || !hint.isEmpty() ? 2 : 0) : 0;
        return new RowText(title, hint, top);
    }

    /** Words of {@code text} in lines of at most {@code width}; the last allowed line ends with … if cut. */
    private List<String> wrap(String text, int width, int maxLines) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\n")) wrapParagraph(paragraph, width, lines);
        for (int index = 0; index < lines.size(); index++) lines.set(index, trim(lines.get(index), width));
        if (lines.size() > maxLines) {
            List<String> cut = new ArrayList<>(lines.subList(0, maxLines));
            cut.set(maxLines - 1, trim(cut.get(maxLines - 1) + " …", width));
            return cut;
        }
        return lines;
    }

    private void wrapParagraph(String text, int width, List<String> lines) {
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = line.isEmpty() ? word : line + " " + word;
            if (font.width(candidate) <= width || line.isEmpty()) {
                line.setLength(0);
                line.append(candidate);
                continue;
            }
            lines.add(line.toString());
            line.setLength(0);
            line.append(word);
        }
        if (!line.isEmpty()) lines.add(line.toString());
    }

    /** A row with no fields whose preview is an entity: drawn large, as a preview card. */
    private static boolean bigEntityPreview(AdminPanelRegistry.AdminEntry entry) {
        return entry.fields().isEmpty() && entry.preview() != null && entry.preview().kind().equals("entity");
    }

    private int editorRowHeight(AdminPanelRegistry.AdminEntry entry, int width) {
        RowText text = rowText(entry, width);
        if (!entry.fields().isEmpty()) return text.top() + EDITOR_FIELD_ROW_HEIGHT;
        if (bigEntityPreview(entry)) return 125 + (text.hint().isEmpty() ? 0 : text.hint().size() * 10 + 2);
        if (entry.actions().size() == 1 && entry.actions().getFirst().wide()) return 24;
        int lines = (text.title() ? 1 : 0) + text.hint().size();
        return Math.max(24, lines * 10 + (text.title() ? 1 : 0) + 8);
    }

    /** Rows the page hides for now (the portal's coordinates only for Coordinates portals, and so on). */
    private boolean hiddenEditorRow(AdminPanelRegistry.AdminEntry entry) {
        if (entry.fields().stream().anyMatch(field -> field.id().equals("portal_target_x"))
                && !"Coordinates".equalsIgnoreCase(formValues.getOrDefault("portal_template", ""))) return true;
        return entry.fields().stream().anyMatch(field -> field.id().equals("portal_keep_inventory"))
                && ("Coordinates".equalsIgnoreCase(formValues.getOrDefault("portal_template", ""))
                || "Exit".equalsIgnoreCase(formValues.getOrDefault("portal_template", "")));
    }

    /**
     * Where every row of the open tab goes. A hand-placed tab puts its cards on the editor grid (see
     * AdminPanelRegistry.EditorTab) and scrolls inside a card when it is too full; a page without tabs stacks its
     * sections full width in page order and scrolls as a whole.
     */
    private List<EditorPlacement> editorPlacements() {
        List<EditorPlacement> placements = new ArrayList<>();
        editorBoxes.clear();
        editorHasMore = false;
        List<AdminPanelRegistry.AdminEntry> entries = snapshot.page().entries();
        List<AdminPanelRegistry.EditorTab> tabs = editorTabs();
        AdminPanelRegistry.EditorTab tab = currentEditorTab(tabs);
        int viewTop = contentTop();
        int viewBottom = top + panelHeight - FOOTER_HEIGHT;
        if (tab != null && !tab.cards().isEmpty()) {
            int gridLeft = left + GRID_PAD_X, gridTop = viewTop + GRID_PAD_Y;
            int gridWidth = panelWidth - GRID_PAD_X * 2, gridHeight = viewBottom - 8 - gridTop;
            double columnUnit = (gridWidth + GRID_GAP) / (double) AdminPanelRegistry.EDITOR_COLUMNS;
            double rowUnit = (gridHeight + GRID_GAP) / (double) AdminPanelRegistry.EDITOR_ROWS;
            for (AdminPanelRegistry.EditorCard card : tab.cards()) {
                int x0 = gridLeft + (int) Math.round(card.column() * columnUnit);
                int x1 = gridLeft + (int) Math.round((card.column() + card.columnSpan()) * columnUnit) - GRID_GAP;
                int y0 = gridTop + (int) Math.round(card.row() * rowUnit);
                int y1 = gridTop + (int) Math.round((card.row() + card.rowSpan()) * rowUnit) - GRID_GAP;
                int innerTop = y0 + EDITOR_BOX_HEADER, innerBottom = y1 - 6;
                List<Integer> rows = new ArrayList<>();
                List<Integer> heights = new ArrayList<>();
                int content = 0;
                for (int index = 0; index < entries.size(); index++) {
                    AdminPanelRegistry.AdminEntry entry = entries.get(index);
                    if (!editorSection(entry).equals(card.section()) || hiddenEditorRow(entry)) continue;
                    int height = editorRowHeight(entry, x1 - x0 - 18);
                    rows.add(index);
                    heights.add(height);
                    content += height + 4;
                }
                // A card whose section has nothing on this page (no danger zone, say) is left out.
                if (rows.isEmpty()) continue;
                int inner = innerBottom - innerTop;
                int scrolled = Math.max(0, Math.min(cardScroll.getOrDefault(card.section(), 0), Math.max(0, content - inner)));
                cardScroll.put(card.section(), scrolled);
                int y = innerTop - scrolled;
                for (int row = 0; row < rows.size(); row++) {
                    int height = heights.get(row);
                    boolean visible = y >= innerTop && y + height <= innerBottom;
                    placements.add(new EditorPlacement(rows.get(row), entries.get(rows.get(row)), x0, y, x1 - x0,
                            height, visible));
                    y += height + 4;
                }
                editorBoxes.add(new EditorBox(card.section(), x0, y0, x1 - x0, y1 - y0, content, inner, scrolled));
            }
            return placements;
        }
        // No hand-placed layout (or the "More" tab): sections stacked full width, in page order.
        List<String> only = tab == null ? null : missingSections(tabs);
        int x = left + 10, width = panelWidth - 20;
        int scrollPixels = scroll * EDITOR_SCROLL_STEP;
        int y = viewTop + 4 - scrollPixels;
        String current = null;
        int boxTop = 0;
        for (int index = 0; index < entries.size(); index++) {
            AdminPanelRegistry.AdminEntry entry = entries.get(index);
            if (hiddenEditorRow(entry)) continue;
            String section = editorSection(entry);
            if (only != null && !only.contains(section)) continue;
            if (!section.equals(current)) {
                if (current != null) {
                    editorBoxes.add(new EditorBox(current, x, boxTop, width, y + 2 - boxTop, 0, 0, 0));
                    y += 2 + 6;
                }
                current = section;
                boxTop = y;
                y += EDITOR_BOX_HEADER;
            }
            int height = editorRowHeight(entry, width - 18);
            boolean visible = y >= viewTop && y + height <= viewBottom;
            placements.add(new EditorPlacement(index, entry, x, y, width, height, visible));
            y += height + 4;
        }
        if (current != null) {
            editorBoxes.add(new EditorBox(current, x, boxTop, width, y + 2 - boxTop, 0, 0, 0));
            y += 2;
        }
        editorHasMore = y > viewBottom;
        return placements;
    }

    // Resolve an explicit framework section while retaining compatibility with older compound titles.
    private static String editorSection(AdminPanelRegistry.AdminEntry entry) {
        if (!entry.section().isBlank()) return entry.section();
        String title = entry.title();
        int delimiter = title.indexOf(" · ");
        return delimiter < 0 ? "Actions" : title.substring(0, delimiter);
    }

    // Extract the concise row name displayed when an editor entry contains only actions.
    private static String editorRowName(String title) {
        int delimiter = title.indexOf(" · ");
        return delimiter < 0 ? title : title.substring(delimiter + 3);
    }

    /**
     * Widths of a row's fields: short number fields narrow, selects and long text wider. A field never grows past
     * what its content needs, so a lone select doesn't stretch over a whole card.
     */
    private int[] fieldWidths(AdminPanelRegistry.AdminEntry entry, int available) {
        List<AdminPanelRegistry.AdminField> fields = entry.fields();
        int count = fields.size();
        double[] weights = new double[count];
        int[] caps = new int[count];
        double total = 0;
        for (int index = 0; index < count; index++) {
            AdminPanelRegistry.AdminField field = fields.get(index);
            int longest = field.suggestions().stream().mapToInt(value -> font.width(ekuzo.crazyworldprogression.config.Named.name(value))).max().orElse(0);
            switch (field.type()) {
                case SELECT -> {
                    weights[index] = 1.2;
                    caps[index] = Math.max(90, Math.max(longest, font.width(field.initialValue())) + 26);
                }
                case READ_ONLY -> {
                    weights[index] = 1.6;
                    caps[index] = Integer.MAX_VALUE;
                }
                default -> {
                    int length = field.maxLength();
                    weights[index] = length <= 4 ? 0.6 : length <= 16 ? 0.9 : length <= 48 ? 1.4 : 2.2;
                    caps[index] = length <= 4 ? 60 : length <= 16 ? 120 : Integer.MAX_VALUE;
                }
            }
            caps[index] = Math.max(caps[index], Math.min(220, font.width(field.label()) + 8));
            total += weights[index];
        }
        int space = Math.max(count * 30, available - (count - 1) * 6);
        int[] widths = new int[count];
        for (int index = 0; index < count; index++)
            widths[index] = Math.max(30, Math.min(caps[index], (int) (space * weights[index] / total)));
        // Room the capped fields left goes to the fields that can still grow.
        int used = 0;
        for (int width : widths) used += width;
        int left = space - used;
        for (int round = 0; round < 3 && left > 2; round++) {
            double growable = 0;
            for (int index = 0; index < count; index++) if (widths[index] < caps[index]) growable += weights[index];
            if (growable == 0) break;
            int given = 0;
            for (int index = 0; index < count; index++) {
                if (widths[index] >= caps[index]) continue;
                int extra = Math.min(caps[index] - widths[index], (int) (left * weights[index] / growable));
                widths[index] += extra;
                given += extra;
            }
            left -= given;
            if (given == 0) break;
        }
        return widths;
    }

    // Scroll status cards while leaving navigation and footer controls fixed.
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        mouseX /= panelRenderScale;
        mouseY /= panelRenderScale;
        if (searchOpen) return true;
        if (mouseX >= shellLeft && mouseX < shellLeft + SIDEBAR_WIDTH && mouseY >= navTop()) {
            int maxScroll = Math.max(0, navContentHeight - (navBottom() - navTop()));
            navScroll = Math.max(0, Math.min(maxScroll, navScroll - (int) Math.signum(verticalAmount) * NAV_ROW_HEIGHT * 2));
            return true;
        }
        if (graphShown()) {
            graphEditor.mouseScrolled(mouseX, mouseY, verticalAmount);
            return true;
        }
        if (!isDashboard() && snapshot.page().layout() == AdminPanelRegistry.PageLayout.EDITOR && !codeView()) {
            editorPlacements();
            // Over a card that holds more than it shows, the wheel scrolls that card.
            for (EditorBox box : editorBoxes) {
                if (box.contentHeight() <= box.innerHeight() || mouseX < box.x() || mouseX >= box.x() + box.width()
                        || mouseY < box.y() || mouseY >= box.y() + box.height()) continue;
                int next = Math.max(0, Math.min(box.contentHeight() - box.innerHeight(),
                        box.scrolled() - (int) Math.signum(verticalAmount) * 20));
                if (next != box.scrolled()) {
                    cardScroll.put(box.title(), next);
                    expandedSelect = null;
                    rebuildWidgets();
                }
                return true;
            }
            int previous = scroll;
            if (verticalAmount < 0 && editorHasMore) scroll++;
            else if (verticalAmount > 0) scroll = Math.max(0, scroll - 1);
            if (scroll != previous) rebuildWidgets();
            return true;
        }
        if (!isDashboard() && snapshot.page().layout() == AdminPanelRegistry.PageLayout.PREVIEW_CARDS) {
            previewPlacements();
            int previous = scroll;
            if (verticalAmount < 0 && previewHasMore) scroll++;
            else if (verticalAmount > 0) scroll = Math.max(0, scroll - 1);
            if (scroll != previous) rebuildWidgets();
            return true;
        }
        if (!isDashboard() && snapshot.page().entries().size() > visibleRows()) {
            int previous = scroll;
            scroll = Math.max(0, Math.min(snapshot.page().entries().size() - visibleRows(),
                    scroll + (verticalAmount < 0 ? 1 : -1)));
            if (scroll != previous) rebuildWidgets();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    // Accept the visible autocomplete candidate with Tab while a suggested field is focused.
    @Override
    public boolean keyPressed(KeyEvent event) {
        if (searchOpen) {
            switch (event.key()) {
                case GLFW.GLFW_KEY_ESCAPE -> {
                    closeSearch();
                    return true;
                }
                case GLFW.GLFW_KEY_DOWN -> {
                    if (!searchHits.isEmpty()) searchSelected = (searchSelected + 1) % searchHits.size();
                    return true;
                }
                case GLFW.GLFW_KEY_UP -> {
                    if (!searchHits.isEmpty())
                        searchSelected = (searchSelected + searchHits.size() - 1) % searchHits.size();
                    return true;
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                    openSearchHit(searchSelected);
                    return true;
                }
                default -> {
                    return super.keyPressed(event);
                }
            }
        }
        boolean control = event.hasControlDownWithQuirk();
        // Ctrl+S saves on every page, the script editor included.
        if (control && event.key() == GLFW.GLFW_KEY_S && !isDashboard()) {
            closeDropdown();
            save();
            return true;
        }
        // Ctrl+F searches everything, except inside the script editor, which has its own find.
        boolean inCode = codeBox != null && (codeBox.isFocused() || codeFindBox != null && codeFindBox.isFocused());
        if (control && event.key() == GLFW.GLFW_KEY_F && !inCode) {
            openSearch();
            return true;
        }
        if (graphShown() && !dropdownVisible() && graphEditor.keyPressed(event.key(), getFocused() instanceof EditBox))
            return true;
        if (codeBox != null && codeFindBox != null && codeFindBox.visible && codeFindBox.isFocused()
                && codeFindKey(event)) return true;
        if (codeBox != null && codeBox.isFocused() && !updateCodeMatches().isEmpty()) {
            switch (event.key()) {
                case GLFW.GLFW_KEY_DOWN -> {
                    codeMatchIndex = (codeMatchIndex + 1) % codeMatches.size();
                    return true;
                }
                case GLFW.GLFW_KEY_UP -> {
                    codeMatchIndex = (codeMatchIndex + codeMatches.size() - 1) % codeMatches.size();
                    return true;
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_TAB -> {
                    acceptCodeMatch(codeMatchIndex);
                    return true;
                }
                case GLFW.GLFW_KEY_ESCAPE -> {
                    codeDismissedKey = codeMatchKey;
                    codeMatches = List.of();
                    return true;
                }
                default -> { }
            }
        }
        if (codeBox != null && codeBox.isFocused() && codeShortcut(event)) return true;
        if (event.key() == GLFW.GLFW_KEY_TAB && codeBox != null && codeBox.isFocused()) {
            completeCode();
            return true;
        }
        if (dropdownVisible()) {
            switch (event.key()) {
                case GLFW.GLFW_KEY_DOWN -> {
                    dropdownIndex = (dropdownIndex + 1) % dropdownMatches.size();
                    return true;
                }
                case GLFW.GLFW_KEY_UP -> {
                    dropdownIndex = (dropdownIndex + dropdownMatches.size() - 1) % dropdownMatches.size();
                    return true;
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_TAB -> {
                    acceptDropdown(dropdownIndex);
                    return true;
                }
                case GLFW.GLFW_KEY_ESCAPE -> {
                    closeDropdown();
                    return true;
                }
                default -> { }
            }
        }
        if (event.key() == GLFW.GLFW_KEY_TAB) {
            for (Map.Entry<String, EditBox> entry : editBoxes.entrySet()) {
                EditBox box = entry.getValue();
                if (!box.isFocused()) continue;
                String match = completion(fieldDefinitions.get(entry.getKey()), box.getValue());
                if (match != null) {
                    box.setValue(match);
                    box.moveCursorToEnd(false);
                    return true;
                }
            }
        }
        return super.keyPressed(event);
    }

    /**
     * Tab in the source editor: completes a command or condition together with its required inputs, completes an
     * input name inside a call, adds a missing required input, or jumps to the next input. Otherwise indents.
     */
    private void completeCode() {
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        if (yamlCode()) {
            field.insertText("  ");
            return;
        }
        String source = field.value();
        int cursor = field.cursor();
        CodeInsertion insertion = pendingInsertion(source, cursor);
        if (insertion != null) {
            field.insertText(insertion.text());
            if (insertion.valueOffset() >= 0)
                selectValue(field, cursor + insertion.valueOffset(),
                        cursor + insertion.valueOffset() + insertion.template().length(), insertion.template());
            else if (insertion.cursorInParens()) field.seekCursor(Whence.RELATIVE, -1);
            return;
        }
        ScriptSignatures.Context context = ScriptSignatures.at(source, cursor);
        if (context.callOpen() >= 0 && nextInput(field, source, cursor, context.signature().condition())) return;
        field.insertText("    ");
    }

    /**
     * Text Tab would insert at the cursor: a command or condition with its required inputs, or an input name with
     * its value. {@code valueOffset} is where the value to select starts in {@code text}, or -1.
     */
    private record CodeInsertion(String text, int valueOffset, String template, boolean cursorInParens) { }

    /** What Tab would insert here, or null when Tab jumps to the next input or indents instead. */
    private static CodeInsertion pendingInsertion(String source, int cursor) {
        ScriptSignatures.Context context = ScriptSignatures.at(source, cursor);
        if (context.callOpen() >= 0) return context.prefix() == null ? null : inputInsertion(context);
        int start = cursor;
        while (start > 0 && (Character.isLowerCase(source.charAt(start - 1))
                || source.charAt(start - 1) == '_')) start--;
        if (start == cursor) return null;
        String prefix = source.substring(start, cursor);
        int lineStart = source.lastIndexOf('\n', start - 1) + 1;
        String before = source.substring(lineStart, start).trim();
        boolean conditions = before.equals("if") || before.equals("while")
                || before.startsWith("if ") || before.startsWith("while ")
                || before.endsWith(" and") || before.endsWith(" or") || before.endsWith("not");
        // Only the first word of a line can be a command; later words (script IDs, values) are not completed.
        if (!conditions && !before.isEmpty()) return null;
        Map<String, ScriptSignatures.Signature> table = conditions ? ScriptSignatures.CONDITIONS : ScriptSignatures.COMMANDS;
        ScriptSignatures.Signature match = table.containsKey(prefix) ? table.get(prefix) : table.keySet().stream()
                .sorted().filter(value -> value.startsWith(prefix)).findFirst().map(table::get).orElse(null);
        if (match == null) return null;
        String rest = match.name().substring(prefix.length());
        if (cursor < source.length() && source.charAt(cursor) == '(')
            return rest.isEmpty() ? null : new CodeInsertion(rest, -1, null, false);
        if (match.block()) return new CodeInsertion(rest + " ", -1, null, false);
        StringBuilder call = new StringBuilder(rest).append('(');
        int firstValue = -1;
        for (ScriptSignatures.Arg arg : match.inserted()) {
            if (call.charAt(call.length() - 1) != '(') call.append(", ");
            if (!match.condition()) call.append(arg.name()).append('=');
            if (firstValue < 0) firstValue = call.length();
            call.append(arg.template());
        }
        call.append(')');
        return new CodeInsertion(call.toString(), firstValue,
                firstValue < 0 ? null : match.inserted().getFirst().template(),
                firstValue < 0 && !match.optional().isEmpty());
    }

    /** The input name typed inside a call, completed; on an empty one, the first missing required input. */
    private static CodeInsertion inputInsertion(ScriptSignatures.Context context) {
        String prefix = context.prefix();
        ScriptSignatures.Signature signature = context.signature();
        List<ScriptSignatures.Arg> candidates = new ArrayList<>(signature.required());
        if (!prefix.isEmpty()) candidates.addAll(signature.optional());
        for (ScriptSignatures.Arg arg : candidates) {
            if (context.usedArgs().contains(arg.name()) || !arg.name().startsWith(prefix)) continue;
            // An alternative of a "one of" input that is already written would be invalid.
            if (arg.oneOf() != null && signature.satisfied(arg, context.usedArgs())) continue;
            String text = arg.name().substring(prefix.length()) + "=" + arg.template();
            return new CodeInsertion(text, text.length() - arg.template().length(), arg.template(), false);
        }
        return null;
    }

    /**
     * Values matching what is typed inside the quotes of an input that has a value list, such as sound IDs.
     * Recomputed only when the typed text or the input changes.
     */
    private List<String> updateCodeMatches() {
        if (codeBox == null || !codeBox.isFocused() || yamlCode()) return codeMatches = List.of();
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        String source = field.value();
        int cursor = field.cursor();
        ScriptSignatures.Context context = ScriptSignatures.at(source, cursor);
        ScriptSignatures.Arg arg = context.currentArg();
        if (context.stringStart() < 0 || arg == null || arg.values() == null || field.hasSelection()) {
            codeMatchKey = "";
            return codeMatches = List.of();
        }
        String typed = source.substring(context.stringStart(), cursor);
        String key = arg.values() + "\u0000" + context.stringStart() + "\u0000" + typed;
        if (key.equals(codeMatchKey)) return codeMatches;
        codeMatchKey = key;
        codeMatchIndex = 0;
        if (key.equals(codeDismissedKey)) return codeMatches = List.of();
        codeDismissedKey = null;
        String whole = source.substring(context.stringStart(), ScriptSignatures.stringEnd(source, context.stringStart()));
        List<String> values = codeValues(arg.values(), source);
        codeMatches = typed.isBlank() || values.contains(whole) && whole.equals(typed) ? List.of()
                : ScriptSignatures.rank(values, typed, CODE_MATCH_ROWS);
        return codeMatches;
    }

    /** IDs for one value list: from the client's registries, the script itself, or what the server sent. */
    private List<String> codeValues(String list, String source) {
        if (ScriptSignatures.SCRIPT_VALUES.contains(list)) return ScriptSignatures.scriptValues(list, source);
        // Server lists can carry names: the editor offers and inserts the names (saving turns them into IDs).
        if (!ScriptSignatures.CLIENT_VALUES.contains(list))
            return withRegistryNames(codeValues.getOrDefault(list, List.of())).stream().map(ekuzo.crazyworldprogression.config.Named::name).toList();
        if (list.equals("item") || list.equals("entity"))
            return scriptLists(List.of()).get(list).stream().map(ekuzo.crazyworldprogression.config.Named::name).toList();
        return CLIENT_VALUE_CACHE.computeIfAbsent(list, ignored -> {
            var registry = switch (list) {
                case "sound" -> BuiltInRegistries.SOUND_EVENT.keySet();
                case "effect" -> BuiltInRegistries.MOB_EFFECT.keySet();
                case "particle" -> BuiltInRegistries.PARTICLE_TYPE.keySet();
                case "item" -> BuiltInRegistries.ITEM.keySet();
                case "block" -> BuiltInRegistries.BLOCK.keySet();
                default -> BuiltInRegistries.ENTITY_TYPE.keySet();
            };
            return registry.stream().map(Identifier::toString).sorted().toList();
        });
    }

    /** Replaces the whole quoted value with the chosen ID and puts the cursor after the closing quote. */
    private void acceptCodeMatch(int row) {
        if (row < 0 || row >= codeMatches.size()) return;
        String value = codeMatches.get(row);
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        String source = field.value();
        ScriptSignatures.Context context = ScriptSignatures.at(source, field.cursor());
        if (context.stringStart() < 0) return;
        int end = ScriptSignatures.stringEnd(source, context.stringStart());
        field.setSelecting(false);
        field.seekCursor(Whence.ABSOLUTE, context.stringStart());
        field.setSelecting(true);
        field.seekCursor(Whence.ABSOLUTE, end);
        field.setSelecting(false);
        field.insertText(value);
        String updated = field.value();
        int cursor = field.cursor();
        if (cursor < updated.length() && (updated.charAt(cursor) == '"' || updated.charAt(cursor) == '\''))
            field.seekCursor(Whence.RELATIVE, 1);
        codeMatches = List.of();
        codeDismissedKey = null;
    }

    /** Screen position of the text cursor's line, or null when it is scrolled out of view. */
    private int[] codeCursorPosition() {
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        int lineIndex = field.getLineAtCursor();
        int lineBegin = CodeLines.begin(field, lineIndex);
        int y = codeBox.getY() + CODE_BOX_PADDING + lineIndex * font.lineHeight - (int) codeBox.scrollAmount();
        if (y < codeBox.getY() + 2 || y + font.lineHeight > codeBox.getY() + codeBox.getHeight() - 2) return null;
        int x = codeBox.getX() + CODE_BOX_PADDING + font.width(field.value().substring(lineBegin, field.cursor()));
        return new int[] {x, y};
    }

    private int codeMatchWidth() { return 230; }

    /** Top-left of the value list: below the cursor's line, or above it near the bottom of the editor. */
    private int[] codeMatchOrigin() {
        int[] cursor = codeCursorPosition();
        if (cursor == null) return null;
        int height = codeMatches.size() * DROPDOWN_ROW_HEIGHT;
        int x = Math.min(cursor[0], codeBox.getX() + codeBox.getWidth() - codeMatchWidth());
        // Suggestions always open downward, below the line being typed.
        int y = cursor[1] + font.lineHeight + 2;
        return new int[] {Math.max(codeBox.getX(), x), y};
    }

    private int codeMatchRowAt(double mouseX, double mouseY) {
        if (codeBox == null || updateCodeMatches().isEmpty()) return -1;
        int[] origin = codeMatchOrigin();
        if (origin == null || mouseX < origin[0] || mouseX >= origin[0] + codeMatchWidth() || mouseY < origin[1]) return -1;
        int row = (int) (mouseY - origin[1]) / DROPDOWN_ROW_HEIGHT;
        return row < codeMatches.size() ? row : -1;
    }

    private void renderCodeMatches(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (codeBox == null || updateCodeMatches().isEmpty()) return;
        int[] origin = codeMatchOrigin();
        if (origin == null) return;
        int x = origin[0], y = origin[1], width = codeMatchWidth();
        int height = codeMatches.size() * DROPDOWN_ROW_HEIGHT;
        graphics.fill(x - 1, y - 1, x + width + 1, y + height + 1, 0xFF7C5CDA);
        graphics.fill(x, y, x + width, y + height, 0xF0101318);
        int hovered = codeMatchRowAt(mouseX, mouseY);
        for (int row = 0; row < codeMatches.size(); row++) {
            int rowY = y + row * DROPDOWN_ROW_HEIGHT;
            if (row == codeMatchIndex || row == hovered)
                graphics.fill(x, rowY, x + width, rowY + DROPDOWN_ROW_HEIGHT,
                        row == codeMatchIndex ? 0xFF33294D : 0xFF242A35);
            graphics.text(font, Component.literal(trim(codeMatches.get(row), width - 8)), x + 4, rowY + 5,
                    0xFFF0F1F3, false);
        }
    }

    /**
     * Shows what Tab would insert as faded text at the cursor. Text after the cursor on that line moves right
     * behind it, the way it will after Tab.
     */
    private void renderCodeGhost(GuiGraphicsExtractor graphics) {
        if (codeBox == null || !codeBox.isFocused()) return;
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        if (field.hasSelection()) return;
        String source = field.value();
        int cursor = field.cursor();
        CodeInsertion insertion = pendingInsertion(source, cursor);
        if (insertion == null || insertion.text().isEmpty()) return;
        int lineIndex = field.getLineAtCursor();
        int lineBegin = CodeLines.begin(field, lineIndex), lineEnd = CodeLines.end(field, lineIndex);
        int innerLeft = codeBox.getX() + CODE_BOX_PADDING;
        int innerRight = codeBox.getX() + codeBox.getWidth() - CODE_BOX_PADDING;
        int y = codeBox.getY() + CODE_BOX_PADDING + lineIndex * font.lineHeight - (int) codeBox.scrollAmount();
        if (y < codeBox.getY() + 2 || y + font.lineHeight > codeBox.getY() + codeBox.getHeight() - 2) return;
        int x = innerLeft + font.width(source.substring(lineBegin, cursor));
        String after = source.substring(cursor, Math.max(cursor, lineEnd));
        String ghost = font.plainSubstrByWidth(insertion.text(), Math.max(0, innerRight - x));
        if (ghost.isEmpty()) return;
        // Cover the text after the cursor, then draw the suggestion and that text again behind it.
        graphics.fill(x + 1, y - 1, innerRight, y + font.lineHeight, 0xFF000000);
        graphics.text(font, Component.literal(ghost), x + GHOST_GAP, y, 0x88B8B8C8, false);
        int afterX = x + GHOST_GAP + font.width(ghost);
        if (!after.isEmpty() && afterX < innerRight)
            graphics.text(font, Component.literal(font.plainSubstrByWidth(after, innerRight - afterX)), afterX, y,
                    0xFFE0E0E0, false);
    }

    /**
     * Moves to the next input of the current call (or the next coordinate inside a position) and selects its value,
     * or past the call's closing parenthesis when the cursor is on its last input.
     */
    private static boolean nextInput(MultilineTextField field, String source, int cursor, boolean positional) {
        int lineStart = source.lastIndexOf('\n', cursor - 1) + 1;
        int lineEnd = source.indexOf('\n', cursor);
        if (lineEnd < 0) lineEnd = source.length();
        char quote = 0;
        boolean escaped = false;
        java.util.ArrayDeque<Character> open = new java.util.ArrayDeque<>();
        for (int index = lineStart; index < cursor; index++) {
            char c = source.charAt(index);
            if (escaped) { escaped = false; continue; }
            if (quote != 0) { if (c == '\\') escaped = true; else if (c == quote) quote = 0; continue; }
            if (c == '"' || c == '\'') quote = c;
            else if (c == '(' || c == '{' || c == '[') open.push(c);
            else if ((c == ')' || c == '}' || c == ']') && !open.isEmpty()) open.pop();
        }
        int depth = 0;
        for (char c : open) { if (c == '(') break; depth++; }
        int braces = depth;
        for (int index = cursor; index < lineEnd; index++) {
            char c = source.charAt(index);
            if (escaped) { escaped = false; continue; }
            if (quote != 0) { if (c == '\\') escaped = true; else if (c == quote) quote = 0; continue; }
            if (c == '"' || c == '\'') quote = c;
            else if (c == '(' || c == '{' || c == '[') depth++;
            else if (c == '}' || c == ']') depth--;
            else if (c == ')') {
                if (depth == 0) {
                    field.seekCursor(Whence.ABSOLUTE, index + 1);
                    return true;
                }
                depth--;
            } else if (c == ',' && (depth == 0 || depth == braces && braces > 0)) {
                int mark = depth == 0 && positional ? index : source.indexOf(depth == 0 ? '=' : ':', index);
                if (mark < 0 || mark >= lineEnd) return false;
                int valueStart = mark + 1;
                while (valueStart < lineEnd && source.charAt(valueStart) == ' ') valueStart++;
                int valueEnd = valueEnd(source, valueStart, lineEnd);
                selectValue(field, valueStart, valueEnd, source.substring(valueStart, valueEnd));
                return true;
            }
        }
        return false;
    }

    /** End of the value starting at {@code start}: the next comma or closing bracket outside quotes and nesting. */
    private static int valueEnd(String source, int start, int lineEnd) {
        int depth = 0;
        char quote = 0;
        boolean escaped = false;
        for (int index = start; index < lineEnd; index++) {
            char c = source.charAt(index);
            if (escaped) { escaped = false; continue; }
            if (quote != 0) { if (c == '\\') escaped = true; else if (c == quote) quote = 0; continue; }
            if (c == '"' || c == '\'') quote = c;
            else if (c == '(' || c == '{' || c == '[') depth++;
            else if (c == ')' || c == '}' || c == ']') { if (depth == 0) return trimEnd(source, start, index); depth--; }
            else if (c == ',' && depth == 0) return trimEnd(source, start, index);
        }
        return trimEnd(source, start, lineEnd);
    }

    private static int trimEnd(String source, int start, int end) {
        while (end > start && source.charAt(end - 1) == ' ') end--;
        return end;
    }

    /**
     * Puts the cursor into a value so typing replaces it: between empty quotes, over a quoted word, over the first
     * coordinate of a position, or over the whole value.
     */
    private static void selectValue(MultilineTextField field, int start, int end, String value) {
        int from = start, to = end;
        if (value.startsWith("\"") && value.length() >= 2 && value.endsWith("\"")) { from = start + 1; to = end - 1; }
        else if (value.startsWith("{")) {
            int colon = value.indexOf(':');
            if (colon >= 0) {
                from = start + colon + 1;
                to = valueEnd(field.value(), from, end);
            }
        }
        field.setSelecting(false);
        field.seekCursor(Whence.ABSOLUTE, from);
        if (to > from) {
            field.setSelecting(true);
            field.seekCursor(Whence.ABSOLUTE, to);
            field.setSelecting(false);
        }
    }

    // ---- Source editor: colors, problems, undo, find, comments and indentation ----

    /** YAML colors: comments, keys, list dashes, numbers, booleans and quoted text. */
    private static List<ScriptEditorText.Span> yamlHighlight(String line) {
        List<ScriptEditorText.Span> spans = new ArrayList<>();
        int length = line.length();
        int comment = -1;
        boolean quoted = false;
        char quote = 0;
        for (int i = 0; i < length; i++) {
            char c = line.charAt(i);
            if (quoted) { if (c == quote) quoted = false; continue; }
            if (c == '"' || c == '\'') { quoted = true; quote = c; continue; }
            if (c == '#' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) { comment = i; break; }
        }
        int end = comment < 0 ? length : comment;
        int index = 0;
        while (index < end && line.charAt(index) == ' ') index++;
        if (index < end && line.charAt(index) == '-' && (index + 1 == end || line.charAt(index + 1) == ' ')) {
            spans.add(new ScriptEditorText.Span(0, index + 1, ScriptEditorText.Kind.KEYWORD));
            index++;
        } else if (index > 0) spans.add(new ScriptEditorText.Span(0, index, ScriptEditorText.Kind.TEXT));
        int colon = -1;
        for (int i = index; i < end; i++) {
            char c = line.charAt(i);
            if (c == '"' || c == '\'' || c == '{' || c == '[') break;
            if (c == ':' && (i + 1 == end || line.charAt(i + 1) == ' ')) { colon = i; break; }
        }
        if (colon > index) {
            spans.add(new ScriptEditorText.Span(index, colon, ScriptEditorText.Kind.ARGUMENT));
            index = colon;
        }
        if (index < end) {
            String value = line.substring(index, end).replaceFirst("^:", "").trim();
            ScriptEditorText.Kind kind = value.startsWith("\"") || value.startsWith("'") ? ScriptEditorText.Kind.STRING
                    : value.matches("-?[0-9]+(\\.[0-9]+)?") ? ScriptEditorText.Kind.NUMBER
                    : value.equals("true") || value.equals("false") ? ScriptEditorText.Kind.KEYWORD
                    : ScriptEditorText.Kind.TEXT;
            spans.add(new ScriptEditorText.Span(index, end, kind));
        }
        if (comment >= 0) spans.add(new ScriptEditorText.Span(comment, length, ScriptEditorText.Kind.COMMENT));
        return spans;
    }

    /** The first YAML syntax problem in the text, with its line, or null. */
    private static ScriptEditorText.Problem yamlProblem(String source) {
        try {
            new org.yaml.snakeyaml.Yaml(new org.yaml.snakeyaml.constructor.SafeConstructor(
                    new org.yaml.snakeyaml.LoaderOptions())).load(source);
            return null;
        } catch (org.yaml.snakeyaml.error.MarkedYAMLException exception) {
            var mark = exception.getProblemMark();
            String problem = exception.getProblem() == null ? "YAML error" : exception.getProblem();
            return new ScriptEditorText.Problem(mark == null ? -1 : mark.getLine() + 1, problem);
        } catch (RuntimeException exception) {
            return new ScriptEditorText.Problem(-1, exception.getMessage() == null ? "YAML error" : exception.getMessage());
        }
    }

    private static int codeColor(ScriptEditorText.Kind kind) {
        return switch (kind) {
            case KEYWORD -> 0xFFC586C0;
            case COMMAND -> 0xFFDCDCAA;
            case CONDITION -> 0xFF4EC9B0;
            case ARGUMENT -> 0xFF9CDCFE;
            case STRING -> 0xFFCE9178;
            case NUMBER -> 0xFFB5CEA8;
            case COMMENT -> 0xFF6A9955;
            case TEXT -> 0xFFD4D4D4;
        };
    }

    /** Color spans and indent guide depth of every display line, recomputed when the text changes. */
    private void updateCodeLayout(String value) {
        if (value == codeLayoutValue) return;
        codeLayoutValue = value;
        String[] lines = value.split("\n", -1);
        codeSpans = new ArrayList<>(lines.length);
        codeGuides = new int[lines.length];
        boolean yaml = yamlCode();
        for (String line : lines) codeSpans.add(yaml ? yamlHighlight(line) : ScriptEditorText.highlight(line));
        int next = 0;
        for (int line = lines.length - 1; line >= 0; line--) {
            if (lines[line].isBlank()) codeGuides[line] = next;
            else codeGuides[line] = next = ScriptEditorText.indent(lines[line]) / (yaml ? 2 : 4);
        }
        // A blank line takes the smaller depth of the lines around it.
        int previous = 0;
        for (int line = 0; line < lines.length; line++) {
            if (lines[line].isBlank()) codeGuides[line] = Math.min(codeGuides[line], previous);
            else previous = codeGuides[line];
        }
    }

    /**
     * Draws the source text in color over the editor, with indent guides, find matches, the selection, the cursor
     * and a red underline on the line of a load error. Minecraft's own text is drawn first and covered.
     */
    private void renderCodeText(GuiGraphicsExtractor graphics) {
        if (codeBox == null) return;
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        String value = field.value();
        if (value.isEmpty()) return;
        updateCodeLayout(value);
        int left = codeBox.getX() + 1, topEdge = codeBox.getY() + 1;
        int right = codeBox.getX() + codeBox.getWidth() - 1, bottom = codeBox.getY() + codeBox.getHeight() - 1;
        int innerLeft = codeBox.getX() + CODE_BOX_PADDING;
        int scroll = (int) codeBox.scrollAmount();
        int indentWidth = font.width(ScriptEditorText.INDENT);
        List<Integer> matches = codeFindMode == 1 ? ScriptEditorText.find(value, codeFindText) : List.of();
        int errorLine = codeProblem != null && codeProblem.line() > 0 ? codeFolds.displayLineFor(codeProblem.line()) : -1;
        int selectionBegin = CodeLines.selectionBegin(field), selectionEnd = CodeLines.selectionEnd(field);
        boolean cursorShown = codeBox.isFocused() && (Util.getMillis() / 500L) % 2L == 0L;
        int cursor = field.cursor(), cursorRow = field.getLineAtCursor();
        graphics.enableScissor(left, topEdge, right, bottom);
        graphics.fill(left, topEdge, right, bottom, 0xFF000000);
        int line = 0, scanned = 0, lineStart = 0;
        for (int row = 0; row < field.getLineCount(); row++) {
            int begin = CodeLines.begin(field, row), end = CodeLines.end(field, row);
            for (; scanned < begin; scanned++) {
                if (value.charAt(scanned) == '\n') {
                    line++;
                    lineStart = scanned + 1;
                }
            }
            int y = codeBox.getY() + CODE_BOX_PADDING + row * font.lineHeight - scroll;
            if (y + font.lineHeight < topEdge || y > bottom) continue;
            boolean firstRow = begin == lineStart;
            if (firstRow && line < codeGuides.length)
                for (int level = 0; level < codeGuides[line]; level++)
                    graphics.fill(innerLeft + level * indentWidth, y - 1, innerLeft + level * indentWidth + 1,
                            y + font.lineHeight, 0xFF2A2F3A);
            for (int match : matches) {
                int matchEnd = match + codeFindText.length();
                if (matchEnd <= begin || match >= end) continue;
                int from = Math.max(match, begin), to = Math.min(matchEnd, end);
                graphics.fill(innerLeft + font.width(value.substring(begin, from)), y - 1,
                        innerLeft + font.width(value.substring(begin, to)) + 1, y + font.lineHeight, 0xFF5A4A1E);
            }
            if (line < codeSpans.size()) {
                int x = innerLeft;
                for (ScriptEditorText.Span span : codeSpans.get(line)) {
                    int from = Math.max(lineStart + span.start(), begin), to = Math.min(lineStart + span.end(), end);
                    if (from >= to) continue;
                    String piece = value.substring(from, to);
                    graphics.text(font, piece, x, y, codeColor(span.kind()), true);
                    x += font.width(piece);
                }
            }
            if (line == errorLine && end > begin) {
                int from = innerLeft + font.width(value.substring(begin, Math.min(end,
                        begin + ScriptEditorText.indent(value.substring(begin, end)))));
                graphics.fill(from, y + font.lineHeight - 1, innerLeft + font.width(value.substring(begin, end)),
                        y + font.lineHeight, 0xFFFF5555);
            }
            if (selectionEnd > selectionBegin && selectionBegin <= end && selectionEnd >= begin) {
                int from = innerLeft + font.width(value.substring(begin, Math.max(begin, selectionBegin)));
                int to = selectionEnd > end ? right - 3
                        : innerLeft + font.width(value.substring(begin, Math.min(end, selectionEnd)));
                if (to > from) graphics.textHighlight(from, y, to, y + font.lineHeight, true);
            }
            if (cursorShown && row == cursorRow) {
                int x = innerLeft + font.width(value.substring(begin, cursor));
                graphics.fill(x, y - 1, x + 1, y + font.lineHeight, 0xFFD0D0D0);
            }
        }
        graphics.disableScissor();
    }

    /** Checks the script on the client a moment after the last edit, the same way the server loads it. */
    private void updateCodeProblem() {
        if (codeBox == null || Util.getMillis() - codeLastEditAt < 300L) return;
        String source = codeFolds.source();
        if (source.equals(codeProblemSource)) return;
        codeProblemSource = source;
        if (yamlCode()) {
            codeProblem = yamlProblem(source);
            return;
        }
        try {
            CODE_CHECK.decode(source);
            codeProblem = null;
        } catch (RuntimeException exception) {
            codeProblem = ScriptEditorText.problem(exception.getMessage());
        }
    }

    private void recordCodeEdit() {
        long now = Util.getMillis();
        if (codeLastState != null && (codeBreakUndo || now - codeLastEditAt > 800L)) {
            codeUndo.add(codeLastState);
            if (codeUndo.size() > 200) codeUndo.removeFirst();
            codeRedo.clear();
        }
        codeBreakUndo = false;
        codeLastEditAt = now;
        codeLastState = codeSnapshot();
    }

    private CodeSnapshot codeSnapshot() {
        return new CodeSnapshot(codeFolds.state(), ((MultiLineEditBoxAccessor) codeBox).cwp$textField().cursor());
    }

    private void undoCode(boolean redo) {
        List<CodeSnapshot> from = redo ? codeRedo : codeUndo, to = redo ? codeUndo : codeRedo;
        if (from.isEmpty()) return;
        to.add(codeSnapshot());
        CodeSnapshot snapshot = from.removeLast();
        codeFolds.restore(snapshot.folds());
        showCodeDisplay(snapshot.cursor(), snapshot.cursor());
        formValues.put(codeSourceId, codeFolds.source());
        codeLastState = snapshot;
        codeLastEditAt = 0L;
    }

    /** Puts the folds' display into the editor without recording an edit, then sets the selection. */
    private void showCodeDisplay(int anchor, int cursor) {
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        double scroll = codeBox.scrollAmount();
        codeFoldUpdating = true;
        try {
            codeBox.setValue(codeFolds.display());
        } finally {
            codeFoldUpdating = false;
        }
        codeBox.setScrollAmount(scroll);
        selectCode(field, anchor, cursor);
    }

    private static void selectCode(MultilineTextField field, int anchor, int cursor) {
        int length = field.value().length();
        field.setSelecting(false);
        field.seekCursor(Whence.ABSOLUTE, Math.max(0, Math.min(anchor, length)));
        field.setSelecting(true);
        field.seekCursor(Whence.ABSOLUTE, Math.max(0, Math.min(cursor, length)));
        field.setSelecting(false);
    }

    /** Replaces the editor text as one undo step and selects the edit's selection. */
    private void applyCodeEdit(ScriptEditorText.Edit edit) {
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        if (edit.text().equals(field.value())) {
            selectCode(field, edit.anchor(), edit.cursor());
            return;
        }
        double scroll = codeBox.scrollAmount();
        codeBreakUndo = true;
        codeBox.setValue(edit.text());
        codeBox.setScrollAmount(scroll);
        selectCode(field, edit.anchor(), edit.cursor());
        codeBreakUndo = true;
        codeLastState = codeSnapshot();
    }

    private int codeAnchor(MultilineTextField field) {
        int begin = CodeLines.selectionBegin(field), end = CodeLines.selectionEnd(field);
        return field.cursor() == begin ? end : begin;
    }

    /** Editor shortcuts. Returns true when the key was used. */
    private boolean codeShortcut(KeyEvent event) {
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        boolean control = event.hasControlDownWithQuirk(), shift = event.hasShiftDown();
        int key = event.key();
        if (codeChordUntil > Util.getMillis()) {
            if (key == GLFW.GLFW_KEY_LEFT_CONTROL || key == GLFW.GLFW_KEY_RIGHT_CONTROL
                    || key == GLFW.GLFW_KEY_LEFT_SUPER || key == GLFW.GLFW_KEY_RIGHT_SUPER) return true;
            codeChordUntil = 0L;
            codeSwallowChar = !control;
            switch (key) {
                case GLFW.GLFW_KEY_C -> applyCodeEdit(ScriptEditorText.comment(field.value(), codeAnchor(field),
                        field.cursor(), true));
                case GLFW.GLFW_KEY_U -> applyCodeEdit(ScriptEditorText.comment(field.value(), codeAnchor(field),
                        field.cursor(), false));
                case GLFW.GLFW_KEY_0 -> {
                    int cursor = codeFolds.foldAll(field.cursor());
                    showCodeDisplay(cursor, cursor);
                    codeLastState = codeSnapshot();
                }
                case GLFW.GLFW_KEY_J -> {
                    int cursor = codeFolds.unfoldAll(field.cursor());
                    showCodeDisplay(cursor, cursor);
                    codeLastState = codeSnapshot();
                }
                default -> codeSwallowChar = false;
            }
            return true;
        }
        if (control && key == GLFW.GLFW_KEY_K) {
            codeChordUntil = Util.getMillis() + 2000L;
            return true;
        }
        if (control && (key == GLFW.GLFW_KEY_Z || key == GLFW.GLFW_KEY_Y)) {
            undoCode(key == GLFW.GLFW_KEY_Y || shift);
            return true;
        }
        if (control && (key == GLFW.GLFW_KEY_F || key == GLFW.GLFW_KEY_G)) {
            openCodeFind(key == GLFW.GLFW_KEY_F ? 1 : 2);
            return true;
        }
        if (control && key == GLFW.GLFW_KEY_P) {
            insertCodePosition(shift);
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB && (shift || CodeLines.selectionBegin(field) < CodeLines.selectionEnd(field)
                && field.value().substring(CodeLines.selectionBegin(field), CodeLines.selectionEnd(field)).contains("\n"))) {
            applyCodeEdit(ScriptEditorText.indent(field.value(), codeAnchor(field), field.cursor(), shift));
            return true;
        }
        if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) && !control) {
            field.insertText(ScriptEditorText.newline(field.value(), CodeLines.selectionBegin(field)));
            return true;
        }
        return false;
    }

    /**
     * Ctrl+P types the position of the block you look at (up to 64 blocks away), Ctrl+Shift+P the block you stand in.
     * Inside an existing position, it replaces that position.
     */
    private void insertCodePosition(boolean standing) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;
        BlockPos pos = minecraft.player.blockPosition();
        if (!standing && minecraft.getCameraEntity() != null) {
            HitResult hit = minecraft.getCameraEntity().pick(64.0, 1.0F, false);
            if (hit instanceof BlockHitResult block && hit.getType() != HitResult.Type.MISS) pos = block.getBlockPos();
        }
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        if (yamlCode()) {
            codeBreakUndo = true;
            field.insertText("{x: " + pos.getX() + ", y: " + pos.getY() + ", z: " + pos.getZ() + "}");
            codeBreakUndo = true;
            return;
        }
        int[] existing = ScriptEditorText.position(field.value(), field.cursor());
        if (existing != null) selectCode(field, existing[0], existing[1]);
        codeBreakUndo = true;
        field.insertText(ScriptEditorText.formatPosition(pos.getX(), pos.getY(), pos.getZ()));
        codeBreakUndo = true;
    }

    private void openCodeFind(int mode) {
        if (codeFindBox == null) return;
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        codeFindMode = mode;
        codeFindBox.visible = true;
        String selected = field.value().substring(CodeLines.selectionBegin(field), CodeLines.selectionEnd(field));
        if (mode == 1 && !selected.isEmpty() && !selected.contains("\n")) codeFindText = selected;
        codeFindBox.setValue(mode == 1 ? codeFindText : "");
        codeFindBox.moveCursorToEnd(false);
        setFocused(codeFindBox);
    }

    private void closeCodeFind() {
        codeFindMode = 0;
        if (codeFindBox != null) codeFindBox.visible = false;
        if (codeBox != null) setFocused(codeBox);
    }

    /** Keys of the find or go-to-line box. */
    private boolean codeFindKey(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            closeCodeFind();
            return true;
        }
        if (event.key() != GLFW.GLFW_KEY_ENTER && event.key() != GLFW.GLFW_KEY_KP_ENTER) return false;
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        if (codeFindMode == 2) {
            try {
                int fileLine = Math.max(1, Math.min(codeFolds.fileLines(), Integer.parseInt(codeFindBox.getValue().trim())));
                int line = codeFolds.reveal(fileLine);
                showCodeDisplay(field.cursor(), field.cursor());
                int start = codeFolds.displayOffset(line);
                String rest = codeFolds.display().substring(start);
                int at = start + ScriptEditorText.indent(rest);
                selectCode(field, at, at);
                codeLastState = codeSnapshot();
                closeCodeFind();
            } catch (NumberFormatException ignored) {
                // Not a number: leave the box open.
            }
            return true;
        }
        if (codeFindText.isEmpty()) return true;
        List<Integer> matches = ScriptEditorText.find(field.value(), codeFindText);
        if (matches.isEmpty() && codeFolds.hasFolds()
                && !ScriptEditorText.find(codeFolds.source(), codeFindText).isEmpty()) {
            int cursor = codeFolds.unfoldAll(field.cursor());
            showCodeDisplay(cursor, cursor);
            codeLastState = codeSnapshot();
            matches = ScriptEditorText.find(field.value(), codeFindText);
        }
        if (matches.isEmpty()) return true;
        boolean back = event.hasShiftDown();
        int begin = CodeLines.selectionBegin(field), end = CodeLines.selectionEnd(field);
        int pick = back ? matches.getLast() : matches.getFirst();
        for (int index = 0; index < matches.size(); index++) {
            int match = matches.get(back ? matches.size() - 1 - index : index);
            if (back ? match < begin : match >= end) {
                pick = match;
                break;
            }
        }
        selectCode(field, pick, pick + codeFindText.length());
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (codeSwallowChar) {
            codeSwallowChar = false;
            return true;
        }
        return super.charTyped(event);
    }

    /** Width of the line-number column left of the source editor, with room for the fold arrow. */
    private int codeGutterWidth() { return font.width("0000") + 16; }

    /** Display line (counted in the editor's text, without folded lines) that a wrapped row starts, or -1. */
    private int codeRowLine(MultilineTextField field, int row) {
        if (row < 0 || row >= field.getLineCount()) return -1;
        String value = field.value();
        int begin = CodeLines.begin(field, row);
        if (begin > 0 && value.charAt(begin - 1) != '\n') return -1;
        int line = 0;
        for (int index = 0; index < begin; index++) if (value.charAt(index) == '\n') line++;
        return line;
    }

    /**
     * File line numbers left of every source line, counting folded lines, and an arrow on each block that can be
     * folded. A folded block shows how many lines it hides after its header.
     */
    private void renderCodeGutter(GuiGraphicsExtractor graphics) {
        if (codeBox == null) return;
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        String value = field.value();
        int boxTop = codeBox.getY(), boxBottom = boxTop + codeBox.getHeight();
        int right = codeBox.getX() - 2;
        graphics.fill(codeGutterX, boxTop, right, boxBottom, 0xFF161A21);
        int cursorRow = field.getLineAtCursor();
        int cursorLine = 0;
        for (int index = 0; index < Math.min(field.cursor(), value.length()); index++)
            if (value.charAt(index) == '\n') cursorLine++;
        int errorLine = codeProblem != null && codeProblem.line() > 0 ? codeFolds.displayLineFor(codeProblem.line()) : -1;
        int line = 0, scanned = 0;
        for (int row = 0; row < field.getLineCount(); row++) {
            int begin = CodeLines.begin(field, row);
            for (; scanned < begin; scanned++) if (value.charAt(scanned) == '\n') line++;
            if (begin > 0 && value.charAt(begin - 1) != '\n') continue;
            int y = boxTop + CODE_BOX_PADDING + row * font.lineHeight - (int) codeBox.scrollAmount();
            if (y < boxTop + 2 || y + font.lineHeight > boxBottom - 2) continue;
            String number = Integer.toString(codeFolds.fileLine(line));
            boolean current = codeBox.isFocused() && line == cursorLine;
            boolean problem = line == errorLine;
            if (problem) graphics.fill(codeGutterX, y - 1, codeGutterX + 2, y + font.lineHeight, 0xFFFF5555);
            graphics.text(font, Component.literal(number), right - 11 - font.width(number), y,
                    problem ? 0xFFFF6B6B : current ? 0xFFE1D8FF : 0xFF5C6370, false);
            int hidden = codeFolds.hiddenAfter(line);
            if (hidden > 0) {
                graphics.text(font, Component.literal("▸"), right - 8, y, 0xFFB79CFF, false);
                int lineEnd = value.indexOf('\n', begin);
                if (lineEnd < 0) lineEnd = value.length();
                int lastRow = row;
                while (lastRow + 1 < field.getLineCount() && CodeLines.begin(field, lastRow + 1) < lineEnd) lastRow++;
                int textY = boxTop + CODE_BOX_PADDING + lastRow * font.lineHeight - (int) codeBox.scrollAmount();
                int textX = codeBox.getX() + CODE_BOX_PADDING
                        + font.width(value.substring(CodeLines.begin(field, lastRow), lineEnd)) + 6;
                String note = "… " + hidden + (hidden == 1 ? " line" : " lines");
                int innerRight = codeBox.getX() + codeBox.getWidth() - CODE_BOX_PADDING;
                if (textY + font.lineHeight <= boxBottom - 2 && textX + font.width(note) <= innerRight
                        && !(codeBox.isFocused() && lastRow == cursorRow))
                    graphics.text(font, Component.literal(note), textX, textY, 0xFF6E6290, false);
            } else if (codeFolds.foldable(line)) {
                graphics.text(font, Component.literal("▾"), right - 8, y, 0xFF6B7280, false);
            }
        }
    }

    /** A click in the line-number column folds or unfolds the block on that line. */
    private boolean clickCodeGutter(double mouseX, double mouseY) {
        if (codeBox == null || mouseX < codeGutterX || mouseX >= codeBox.getX()
                || mouseY < codeBox.getY() || mouseY >= codeBox.getY() + codeBox.getHeight()) return false;
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        int row = (int) Math.floor((mouseY - codeBox.getY() - CODE_BOX_PADDING + codeBox.scrollAmount())
                / font.lineHeight);
        int line = codeRowLine(field, row);
        if (line >= 0) toggleCodeFold(line);
        return true;
    }

    private void toggleCodeFold(int line) {
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        double scroll = codeBox.scrollAmount();
        int cursor = codeFolds.toggle(line, field.cursor());
        if (cursor < 0) return;
        codeFoldUpdating = true;
        try {
            codeBox.setValue(codeFolds.display());
        } finally {
            codeFoldUpdating = false;
        }
        field.setSelecting(false);
        field.seekCursor(Whence.ABSOLUTE, Math.min(cursor, field.value().length()));
        codeBox.setScrollAmount(scroll);
        codeLastState = codeSnapshot();
    }

    /** Inputs and usage of the command or condition the cursor is in, right of the source editor. */
    private void renderCodeHint(GuiGraphicsExtractor graphics) {
        if (codeBox == null || codeHintWidth <= 0) return;
        int x = codeHintX, y = codeHintY, right = codeHintX + codeHintWidth, bottom = codeHintY + codeHintHeight;
        graphics.fill(x, y, right, bottom, 0xFF1A1E26);
        graphics.fill(x, y, right, y + 1, 0xFF2C3240);
        if (yamlCode()) {
            HintWriter out = new HintWriter(graphics, x + 7, y + 6, codeHintWidth - 14, bottom - 4);
            out.line("Quest file", 0xFFE1D8FF);
            out.gap();
            out.wrap("Top: id, title, description, chain, order, giver, requires, repeatable, hidden, daily, scope, start, "
                    + "steps, rewards, outcomes.", 0xFFA7AFBA);
            out.gap();
            out.line("Step types", 0xFFAEB6C2);
            out.wrap("talk (npc, complete: open/action), kill (entity, count), reach (location), deliver (npc, item, "
                    + "count), harvest (crop, count), defend / escort (npc), dungeon_phase (dungeon, encounter), script.",
                    0xFF8E96A3);
            out.gap();
            out.line("Every step", 0xFFAEB6C2);
            out.wrap("id, text, type, location {x, y, z, radius}, rewards, next (a step id or end), outcome, reset_to.",
                    0xFF8E96A3);
            out.gap();
            out.line("Rewards", 0xFFAEB6C2);
            out.wrap("currency + amount, item + count, skill_xp + amount, reputation + amount, loot_pool, loot_table, "
                    + "clan_xp.", 0xFF8E96A3);
            out.gap();
            out.wrap("The editor key holds the graph's node positions.", 0xFF8E96A3);
            return;
        }
        MultilineTextField field = ((MultiLineEditBoxAccessor) codeBox).cwp$textField();
        ScriptSignatures.Context context = ScriptSignatures.at(field.value(), field.cursor());
        HintWriter out = new HintWriter(graphics, x + 7, y + 6, codeHintWidth - 14, bottom - 4);
        ScriptSignatures.Signature signature = context.signature();
        if (signature == null) {
            out.line("Script reference", 0xFFE1D8FF);
            out.gap();
            out.wrap("Type a command and press Tab to insert it with its required inputs.", 0xFFA7AFBA);
            out.wrap("In a call, Tab selects the next input. Type the start of an input name and press Tab to add it.",
                    0xFFA7AFBA);
            out.gap();
            out.line("Commands", 0xFFAEB6C2);
            out.wrap(String.join(", ", ScriptSignatures.COMMANDS.keySet()), 0xFF8E96A3);
            out.gap();
            out.line("Conditions", 0xFFAEB6C2);
            out.wrap(String.join(", ", ScriptSignatures.CONDITIONS.keySet()), 0xFF8E96A3);
            return;
        }
        out.line(signature.block() ? signature.name() : signature.name() + "(…)", 0xFFE1D8FF);
        out.wrap(signature.about(), 0xFFA7AFBA);
        String current = signature.condition()
                ? (context.argIndex() >= 0 && context.argIndex() < signature.required().size()
                        ? signature.required().get(context.argIndex()).name() : null)
                : context.argument();
        boolean inCall = context.callOpen() >= 0;
        if (!signature.required().isEmpty()) {
            out.gap();
            out.line(signature.condition() ? "Inputs, in order" : "Required", 0xFFAEB6C2);
            List<ScriptSignatures.Arg> required = signature.required();
            for (int index = 0; index < required.size(); index++) {
                ScriptSignatures.Arg arg = required.get(index);
                boolean missing = inCall && !signature.condition() && !signature.satisfied(arg, context.usedArgs());
                if (arg.oneOf() == null) {
                    out.arg(arg, arg.name().equals(current), missing, 0);
                    continue;
                }
                boolean first = index == 0 || !arg.oneOf().equals(required.get(index - 1).oneOf());
                boolean last = index + 1 == required.size() || !arg.oneOf().equals(required.get(index + 1).oneOf());
                if (first) out.note("One of these:", missing);
                out.arg(arg, arg.name().equals(current), false, 8);
                if (!last) out.note("    or", false);
            }
        }
        if (!signature.optional().isEmpty()) {
            out.gap();
            out.line("Optional", 0xFFAEB6C2);
            for (ScriptSignatures.Arg arg : signature.optional()) out.arg(arg, arg.name().equals(current), false, 0);
        }
        out.gap();
        out.line("Example", 0xFFAEB6C2);
        out.wrap(signature.example(), 0xFF8E96A3);
    }

    /** Reads wrapped-line bounds; MultilineTextField.StringView is only accessible from a subclass. */
    private static final class CodeLines extends MultilineTextField {
        private CodeLines() { super(null, 0); }

        static int begin(MultilineTextField field, int line) { return field.getLineView(line).beginIndex(); }

        static int end(MultilineTextField field, int line) { return field.getLineView(line).endIndex(); }

        static int selectionBegin(MultilineTextField field) { return field.getSelected().beginIndex(); }

        static int selectionEnd(MultilineTextField field) { return field.getSelected().endIndex(); }
    }

    /** Writes the hint panel top to bottom and stops at its bottom edge. */
    private final class HintWriter {
        private final GuiGraphicsExtractor graphics;
        private final int x, width, bottom;
        private int y;

        private HintWriter(GuiGraphicsExtractor graphics, int x, int y, int width, int bottom) {
            this.graphics = graphics;
            this.x = x;
            this.y = y;
            this.width = width;
            this.bottom = bottom;
        }

        private void line(String text, int color) {
            if (y + 9 > bottom) return;
            graphics.text(font, Component.literal(trim(text, width)), x, y, color, false);
            y += 11;
        }

        private void wrap(String text, int color) { wrap(text, color, 0); }

        private void wrap(String text, int color, int indent) {
            for (net.minecraft.util.FormattedCharSequence part : font.split(Component.literal(text), width - indent)) {
                if (y + 9 > bottom) return;
                graphics.text(font, part, x + indent, y, color, false);
                y += 10;
            }
        }

        private void gap() { y += 5; }

        /** A small grey line, such as the "one of these" label of alternative inputs. */
        private void note(String text, boolean missing) {
            if (y + 9 > bottom) return;
            graphics.text(font, Component.literal(text), x, y, 0xFF9CA3AF, false);
            if (missing) graphics.text(font, Component.literal("missing"), x + font.width(text) + 6, y, 0xFFFF8A8A, false);
            y += 10;
        }

        /** One input: the current one is highlighted, a missing required one is marked. */
        private void arg(ScriptSignatures.Arg arg, boolean current, boolean missing, int indent) {
            if (y + 9 > bottom) return;
            if (current) graphics.fill(x - 3, y - 2, x + width + 3, y + 9, 0xFF3A3352);
            graphics.text(font, Component.literal(trim(arg.name(), width - indent)), x + indent, y,
                    current ? 0xFFFFD866 : 0xFFF0F1F3, false);
            if (missing) graphics.text(font, Component.literal("missing"), x + indent + font.width(arg.name()) + 6, y,
                    0xFFFF8A8A, false);
            y += 10;
            wrap(arg.about(), 0xFF8E96A3, indent + 6);
            y += 2;
        }
    }

    // Return to the opening screen rather than forcing the player back to gameplay.
    @Override
    public void onClose() {
        leave(this::closePanel);
    }

    /** Closes without asking about unsaved changes: the player picks something in the world and comes back. */
    void closeForWorld() {
        closePanel();
    }

    private void closePanel() {
        if (!pendingAutoValues.isEmpty()) AdminPanelClient.ignoreNextClosedPanelSnapshot();
        flushAutoSave();
        lastModule = snapshot.selectedModule();
        lastPage = pageId(snapshot);
        lastScroll = scroll;
        minecraft.gui.setScreen(parent);
    }

    // Send one navigation/refresh request through CWP's common transport.
    private static void request(String moduleId, String pageId) {
        ekuzo.crazyworldprogression.client.CwpClientPayloads.send(new AdminPanelNetworking.RequestPanelPayload(moduleId, pageId));
    }

    /** Refresh the page after a nested editor saves or deletes MobForge content. */
    public void refreshFromServer() {
        request(snapshot.selectedModule(), snapshot.page() == null ? "" : snapshot.page().id());
    }

    // Determine whether the current snapshot represents the top-level mod selector.
    private boolean isDashboard() {
        return snapshot.selectedModule() == null || snapshot.selectedModule().isBlank() || snapshot.page() == null;
    }

    // Calculate the first y-coordinate reserved for status cards.
    private int contentTop() {
        return top + moduleHeaderHeight() + 3;
    }

    private int moduleHeaderHeight() {
        return HEADER_HEIGHT + (hasCategoryStrip() ? CATEGORY_TABS_HEIGHT : 0)
                + (snapshot != null && editorStripShown() ? EDITOR_TAB_STRIP : 0);
    }

    // ---- Category tabs: lists filed under categories (AdminCategories) get a tab per category ----

    /**
     * Remembers the page as sent and returns what is shown: without the "Create …" card (the strip's "+" replaces
     * it) and, on a category tab, without the objects of other categories. Other cards (Active, info) always stay.
     */
    /** A script's source arrives with IDs; the editor shows known ones as names (ScriptNames), saving turns them back. */
    /** The in-game name of an item or entity type ID, or null when it is neither. */
    private static String registryName(String id) {
        return REGISTRY_NAMES.computeIfAbsent(id, key -> {
            Identifier parsed = Identifier.tryParse(key);
            if (parsed == null) return "";
            if (BuiltInRegistries.ITEM.containsKey(parsed) && !parsed.getPath().equals("air"))
                return new ItemStack(BuiltInRegistries.ITEM.getValue(parsed)).getHoverName().getString();
            if (BuiltInRegistries.ENTITY_TYPE.containsKey(parsed))
                return BuiltInRegistries.ENTITY_TYPE.getValue(parsed).getDescription().getString();
            return "";
        });
    }

    private static final Map<String, String> REGISTRY_NAMES = new HashMap<>();

    /** Suggestions with names: item and entity IDs get their in-game name (entries with a name keep it). */
    private static List<String> withRegistryNames(List<String> suggestions) {
        boolean any = false;
        for (String entry : suggestions)
            if (!ekuzo.crazyworldprogression.config.Named.named(entry) && !registryName(entry).isEmpty()) { any = true; break; }
        if (!any) return suggestions;
        Map<String, String> names = new java.util.LinkedHashMap<>();
        for (String entry : suggestions)
            names.put(ekuzo.crazyworldprogression.config.Named.id(entry), ekuzo.crazyworldprogression.config.Named.named(entry) ? ekuzo.crazyworldprogression.config.Named.name(entry) : registryName(entry));
        return ekuzo.crazyworldprogression.config.Named.list(names);
    }

    /** The script editor's value lists with names: the server's, plus items and entity types from the game. */
    private static Map<String, List<String>> scriptLists(List<String> suggestions) {
        Map<String, List<String>> lists = new HashMap<>();
        ScriptNames.lists(suggestions).forEach((list, values) -> lists.put(list, withRegistryNames(values)));
        lists.put("item", CLIENT_NAMED.computeIfAbsent("item", ignored -> withRegistryNames(
                BuiltInRegistries.ITEM.keySet().stream().map(Identifier::toString).sorted().toList())));
        lists.put("entity", CLIENT_NAMED.computeIfAbsent("entity", ignored -> withRegistryNames(
                BuiltInRegistries.ENTITY_TYPE.keySet().stream().map(Identifier::toString).sorted().toList())));
        return lists;
    }

    private static final Map<String, List<String>> CLIENT_NAMED = new HashMap<>();

    private static AdminPanelNetworking.PanelSnapshot namedCode(AdminPanelNetworking.PanelSnapshot value) {
        if (value == null || value.page() == null) return value;
        AdminPanelRegistry.AdminPage source = value.page();
        boolean changed = false;
        // Several rows may use the same field ID (one "speed" per road block): each row gets its own value here
        // ("speed#3"), and an action sends its own row's values under the plain ID (see outgoing).
        Map<String, Integer> uses = new HashMap<>();
        for (AdminPanelRegistry.AdminEntry entry : source.entries())
            for (AdminPanelRegistry.AdminField field : entry.fields()) uses.merge(field.id(), 1, Integer::sum);
        List<AdminPanelRegistry.AdminEntry> entries = new ArrayList<>();
        int entryIndex = -1;
        for (AdminPanelRegistry.AdminEntry entry : source.entries()) {
            entryIndex++;
            List<AdminPanelRegistry.AdminField> fields = new ArrayList<>();
            boolean entryChanged = false;
            for (AdminPanelRegistry.AdminField field : entry.fields()) {
                if (uses.getOrDefault(field.id(), 0) > 1 && field.type() != AdminPanelRegistry.FieldType.READ_ONLY) {
                    field = new AdminPanelRegistry.AdminField(field.id() + ROW_SCOPE + entryIndex, field.label(),
                            field.placeholder(), field.initialValue(), field.maxLength(), field.suggestions(), field.type());
                    entryChanged = true;
                }
                boolean plain = (field.type() == AdminPanelRegistry.FieldType.TEXT || field.type() == AdminPanelRegistry.FieldType.SELECT)
                        && !field.id().equals("script_source") && !field.id().equals(AdminPanelRegistry.GRAPH_FIELD)
                        && !field.id().endsWith(YAML_SOURCE);
                if (plain && !field.suggestions().isEmpty()) {
                    // Item and entity IDs in a suggestion list show their in-game names too.
                    List<String> named = withRegistryNames(field.suggestions());
                    if (named != field.suggestions()) {
                        field = new AdminPanelRegistry.AdminField(field.id(), field.label(), field.placeholder(),
                                field.initialValue(), field.maxLength(), named, field.type());
                        entryChanged = true;
                    }
                }
                if (field.id().equals("script_source")) {
                    String shown = ScriptNames.toNames(field.initialValue(), scriptLists(field.suggestions()));
                    if (!shown.equals(field.initialValue()) && shown.length() <= field.maxLength()) {
                        field = new AdminPanelRegistry.AdminField(field.id(), field.label(), field.placeholder(), shown,
                                field.maxLength(), field.suggestions(), field.type());
                        entryChanged = true;
                    }
                }
                fields.add(field);
            }
            if (entryChanged) {
                changed = true;
                entry = new AdminPanelRegistry.AdminEntry(entry.title(), entry.detail(), entry.tone(), fields, entry.actions(),
                        entry.section(), entry.preview());
            }
            entries.add(entry);
        }
        if (!changed) return value;
        return new AdminPanelNetworking.PanelSnapshot(value.modules(), value.selectedModule(),
                new AdminPanelRegistry.AdminPage(source.id(), source.title(), source.subtitle(), source.tabs(), entries,
                        source.layout(), source.autoAction(), source.editorTabs()), value.notice(), value.error(), value.navigation());
    }

    /** Marks a field ID that several rows of a page share, scoped to one row: "speed#3". */
    private static final String ROW_SCOPE = "#";

    /**
     * What the server gets for an action: row-scoped fields go back to their plain ID, with the values of the row
     * the action belongs to; the script source has its names turned back into IDs.
     */
    private Map<String, String> outgoing(Map<String, String> values, AdminPanelRegistry.AdminAction action) {
        Map<String, String> plain = new java.util.HashMap<>();
        values.forEach((key, value) -> {
            if (!key.contains(ROW_SCOPE)) plain.put(key, value);
        });
        if (action != null && snapshot != null && snapshot.page() != null)
            for (AdminPanelRegistry.AdminEntry entry : snapshot.page().entries()) {
                if (!entry.actions().contains(action)) continue;
                for (AdminPanelRegistry.AdminField field : entry.fields()) {
                    int at = field.id().indexOf(ROW_SCOPE);
                    if (at > 0) plain.put(field.id().substring(0, at), values.getOrDefault(field.id(), field.initialValue()));
                }
                break;
            }
        return outgoing(plain);
    }

    /** What the server gets: the script source with names turned back into IDs. */
    private Map<String, String> outgoing(Map<String, String> values) {
        String script = values.get("script_source");
        if (script == null || snapshot == null || snapshot.page() == null) return values;
        for (AdminPanelRegistry.AdminEntry entry : snapshot.page().entries())
            for (AdminPanelRegistry.AdminField field : entry.fields())
                if (field.id().equals("script_source")) {
                    Map<String, String> copy = new java.util.HashMap<>(values);
                    copy.put("script_source", ScriptNames.toIds(script, scriptLists(field.suggestions())));
                    return copy;
                }
        return values;
    }

    private AdminPanelNetworking.PanelSnapshot categoryFiltered(AdminPanelNetworking.PanelSnapshot value) {
        value = namedCode(value);
        fullSnapshot = value;
        if (value == null || value.page() == null) return value;
        String page = value.selectedModule() + "|" + value.page().id();
        if (!page.equals(categoryTabPage)) {
            categoryTabPage = page;
            categoryTab = "";
        }
        if (!hasCategoryStrip()) return value;
        if (!categoryTabs().contains(categoryTab)) categoryTab = "";
        AdminPanelRegistry.AdminEntry create = createCard();
        String shown = categoryTab.isEmpty() ? null : categoryTab;
        AdminPanelRegistry.AdminPage source = value.page();
        List<AdminPanelRegistry.AdminEntry> entries = source.entries().stream()
                .filter(entry -> entry != create)
                .filter(entry -> shown == null || !isCategorySection(entry.section())
                        || categoryOf(entry.section()).equals(shown))
                .toList();
        return new AdminPanelNetworking.PanelSnapshot(value.modules(), value.selectedModule(),
                new AdminPanelRegistry.AdminPage(source.id(), source.title(), source.subtitle(), source.tabs(), entries,
                        source.layout(), source.autoAction(), source.editorTabs()), value.notice(), value.error(), value.navigation());
    }

    /**
     * A card filed under a category: "📁 Name", or "Uncategorized". Either may carry a group inside the category
     * after " › " (such as the quests of one chain): "📁 Name › Group".
     */
    private static boolean isCategorySection(String section) {
        return section.startsWith(CATEGORY_PREFIX) || section.equals(UNCATEGORIZED)
                || section.startsWith(UNCATEGORIZED + SUBGROUP);
    }

    private static final String SUBGROUP = " › ";

    /** The category of a category section, without the folder mark and the group inside it. */
    private static String categoryOf(String section) {
        String name = section.startsWith(CATEGORY_PREFIX) ? section.substring(CATEGORY_PREFIX.length()) : section;
        int group = name.indexOf(SUBGROUP);
        return group < 0 ? name : name.substring(0, group);
    }

    /** List pages whose cards can have categories, or that create objects, get the strip (always, even with none). */
    private boolean hasCategoryStrip() {
        if (fullSnapshot == null || fullSnapshot.page() == null || fullSnapshot.selectedModule() == null
                || fullSnapshot.selectedModule().isBlank()) return false;
        AdminPanelRegistry.PageLayout layout = fullSnapshot.page().layout();
        if (layout == AdminPanelRegistry.PageLayout.EDITOR || layout == AdminPanelRegistry.PageLayout.CODE) return false;
        if (createCard() != null) return true;
        return fullSnapshot.page().entries().stream().flatMap(entry -> entry.actions().stream())
                .anyMatch(action -> action.targetPage() != null && action.targetPage().startsWith("category|"));
    }

    /** The list's "Create …" card: a card in the Create section whose button is a "Create" link. */
    private AdminPanelRegistry.AdminEntry createCard() {
        if (fullSnapshot == null || fullSnapshot.page() == null) return null;
        for (AdminPanelRegistry.AdminEntry entry : fullSnapshot.page().entries())
            if (entry.section().equals("Create") && entry.fields().isEmpty() && entry.actions().size() == 1
                    && entry.actions().getFirst().label().equals("Create")
                    && entry.actions().getFirst().targetPage() != null
                    && !entry.actions().getFirst().targetPage().isBlank())
                return entry;
        return null;
    }

    /** The categories of the page's cards, in page order, then Uncategorized when some have none. */
    private List<String> categoryTabs() {
        if (!hasCategoryStrip()) return List.of();
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        boolean uncategorized = false;
        for (AdminPanelRegistry.AdminEntry entry : fullSnapshot.page().entries()) {
            if (entry.section().startsWith(CATEGORY_PREFIX)) names.add(categoryOf(entry.section()));
            else if (isCategorySection(entry.section())) uncategorized = true;
        }
        List<String> tabs = new ArrayList<>(names);
        if (uncategorized) tabs.add(UNCATEGORIZED);
        return tabs;
    }

    /** All, then one tab per category, in a strip under the page title. */
    private void buildCategoryTabs() {
        if (!hasCategoryStrip()) return;
        List<String> labels = new ArrayList<>();
        labels.add("All");
        labels.addAll(categoryTabs());
        int x = left + 10, y = top + HEADER_HEIGHT + 3, right = left + panelWidth - 10;
        AdminPanelRegistry.AdminEntry create = createCard();
        if (create != null) {
            // "+" at the strip's right end opens the create page (it replaces the list's "Create …" card).
            String target = create.actions().getFirst().targetPage();
            Button plus = AdminStyle.button("+", AdminStyle.Kind.PRIMARY, ignored -> leave(() -> {
                flushAutoSave();
                request(snapshot.selectedModule(), target);
            }), right - 18, y, 18, 16);
            plus.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(create.title())));
            addRenderableWidget(plus);
            right -= 22;
        }
        for (String label : labels) {
            String value = label.equals("All") && labels.indexOf(label) == 0 ? "" : label;
            int buttonWidth = Math.min(140, font.width(label) + 14);
            if (x + buttonWidth > right) break;
            boolean selected = value.equals(categoryTab);
            addRenderableWidget(AdminStyle.button(label, selected ? AdminStyle.Kind.WORKSPACE_SELECTED
                    : AdminStyle.Kind.WORKSPACE, ignored -> {
                if (value.equals(categoryTab)) return;
                categoryTab = value;
                scroll = 0;
                snapshot = withoutBackActions(categoryFiltered(fullSnapshot));
                rebuildWidgets();
            }, x, y, buttonWidth, 16));
            x += buttonWidth + 3;
        }
    }

    // Calculate how many complete cards fit between navigation and footer areas.
    private int visibleRows() {
        return Math.max(1, (panelHeight - moduleHeaderHeight() - FOOTER_HEIGHT - 6) / (rowHeight() + ROW_GAP));
    }

    // Choose the card height requested by the current server-provided page layout.
    private int rowHeight() {
        if (snapshot.page() == null) return ROW_HEIGHT;
        if (snapshot.page().layout() == AdminPanelRegistry.PageLayout.PREVIEW_CARDS) return PORTAL_ROW_HEIGHT;
        // Plain pages with input fields keep room for a label line above the fields.
        return snapshot.page().entries().stream().anyMatch(entry -> !entry.fields().isEmpty()) ? FIELD_ROW_HEIGHT : ROW_HEIGHT;
    }

    // Keep a parent tab selected while one of its nested editor pages is open.
    private static boolean isSelectedTab(String pageId, String tabId) {
        return pageId.equals(tabId) || pageId.startsWith(tabId + "/");
    }

    // Draw one compact colored shape preview from server-neutral portal metadata.
    private void renderPreview(GuiGraphicsExtractor graphics, AdminPanelRegistry.EntryPreview preview,
                                      int x, int y, int width, int height) {
        graphics.fill(x, y, x + width, y + height, 0xFF0D1015);
        graphics.fill(x + 2, y + 2, x + width - 2, y + height - 2, 0xFF2A303A);
        if (preview.kind().equals("item")) {
            graphics.item(icon(preview.shape()), x + (width - 16) / 2, y + (height - 16) / 2);
            return;
        }
        int color = 0xFF000000 | preview.colorRgb() & 0x00FFFFFF;
        int centerX = x + width / 2;
        int top = y + 8;
        int bottom = y + height - 8;
        int halfWidth = width / 2 - 8;
        switch (preview.shape().toLowerCase(java.util.Locale.ROOT)) {
            case "ellipse" -> {
                int radiusY = Math.max(1, (bottom - top) / 2);
                for (int row = -radiusY; row <= radiusY; row++) {
                    double normalized = (double) row / radiusY;
                    int span = (int) Math.round(halfWidth * Math.sqrt(Math.max(0.0, 1.0 - normalized * normalized)));
                    graphics.fill(centerX - span, y + height / 2 + row, centerX + span + 1,
                            y + height / 2 + row + 1, color);
                }
            }
            case "diamond" -> {
                int radiusY = Math.max(1, (bottom - top) / 2);
                for (int row = -radiusY; row <= radiusY; row++) {
                    int span = halfWidth * (radiusY - Math.abs(row)) / radiusY;
                    graphics.fill(centerX - span, y + height / 2 + row, centerX + span + 1,
                            y + height / 2 + row + 1, color);
                }
            }
            case "triangle" -> {
                int rows = Math.max(1, bottom - top);
                for (int row = 0; row <= rows; row++) {
                    int span = halfWidth * row / rows;
                    graphics.fill(centerX - span, top + row, centerX + span + 1, top + row + 1, color);
                }
            }
            default -> graphics.fill(centerX - halfWidth, top, centerX + halfWidth, bottom, color);
        }
    }

    // Extract a nullable page ID without making update comparisons fragile.
    private static String pageId(AdminPanelNetworking.PanelSnapshot value) {
        return value.page() == null ? "" : value.page().id();
    }

    // Trim one line to its available pixel width with an ellipsis.
    private String trim(String value, int maxWidth) {
        if (font.width(value) <= maxWidth) return value;
        return font.plainSubstrByWidth(value, Math.max(1, maxWidth - font.width("…"))) + "…";
    }

    // Resolve and cache a module's item icon while gracefully handling invalid extension metadata.
    private ItemStack icon(String itemId) {
        return iconCache.computeIfAbsent(itemId, key -> {
            Identifier identifier = Identifier.tryParse(key);
            return new ItemStack(identifier == null ? Items.BOOK
                    : BuiltInRegistries.ITEM.getOptional(identifier).orElse(Items.BOOK));
        });
    }

    // Show the unmatched suffix of the first case-insensitive completion candidate as ghost text.
    private static void updateSuggestion(EditBox box, AdminPanelRegistry.AdminField field, String value) {
        // Nothing typed yet: the placeholder is shown instead, so the field never shows two words at once.
        String match = value == null || value.isEmpty() ? null : completion(field, value);
        box.setSuggestion(match == null || match.equals(value) ? null : match.substring(value.length()));
    }

    // Find the first server-provided candidate matching a typed prefix.
    private static String completion(AdminPanelRegistry.AdminField field, String value) {
        if (field == null || value == null) return null;
        String normalized = value.toLowerCase(java.util.Locale.ROOT);
        return field.suggestions().stream().map(ekuzo.crazyworldprogression.config.Named::name).filter(candidate ->
                candidate.toLowerCase(java.util.Locale.ROOT).startsWith(normalized)).findFirst().orElse(null);
    }

    /** Room an editor row keeps free for its picture: an item icon or a small entity model. */
    private static int previewWidth(AdminPanelRegistry.AdminEntry entry) {
        if (entry.preview() == null) return 0;
        return switch (entry.preview().kind()) {
            case "item" -> 22;
            case "entity" -> 40;
            default -> 0;
        };
    }

    /** A preview shape "field:<id>" follows what is typed in that field right now. */
    private String previewTarget(AdminPanelRegistry.AdminEntry entry) {
        String shape = entry.preview().shape();
        return shape.startsWith("field:") ? formValues.getOrDefault(shape.substring(6), "").trim() : shape;
    }

    /** Draws the entity type as a small model; entities that cannot be shown that way get their spawn egg. */
    private void renderEntityPreview(GuiGraphicsExtractor graphics, String entityId, int x, int y, int width, int height) {
        net.minecraft.world.entity.LivingEntity entity = previewEntity(entityId);
        if (entity == null) {
            String egg = spawnEgg(entityId);
            if (egg != null) graphics.item(icon(egg), x + (width - 16) / 2, y + (height - 16) / 2);
            return;
        }
        float size = Math.max(1f, Math.min(height / Math.max(0.3f, entity.getBbHeight()),
                width / Math.max(0.3f, entity.getBbWidth())) * 0.8f);
        // The model is drawn into its own picture box in real screen coordinates, which ignores the panel's own
        // scaling; so the box is converted to unscaled coordinates here, and the panel scale is undone meanwhile.
        float scale = panelRenderScale;
        int x0 = Math.round(x * scale), y0 = Math.round(y * scale);
        int x1 = Math.round((x + width) * scale), y1 = Math.round((y + height) * scale);
        graphics.pose().pushMatrix();
        graphics.pose().identity();
        try {
            net.minecraft.client.gui.screens.inventory.InventoryScreen.extractEntityInInventoryFollowsMouse(graphics,
                    x0, y0, x1, y1, Math.max(1, Math.round(size * scale)), 0.0625f, (x0 + x1) / 2f, (y0 + y1) / 2f, entity);
        } catch (RuntimeException exception) {
            // Some entities cannot be drawn outside the world; show their spawn egg from now on.
            entityCache.put(entityId, java.util.Optional.empty());
        }
        graphics.pose().popMatrix();
    }

    private final Map<String, java.util.Optional<net.minecraft.world.entity.LivingEntity>> entityCache = new HashMap<>();

    private net.minecraft.world.entity.LivingEntity previewEntity(String entityId) {
        if (entityId == null || entityId.isBlank() || minecraft.level == null) return null;
        return entityCache.computeIfAbsent(entityId, key -> {
            Identifier id = Identifier.tryParse(key);
            var type = id == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
            if (type == null) return java.util.Optional.empty();
            try {
                net.minecraft.world.entity.Entity created = type.create(minecraft.level,
                        net.minecraft.world.entity.EntitySpawnReason.LOAD);
                if (!(created instanceof net.minecraft.world.entity.LivingEntity living)) return java.util.Optional.empty();
                // Renderers read the entity ID; a negative one cannot clash with a real entity.
                living.setId(-1_000_000 - entityCache.size());
                return java.util.Optional.of(living);
            } catch (RuntimeException exception) {
                return java.util.Optional.empty();
            }
        }).orElse(null);
    }

    /** The spawn egg item of an entity type, if it has one. */
    private static String spawnEgg(String entityId) {
        Identifier id = Identifier.tryParse(entityId);
        if (id == null) return null;
        Identifier egg = Identifier.fromNamespaceAndPath(id.getNamespace(), id.getPath() + "_spawn_egg");
        return BuiltInRegistries.ITEM.containsKey(egg) ? egg.toString() : null;
    }

    // Search fields with many candidates (such as every item) get a clickable dropdown of matches.
    private void updateDropdown(AdminPanelRegistry.AdminField field, String value) {
        updateDropdown(field, value, false);
    }

    /**
     * Suggestions for a text field. Typing filters them; an empty field (and, right after focusing, a field that
     * already holds one of them) shows the first ones, so the choices are visible before anything is typed.
     */
    private void updateDropdown(AdminPanelRegistry.AdminField field, String value, boolean focused) {
        if (value == null) value = "";
        boolean exact = ekuzo.crazyworldprogression.config.Named.exact(field.suggestions(), value);
        boolean showAll = value.isBlank() || focused && exact;
        if (field.type() != AdminPanelRegistry.FieldType.TEXT || field.suggestions().isEmpty()
                || !showAll && exact) {
            if (field.id().equals(dropdownField)) closeDropdown();
            return;
        }
        EditBox anchor = editBoxes.get(field.id());
        int rows = anchor == null ? DROPDOWN_ROWS : dropdownRows(anchor);
        if (showAll) {
            dropdownMatches = field.suggestions().stream().limit(rows).toList();
            dropdownField = field.id();
            String typed = value;
            dropdownIndex = 0;
            for (int index = 0; index < dropdownMatches.size(); index++)
                if (displayName(dropdownMatches.get(index)).equals(typed) || ekuzo.crazyworldprogression.config.Named.id(dropdownMatches.get(index)).equals(typed))
                    dropdownIndex = index;
            return;
        }
        String query = value.trim().toLowerCase(java.util.Locale.ROOT);
        record Match(String candidate, int score) { }
        List<Match> matches = new ArrayList<>();
        for (String candidate : field.suggestions()) {
            String id = ekuzo.crazyworldprogression.config.Named.id(candidate).toLowerCase(java.util.Locale.ROOT);
            String path = id.substring(id.indexOf(':') + 1);
            String name = displayName(candidate).toLowerCase(java.util.Locale.ROOT);
            int score = path.startsWith(query) || name.startsWith(query) ? 0
                    : id.startsWith(query) ? 1
                    : path.contains(query) || name.contains(query) ? 2 : -1;
            if (score >= 0) matches.add(new Match(candidate, score));
        }
        matches.sort(java.util.Comparator.comparingInt(Match::score)
                .thenComparingInt(match -> match.candidate().length())
                .thenComparing(Match::candidate));
        dropdownMatches = matches.stream().limit(rows).map(Match::candidate).toList();
        dropdownField = dropdownMatches.isEmpty() ? null : field.id();
        dropdownIndex = 0;
    }

    // Item IDs show their in-game name; other candidates show the ID itself.
    private String displayName(String candidate) {
        if (ekuzo.crazyworldprogression.config.Named.named(candidate)) return ekuzo.crazyworldprogression.config.Named.name(candidate);
        return itemNameCache.computeIfAbsent(candidate, key -> {
            Identifier id = Identifier.tryParse(key);
            if (id != null && !BuiltInRegistries.ITEM.containsKey(id) && BuiltInRegistries.ENTITY_TYPE.containsKey(id))
                return BuiltInRegistries.ENTITY_TYPE.getValue(id).getDescription().getString();
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) return key;
            return new ItemStack(BuiltInRegistries.ITEM.getValue(id)).getHoverName().getString();
        });
    }

    private boolean dropdownVisible() {
        if (dropdownField == null || dropdownMatches.isEmpty()) return false;
        EditBox box = editBoxes.get(dropdownField);
        return box != null && box.isFocused();
    }

    /** Focusing a text field with suggestions opens them right away. */
    @Override
    public void setFocused(net.minecraft.client.gui.components.events.GuiEventListener listener) {
        super.setFocused(listener);
        if (!(listener instanceof EditBox box)) return;
        for (Map.Entry<String, EditBox> entry : editBoxes.entrySet()) {
            if (entry.getValue() != box) continue;
            AdminPanelRegistry.AdminField field = fieldDefinitions.get(entry.getKey());
            if (field != null) updateDropdown(field, box.getValue(), true);
            return;
        }
    }

    private void closeDropdown() {
        dropdownField = null;
        dropdownMatches = List.of();
        dropdownIndex = 0;
    }

    private int dropdownWidth(EditBox box) {
        return Math.max(box.getWidth(), 200);
    }

    // Suggestions always open downward, right below the field (fewer rows when the window ends sooner).
    private int dropdownTop(EditBox box) {
        return box.getY() + box.getHeight() + 1;
    }

    /** How many suggestion rows fit below a field before the window's bottom edge (at least three). */
    private int dropdownRows(EditBox box) {
        int room = (height - 2 - dropdownTop(box)) / DROPDOWN_ROW_HEIGHT;
        return Math.max(3, Math.min(DROPDOWN_ROWS, room));
    }

    private int dropdownRowAt(double x, double y) {
        if (!dropdownVisible()) return -1;
        EditBox box = editBoxes.get(dropdownField);
        int dropdownTop = dropdownTop(box);
        if (x < box.getX() || x >= box.getX() + dropdownWidth(box) || y < dropdownTop) return -1;
        int row = (int) (y - dropdownTop) / DROPDOWN_ROW_HEIGHT;
        return row < dropdownMatches.size() ? row : -1;
    }

    private void acceptDropdown(int row) {
        EditBox box = editBoxes.get(dropdownField);
        String value = dropdownMatches.get(row);
        closeDropdown();
        if (box == null) return;
        // A named entry puts its name in the box (the form keeps its ID); items and other IDs put the ID.
        box.setValue(ekuzo.crazyworldprogression.config.Named.named(value) ? ekuzo.crazyworldprogression.config.Named.name(value) : value);
        box.moveCursorToEnd(false);
        closeDropdown();
    }

    private void renderDropdown(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!dropdownVisible()) return;
        EditBox box = editBoxes.get(dropdownField);
        int x = box.getX();
        int y = dropdownTop(box);
        int width = dropdownWidth(box);
        int height = dropdownMatches.size() * DROPDOWN_ROW_HEIGHT;
        graphics.fill(x - 1, y - 1, x + width + 1, y + height + 1, 0xFF7C5CDA);
        graphics.fill(x, y, x + width, y + height, 0xF0101318);
        int hovered = dropdownRowAt(mouseX, mouseY);
        for (int row = 0; row < dropdownMatches.size(); row++) {
            String entry = dropdownMatches.get(row);
            String candidate = ekuzo.crazyworldprogression.config.Named.id(entry);
            int rowY = y + row * DROPDOWN_ROW_HEIGHT;
            if (row == dropdownIndex || row == hovered)
                graphics.fill(x, rowY, x + width, rowY + DROPDOWN_ROW_HEIGHT, row == dropdownIndex ? 0xFF33294D : 0xFF242A35);
            Identifier id = Identifier.tryParse(candidate);
            boolean item = id != null && BuiltInRegistries.ITEM.containsKey(id);
            String egg = item || id == null || !BuiltInRegistries.ENTITY_TYPE.containsKey(id) ? null : spawnEgg(candidate);
            int textX = x + 4;
            if (item || egg != null) {
                graphics.item(icon(item ? candidate : egg), x + 2, rowY + 1);
                textX = x + 22;
            }
            // Only the name: the ID stays behind it (typing the ID still finds it).
            String label = trim(displayName(entry), width - (textX - x) - 4);
            graphics.text(font, Component.literal(label), textX, rowY + 5, 0xFFF0F1F3, false);
        }
    }

    // Convert server-neutral severity into the module card's accent color.
    /** A small dot after a row's title, only for rows that warn or report a problem. */
    private static void toneDot(GuiGraphicsExtractor graphics, AdminPanelRegistry.Tone tone, int x, int y) {
        if (tone != AdminPanelRegistry.Tone.WARNING && tone != AdminPanelRegistry.Tone.DANGER) return;
        graphics.fill(x, y, x + 4, y + 4, toneColor(tone));
    }

    private static int toneColor(AdminPanelRegistry.Tone tone) {
        return switch (tone) {
            case GOOD -> 0xFF43B581;
            case WARNING -> 0xFFE0A84B;
            case DANGER -> 0xFFE05A68;
            default -> 0xFF6E7B8D;
        };
    }

    /** Screen-space location and definition for one expanded generic select field. */
    private record SelectAnchor(int x, int y, int width, AdminPanelRegistry.AdminField field) {
    }

    /** Calculated screen-space row used identically by compact editor widgets and rendering. */
    private record EditorPlacement(int index, AdminPanelRegistry.AdminEntry entry, int x, int y, int width, int height,
                                   boolean visible) {
    }

    /** One section box of an editor page. */
    private record EditorBox(String title, int x, int y, int width, int height, int contentHeight, int innerHeight,
                             int scrolled) {
    }

    /** Screen-space card placement shared by preview-grid controls and rendering. */
    private record PreviewHeading(String title, int y) { }

    private record PreviewPlacement(int index, AdminPanelRegistry.AdminEntry entry, int x, int y, int width) {
    }
}
