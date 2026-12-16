package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.mixin.StructureTemplateAccessor;
import ekuzo.crazyworldprogression.mixin.StructureTemplateManagerAccessor;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.lang.ref.SoftReference;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Where pocket snapshots live and how they are loaded. Each saved pocket has its structure file
 * ({@code generated/<namespace>/structure/<path>.nbt}, kept for content packs and older versions) and, next to it,
 * a section snapshot ({@code generated/<namespace>/cwp_sections/<path>.dat}) that instance building uses.
 * <p>
 * A snapshot is only used while it is at least as new as the structure file and was written by this game version;
 * otherwise (an older pocket, an imported one, another game version) the structure file is read and laid out into
 * sections in memory, without light. The next save of the pocket writes a fresh snapshot.
 */
public final class PocketSnapshots {
    private static final Map<Identifier, SoftReference<PocketSnapshot>> CACHE = new ConcurrentHashMap<>();
    /** Bumped whenever a pocket's snapshot changes, so a slow load cannot put an older one back in the cache. */
    private static final Map<Identifier, AtomicLong> GENERATIONS = new ConcurrentHashMap<>();

    private PocketSnapshots() { }

    static void initialize() {
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            CACHE.clear();
            GENERATIONS.clear();
        });
    }

    static int dataVersion() {
        return SharedConstants.getCurrentVersion().dataVersion().version();
    }

    static Path snapshotPath(MinecraftServer server, Identifier id) {
        return generatedPath(server, id, "cwp_sections", ".dat");
    }

    static Path structurePath(MinecraftServer server, Identifier id) {
        return generatedPath(server, id, "structure", ".nbt");
    }

    private static Path generatedPath(MinecraftServer server, Identifier id, String folder, String extension) {
        Path generated = server.getWorldPath(LevelResource.GENERATED_DIR).toAbsolutePath().normalize();
        Path path = generated.resolve(id.getNamespace()).resolve(folder).resolve(id.getPath() + extension).normalize();
        if (!path.startsWith(generated)) throw new IllegalArgumentException("Unsafe pocket path for " + id);
        return path;
    }

    private static long generation(Identifier id) {
        return GENERATIONS.computeIfAbsent(id, ignored -> new AtomicLong()).get();
    }

    /** A freshly saved snapshot replaces whatever was cached. */
    static void put(Identifier id, PocketSnapshot snapshot) {
        GENERATIONS.computeIfAbsent(id, ignored -> new AtomicLong()).incrementAndGet();
        CACHE.put(id, new SoftReference<>(snapshot));
    }

    /** Drops the cached snapshot and its file, for example when the pocket's blocks were replaced or deleted. */
    static void forget(MinecraftServer server, Identifier id) {
        GENERATIONS.computeIfAbsent(id, ignored -> new AtomicLong()).incrementAndGet();
        CACHE.remove(id);
        try {
            Files.deleteIfExists(snapshotPath(server, id));
        } catch (IOException | RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Could not delete the section snapshot of pocket {}", id, exception);
        }
    }

    /** Writes a snapshot through a temporary file, so a crash never leaves half a file. Safe off the server thread. */
    static void write(Path path, PocketSnapshot snapshot) throws IOException {
        Files.createDirectories(path.getParent());
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        NbtIo.writeCompressed(snapshot.write(dataVersion()), temporary);
        try {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * The pocket's snapshot. Reading and decoding happen off the server thread; call this on the server thread.
     * Fails when the pocket has no saved blocks or their size no longer matches the pocket's recorded size.
     */
    static CompletableFuture<PocketSnapshot> load(MinecraftServer server, Identifier id, int sizeX, int sizeY, int sizeZ) {
        SoftReference<PocketSnapshot> reference = CACHE.get(id);
        PocketSnapshot cached = reference == null ? null : reference.get();
        if (cached != null && cached.sizeX == sizeX && cached.sizeY == sizeY && cached.sizeZ == sizeZ)
            return CompletableFuture.completedFuture(cached);
        long generation = generation(id);
        Path file = snapshotPath(server, id);
        Path structure = structurePath(server, id);
        BlockPos captureOrigin = PocketEditorService.captureOrigin(server, id);
        var manager = (StructureTemplateManagerAccessor) server.getStructureManager();
        Optional<StructureTemplate> inMinecraftCache = manager.cwp$repository().get(id);
        var sources = List.copyOf(manager.cwp$sources());
        return CompletableFuture.supplyAsync(() -> {
            PocketSnapshot snapshot = readFile(id, file, structure, sizeX, sizeY, sizeZ);
            if (snapshot == null) {
                StructureTemplate template = inMinecraftCache != null ? inMinecraftCache.orElse(null) : null;
                if (template == null) {
                    for (var source : sources) {
                        Optional<StructureTemplate> loaded = source.load(id);
                        if (loaded.isPresent()) { template = loaded.get(); break; }
                    }
                }
                if (template == null) throw new IllegalStateException("Missing structure NBT for portal template " + id);
                if (template.getSize().getX() != sizeX || template.getSize().getY() != sizeY
                        || template.getSize().getZ() != sizeZ)
                    throw new IllegalStateException("Template metadata size no longer matches structure NBT for " + id);
                var palettes = ((StructureTemplateAccessor) template).cwp$palettes();
                snapshot = PocketSnapshot.fromBlocks(captureOrigin == null ? BlockPos.ZERO : captureOrigin,
                        sizeX, sizeY, sizeZ, palettes.isEmpty() ? List.of() : palettes.getFirst().blocks());
            }
            if (generation(id) == generation) CACHE.put(id, new SoftReference<>(snapshot));
            return snapshot;
        });
    }

    /** The snapshot file when it is usable, otherwise null (and a log line when it is broken). */
    private static PocketSnapshot readFile(Identifier id, Path file, Path structure, int sizeX, int sizeY, int sizeZ) {
        try {
            if (!Files.isRegularFile(file)) return null;
            // A structure file written later (an import) wins over an older snapshot.
            if (Files.isRegularFile(structure)
                    && Files.getLastModifiedTime(structure).compareTo(Files.getLastModifiedTime(file)) > 0) return null;
            PocketSnapshot snapshot = PocketSnapshot.read(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()), dataVersion());
            if (snapshot.sizeX != sizeX || snapshot.sizeY != sizeY || snapshot.sizeZ != sizeZ) return null;
            return snapshot;
        } catch (IOException | RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Section snapshot of pocket {} is not usable ({}); reading its structure file",
                    id, exception.getMessage());
            return null;
        }
    }
}
