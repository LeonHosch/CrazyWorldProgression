package ekuzo.crazyworldprogression.admin;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Comparator;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;

/** Secure request/action transport for CWP's generic, server-authoritative admin panel. */
public final class AdminPanelNetworking {
    private static final Gson GSON = new Gson();
    private static final String EMPTY_SELECTION = "";
    private static final Map<UUID, PanelLocation> LAST_LOCATION = new HashMap<>();
    /** Pages closed for an area selection in the world, reopened once the selection is complete. */
    private static final Map<UUID, PanelLocation> REOPEN_AFTER_SELECTION = new HashMap<>();

    // Prevent construction of the static network bridge.
    private AdminPanelNetworking() {
    }

    // Register all admin-panel payload codecs during common initialization.
    public static void registerPayloadTypes() {
        PayloadTypeRegistry.serverboundPlay().register(RequestPanelPayload.TYPE, RequestPanelPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ExecuteActionPayload.TYPE, ExecuteActionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PanelSnapshotPayload.TYPE, PanelSnapshotPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(RequestSearchPayload.TYPE, RequestSearchPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(SearchIndexPayload.TYPE, SearchIndexPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ClosePanelPayload.TYPE, ClosePanelPayload.CODEC);
    }


    // Register server receivers and recheck permission for every client request.
    public static void registerServerReceivers() {
        ekuzo.crazyworldprogression.selection.AreaSelectionRegistry.registerListener((player, selection) -> {
            if (selection == null) {
                synchronized (REOPEN_AFTER_SELECTION) { REOPEN_AFTER_SELECTION.remove(player.getUUID()); }
                return;
            }
            if (!selection.complete()) return;
            PanelLocation reopen;
            synchronized (REOPEN_AFTER_SELECTION) { reopen = REOPEN_AFTER_SELECTION.remove(player.getUUID()); }
            if (reopen != null && canOpen(player))
                send(player, reopen.moduleId(), reopen.pageId(), "Area selected", false);
        });
        ServerPlayNetworking.registerGlobalReceiver(RequestPanelPayload.TYPE, (payload, context) -> {
            if (canOpen(context.player())) {
                if ("@workshop".equals(payload.moduleId())) {
                    // The panel key: inside a workshop the player may edit it opens that workshop's pocket editor.
                    net.minecraft.resources.Identifier pocket =
                            ekuzo.crazyworldprogression.portals.WorkshopHelpers.workshop(context.player());
                    if (pocket == null || !CwpAdminModule.openPocketEditor(context.player(), pocket)) open(context.player());
                } else if ("@last".equals(payload.moduleId())) open(context.player());
                else send(context.player(), payload.moduleId(), payload.pageId(), "", false);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(RequestSearchPayload.TYPE, (payload, context) -> {
            if (canOpen(context.player())) ekuzo.crazyworldprogression.CwpPayloads.send(context.player(),
                    new SearchIndexPayload(GSON.toJson(searchIndex(context.player()))));
        });
        ServerPlayNetworking.registerGlobalReceiver(ExecuteActionPayload.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            if (!canOpen(player)) return;
            Identifier moduleId = Identifier.tryParse(payload.moduleId());
            AdminPanelRegistry.AdminModule module = moduleId == null ? null : AdminPanelRegistry.module(moduleId);
            if (module == null) {
                send(player, EMPTY_SELECTION, EMPTY_SELECTION, "Unknown admin module", true);
                return;
            }
            AdminPanelRegistry.BuilderGate gate = AdminPanelRegistry.builderGate(module.id());
            AdminPanelRegistry.ActionResult result;
            try {
                Map<String, String> values = GSON.fromJson(payload.valuesJson(),
                        new TypeToken<Map<String, String>>() { }.getType());
                Map<String, String> copy = values == null ? Map.of() : Map.copyOf(values);
                String denied = isAdministrator(player) ? null : gate == null ? ADMINS_ONLY
                        : firstNonNull(gate.page(player, payload.pageId()),
                        gate.action(player, payload.pageId(), payload.actionId(), copy));
                if (denied != null) {
                    result = AdminPanelRegistry.ActionResult.failure(denied);
                } else {
                    Runnable after = gate == null ? () -> { } : gate.around(player, payload.pageId(), payload.actionId());
                    try {
                        result = module.actions().execute(player, payload.pageId(), payload.actionId(), copy);
                    } finally {
                        after.run();
                    }
                }
            } catch (RuntimeException exception) {
                String message = exception.getMessage() == null ? exception.getClass().getSimpleName()
                        : exception.getMessage();
                result = AdminPanelRegistry.ActionResult.failure(message);
            }
            if (!result.refresh()) return;
            if (AdminPanelRegistry.ActionResult.IN_WORLD.equals(result.targetPage()) && !result.error()) {
                synchronized (REOPEN_AFTER_SELECTION) {
                    REOPEN_AFTER_SELECTION.put(player.getUUID(), new PanelLocation(payload.moduleId(), payload.pageId()));
                }
                ekuzo.crazyworldprogression.CwpPayloads.send(player, new ClosePanelPayload(result.message()));
                return;
            }
            String responsePage = result.targetPage() == null || result.targetPage().isBlank()
                    ? payload.pageId() : result.targetPage();
            send(player, payload.moduleId(), responsePage, result.message(), result.error());
        });
    }

    private static final String ADMINS_ONLY = "Only admins can use this page.";

    private static String firstNonNull(String first, String second) { return first != null ? first : second; }

    // Open the module dashboard for an authorized player.
    public static boolean open(ServerPlayer player) {
        if (!canOpen(player)) return false;
        PanelLocation last = LAST_LOCATION.getOrDefault(player.getUUID(),
                new PanelLocation(EMPTY_SELECTION, EMPTY_SELECTION));
        send(player, last.moduleId(), last.pageId(), "", false);
        return true;
    }

    /** Open a specific page for server-side command shortcuts. */
    public static boolean openPage(ServerPlayer player, Identifier moduleId, String pageId) {
        if (!canOpen(player) || AdminPanelRegistry.module(moduleId) == null) return false;
        send(player, moduleId.toString(), pageId, "", false);
        return true;
    }

    /**
     * Everything the panel's search (Ctrl+F) can jump to: every sidebar page the player may open, plus each object
     * those pages link to with an Edit, Open or View button (mobs, kits, portals, loot pools, ...).
     */
    private static List<SearchItem> searchIndex(ServerPlayer player) {
        boolean admin = isAdministrator(player);
        List<SearchItem> items = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (NavTab tab : navigation(player, admin)) {
            String where = workspaceName(tab.workspace()) + " › " + tab.group();
            items.add(new SearchItem(tab.moduleId(), tab.pageId(), tab.label(), where, "Page"));
            seen.add(tab.moduleId() + "|" + tab.pageId());
            Identifier moduleId = Identifier.tryParse(tab.moduleId());
            AdminPanelRegistry.AdminModule module = moduleId == null ? null : AdminPanelRegistry.module(moduleId);
            if (module == null) continue;
            AdminPanelRegistry.AdminPage page;
            try {
                page = module.pages().create(player, tab.pageId());
                if (!admin) page = forBuilder(player, AdminPanelRegistry.builderGate(module.id()), page);
            } catch (RuntimeException exception) {
                continue;
            }
            if (page == null) continue;
            for (AdminPanelRegistry.AdminEntry entry : page.entries())
                for (AdminPanelRegistry.AdminAction action : entry.actions()) {
                    if (action.targetPage() == null || action.targetPage().isBlank() || !opensObject(action.label()))
                        continue;
                    if (seen.add(tab.moduleId() + "|" + action.targetPage()))
                        items.add(new SearchItem(tab.moduleId(), action.targetPage(), entry.title(),
                                where + " › " + tab.label(), tab.label()));
                    break;
                }
        }
        return items;
    }

    /** Navigation buttons that open one object of a list, as opposed to Back, Create or Cancel. */
    public static boolean opensObject(String label) {
        return label.startsWith("Edit") || label.startsWith("Open") || label.startsWith("View")
                || label.startsWith("Manage");
    }

    private static String workspaceName(String workspace) {
        return switch (workspace) {
            case AdminPanelRegistry.MODERATE -> "Moderate";
            case AdminPanelRegistry.LOGS -> "Logs";
            default -> "Build";
        };
    }

    public static List<SearchItem> decodeSearchIndex(String json) {
        List<SearchItem> items = GSON.fromJson(json, new TypeToken<List<SearchItem>>() { }.getType());
        return items == null ? List.of() : items;
    }

    // Convert a serialized snapshot back into the stable public wire model on the client.
    public static PanelSnapshot decodeSnapshot(String json) {
        return GSON.fromJson(json, PanelSnapshot.class);
    }

    // Serialize current form values for one generic action payload.
    public static String encodeValues(Map<String, String> values) {
        return GSON.toJson(values);
    }

    // Build and send either the module dashboard or one current module page.
    private static void send(ServerPlayer player, String requestedModule, String requestedPage,
                             String notice, boolean error) {
        boolean admin = isAdministrator(player);
        List<ModuleSnapshot> modules = AdminPanelRegistry.modules().stream()
                .filter(module -> admin || AdminPanelRegistry.builderGate(module.id()) != null)
                .sorted(Comparator.comparing(module -> module.id().toString()))
                .map(module -> new ModuleSnapshot(module.id().toString(), module.displayName(),
                        module.description(), module.icon())).toList();
        List<NavTab> navigation = navigation(player, admin);
        // Builders who aren't admins only get the Build pages a module's gate lets them open.
        if (!admin && requestedModule != null && !requestedModule.isBlank()) {
            Identifier id = Identifier.tryParse(requestedModule);
            AdminPanelRegistry.AdminModule module = id == null ? null : AdminPanelRegistry.module(id);
            AdminPanelRegistry.BuilderGate gate = module == null ? null : AdminPanelRegistry.builderGate(module.id());
            String pageId = module == null ? "" : requestedPage == null || requestedPage.isBlank()
                    ? module.defaultPage() : requestedPage;
            String denied = gate == null ? ADMINS_ONLY : gate.page(player, pageId);
            if (denied != null) {
                if (notice == null || notice.isBlank() || !error) {
                    notice = denied;
                    error = true;
                }
                requestedModule = EMPTY_SELECTION;
                requestedPage = EMPTY_SELECTION;
            }
        }
        // There is no module picker: without a selection the panel opens on the first Moderate page.
        if ((requestedModule == null || requestedModule.isBlank()) && !navigation.isEmpty()) {
            NavTab first = navigation.stream().filter(tab -> tab.workspace().equals(admin
                            ? AdminPanelRegistry.MODERATE : AdminPanelRegistry.BUILD))
                    .findFirst().orElse(navigation.getFirst());
            requestedModule = first.moduleId();
            requestedPage = first.pageId();
        }
        AdminPanelRegistry.AdminPage page = null;
        String selectedModule = EMPTY_SELECTION;
        if (requestedModule != null && !requestedModule.isBlank()) {
            Identifier id = Identifier.tryParse(requestedModule);
            AdminPanelRegistry.AdminModule module = id == null ? null : AdminPanelRegistry.module(id);
            if (module != null) {
                selectedModule = module.id().toString();
                String pageId = requestedPage == null || requestedPage.isBlank()
                        ? module.defaultPage() : requestedPage;
                page = module.pages().create(player, pageId);
                if (!admin) page = forBuilder(player, AdminPanelRegistry.builderGate(module.id()), page);
            }
        }
        LAST_LOCATION.put(player.getUUID(), new PanelLocation(selectedModule,
                page == null ? EMPTY_SELECTION : page.id()));
        ekuzo.crazyworldprogression.CwpPayloads.send(player, new PanelSnapshotPayload(GSON.toJson(
                new PanelSnapshot(modules, selectedModule, page, notice, error, navigation))));
    }

    /**
     * A page as a builder who isn't an admin sees it: only the tabs, buttons and links the gate allows, and without
     * cards whose every button was taken away.
     */
    private static AdminPanelRegistry.AdminPage forBuilder(ServerPlayer player, AdminPanelRegistry.BuilderGate gate,
                                                           AdminPanelRegistry.AdminPage page) {
        if (page == null || gate == null) return null;
        List<AdminPanelRegistry.AdminTab> tabs = page.tabs().stream()
                .filter(tab -> AdminPanelRegistry.BUILD.equals(tab.workspace()) && gate.page(player, tab.id()) == null)
                .toList();
        List<AdminPanelRegistry.AdminEntry> entries = new java.util.ArrayList<>();
        for (AdminPanelRegistry.AdminEntry entry : page.entries()) {
            List<AdminPanelRegistry.AdminAction> actions = entry.actions().stream()
                    .filter(action -> allowed(player, gate, page.id(), action)).toList();
            if (!entry.actions().isEmpty() && actions.isEmpty()) continue;
            entries.add(new AdminPanelRegistry.AdminEntry(entry.title(), entry.detail(), entry.tone(), entry.fields(),
                    actions, entry.section(), entry.preview()));
        }
        String autoAction = page.autoAction().isBlank()
                || gate.action(player, page.id(), page.autoAction(), Map.of()) == null ? page.autoAction() : "";
        return new AdminPanelRegistry.AdminPage(page.id(), page.title(), page.subtitle(), tabs, entries, page.layout(),
                autoAction);
    }

    private static boolean allowed(ServerPlayer player, AdminPanelRegistry.BuilderGate gate, String pageId,
                                   AdminPanelRegistry.AdminAction action) {
        boolean navigates = action.targetPage() != null && !action.targetPage().isBlank();
        if (navigates && gate.page(player, action.targetPage()) != null) return false;
        return action.id() == null || action.id().isBlank() || gate.action(player, pageId, action.id(), Map.of()) == null;
    }

    /** Every module's pages in Moderate, Build, Logs order; builders only get the Build pages their gate allows. */
    private static List<NavTab> navigation(ServerPlayer player, boolean admin) {
        List<NavTab> tabs = new java.util.ArrayList<>();
        for (String workspace : List.of(AdminPanelRegistry.MODERATE, AdminPanelRegistry.BUILD, AdminPanelRegistry.LOGS))
            for (AdminPanelRegistry.AdminModule module : AdminPanelRegistry.modules()) {
                AdminPanelRegistry.BuilderGate gate = AdminPanelRegistry.builderGate(module.id());
                if (!admin && (gate == null || !workspace.equals(AdminPanelRegistry.BUILD))) continue;
                for (AdminPanelRegistry.AdminTab tab : module.navigation())
                    if (tab.workspace().equals(workspace) && (admin || gate.page(player, tab.id()) == null))
                        tabs.add(new NavTab(module.id().toString(), tab.id(), tab.label(), workspace,
                                tab.group().isBlank() ? module.displayName() : tab.group()));
            }
        return tabs;
    }

    /** Admins and builders may open the panel; builders who aren't admins only see Build pages (BuilderGate). */
    private static boolean canOpen(ServerPlayer player) {
        return ekuzo.crazyworldprogression.CwpPermissions.isBuilder(player);
    }

    // Admins: the same game-master permission used by /cwp.
    private static boolean isAdministrator(ServerPlayer player) {
        return ekuzo.crazyworldprogression.CwpPermissions.isAdmin(player);
    }

    /** Lightweight top-level module card sent to the dashboard. */
    public record ModuleSnapshot(String id, String displayName, String description, String icon) {
    }

    /** Complete screen state, refreshed after navigation and every action. */
    public record PanelSnapshot(List<ModuleSnapshot> modules, String selectedModule,
                                AdminPanelRegistry.AdminPage page, String notice, boolean error,
                                List<NavTab> navigation) {
        public PanelSnapshot {
            if (navigation == null) navigation = List.of();
        }
    }

    /** One entry of the panel's sidebar: a page of a module, filed under a workspace. */
    public record NavTab(String moduleId, String pageId, String label, String workspace, String group) {
        public NavTab {
            if (group == null) group = "";
        }
    }

    /** One hit of the panel's search: a page to open, with where it lives and what kind of thing it is. */
    public record SearchItem(String moduleId, String pageId, String title, String detail, String kind) {
    }

    /** Client request for the search index (sent when the search opens). */
    public record RequestSearchPayload(String unused) implements CustomPacketPayload {
        public static final Type<RequestSearchPayload> TYPE =
                new Type<>(CrazyWorldProgression.id("request_admin_search"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RequestSearchPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, RequestSearchPayload::unused, RequestSearchPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Server answer with every search hit, as JSON; the client filters it while the admin types. */
    public record SearchIndexPayload(String json) implements CustomPacketPayload {
        public static final Type<SearchIndexPayload> TYPE =
                new Type<>(CrazyWorldProgression.id("admin_search_index"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SearchIndexPayload> CODEC =
                StreamCodec.composite(ByteBufCodecs.stringUtf8(1_048_576),
                        SearchIndexPayload::json, SearchIndexPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private record PanelLocation(String moduleId, String pageId) {
    }

    /** Closes the client's panel while the player picks something in the world; the message shows above the hotbar. */
    public record ClosePanelPayload(String message) implements CustomPacketPayload {
        public static final Type<ClosePanelPayload> TYPE = new Type<>(CrazyWorldProgression.id("admin_panel_close"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ClosePanelPayload> CODEC =
                StreamCodec.composite(ByteBufCodecs.STRING_UTF8, ClosePanelPayload::message, ClosePanelPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Client request for the dashboard or a particular module page. */
    public record RequestPanelPayload(String moduleId, String pageId) implements CustomPacketPayload {
        public static final Type<RequestPanelPayload> TYPE =
                new Type<>(CrazyWorldProgression.id("request_admin_panel"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RequestPanelPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, RequestPanelPayload::moduleId,
                ByteBufCodecs.STRING_UTF8, RequestPanelPayload::pageId,
                RequestPanelPayload::new);

        // Return the protocol identifier for this request.
        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Client request to execute one action advertised by the currently visible module. */
    public record ExecuteActionPayload(String moduleId, String pageId, String actionId,
                                       String valuesJson) implements CustomPacketPayload {
        public static final Type<ExecuteActionPayload> TYPE =
                new Type<>(CrazyWorldProgression.id("execute_admin_action"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ExecuteActionPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, ExecuteActionPayload::moduleId,
                ByteBufCodecs.STRING_UTF8, ExecuteActionPayload::pageId,
                ByteBufCodecs.STRING_UTF8, ExecuteActionPayload::actionId,
                ByteBufCodecs.stringUtf8(524_288), ExecuteActionPayload::valuesJson,
                ExecuteActionPayload::new);

        // Return the protocol identifier for this action request.
        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Server response used to open or refresh the generic admin screen. */
    public record PanelSnapshotPayload(String json) implements CustomPacketPayload {
        public static final Type<PanelSnapshotPayload> TYPE =
                new Type<>(CrazyWorldProgression.id("admin_panel_snapshot"));
        public static final StreamCodec<RegistryFriendlyByteBuf, PanelSnapshotPayload> CODEC =
                StreamCodec.composite(ByteBufCodecs.stringUtf8(1_048_576),
                        PanelSnapshotPayload::json, PanelSnapshotPayload::new);

        // Return the protocol identifier for this snapshot.
        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
