package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.buildings.BuildingService;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.stream.Stream;

/**
 * Resets every instance slot that holds no instance on each server start, so blocks a cleanup missed (or a bug
 * left behind) are gone at the latest after a restart.
 * <ul>
 *   <li>On shutdown: the slots without an instance are noted in a marker file.</li>
 *   <li>On the next start, before any world loads: their folders are deleted, so the slot worlds come back empty.
 *       Saved building and script-edit records of those slots are dropped once the saved data is loaded.</li>
 * </ul>
 * Slots with a running instance (players may come back to it after the restart) are left alone.
 */
final class InstanceSlotResets {
    private static final String MARKER = "cwp-instance-resets.txt";
    private static final Map<MinecraftServer, Set<Identifier>> RESET_AT_START = new WeakHashMap<>();

    private InstanceSlotResets() { }

    static void initialize() {
        ServerLifecycleEvents.SERVER_STOPPING.register(InstanceSlotResets::markEmptySlots);
        ServerLifecycleEvents.SERVER_STARTING.register(InstanceSlotResets::deleteMarkedFolders);
        ServerLifecycleEvents.SERVER_STARTED.register(InstanceSlotResets::forgetRecords);
        ServerLifecycleEvents.SERVER_STOPPED.register(RESET_AT_START::remove);
    }

    private static Path root(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
    }

    private static Path folder(MinecraftServer server, Identifier slot) {
        return root(server).resolve("dimensions").resolve(slot.getNamespace()).resolve(slot.getPath());
    }

    private static void markEmptySlots(MinecraftServer server) {
        try {
            Set<String> used = new HashSet<>();
            for (PortalData.StoredInstance instance : PortalData.get(server).instances().values())
                used.add(instance.slotDimension().toString());
            List<String> empty = new ArrayList<>();
            for (Identifier slot : PortalRegistry.instanceSlots())
                if (!used.contains(slot.toString())) empty.add(slot.toString());
            Path marker = root(server).resolve(MARKER);
            if (empty.isEmpty()) Files.deleteIfExists(marker);
            else Files.write(marker, empty);
        } catch (IOException | RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Could not note empty instance slots", exception);
        }
    }

    private static void deleteMarkedFolders(MinecraftServer server) {
        Path marker = root(server).resolve(MARKER);
        if (!Files.isRegularFile(marker)) return;
        Set<Identifier> reset = new HashSet<>();
        try {
            Set<String> slots = new HashSet<>();
            for (Identifier slot : PortalRegistry.instanceSlots()) slots.add(slot.toString());
            for (String line : Files.readAllLines(marker)) {
                Identifier slot = Identifier.tryParse(line.trim());
                // Only real instance slots, never another world.
                if (slot == null || !slots.contains(slot.toString())) continue;
                Path folder = folder(server, slot);
                if (Files.isDirectory(folder)) deleteTree(folder);
                reset.add(slot);
            }
            Files.delete(marker);
            if (!reset.isEmpty()) CrazyWorldProgression.LOGGER.info("Reset {} empty instance slots", reset.size());
        } catch (IOException exception) {
            CrazyWorldProgression.LOGGER.warn("Could not reset empty instance slots", exception);
        }
        RESET_AT_START.put(server, reset);
    }

    private static void forgetRecords(MinecraftServer server) {
        Set<Identifier> reset = RESET_AT_START.remove(server);
        if (reset == null) return;
        Set<String> used = new HashSet<>();
        for (PortalData.StoredInstance instance : PortalData.get(server).instances().values())
            used.add(instance.slotDimension().toString());
        for (Identifier slot : reset)
            if (!used.contains(slot.toString())) BuildingService.forgetDimension(server, slot);
    }

    private static void deleteTree(Path folder) throws IOException {
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }
}
