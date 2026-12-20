package ekuzo.crazyworldprogression.client;

import com.mojang.blaze3d.platform.InputConstants;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * JourneyMap opens its big map with J, which is also the journal's key. Once, when the game has started, this moves
 * JourneyMap's map key to the first of H, B and Ö that no key of any mod uses, the way the player would in the
 * controls, and saves the options. It only does so while the map key is still on J; it never touches JourneyMap's
 * minimap key. Afterwards the player's own choice stays: the move is not repeated (CwpClientSettings remembers it),
 * and it can be switched off in the settings before it happens.
 */
final class JourneyMapKeyMove {
    private static final String MAP_KEY = "key.journeymap.map_toggle_alt";
    private static final List<String> CANDIDATES = List.of("key.keyboard.h", "key.keyboard.b", "key.keyboard.semicolon");

    private JourneyMapKeyMove() { }

    static void initialize() {
        ClientLifecycleEvents.CLIENT_STARTED.register(JourneyMapKeyMove::run);
    }

    private static void run(Minecraft client) {
        if (!CwpClientSettings.moveJourneyMapKey || CwpClientSettings.journeyMapKeyMoved) return;
        KeyMapping[] mappings = client.options.keyMappings;
        KeyMapping map = null;
        for (KeyMapping mapping : mappings) if (mapping.getName().equals(MAP_KEY)) map = mapping;
        if (map == null) return; // JourneyMap is not installed (or names its key differently): nothing to do yet.
        CwpClientSettings.journeyMapKeyMoved = true;
        CwpClientSettings.save();
        if (!map.saveString().equals("key.keyboard.j")) {
            CrazyWorldProgression.LOGGER.info("JourneyMap's map key is on {}, not J: left as it is", map.saveString());
            return;
        }
        for (String candidate : CANDIDATES) {
            boolean used = false;
            for (KeyMapping mapping : mappings) if (mapping.saveString().equals(candidate)) used = true;
            if (used) continue;
            map.setKey(InputConstants.getKey(candidate));
            KeyMapping.resetMapping();
            client.options.save();
            CrazyWorldProgression.LOGGER.info("Moved JourneyMap's map key from J to {} (J opens the journal)", candidate);
            return;
        }
        CrazyWorldProgression.LOGGER.warn("Could not move JourneyMap's map key off J: H, B and Ö are all in use");
    }
}
