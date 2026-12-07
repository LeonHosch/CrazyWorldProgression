package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.admin.AdminPanelNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

/** Client receiver and navigation sender for CWP's server-described admin panel. */
public final class AdminPanelClient {
    static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("crazy-world-progression", "admin"));
    private static KeyMapping openKey;
    private static boolean ignoreNextClosedPanelSnapshot;
    // Prevent construction of the static client bridge.
    private AdminPanelClient() {
    }

    // Register the one snapshot receiver used by CWP and every dependent admin module.
    public static void initialize() {
        openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                // One key for the panel: inside a workshop it opens the workshop's page. New name, so older saved
                // bindings (Ctrl+Shift+A, F8) don't carry over.
                "key.crazy-world-progression.admin_panel", InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_F6, CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openKey.consumeClick()) {
                // The server decides: the workshop's pocket editor inside a workshop, else the last page.
                if (client.player != null && client.gui.screen() == null) {
                    ekuzo.crazyworldprogression.client.CwpClientPayloads.send(new AdminPanelNetworking.RequestPanelPayload("@workshop", ""));
                }
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(AdminPanelNetworking.PanelSnapshotPayload.TYPE,
                (payload, context) -> show(context.client(), AdminPanelNetworking.decodeSnapshot(payload.json())));
        ClientPlayNetworking.registerGlobalReceiver(AdminPanelNetworking.ClosePanelPayload.TYPE, (payload, context) -> {
            // The player picks an area in the world; the server reopens the page once it is selected.
            if (context.client().gui.screen() instanceof AdminPanelScreen screen) screen.closeForWorld();
            if (!payload.message().isBlank()) context.client().gui.hud.setOverlayMessage(
                    net.minecraft.network.chat.Component.literal(payload.message()), false);
        });
        ClientPlayNetworking.registerGlobalReceiver(AdminPanelNetworking.SearchIndexPayload.TYPE, (payload, context) -> {
            if (context.client().gui.screen() instanceof AdminPanelScreen screen)
                screen.searchIndexReceived(AdminPanelNetworking.decodeSearchIndex(payload.json()));
        });
    }

    // Open a new screen or update the currently open panel without losing its parent.
    private static void show(Minecraft client, AdminPanelNetworking.PanelSnapshot snapshot) {
        if (client.gui.screen() instanceof AdminPanelScreen screen) {
            screen.updateSnapshot(snapshot);
        } else {
            if (ignoreNextClosedPanelSnapshot) {
                ignoreNextClosedPanelSnapshot = false;
                return;
            }
            client.gui.setScreen(new AdminPanelScreen(client.gui.screen(), snapshot));
        }
    }

    static void ignoreNextClosedPanelSnapshot() {
        ignoreNextClosedPanelSnapshot = true;
    }
}
