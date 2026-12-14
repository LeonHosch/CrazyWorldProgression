package ekuzo.crazyworldprogression.roads;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.CwpPayloads;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Finds roads in the world and tells players about them.
 * <ul>
 *   <li>Chunks around players are scanned (their top blocks, see {@link #scan}) when first seen and again every minute,
 *       and right after a player breaks or uses a block in them. What was found is kept per world in
 *       {@code <world>/data/cwp_roads/}, so roads far away stay known after a restart.</li>
 *   <li>A few seconds after road blocks changed, the real roads are worked out again off the server thread
 *       ({@link RoadDetection}), and players in that world get the chunks whose roads changed.</li>
 *   <li>A player gets all roads of their world when they join or change worlds, and the route settings once.</li>
 * </ul>
 * Pocket instances and workshops are left out: they are rebuilt all the time.
 */
public final class RoadService {
    private static final int SCAN_RADIUS = 8;
    private static final int RESCAN_TICKS = 1200;
    private static final int SCANS_PER_SECOND = 400;
    private static final int RECOMPUTE_DELAY_TICKS = 60;
    private static final int SAVE_TICKS = 6000;
    private static final int FILE_VERSION = 1;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "CWP road detection");
        thread.setDaemon(true);
        return thread;
    });
    private static final Map<String, Dim> DIMS = new ConcurrentHashMap<>();
    /** Which world's roads each player was last sent. */
    private static final Map<UUID, String> SENT = new ConcurrentHashMap<>();
    private static int settingsVersion = -1;

    private RoadService() { }

    /** The road state of one world. Only touched on the server thread (the worker gets copies). */
    private static final class Dim {
        final String id;
        /** Per chunk, per column: the road block found there as palette index + 1, 0 none. */
        final Long2ObjectOpenHashMap<short[]> raw = new Long2ObjectOpenHashMap<>();
        final List<String> palette = new ArrayList<>();
        final Map<String, Integer> paletteIndex = new HashMap<>();
        final Long2LongOpenHashMap scannedAt = new Long2LongOpenHashMap();
        final LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        final LongOpenHashSet queued = new LongOpenHashSet();
        /** The real roads: speed per column. */
        Long2ObjectOpenHashMap<short[]> roads = new Long2ObjectOpenHashMap<>();
        boolean changed, unsaved, computing;
        long changedAt;

        Dim(String id) { this.id = id; }

        int paletteId(String block) {
            Integer index = paletteIndex.get(block);
            if (index != null) return index + 1;
            palette.add(block);
            paletteIndex.put(block, palette.size() - 1);
            return palette.size();
        }

        void enqueue(long chunk) { if (queued.add(chunk)) queue.enqueue(chunk); }
    }

    public static void initialize() {
        RoadNetworking.registerPayloadTypes();
        RoadMountSpeed.initialize();
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            DIMS.clear();
            SENT.clear();
            RoadSettings.reload();
            settingsVersion = RoadSettings.version();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            saveAll(server);
            DIMS.clear();
            SENT.clear();
        });
        ServerTickEvents.END_SERVER_TICK.register(RoadService::tick);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> server.execute(() -> {
            CwpPayloads.send(handler.player, RoadNetworking.SettingsPayload.of(RoadSettings.get()));
            SENT.remove(handler.player.getUUID());
        }));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SENT.remove(handler.player.getUUID()));
        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (level instanceof ServerLevel serverLevel) touched(serverLevel, pos);
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            // Placing a block or making a path with a shovel: look again shortly after.
            if (level instanceof ServerLevel serverLevel) touched(serverLevel, hit.getBlockPos());
            return InteractionResult.PASS;
        });
    }

    /** Settings were reloaded: roads are worked out again and players get the new route settings. */
    public static void settingsChanged(MinecraftServer server) {
        settingsVersion = RoadSettings.version();
        for (Dim dim : DIMS.values()) markChanged(dim, server.getTickCount() - RECOMPUTE_DELAY_TICKS);
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            CwpPayloads.send(player, RoadNetworking.SettingsPayload.of(RoadSettings.get()));
    }

    private static boolean skipped(ServerLevel level) {
        Identifier id = level.dimension().identifier();
        return id.getNamespace().equals(CrazyWorldProgression.MOD_ID)
                && (id.getPath().startsWith("portal_instance_") || id.getPath().startsWith("pocket_editor_")
                || id.getPath().startsWith("workshop"));
    }

    private static Dim dim(ServerLevel level) {
        return DIMS.computeIfAbsent(level.dimension().identifier().toString(), id -> load(level.getServer(), id));
    }

    /** A block near {@code pos} changed: its chunk (and the one beside it) is scanned again soon. */
    private static void touched(ServerLevel level, BlockPos pos) {
        if (skipped(level)) return;
        Dim dim = dim(level);
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                long chunk = RoadDetection.chunkKey((pos.getX() + dx) >> 4, (pos.getZ() + dz) >> 4);
                dim.scannedAt.remove(chunk);
            }
    }

    private static void tick(MinecraftServer server) {
        if (settingsVersion != RoadSettings.version()) settingsChanged(server);
        int now = server.getTickCount();
        if (now % 20 == 0) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                ServerLevel level = (ServerLevel) player.level();
                if (skipped(level)) continue;
                Dim dim = dim(level);
                int cx = player.blockPosition().getX() >> 4, cz = player.blockPosition().getZ() >> 4;
                for (int dx = -SCAN_RADIUS; dx <= SCAN_RADIUS; dx++)
                    for (int dz = -SCAN_RADIUS; dz <= SCAN_RADIUS; dz++) {
                        long chunk = RoadDetection.chunkKey(cx + dx, cz + dz);
                        long last = dim.scannedAt.getOrDefault(chunk, Long.MIN_VALUE);
                        if (last == Long.MIN_VALUE || now - last >= RESCAN_TICKS) dim.enqueue(chunk);
                    }
            }
            for (ServerPlayer player : server.getPlayerList().getPlayers()) syncPlayer(player);
        }
        int budget = Math.max(1, SCANS_PER_SECOND / 20);
        for (ServerLevel level : server.getAllLevels()) {
            Dim dim = DIMS.get(level.dimension().identifier().toString());
            if (dim == null) continue;
            while (budget > 0 && !dim.queue.isEmpty()) {
                long chunk = dim.queue.dequeueLong();
                dim.queued.remove(chunk);
                LevelChunk loaded = level.getChunkSource().getChunkNow(RoadDetection.chunkX(chunk), RoadDetection.chunkZ(chunk));
                if (loaded == null) continue;
                budget--;
                dim.scannedAt.put(chunk, now);
                scan(dim, loaded, chunk, now);
            }
            if (dim.changed && !dim.computing && now - dim.changedAt >= RECOMPUTE_DELAY_TICKS) recompute(server, dim);
        }
        if (now % SAVE_TICKS == 0) saveAll(server);
    }

    /** Looks at the top block of every column (and the one below it, under snow or a carpet) for road blocks. */
    private static void scan(Dim dim, LevelChunk chunk, long key, int now) {
        RoadSettings.Values settings = RoadSettings.get();
        short[] found = null;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int baseX = RoadDetection.chunkX(key) << 4, baseZ = RoadDetection.chunkZ(key) << 4;
        for (int i = 0; i < 256; i++) {
            int lx = i & 15, lz = i >> 4;
            int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lx, lz);
            for (int y = top; y >= top - 1; y--) {
                BlockState state = chunk.getBlockState(cursor.set(baseX + lx, y, baseZ + lz));
                if (state.isAir()) continue;
                String block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                if (!settings.road(block)) continue;
                if (found == null) found = new short[256];
                found[i] = (short) dim.paletteId(block);
                break;
            }
        }
        short[] before = dim.raw.get(key);
        if (found == null ? before == null : before != null && java.util.Arrays.equals(found, before)) return;
        if (found == null) dim.raw.remove(key);
        else dim.raw.put(key, found);
        dim.unsaved = true;
        markChanged(dim, now);
    }

    private static void markChanged(Dim dim, int now) {
        if (!dim.changed) dim.changedAt = now;
        dim.changed = true;
    }

    /** Works the real roads out again on the worker, then sends what changed. */
    private static void recompute(MinecraftServer server, Dim dim) {
        dim.changed = false;
        dim.computing = true;
        RoadSettings.Values settings = RoadSettings.get();
        Long2ObjectOpenHashMap<short[]> speeds = new Long2ObjectOpenHashMap<>(dim.raw.size());
        for (Long2ObjectMap.Entry<short[]> entry : dim.raw.long2ObjectEntrySet()) {
            short[] ids = entry.getValue(), out = null;
            for (int i = 0; i < 256; i++) {
                if (ids[i] <= 0 || ids[i] > dim.palette.size()) continue;
                String block = dim.palette.get(ids[i] - 1);
                if (!settings.road(block)) continue;
                if (out == null) out = new short[256];
                out[i] = (short) Math.max(1, Math.min(Short.MAX_VALUE, settings.speed(block)));
            }
            if (out != null) speeds.put(entry.getLongKey(), out);
        }
        WORKER.execute(() -> {
            Long2ObjectOpenHashMap<short[]> roads;
            try {
                roads = RoadDetection.roads(speeds, settings.minLength(), settings.minBlocks(), settings.bridgeGap());
            } catch (RuntimeException exception) {
                CrazyWorldProgression.LOGGER.warn("Could not work out the roads of {}: {}", dim.id, exception.toString());
                server.execute(() -> dim.computing = false);
                return;
            }
            server.execute(() -> apply(server, dim, roads));
        });
    }

    private static void apply(MinecraftServer server, Dim dim, Long2ObjectOpenHashMap<short[]> roads) {
        dim.computing = false;
        Map<Long, short[]> changed = new LinkedHashMap<>();
        for (Long2ObjectMap.Entry<short[]> entry : roads.long2ObjectEntrySet()) {
            short[] old = dim.roads.get(entry.getLongKey());
            if (old == null || !java.util.Arrays.equals(old, entry.getValue())) changed.put(entry.getLongKey(), entry.getValue());
        }
        for (long chunk : dim.roads.keySet()) if (!roads.containsKey(chunk)) changed.put(chunk, null);
        dim.roads = roads;
        if (changed.isEmpty()) return;
        List<RoadNetworking.ChunksPayload> packets = RoadNetworking.packets(dim.id, changed, false);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!dim.id.equals(SENT.get(player.getUUID()))) continue;
            for (RoadNetworking.ChunksPayload packet : packets) CwpPayloads.send(player, packet);
        }
    }

    /** Sends a player all roads of the world they are in, once per world change. */
    private static void syncPlayer(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        String id = level.dimension().identifier().toString();
        if (id.equals(SENT.get(player.getUUID()))) return;
        SENT.put(player.getUUID(), id);
        Map<Long, short[]> all = new LinkedHashMap<>();
        if (!skipped(level)) for (Long2ObjectMap.Entry<short[]> entry : dim(level).roads.long2ObjectEntrySet())
            all.put(entry.getLongKey(), entry.getValue());
        for (RoadNetworking.ChunksPayload packet : RoadNetworking.packets(id, all, true)) CwpPayloads.send(player, packet);
    }

    // ---- saving ----

    private static Path file(MinecraftServer server, String dimension) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("cwp_roads")
                .resolve(dimension.replace(':', '_').replace('/', '_') + ".bin");
    }

    private static Dim load(MinecraftServer server, String id) {
        Dim dim = new Dim(id);
        Path file = file(server, id);
        if (Files.isRegularFile(file)) {
            try (InputStream raw = Files.newInputStream(file);
                 DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(raw)))) {
                if (in.readInt() != FILE_VERSION) throw new IOException("unknown version");
                int size = in.readInt();
                for (int i = 0; i < size; i++) dim.paletteId(in.readUTF());
                byte[] chunks = in.readAllBytes();
                RoadNetworking.decode(chunks).forEach((key, ids) -> { if (ids != null) dim.raw.put((long) key, ids); });
            } catch (IOException | RuntimeException exception) {
                CrazyWorldProgression.LOGGER.warn("Could not read the roads of {} ({}); they are found again", id, exception.toString());
                dim.raw.clear();
            }
        }
        // Work the roads out once after loading.
        dim.changed = !dim.raw.isEmpty();
        dim.changedAt = Integer.MIN_VALUE / 2;
        return dim;
    }

    private static void saveAll(MinecraftServer server) {
        for (Dim dim : DIMS.values()) {
            if (!dim.unsaved) continue;
            dim.unsaved = false;
            Path file = file(server, dim.id);
            try {
                Files.createDirectories(file.getParent());
                Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
                try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                        new GZIPOutputStream(Files.newOutputStream(temporary))))) {
                    out.writeInt(FILE_VERSION);
                    out.writeInt(dim.palette.size());
                    for (String block : dim.palette) out.writeUTF(block);
                    List<Map.Entry<Long, short[]>> chunks = new ArrayList<>();
                    for (Long2ObjectMap.Entry<short[]> entry : dim.raw.long2ObjectEntrySet())
                        chunks.add(Map.entry(entry.getLongKey(), entry.getValue()));
                    out.write(RoadNetworking.encode(chunks));
                }
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException exception) {
                dim.unsaved = true;
                CrazyWorldProgression.LOGGER.warn("Could not save the roads of {}: {}", dim.id, exception.toString());
            }
        }
    }

    // ---- command ----

    /** /cwp roads: how many roads are known; /cwp roads rescan: scans the loaded chunks around you now. */
    public static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> commandBranch() {
        return Commands.literal("roads")
                .executes(context -> {
                    for (Dim dim : DIMS.values()) {
                        int roadChunks = dim.roads.size(), cells = 0;
                        for (short[] speeds : dim.roads.values()) for (short speed : speeds) if (speed > 0) cells++;
                        int total = cells;
                        context.getSource().sendSuccess(() -> Component.literal(dim.id + ": " + total + " road blocks in "
                                + roadChunks + " chunks (" + dim.raw.size() + " chunks with road blocks scanned)"), false);
                    }
                    if (DIMS.isEmpty()) context.getSource().sendSuccess(() -> Component.literal("No roads known yet."), false);
                    return 1;
                })
                .then(Commands.literal("rescan").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    ServerLevel level = (ServerLevel) player.level();
                    if (skipped(level)) return 0;
                    Dim dim = dim(level);
                    int cx = player.blockPosition().getX() >> 4, cz = player.blockPosition().getZ() >> 4, count = 0;
                    int now = level.getServer().getTickCount();
                    for (int dx = -16; dx <= 16; dx++)
                        for (int dz = -16; dz <= 16; dz++) {
                            long chunk = RoadDetection.chunkKey(cx + dx, cz + dz);
                            LevelChunk loaded = level.getChunkSource().getChunkNow(cx + dx, cz + dz);
                            if (loaded == null) continue;
                            dim.scannedAt.put(chunk, now);
                            scan(dim, loaded, chunk, now);
                            count++;
                        }
                    markChanged(dim, now - RECOMPUTE_DELAY_TICKS);
                    int scanned = count;
                    context.getSource().sendSuccess(() -> Component.literal("Scanned " + scanned
                            + " chunks for roads; the map updates in a moment."), true);
                    return 1;
                }));
    }
}
