package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.client.style.PanelStyle;
import ekuzo.crazyworldprogression.client.style.UiText;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import ekuzo.crazyworldprogression.social.SocialNetworking;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Friends and clan, a tab of the menu (U, or /social). Two tabs: Friends (add someone and answer requests on the left,
 * the friends on the right, online first) and Clan. Without a clan, the Clan tab shows an invite and founding one; in a
 * clan it shows the clan's tier and XP, then Members (ranks, online, the managers' actions behind "⋮", inviting, clan
 * chat, leaving) and Missions (today's and this week's clan missions). Removing a friend or member, leaving and
 * disbanding ask first. All changes go to the server (SocialNetworking), which sends back the new state.
 */
public final class SocialScreen extends MenuScreen {
    private static final String KEY = "screen.crazy-world-progression.social.";
    private static final int ROW = 20, PAD = 12;
    private static KeyMapping openKey;

    enum Tab { FRIENDS, CLAN }

    /** The tabs the window opens on: the ones used last. */
    static Tab lastTab = Tab.FRIENDS;
    private static boolean lastMissions;

    private JsonObject state;
    private Tab tab = lastTab;
    private boolean missions = lastMissions;
    private int friendScroll, memberScroll;
    private String expanded = "";
    private EditBox nameBox, tagBox, clanNameBox, inviteBox;
    private String draftName = "", draftTag = "", draftClanName = "", draftInvite = "";

    private SocialScreen(Screen parent, JsonObject state) {
        super(Component.translatable("menu.crazy-world-progression.tab.social"), parent);
        this.state = state;
    }

    static void initialize() {
        openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.crazy-world-progression.open_social",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_U,
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("crazy-world-progression", "social"))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openKey.consumeClick()) if (client.player != null && client.gui.screen() == null) send("open", "");
        });
        ClientPlayNetworking.registerGlobalReceiver(SocialNetworking.StatePayload.TYPE, (payload, context) -> {
            JsonObject received = JsonParser.parseString(payload.json()).getAsJsonObject();
            Minecraft client = context.client();
            if (client.gui.screen() instanceof SocialScreen screen) screen.update(received);
            else if (payload.open()) client.gui.setScreen(new SocialScreen(client.gui.screen(), received));
        });
    }

    static KeyMapping openKey() { return openKey; }

    static void requestOpen() { send("open", ""); }

    @Override
    protected String tabId() { return "social"; }

    private static void send(String action, String argument) {
        if (ClientPlayNetworking.canSend(SocialNetworking.ActionPayload.TYPE))
            ekuzo.crazyworldprogression.client.CwpClientPayloads.send(new SocialNetworking.ActionPayload(action, argument));
    }

    private static Component t(String key, Object... args) { return Component.translatable(KEY + key, args); }

    private void update(JsonObject received) {
        keepDrafts();
        state = received;
        rebuildWidgets();
    }

    private void keepDrafts() {
        if (nameBox != null) draftName = nameBox.getValue();
        if (tagBox != null) draftTag = tagBox.getValue();
        if (clanNameBox != null) draftClanName = clanNameBox.getValue();
        if (inviteBox != null) draftInvite = inviteBox.getValue();
    }

    private void refresh() {
        keepDrafts();
        rebuildWidgets();
    }

    private Button button(Component label, int x, int y, int width, int height, Runnable action) {
        return addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, width, height).build());
    }

    private EditBox box(int x, int y, int width, Component hint, int length, String value) {
        EditBox box = new EditBox(font, x, y, width, 18, hint);
        box.setHint(hint);
        box.setMaxLength(length);
        box.setValue(value);
        return addRenderableWidget(box);
    }

    private int bottom() { return menuTop() + menuHeight() - 8; }

    @Override
    protected void init() {
        nameBox = tagBox = clanNameBox = inviteBox = null;
        if (beginWindow()) return;
        int x = menuLeft() + PAD, y = menuTop() + 10, inner = menuWidth() - PAD * 2;
        JsonObject clan = state.has("clan") ? state.getAsJsonObject("clan") : null;
        Component clanLabel = clan == null ? t("tab.clan") : t("tab.clan_tag", clan.get("tag").getAsString());
        y = subTabs(List.of(t("tab.friends", onlineFriends(), state.getAsJsonArray("friends").size()), clanLabel),
                tab.ordinal(), index -> {
                    tab = Tab.values()[index];
                    lastTab = tab;
                    expanded = "";
                    refresh();
                }, x, y, inner);
        if (tab == Tab.FRIENDS) buildFriends(x, y, inner);
        else if (clan == null) buildNoClan(x, y, inner);
        else buildClan(clan, x, y, inner);
        String error = state.has("error") ? state.get("error").getAsString() : "";
        if (!error.isEmpty()) text(Component.literal(error), x, bottom() - 9, inner, PanelStyle.get().bad());
    }

    private int onlineFriends() {
        int online = 0;
        for (JsonElement element : state.getAsJsonArray("friends"))
            if (element.getAsJsonObject().get("online").getAsBoolean()) online++;
        return online;
    }

    // ------------------------------------------------------------------------------------------------ friends

    private void buildFriends(int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        int side = Math.min(190, inner / 2 - 10), listX = x + side + 20, listWidth = inner - side - 20;
        // Left: add a friend, answer requests.
        text(t("friends.add"), x, y, side, style.heading());
        nameBox = box(x, y + 12, side - 74, t("friends.name"), 16, draftName);
        ekuzo.crazyworldprogression.client.style.PanelStyle.primary(button(t("friends.add.button"), x + side - 70, y + 12, 70, 18, () -> {
            draftName = "";
            send("friend_add", nameBox.getValue().trim());
        }));
        int ry = y + 40;
        JsonArray requests = state.getAsJsonArray("requests");
        text(t("friends.requests", requests.size()), x, ry, side, style.heading());
        ry += 12;
        if (requests.isEmpty()) text(t("friends.requests.none"), x, ry + 2, side, style.muted());
        for (JsonElement element : requests) {
            if (ry + ROW > bottom() - 24) break;
            String name = element.getAsString();
            int rowY = ry;
            draw(graphics -> graphics.fill(x, rowY, x + side, rowY + ROW - 2, style.selection()));
            text(Component.literal(name), x + 6, ry + 5, side - 54, style.text());
            button(Component.literal("✔"), x + side - 44, ry + 1, 20, 16, () -> send("friend_accept", name))
                    .setTooltip(Tooltip.create(t("friends.accept")));
            button(Component.literal("✕"), x + side - 22, ry + 1, 20, 16, () -> send("friend_deny", name))
                    .setTooltip(Tooltip.create(t("friends.deny")));
            ry += ROW;
        }
        int infoY = bottom() - 20;
        draw(graphics -> UiText.paragraph(graphics, font, t("friends.chests", state.get("chests").getAsString()), x, infoY, side, 2,
                style.muted()));
        draw(graphics -> style.divider(graphics, listX - 10, y - 2, bottom()));

        // Right: the friends, online first.
        List<JsonObject> friends = new ArrayList<>();
        for (JsonElement element : state.getAsJsonArray("friends")) friends.add(element.getAsJsonObject());
        friends.sort(Comparator.comparing((JsonObject friend) -> !friend.get("online").getAsBoolean())
                .thenComparing(friend -> friend.get("name").getAsString().toLowerCase(java.util.Locale.ROOT)));
        text(t("friends.list", onlineFriends(), friends.size()), listX, y, listWidth, style.heading());
        int fy = y + 14, rows = Math.max(1, (bottom() - 12 - fy) / ROW);
        friendScroll = UiText.clampScroll(friendScroll, friends.size(), rows);
        int friendRows = rows, friendCount = friends.size();
        draw(graphics -> style.scrollbar(graphics, listX + listWidth + 3, fy, friendRows * ROW, friendCount, friendRows, friendScroll));
        if (friends.isEmpty()) {
            int hintY = fy;
            draw(graphics -> UiText.paragraph(graphics, font, t("friends.none"), listX, hintY + 2, listWidth, 3, style.muted()));
        }
        for (int index = friendScroll; index < friends.size() && index < friendScroll + rows; index++) {
            JsonObject friend = friends.get(index);
            String name = friend.get("name").getAsString();
            boolean online = friend.get("online").getAsBoolean();
            int rowY = fy + (index - friendScroll) * ROW;
            draw(graphics -> {
                graphics.fill(listX, rowY, listX + listWidth, rowY + ROW - 2, style.hover());
                style.marker(graphics, listX + 5, rowY + 6, online ? style.good() : style.muted());
                UiText.line(graphics, font, online ? Component.literal(name) : Component.literal(name).append(" ").append(t("offline")),
                        listX + 15, rowY + 5, listWidth - 44, online ? style.text() : style.muted(), mouseNowX, mouseNowY);
            });
            button(Component.literal("✕"), listX + listWidth - 22, rowY + 1, 20, 16, () -> {
                keepDrafts();
                confirm(t("friends.remove.question", name), t("friends.remove"), () -> send("friend_remove", name));
            }).setTooltip(Tooltip.create(t("friends.remove")));
        }
        if (friends.size() > rows) text(t("range", friendScroll + 1, Math.min(friends.size(), friendScroll + rows), friends.size()),
                listX, bottom() - 9, listWidth, style.muted());
    }

    // ------------------------------------------------------------------------------------------------ clan

    private void buildNoClan(int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        text(t("clan.none"), x, y, inner, style.muted());
        y += 16;
        if (state.has("invite")) {
            int rowY = y;
            draw(graphics -> {
                graphics.fill(x, rowY, x + inner, rowY + 24, style.selection());
                graphics.outline(x, rowY, inner, 24, style.accent());
            });
            text(t("clan.invite", state.get("invite").getAsString()), x + 8, y + 8, inner - 170, style.title());
            ekuzo.crazyworldprogression.client.style.PanelStyle.primary(button(t("clan.join"), x + inner - 156, y + 3, 74, 18, () -> send("clan_accept", "")));
            button(t("clan.decline"), x + inner - 78, y + 3, 74, 18, () -> send("clan_decline", ""));
            y += 34;
        }
        text(t("clan.found"), x, y, inner, style.heading());
        y += 12;
        tagBox = box(x, y, 60, t("clan.tag"), 5, draftTag);
        clanNameBox = box(x + 64, y, inner - 64 - 94, t("clan.name"), 32, draftClanName);
        ekuzo.crazyworldprogression.client.style.PanelStyle.primary(button(t("clan.found.button"), x + inner - 90, y, 90, 18, () ->
                send("clan_create", tagBox.getValue().trim() + "|" + clanNameBox.getValue().trim())));
        int hintY = y + 26;
        draw(graphics -> UiText.paragraph(graphics, font, t("clan.found.hint"), x, hintY, inner, 4, style.muted()));
    }

    private void buildClan(JsonObject clan, int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        int tier = clan.get("tier").getAsInt(), xp = clan.get("xp").getAsInt(), next = clan.get("next").getAsInt();
        Component progress = next < 0 ? t("clan.max_tier") : t("clan.xp", xp, next);
        int progressWidth = font.width(progress);
        text(Component.literal("[" + clan.get("tag").getAsString() + "] " + clan.get("name").getAsString()).append(" · ")
                .append(t("clan.tier", tier)), x, y, inner - progressWidth - 8, style.title());
        int headY = y;
        draw(graphics -> graphics.text(font, progress, x + inner - progressWidth, headY, style.muted(), false));
        double share = next < 0 ? 1.0 : Math.min(1.0, xp / (double) Math.max(1, next));
        draw(graphics -> style.bar(graphics, x, headY + 11, inner, share, style.accent()));
        y += 20;
        y = subTabs(List.of(t("clan.members.tab", clan.getAsJsonArray("members").size(), clan.get("cap").getAsInt()),
                t("clan.missions.tab")), missions ? 1 : 0, index -> {
            missions = index == 1;
            lastMissions = missions;
            expanded = "";
            refresh();
        }, x, y + 2, Math.min(inner, 270));
        if (missions) buildMissions(clan, x, y, inner);
        else buildMembers(clan, x, y, inner);
    }

    private void buildMembers(JsonObject clan, int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        String rank = clan.get("rank").getAsString();
        boolean leader = rank.equals("LEADER"), manager = leader || rank.equals("CO_LEADER");
        JsonArray members = clan.getAsJsonArray("members");
        text(t("clan.info", rankLabel(rank), clan.get("chests").getAsString()), x, y, inner, style.muted());
        y += 13;
        int footer = bottom() - 20;
        int rows = Math.max(1, (footer - 4 - y) / ROW);
        memberScroll = UiText.clampScroll(memberScroll, members.size(), rows);
        int memberTop = y, memberRows = rows, memberCount = members.size();
        draw(graphics -> style.scrollbar(graphics, x + inner + 3, memberTop, memberRows * ROW, memberCount, memberRows, memberScroll));
        String me = minecraft.player == null ? "" : minecraft.player.getGameProfile().name();
        for (int index = memberScroll; index < members.size() && index < memberScroll + rows; index++) {
            JsonObject member = members.get(index).getAsJsonObject();
            String name = member.get("name").getAsString(), memberRank = member.get("rank").getAsString();
            boolean online = member.get("online").getAsBoolean();
            boolean self = name.equals(me);
            int rowY = y + (index - memberScroll) * ROW;
            int mine = order(rank), theirs = order(memberRank);
            boolean canKick = !self && manager && theirs < mine;
            boolean canPromote = canKick && (memberRank.equals("MEMBER") || (memberRank.equals("OFFICER") && leader));
            boolean canDemote = canKick && (memberRank.equals("OFFICER") || (memberRank.equals("CO_LEADER") && leader));
            boolean canLead = !self && leader;
            boolean actions = canKick || canLead;
            boolean open = actions && expanded.equals(name);
            Component rankText = rankLabel(memberRank);
            int rankWidth = 70;
            draw(graphics -> {
                graphics.fill(x, rowY, x + inner, rowY + ROW - 2, style.hover());
                if (memberRank.equals("LEADER")) graphics.text(font, "♛", x + 4, rowY + 5, style.accent(), false);
                else style.marker(graphics, x + 5, rowY + 6, online ? style.good() : style.muted());
                int nameWidth = (open ? inner - 260 : inner - rankWidth - 40);
                UiText.line(graphics, font, online ? Component.literal(name) : Component.literal(name).append(" ").append(t("offline")),
                        x + 15, rowY + 5, nameWidth, online ? style.text() : style.muted(), mouseNowX, mouseNowY);
                if (!open) UiText.line(graphics, font, rankText, x + inner - rankWidth - 26, rowY + 5, rankWidth, style.muted());
            });
            if (open) {
                int bx = x + inner - 24;
                bx -= 62;
                button(t("clan.kick"), bx, rowY + 1, 60, 16, () -> {
                    keepDrafts();
                    confirm(t("clan.kick.question", name), t("clan.kick.button"), () -> send("clan_kick", name));
                }).active = canKick;
                bx -= 62;
                button(t("clan.lead"), bx, rowY + 1, 60, 16, () -> {
                    keepDrafts();
                    confirm(t("clan.lead.question", name), t("clan.lead.button"), () -> send("clan_transfer", name));
                }).active = canLead;
                bx -= 52;
                Button demote = button(Component.literal("▼"), bx, rowY + 1, 24, 16, () -> send("clan_demote", name));
                demote.setTooltip(Tooltip.create(t("clan.demote")));
                demote.active = canDemote;
                Button promote = button(Component.literal("▲"), bx + 26, rowY + 1, 24, 16, () -> send("clan_promote", name));
                promote.setTooltip(Tooltip.create(t("clan.promote")));
                promote.active = canPromote;
            }
            if (actions) button(Component.literal(open ? "×" : "⋮"), x + inner - 20, rowY + 1, 18, 16, () -> {
                expanded = expanded.equals(name) ? "" : name;
                refresh();
            }).setTooltip(Tooltip.create(t("clan.actions")));
        }
        if (members.size() > rows) text(t("range", memberScroll + 1, Math.min(members.size(), memberScroll + rows), members.size()),
                x + inner - 90, y - 13, 90, style.muted());
        // Footer: invite (managers), clan chat, leave or disband.
        int fx = x;
        if (manager) {
            inviteBox = box(fx, footer, 130, t("clan.invite.hint"), 16, draftInvite);
            ekuzo.crazyworldprogression.client.style.PanelStyle.primary(button(t("clan.invite.button"), fx + 134, footer, 70, 18, () -> {
                draftInvite = "";
                send("clan_invite", inviteBox.getValue().trim());
            }));
            fx += 212;
        }
        boolean chat = clan.get("chat").getAsBoolean();
        button(t(chat ? "clan.chat.on" : "clan.chat.off"), fx, footer, 110, 18, () -> send("clan_chat", ""))
                .setTooltip(Tooltip.create(t("clan.chat.tooltip")));
        boolean disband = leader;
        button(t(disband ? "clan.disband" : "clan.leave"), x + inner - 100, footer, 100, 18, () -> {
            keepDrafts();
            confirm(t(disband ? "clan.disband.question" : "clan.leave.question", clan.get("name").getAsString()),
                    t(disband ? "clan.disband.button" : "clan.leave.button"), () -> send(disband ? "clan_disband" : "clan_leave", ""));
        });
    }

    private void buildMissions(JsonObject clan, int x, int y, int inner) {
        PanelStyle style = PanelStyle.get();
        int deliverWidth = 96;
        for (String group : new String[]{"daily", "weekly"}) {
            if (y + 12 > bottom()) break;
            text(t("clan.missions." + group), x, y, inner, style.heading());
            y += 13;
            JsonArray list = clan.getAsJsonArray(group);
            if (list.isEmpty()) {
                text(t("clan.missions.none"), x, y, inner, style.muted());
                y += 14;
            }
            for (JsonElement element : list) {
                if (y + 22 > bottom()) break;
                JsonObject mission = element.getAsJsonObject();
                int progress = mission.get("progress").getAsInt(), amount = mission.get("amount").getAsInt();
                boolean done = progress >= amount;
                boolean deliverable = !done && !mission.get("item").getAsString().isEmpty();
                Component amountText = t("clan.missions.progress", progress, amount, mission.get("xp").getAsInt());
                int amountWidth = font.width(amountText), rowY = y;
                int textWidth = inner - amountWidth - 12 - (deliverable ? deliverWidth + 6 : 0);
                double share = progress / (double) Math.max(1, amount);
                draw(graphics -> {
                    UiText.line(graphics, font, Component.literal((done ? "✔ " : "") + mission.get("text").getAsString()), x, rowY + 2,
                            textWidth, done ? style.good() : style.text(), mouseNowX, mouseNowY);
                    graphics.text(font, amountText, x + inner - amountWidth - (deliverable ? deliverWidth + 6 : 0), rowY + 2,
                            style.muted(), false);
                    style.bar(graphics, x, rowY + 13, inner - (deliverable ? deliverWidth + 6 : 0), share, done ? style.good() : style.accent());
                });
                if (deliverable)
                    ekuzo.crazyworldprogression.client.style.PanelStyle.primary(button(t("clan.missions.deliver"), x + inner - deliverWidth, y, deliverWidth, 16, () -> send("clan_deliver", "")))
                            .setTooltip(Tooltip.create(t("clan.missions.deliver.tooltip")));
                y += 22;
            }
            y += 6;
        }
    }

    // ------------------------------------------------------------------------------------------------ input, drawing

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (confirming()) return true;
        int step = vertical < 0 ? 1 : -1;
        if (tab == Tab.FRIENDS) friendScroll = Math.max(0, friendScroll + step);
        else memberScroll = Math.max(0, memberScroll + step);
        refresh();
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        extractWindow(graphics, mouseX, mouseY, delta, null);
    }

    private static Component rankLabel(String rank) {
        return Component.translatable(KEY + "rank." + rank.toLowerCase(java.util.Locale.ROOT));
    }

    private static int order(String rank) {
        return switch (rank) { case "LEADER" -> 3; case "CO_LEADER" -> 2; case "OFFICER" -> 1; default -> 0; };
    }
}
