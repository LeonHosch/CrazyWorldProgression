package ekuzo.crazyworldprogression.client.map;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import journeymap.api.v2.common.event.common.WaypointEvent;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.Screen;

import java.lang.ref.WeakReference;

/**
 * No JourneyMap waypoints: CWP's guide (Navigate here, coordinate links) is the only navigation.
 * <ul>
 *   <li>creating a waypoint through JourneyMap's API events is refused;</li>
 *   <li>JourneyMap's waypoint screens (editor, manager, share and chat-share screens, everything in its
 *       {@code journeymap.client.ui.waypointmanager} package) are closed as soon as they open, by the waypoint keys,
 *       chat links or anything else, and the screen before them (the map) comes back.</li>
 * </ul>
 */
final class MapWaypoints {
    private static final String WAYPOINT_SCREENS = "journeymap.client.ui.waypointmanager.";
    private static WeakReference<Screen> before = new WeakReference<>(null);

    private MapWaypoints() { }

    static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!screen.getClass().getName().startsWith(WAYPOINT_SCREENS)) {
                before = new WeakReference<>(screen);
                return;
            }
            Screen back = before.get();
            client.execute(() -> {
                if (client.gui.screen() == screen) client.gui.setScreen(back != null && back != screen ? back : null);
            });
        });
    }

    static void refuse(WaypointEvent event) {
        try {
            if (event.getContext() != WaypointEvent.Context.CREATE) return;
            String mod = event.getWaypoint() == null ? null : event.getWaypoint().getModId();
            // Waypoints other mods make on purpose stay; JourneyMap's own (made by the player) are refused.
            if (mod == null || mod.isBlank() || mod.equals("journeymap") || mod.equals(CrazyWorldProgression.MOD_ID)) event.cancel();
        } catch (RuntimeException ignored) {
            // A JourneyMap that changed its waypoint events: nothing to refuse.
        }
    }
}
