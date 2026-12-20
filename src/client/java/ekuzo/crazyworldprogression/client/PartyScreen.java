package ekuzo.crazyworldprogression.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.client.style.UiText;
import ekuzo.crazyworldprogression.portals.Parties;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * The party window, a tab of the menu. Without a party it offers two choices, found a party or find one, above the
 * invites. Founding asks for a name and who may join (five choices, each explained). Finding lists the parties the
 * player may see, with a search, "only with a free place" and "friends and clan first"; each shows its free places
 * and whether it is open or by request, and a request can be withdrawn. In a party: the members (leader crowned,
 * voice volume, leader actions behind "⋮"), free places, join requests, inviting, and the leader's settings on their
 * own tab. Removing a member and disbanding ask first. The server checks every action.
 */
public final class PartyScreen extends MenuScreen {
    private static final String KEY = "screen.crazy-world-progression.party.";
    private static final int PREFERRED_WIDTH = 500, PREFERRED_HEIGHT = 290, PADDING = 12;
    private static final List<String> VISIBILITIES = List.of("PRIVATE", "FRIENDS", "CLAN", "SEMI_PRIVATE", "PUBLIC");
    private static final boolean VOICE_AVAILABLE = FabricLoader.getInstance().isModLoaded("voicechat");
    private static KeyMapping openKey;

    private enum Mode { START, CREATE, FIND, MINE, SETTINGS }

    private JsonObject state;
    private Mode mode;
    private int left, top, windowWidth, windowHeight;
    private int listScroll, memberScroll;
    private String draftName = "", draftInvite = "", draftSearch = "", draftVisibility = "SEMI_PRIVATE";
    private boolean onlyFree = true, circleFirst = true;
    /** The member whose leader actions are shown in place of their volume slider. */
    private String expanded = "";
    /** A question before a destructive action ("Remove Mara?"), or null. */
    private Component confirmText;
    private Component confirmLabel;
    private Runnable confirmAction;
    private EditBox nameBox, inviteBox, searchBox;
    private final List<AbstractWidget> rowWidgets = new ArrayList<>();
    /** Text drawn this frame: positions are worked out in init and drawn in extractRenderState. */
    private final List<Runnable> drawings = new ArrayList<>();
    /** Clickable areas drawn by the window itself (cards, sub-tabs, choices). */
    private final List<Area> areas = new ArrayList<>();

    private record Area(int x, int y, int width, int height, Runnable action) {
        boolean contains(double px, double py) { return px >= x && px < x + width && py >= y && py < y + height; }
    }

    private PartyScreen(Screen parent, JsonObject state) {
        super(Component.translatable(KEY + "title"), parent);
        this.state = state;
        this.mode = state.has("party") ? Mode.MINE : Mode.START;
    }

    public static void initialize() {
        openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.crazy-world-progression.open_party",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O,
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("crazy-world-progression", "party"))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openKey.consumeClick()) if (client.player != null && client.gui.screen() == null) requestOpen();
        });
        ClientPlayNetworking.registerGlobalReceiver(Parties.StatePayload.TYPE, (payload, context) -> {
            JsonObject received = JsonParser.parseString(payload.json()).getAsJsonObject();
            Minecraft client = context.client();
            if (client.gui.screen() instanceof PartyScreen screen) screen.update(received);
            else if (payload.open()) client.gui.setScreen(new PartyScreen(client.gui.screen(), received));
        });
    }

    static KeyMapping openKey() { return openKey; }

    public static void requestOpen() {
        send("open", "", "");
    }

    private static void send(String action, String a, String b) {
        if (ClientPlayNetworking.canSend(Parties.ActionPayload.TYPE))
            ekuzo.crazyworldprogression.client.CwpClientPayloads.send(new Parties.ActionPayload(action, a, b));
    }

    @Override
    protected String tabId() { return "party"; }

    private static Component t(String key, Object... args) { return Component.translatable(KEY + key, args); }

    private void keepDrafts() {
        if (nameBox != null) draftName = nameBox.getValue();
        if (inviteBox != null) draftInvite = inviteBox.getValue();
        if (searchBox != null) draftSearch = searchBox.getValue();
    }

    private void update(JsonObject received) {
        keepDrafts();
        boolean had = state.has("party");
        state = received;
        boolean has = state.has("party");
        // Joining or founding opens the party; leaving it returns to the start.
        if (!had && has) mode = Mode.MINE;
        if (had && !has) mode = Mode.START;
        if (mode == Mode.SETTINGS && !leader()) mode = Mode.MINE;
        rebuildWidgets();
    }

    private JsonObject party() { return state.has("party") ? state.getAsJsonObject("party") : null; }

    private boolean leader() { return party() != null && party().get("leader").getAsBoolean(); }

    // ------------------------------------------------------------------------------------------------ layout

    @Override
    protected void init() {
        nameBox = inviteBox = searchBox = null;
        rowWidgets.clear();
        drawings.clear();
        rowDrawings.clear();
        areas.clear();
        windowWidth = Math.min(PREFERRED_WIDTH, width - 16);
        windowHeight = fittedHeight(PREFERRED_HEIGHT);
        left = (width - windowWidth) / 2;
        top = centeredTop(windowHeight);
        if (confirmText != null) {
            buildConfirm();
            return;
        }
        int x = left + PADDING, y = top + 10, inner = windowWidth - PADDING * 2;
        y = buildModeRow(x, y, inner);
        switch (mode) {
            case START -> buildStart(x, y, inner);
            case CREATE -> buildCreate(x, y, inner);
            case FIND -> buildFind(x, y, inner);
            case MINE -> buildMine(x, y, inner);
            case SETTINGS -> buildSettings(x, y, inner);
        }
    }

    private int bottom() { return top + windowHeight - 8; }

    private Button button(Component label, int x, int y, int width, int height, Runnable action) {
        return addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, width, height).build());
    }

    private void say(Component text, int x, int y, int width, int color) {
        if (color == PanelStyle.get().heading())
            drawings.add(() -> PanelStyle.get().sectionHeading(graphicsNow, font, text, x, y, width, mouseNowX, mouseNowY));
        else drawings.add(() -> UiText.line(graphicsNow, font, text, x, y, width, color, mouseNowX, mouseNowY));
    }

    private void switchMode(Mode next) {
        keepDrafts();
        mode = next;
        listScroll = 0;
        expanded = "";
        rebuildWidgets();
    }

    /** In a party: My party · Find a party · Settings (leader). Elsewhere a way back to the start. */
    private int buildModeRow(int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        List<Mode> modes = new ArrayList<>();
        if (party() != null) {
            modes.add(Mode.MINE);
            modes.add(Mode.FIND);
            if (leader()) modes.add(Mode.SETTINGS);
        } else if (mode != Mode.START) {
            Component back = t("back");
            int backWidth = font.width(back) + 8;
            areas.add(new Area(x - 2, y - 2, backWidth, 13, () -> switchMode(Mode.START)));
            drawings.add(() -> graphicsNow.text(font, back, x, y, new Area(x - 2, y - 2, backWidth, 13, null)
                    .contains(mouseNowX, mouseNowY) ? style.accent() : style.muted(), false));
            return y + 16;
        } else {
            return y;
        }
        int tabX = x, tabWidth = Math.min(130, (inner - 8) / modes.size());
        for (Mode each : modes) {
            Component label = t("mode." + each.name().toLowerCase(Locale.ROOT));
            int at = tabX;
            boolean selected = each == mode;
            areas.add(new Area(at, y - 3, tabWidth, 15, () -> switchMode(each)));
            drawings.add(() -> style.subTab(graphicsNow, font, at, y - 3, tabWidth, 15, label, selected,
                    new Area(at, y - 3, tabWidth, 15, null).contains(mouseNowX, mouseNowY)));
            tabX += tabWidth + 4;
        }
        return y + 18;
    }

    // ------------------------------------------------------------------------------------------------ start

    private void buildStart(int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        say(t("start.none"), x, y, inner, style.muted());
        y += 14;
        int cardWidth = (inner - 8) / 2, cardHeight = 62;
        card(x, y, cardWidth, cardHeight, new ItemStack(Items.GOLDEN_HELMET), t("start.create"), t("start.create.hint"),
                () -> switchMode(Mode.CREATE));
        card(x + cardWidth + 8, y, inner - cardWidth - 8, cardHeight, new ItemStack(Items.SPYGLASS), t("start.find"),
                t("start.find.hint", state.getAsJsonArray("browser").size()), () -> switchMode(Mode.FIND));
        y += cardHeight + 12;
        JsonArray invites = state.getAsJsonArray("invites");
        say(t("invites", invites.size()), x, y, inner, style.heading());
        y += 13;
        if (invites.isEmpty()) {
            say(t("invites.none"), x, y + 2, inner, style.muted());
            return;
        }
        for (JsonElement element : invites) {
            if (y + 20 > bottom()) break;
            JsonObject invite = element.getAsJsonObject();
            String id = invite.get("id").getAsString();
            int rowY = y;
            drawings.add(() -> graphicsNow.fill(x, rowY, x + inner, rowY + 20, style.hover()));
            say(Component.literal(invite.get("name").getAsString()), x + 6, y + 2, inner - 170, style.text());
            say(t("invite.from", invite.get("leader").getAsString()), x + 6, y + 11, inner - 170, style.muted());
            ekuzo.crazyworldprogression.client.style.PanelStyle.primary(button(t("join"), x + inner - 152, y + 2, 74, 16, () -> send("accept_invite", id, "")));
            button(t("decline"), x + inner - 76, y + 2, 74, 16, () -> send("decline_invite", id, ""));
            y += 23;
        }
    }

    private void card(int x, int y, int width, int height, ItemStack icon, Component name, Component hint, Runnable action) {
        PanelStyle style = PanelStyle.get();
        areas.add(new Area(x, y, width, height, action));
        drawings.add(() -> {
            boolean hovered = new Area(x, y, width, height, null).contains(mouseNowX, mouseNowY);
            graphicsNow.fill(x, y, x + width, y + height, hovered ? style.selection() : style.hover());
            graphicsNow.outline(x, y, width, height, hovered ? style.accent() : style.rule());
            graphicsNow.item(icon, x + 7, y + 7);
            UiText.line(graphicsNow, font, name, x + 28, y + 11, width - 34, style.title());
            UiText.paragraph(graphicsNow, font, hint, x + 7, y + 29, width - 14, 3, style.muted());
        });
    }

    // ------------------------------------------------------------------------------------------------ create

    private void buildCreate(int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        nameBox = new EditBox(font, x, y, inner, 18, t("create.name"));
        nameBox.setMaxLength(24);
        nameBox.setHint(t("create.name"));
        nameBox.setValue(draftName);
        addRenderableWidget(nameBox);
        y += 24;
        say(t("create.who"), x, y, inner, style.heading());
        y += 12;
        y = visibilityChoices(x, y, inner, draftVisibility, value -> {
            keepDrafts();
            draftVisibility = value;
            rebuildWidgets();
        });
        ekuzo.crazyworldprogression.client.style.PanelStyle.primary(button(t("create.button"), x, Math.min(y + 4, bottom() - 20), inner, 20, () -> {
            keepDrafts();
            send("create", draftName.trim(), draftVisibility);
        }));
    }

    /** The five visibilities as choices, each with a line saying what it means; returns the y below them. */
    private int visibilityChoices(int x, int y, int inner, String current, java.util.function.Consumer<String> pick) {
        PanelStyle style = PanelStyle.get();
        int rowHeight = Math.max(14, Math.min(22, (bottom() - 26 - y) / VISIBILITIES.size()));
        for (String visibility : VISIBILITIES) {
            int rowY = y;
            boolean selected = visibility.equals(current);
            areas.add(new Area(x, rowY, inner, rowHeight - 2, () -> pick.accept(visibility)));
            drawings.add(() -> {
                boolean hovered = new Area(x, rowY, inner, rowHeight - 2, null).contains(mouseNowX, mouseNowY);
                if (selected) style.selectedRow(graphicsNow, x, rowY, inner, rowHeight - 2);
                else if (hovered) graphicsNow.fill(x, rowY, x + inner, rowY + rowHeight - 2, style.hover());
                style.marker(graphicsNow, x + 5, rowY + (rowHeight - 2) / 2 - 3, selected ? style.accent() : style.muted());
                Component name = t("visibility." + visibility);
                int nameWidth = Math.min(font.width(name), 110);
                UiText.line(graphicsNow, font, name, x + 15, rowY + (rowHeight - 10) / 2, 110, selected ? style.title() : style.text());
                UiText.line(graphicsNow, font, t("visibility." + visibility + ".description"), x + 23 + nameWidth,
                        rowY + (rowHeight - 10) / 2, inner - 30 - nameWidth, style.muted(), mouseNowX, mouseNowY);
            });
            y += rowHeight;
        }
        return y;
    }

    // ------------------------------------------------------------------------------------------------ find

    private void buildFind(int x, int y, int inner) {
        int toggleWidth = Math.min(130, (inner - 8) / 4);
        searchBox = new EditBox(font, x, y, inner - toggleWidth * 2 - 8, 18, t("find.search"));
        searchBox.setMaxLength(32);
        searchBox.setHint(t("find.search"));
        searchBox.setValue(draftSearch);
        searchBox.setResponder(value -> {
            draftSearch = value;
            listScroll = 0;
            buildRows();
        });
        addRenderableWidget(searchBox);
        button(t(onlyFree ? "find.free.on" : "find.free"), x + inner - toggleWidth * 2 - 4, y, toggleWidth, 18, () -> {
            onlyFree = !onlyFree;
            switchMode(Mode.FIND);
        }).setTooltip(Tooltip.create(t("find.free.tooltip")));
        button(t(circleFirst ? "find.circle.on" : "find.circle"), x + inner - toggleWidth, y, toggleWidth, 18, () -> {
            circleFirst = !circleFirst;
            switchMode(Mode.FIND);
        }).setTooltip(Tooltip.create(t("find.circle.tooltip")));
        listTop = y + 24;
        buildRows();
    }

    private int listTop;
    private final List<Runnable> rowDrawings = new ArrayList<>();

    /** The parties matching the search and switches, friends and clan first when asked. */
    private List<JsonObject> found() {
        List<JsonObject> parties = new ArrayList<>();
        String search = draftSearch.trim().toLowerCase(Locale.ROOT);
        for (JsonElement element : state.getAsJsonArray("browser")) {
            JsonObject party = element.getAsJsonObject();
            boolean full = party.get("members").getAsInt() >= party.get("max").getAsInt();
            if (onlyFree && full && !party.get("requested").getAsBoolean()) continue;
            if (!search.isEmpty() && !party.get("name").getAsString().toLowerCase(Locale.ROOT).contains(search)
                    && !party.get("leader").getAsString().toLowerCase(Locale.ROOT).contains(search)
                    && !party.get("activity").getAsString().toLowerCase(Locale.ROOT).contains(search)) continue;
            parties.add(party);
        }
        if (circleFirst) parties.sort(java.util.Comparator.comparing(party -> relation(party).isEmpty()));
        return parties;
    }

    private static String relation(JsonObject party) { return party.has("relation") ? party.get("relation").getAsString() : ""; }

    private static final int FIND_ROW = 26;

    private int findRows() { return Math.max(1, (bottom() - 12 - listTop) / FIND_ROW); }

    /** The list part of Find: rebuilt alone while typing, so the search box keeps its focus. */
    private void buildRows() {
        rowWidgets.forEach(this::removeWidget);
        rowWidgets.clear();
        rowDrawings.clear();
        PanelStyle style = PanelStyle.get();
        int x = left + PADDING, inner = windowWidth - PADDING * 2;
        List<JsonObject> parties = found();
        int rows = findRows();
        listScroll = UiText.clampScroll(listScroll, parties.size(), rows);
        int partyCount = parties.size();
        rowDrawings.add(() -> style.scrollbar(graphicsNow, x + inner + 3, listTop, rows * FIND_ROW, partyCount, rows, listScroll));
        boolean inParty = party() != null;
        if (parties.isEmpty()) {
            Component empty = t(state.getAsJsonArray("browser").isEmpty() ? "find.none" : "find.empty");
            rowDrawings.add(() -> UiText.paragraph(graphicsNow, font, empty, x, listTop + 4, inner, 3, style.muted()));
        }
        for (int index = listScroll; index < parties.size() && index < listScroll + rows; index++) {
            JsonObject party = parties.get(index);
            int y = listTop + (index - listScroll) * FIND_ROW;
            String id = party.get("id").getAsString();
            int members = party.get("members").getAsInt(), max = party.get("max").getAsInt();
            boolean semi = party.get("visibility").getAsString().equals("SEMI_PRIVATE");
            boolean requested = party.get("requested").getAsBoolean();
            String rel = relation(party);
            String activity = party.get("activity").getAsString();
            String action = requested ? "withdraw" : members >= max ? "full" : semi ? "request" : "join";
            int buttonWidth = 76, slotsWidth = Math.min(max, 8) * 7 + 2, accessWidth = 66;
            int textWidth = inner - buttonWidth - slotsWidth - accessWidth - 24;
            rowDrawings.add(() -> {
                graphicsNow.fill(x, y, x + inner, y + FIND_ROW - 3, style.hover());
                int nameWidth = textWidth;
                if (!rel.isEmpty()) {
                    Component tag = t("relation." + rel);
                    int tagWidth = font.width(tag);
                    nameWidth -= tagWidth + 6;
                    graphicsNow.text(font, tag, x + 6 + Math.min(font.width(party.get("name").getAsString()), nameWidth) + 6, y + 3,
                            style.accent(), false);
                }
                UiText.line(graphicsNow, font, Component.literal(party.get("name").getAsString()), x + 6, y + 3, nameWidth,
                        style.title(), mouseNowX, mouseNowY);
                Component sub = activity.isEmpty() ? t("find.led_by", party.get("leader").getAsString())
                        : t("find.led_by_in", party.get("leader").getAsString(), activity);
                UiText.line(graphicsNow, font, sub, x + 6, y + 13, textWidth, style.muted(), mouseNowX, mouseNowY);
                int slotX = x + inner - buttonWidth - accessWidth - slotsWidth - 12;
                if (max <= 8) {
                    for (int slot = 0; slot < max; slot++) {
                        int sx = slotX + slot * 7;
                        graphicsNow.outline(sx, y + 8, 6, 6, style.rule());
                        if (slot < members) graphicsNow.fill(sx + 1, y + 9, sx + 5, y + 13, style.good());
                    }
                } else UiText.line(graphicsNow, font, Component.literal(members + "/" + max), slotX, y + 7, slotsWidth, style.text());
                UiText.centered(graphicsNow, font, t(semi ? "access.request" : "access.open"),
                        x + inner - buttonWidth - 8 - accessWidth / 2, y + 7, accessWidth, style.muted());
            });
            Button button = ekuzo.crazyworldprogression.client.style.PanelStyle.primary(Button.builder(t("find." + action), ignored -> send(action.equals("withdraw") ? "cancel_request" : "join", id, ""))
                    .bounds(x + inner - buttonWidth - 2, y + 2, buttonWidth, 18)
                    .tooltip(Tooltip.create(inParty && !requested ? t("find.in_party")
                            : t(requested ? "find.withdraw.tooltip" : semi ? "find.semi" : "find.public"))).build());
            button.active = requested || !inParty && !action.equals("full");
            rowWidgets.add(addRenderableWidget(button));
        }
        if (parties.size() > rows) {
            Component count = t("find.range", listScroll + 1, Math.min(parties.size(), listScroll + rows), parties.size());
            rowDrawings.add(() -> UiText.line(graphicsNow, font, count, x, bottom() - 9, inner, style.muted()));
        }
    }

    // ------------------------------------------------------------------------------------------------ my party

    private void buildMine(int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        JsonObject party = party();
        boolean leader = leader();
        String visibility = party.get("visibility").getAsString();
        String activity = party.get("activity").getAsString();
        boolean pvp = party.has("pvp") && party.get("pvp").getAsBoolean();
        boolean privateVoice = party.has("private_voice") && party.get("private_voice").getAsBoolean();
        say(Component.literal(party.get("name").getAsString()), x, y, inner, style.title());
        Component summary = t("visibility." + visibility).copy().append(" · ").append(t(pvp ? "summary.pvp_on" : "summary.pvp_off"))
                .append(" · ").append(t(privateVoice ? "summary.voice_private" : "summary.voice_open"));
        if (!activity.isEmpty()) summary = summary.copy().append(" · ").append(t("summary.in", activity));
        say(summary, x, y + 11, inner, style.muted());
        y += 26;
        JsonArray members = party.getAsJsonArray("members");
        JsonArray requests = party.getAsJsonArray("requests");
        int max = party.get("max").getAsInt();
        // Room below the members: free places, requests (leader), invite field (leader) and the footer buttons.
        int reserved = 26 + (leader ? 24 : 0) + (leader && !requests.isEmpty() ? 14 + Math.min(2, requests.size()) * 20 : 0) + 16;
        int visible = Math.max(1, Math.min(members.size(), (bottom() - reserved - y - 12) / 20));
        memberScroll = Math.max(0, Math.min(memberScroll, members.size() - visible));
        String range = members.size() > visible ? " (" + (memberScroll + 1) + "-" + (memberScroll + visible) + ")" : "";
        say(t("mine.members", members.size(), max).copy().append(range), x, y, inner, style.heading());
        y += 12;
        for (int index = memberScroll; index < memberScroll + visible; index++) {
            JsonObject member = members.get(index).getAsJsonObject();
            String id = member.get("id").getAsString();
            String name = member.get("name").getAsString();
            boolean isLeader = member.get("leader").getAsBoolean();
            boolean online = member.get("online").getAsBoolean();
            boolean self = minecraft.player != null && minecraft.player.getUUID().toString().equals(id);
            int rowY = y;
            boolean actions = leader && !isLeader;
            boolean open = actions && expanded.equals(id);
            int controls = (open ? 150 : 96) + (actions ? 22 : 0);
            drawings.add(() -> {
                graphicsNow.fill(x, rowY, x + inner, rowY + 18, style.hover());
                if (isLeader) graphicsNow.text(font, "♛", x + 5, rowY + 5, style.accent(), false);
                else style.marker(graphicsNow, x + 6, rowY + 7, online ? style.good() : style.muted());
                Component shown = online ? Component.literal(name) : Component.literal(name).append(" ").append(t("mine.offline"));
                UiText.line(graphicsNow, font, shown, x + 17, rowY + 5, inner - controls - 22, online ? style.text() : style.muted(),
                        mouseNowX, mouseNowY);
            });
            if (open) {
                button(t("mine.promote"), x + inner - controls - 2, y + 1, 64, 16, () -> send("promote", id, ""));
                button(t("mine.kick"), x + inner - controls + 64, y + 1, controls - 20 - 66, 16, () -> ask(
                        t("confirm.kick", name), t("confirm.kick.button"), () -> send("kick", id, "")));
            } else {
                MemberVolumeSlider volume = new MemberVolumeSlider(UUID.fromString(id), x + inner - controls - 2, y + 1, 92, 16);
                volume.active = VOICE_AVAILABLE && !self;
                volume.setTooltip(Tooltip.create(self ? t("volume.self") : VOICE_AVAILABLE ? t("volume", name) : t("volume.missing")));
                addRenderableWidget(volume);
            }
            if (actions) button(Component.literal(expanded.equals(id) ? "×" : "⋮"), x + inner - 20, y + 1, 18, 16, () -> {
                expanded = expanded.equals(id) ? "" : id;
                keepDrafts();
                rebuildWidgets();
            }).setTooltip(Tooltip.create(t("mine.actions")));
            y += 20;
        }
        int free = Math.max(0, max - members.size());
        if (free > 0) {
            int rowY = y;
            Component freeText = free == 1 ? t("mine.free.one") : t("mine.free", free);
            drawings.add(() -> {
                graphicsNow.outline(x, rowY, inner, 16, style.rule());
                UiText.line(graphicsNow, font, freeText, x + 8, rowY + 4, inner - 16, style.muted());
            });
            y += 20;
        }
        if (leader && !requests.isEmpty()) {
            say(t("mine.requests", requests.size()), x, y + 2, inner, style.heading());
            y += 14;
            for (int index = 0; index < Math.min(2, requests.size()); index++) {
                JsonObject request = requests.get(index).getAsJsonObject();
                String id = request.get("id").getAsString();
                int rowY = y;
                drawings.add(() -> graphicsNow.fill(x, rowY, x + inner, rowY + 18, style.selection()));
                say(Component.literal(request.get("name").getAsString()), x + 8, y + 5, inner - 170, style.text());
                ekuzo.crazyworldprogression.client.style.PanelStyle.primary(button(t("mine.accept"), x + inner - 156, y + 1, 76, 16, () -> send("accept_request", id, "")));
                button(t("mine.deny"), x + inner - 78, y + 1, 76, 16, () -> send("deny_request", id, ""));
                y += 20;
            }
        }
        int footer = bottom() - 20;
        if (leader) {
            inviteBox = new EditBox(font, x, footer - 24, inner - 84, 18, t("mine.invite.hint"));
            inviteBox.setMaxLength(16);
            inviteBox.setHint(t("mine.invite.hint"));
            inviteBox.setValue(draftInvite);
            inviteBox.setResponder(this::suggestName);
            suggestName(inviteBox.getValue());
            addRenderableWidget(inviteBox);
            ekuzo.crazyworldprogression.client.style.PanelStyle.primary(button(t("mine.invite"), x + inner - 80, footer - 24, 80, 18, () -> {
                String target = inviteBox.getValue().trim();
                draftInvite = "";
                send("invite", target, "");
            }));
        }
        int half = (inner - 6) / 2;
        button(t("mine.leave"), x, footer, leader ? half : inner, 20, () -> send("leave", "", ""));
        if (leader) button(t("mine.disband"), x + half + 6, footer, inner - half - 6, 20, () -> ask(
                t("confirm.disband", party.get("name").getAsString()), t("confirm.disband.button"), () -> send("disband", "", "")));
    }

    // ------------------------------------------------------------------------------------------------ settings

    private void buildSettings(int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        JsonObject party = party();
        nameBox = new EditBox(font, x, y, inner - 104, 18, t("create.name"));
        nameBox.setMaxLength(24);
        nameBox.setValue(draftName.isEmpty() ? party.get("name").getAsString() : draftName);
        addRenderableWidget(nameBox);
        button(t("settings.rename"), x + inner - 100, y, 100, 18, () -> {
            String name = nameBox.getValue();
            draftName = "";
            send("rename", name, "");
        });
        y += 24;
        say(t("create.who"), x, y, inner, style.heading());
        y += 12;
        String visibility = party.get("visibility").getAsString();
        y = visibilityChoices(x, y, inner, visibility, value -> send("visibility", value, ""));
        boolean pvp = party.has("pvp") && party.get("pvp").getAsBoolean();
        boolean privateVoice = party.has("private_voice") && party.get("private_voice").getAsBoolean();
        int max = party.get("max").getAsInt();
        int rowY = Math.min(y + 4, bottom() - 20);
        int third = (inner - 12) / 3;
        button(t("settings.pvp", t(pvp ? "on" : "off")), x, rowY, third, 20, () -> send("pvp", Boolean.toString(!pvp), ""))
                .setTooltip(Tooltip.create(t("settings.pvp.tooltip")));
        button(Component.literal("-"), x + third + 6, rowY, 20, 20, () -> send("max_size", Integer.toString(max - 1), ""));
        int sizeX = x + third + 28, sizeWidth = third - 44;
        drawings.add(() -> UiText.centered(graphicsNow, font, t("settings.max", max), sizeX + sizeWidth / 2, rowY + 6, sizeWidth,
                style.text()));
        button(Component.literal("+"), x + third * 2 + 6 - 20, rowY, 20, 20, () -> send("max_size", Integer.toString(max + 1), ""));
        button(t("settings.voice", t(privateVoice ? "voice.private" : "voice.open")), x + third * 2 + 12, rowY,
                inner - third * 2 - 12, 20, () -> send("voice_mode", privateVoice ? "open" : "private", ""))
                .setTooltip(Tooltip.create(t("settings.voice.tooltip")));
    }

    // ------------------------------------------------------------------------------------------------ confirm

    private void ask(Component text, Component label, Runnable action) {
        keepDrafts();
        confirmText = text;
        confirmLabel = label;
        confirmAction = action;
        rebuildWidgets();
    }

    private int[] confirmBox() {
        int boxWidth = Math.min(280, windowWidth - 40), boxHeight = 84;
        return new int[] {left + (windowWidth - boxWidth) / 2, top + (windowHeight - boxHeight) / 2, boxWidth, boxHeight};
    }

    private void buildConfirm() {
        int[] box = confirmBox();
        int half = (box[2] - 30) / 2;
        button(t("confirm.cancel"), box[0] + 10, box[1] + box[3] - 28, half, 20, () -> {
            confirmText = null;
            rebuildWidgets();
        });
        button(confirmLabel, box[0] + 20 + half, box[1] + box[3] - 28, half, 20, () -> {
            Runnable action = confirmAction;
            confirmText = null;
            rebuildWidgets();
            action.run();
        });
    }

    // ------------------------------------------------------------------------------------------------ input

    private void suggestName(String typed) {
        if (inviteBox == null) return;
        String match = null;
        if (!typed.isEmpty()) for (JsonElement element : state.getAsJsonArray("online")) {
            String name = element.getAsString();
            if (name.toLowerCase(Locale.ROOT).startsWith(typed.toLowerCase(Locale.ROOT))) { match = name; break; }
        }
        inviteBox.setSuggestion(match == null || match.length() == typed.length() ? null : match.substring(typed.length()));
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE && confirmText != null) {
            confirmText = null;
            rebuildWidgets();
            return true;
        }
        if (event.key() == GLFW.GLFW_KEY_TAB && inviteBox != null && inviteBox.isFocused()) {
            String typed = inviteBox.getValue();
            for (JsonElement element : state.getAsJsonArray("online")) {
                String name = element.getAsString();
                if (!typed.isEmpty() && name.toLowerCase(Locale.ROOT).startsWith(typed.toLowerCase(Locale.ROOT))) {
                    inviteBox.setValue(name);
                    return true;
                }
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && confirmText == null) {
            for (Area area : List.copyOf(areas))
                if (area.action() != null && area.contains(event.x(), event.y())) {
                    Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance
                            .forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    area.action().run();
                    return true;
                }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (confirmText != null) return true;
        int step = vertical < 0 ? 1 : -1;
        if (mode == Mode.FIND) {
            int previous = listScroll;
            listScroll = Math.max(0, listScroll + step);
            if (listScroll != previous) buildRows();
            return true;
        }
        if (mode == Mode.MINE) {
            int previous = memberScroll;
            memberScroll = Math.max(0, memberScroll + step);
            if (memberScroll != previous) {
                keepDrafts();
                rebuildWidgets();
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    // ------------------------------------------------------------------------------------------------ drawing

    private GuiGraphicsExtractor graphicsNow;
    private int mouseNowX, mouseNowY;

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        PanelStyle style = PanelStyle.get();
        graphicsNow = graphics;
        mouseNowX = mouseX;
        mouseNowY = mouseY;
        shell(graphics, left, top, windowWidth, windowHeight);
        if (confirmText == null) {
            drawings.forEach(Runnable::run);
            rowDrawings.forEach(Runnable::run);
        } else {
            int[] box = confirmBox();
            graphics.fill(left, top, left + windowWidth, top + windowHeight, 0x80000000);
            style.window(graphics, box[0], box[1], box[2], box[3]);
            UiText.paragraph(graphics, font, confirmText, box[0] + 10, box[1] + 10, box[2] - 20, 4, style.text());
        }
        PanelStyle.styling(true);
        try {
            super.extractRenderState(graphics, mouseX, mouseY, delta);
        } finally {
            PanelStyle.styling(false);
        }
        extractMenuBar(graphics, mouseX, mouseY);
    }

    @Override
    public void removed() {
        // Switching tabs replaces this window without onClose: the server stops sending updates either way.
        send("close", "", "");
    }

    private static final class MemberVolumeSlider extends AbstractSliderButton {
        private final UUID member;

        private MemberVolumeSlider(UUID member, int x, int y, int width, int height) {
            super(x, y, width, height, Component.empty(), PartyVoiceVolumes.percent(member) / 200.0);
            this.member = member;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            if (member != null) setMessage(Component.translatable(KEY + "volume.value", PartyVoiceVolumes.percent(member)));
        }

        @Override
        protected void applyValue() {
            PartyVoiceVolumes.setPercent(member, (int) Math.round(value * 200));
            updateMessage();
        }
    }
}
