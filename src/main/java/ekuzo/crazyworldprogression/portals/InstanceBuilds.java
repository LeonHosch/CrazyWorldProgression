package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.cleanup.TickBudget;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import it.unimi.dsi.fastutil.shorts.ShortSet;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Places pocket snapshots into instance slots and workshops a few whole sections at a time, within the
 * instance-creation share of the adjusting {@link TickBudget}. Several builds take turns, so they progress together.
 * <p>
 * Everything that can be worked out beforehand (reading the pocket, laying it out into the destination's sections,
 * which blocks need light checks) happens off the server thread ({@link SectionPlan}); the server thread only swaps
 * sections in. Chunks are loaded in the background ahead of the build, so a build never loads or generates a chunk
 * on the server thread; it waits a tick instead.
 */
public final class InstanceBuilds {
    /** Sections a build writes before the next build gets its turn. */
    static final int TURN = 16;
    /** Chunk columns loaded ahead of the build. */
    private static final int PREFETCH = 24;
    private static final Map<MinecraftServer, Map<String, Job>> JOBS = new WeakHashMap<>();
    /**
     * What the last finished build of each slot wrote: which pocket, which saved version of it and where. A wipe may
     * trust the change tracking of its sections (see {@link TrackedSection}) only when it restores exactly that.
     */
    private static final Map<MinecraftServer, Map<String, Built>> BUILT = new WeakHashMap<>();

    /** A pocket version (see {@link PocketSnapshots#generation}) built at an origin. */
    record Built(net.minecraft.resources.Identifier pocket, long generation, long origin) { }

    private InstanceBuilds() { }

    private static final class Job {
        final ServerLevel level;
        /** The pocket laid out for this destination, worked out off the server thread. */
        final CompletableFuture<SectionPlan> plan;
        final Runnable done;
        final Consumer<RuntimeException> failed;
        /** Instance builds write straight into chunk sections, like world generation. */
        final FastBlockWriter writer;
        /** What this build writes, recorded for the slot once it is done; null records nothing. */
        final Built built;
        /** A wipe: tracked sections are put back only where they changed. */
        final boolean restore;
        /** Section tracking can be trusted: the slot's recorded build is the one being restored. */
        final boolean trustTracking;
        int column, section, prefetched;
        /** Stopped by an error; what it wrote is not recorded. */
        boolean broken;
        boolean lightQueued;
        long placed;

        Job(ServerLevel level, CompletableFuture<SectionPlan> plan, Consumer<LevelChunk> chunkDone, Runnable done,
            Consumer<RuntimeException> failed, Built built, boolean restore, boolean trustTracking) {
            this.level = level; this.plan = plan; this.done = done; this.failed = failed;
            this.built = built; this.restore = restore; this.trustTracking = trustTracking;
            // A wipe sends the blocks it puts back one by one to players who are inside, instead of whole chunks.
            this.writer = new FastBlockWriter(level, chunkDone, restore, false);
        }

        /** The plan once it is ready and did not fail, otherwise null. */
        SectionPlan ready() {
            return plan.isDone() && !plan.isCompletedExceptionally() ? plan.join() : null;
        }

        /** Writes the next section (or queues the next column's light). False while its chunk is still loading. */
        boolean step(SectionPlan plan) {
            while (prefetched < Math.min(plan.columns.length, column + PREFETCH)) {
                SectionPlan.Column ahead = plan.columns[prefetched++];
                writer.prefetch(ahead.chunkX(), ahead.chunkZ());
            }
            SectionPlan.Column current = plan.columns[column];
            if (!writer.ready(current.chunkX(), current.chunkZ())) return false;
            if (restore) return restoreStep(current);
            LevelChunk chunk = writer.chunk(current.chunkX(), current.chunkZ());
            if (!lightQueued) {
                // The light goes to the engine before the sections, so sections it creates take the copied light.
                for (SectionPlan.LightSection light : current.light())
                    writer.queueLight(current.chunkX(), light.sectionY(), current.chunkZ(), light.sky(), light.block());
                lightQueued = true;
            }
            if (section < current.sections().length) {
                SectionPlan.Placed planned = current.sections()[section++];
                int index = chunk.getSectionIndexFromSectionY(planned.sectionY());
                writer.placeSection(chunk, index, planned);
                if (index >= 0 && index < chunk.getSections().length) TrackedSection.track(chunk.getSection(index), built);
                placed += planned.blocks();
            }
            nextColumnIfDone(current);
            return true;
        }

        private void nextColumnIfDone(SectionPlan.Column current) {
            if (section >= current.sections().length) {
                column++;
                section = 0;
                lightQueued = false;
            }
        }

        /**
         * One section of a wipe. Where the section still is the one the build wrote, only the positions that changed
         * since are put back (and sent to players one by one), and its block entities get their saved data back
         * (chests refilled). Sections that changed in too many places, or that the build did not write, are written
         * again whole. Sections that should be empty but are not are emptied. Light is checked only where a block's
         * light behaves differently from before.
         */
        private boolean restoreStep(SectionPlan.Column current) {
            if (section < current.sections().length) {
                SectionPlan.Placed planned = current.sections()[section++];
                LevelChunk loaded = level.getChunkSource().getChunkNow(current.chunkX(), current.chunkZ());
                int index = loaded == null ? -1 : loaded.getSectionIndexFromSectionY(planned.sectionY());
                if (index >= 0 && index < loaded.getSections().length) restoreSection(current, planned, loaded, index);
                placed += planned.blocks();
            }
            nextColumnIfDone(current);
            return true;
        }

        private void restoreSection(SectionPlan.Column current, SectionPlan.Placed planned, LevelChunk loaded, int index) {
            LevelChunkSection existing = loaded.getSection(index);
            if (planned.isAir()) {
                if (existing.hasOnlyAir()) {
                    writer.skipped();
                    return;
                }
                LevelChunk chunk = writer.chunk(current.chunkX(), current.chunkZ());
                if (writer.clearSection(chunk, index, true)) return;
                // Points of interest in it: emptied block by block so their records stay right.
                LevelChunkSection section = chunk.getSection(index);
                int baseX = chunk.getPos().getMinBlockX(), baseY = planned.sectionY() << 4, baseZ = chunk.getPos().getMinBlockZ();
                for (int y = 0; y < 16; y++)
                    for (int z = 0; z < 16; z++)
                        for (int x = 0; x < 16; x++)
                            if (!section.getBlockState(x, y, z).isAir())
                                writer.place(chunk, section, baseX + x, baseY + y, baseZ + z, PocketSnapshot.AIR, null);
                return;
            }
            TrackedSection tracked = TrackedSection.of(existing);
            if (trustTracking && tracked != null && tracked.cwp$tracked() && !tracked.cwp$overflowed()
                    && built.equals(tracked.cwp$content())) {
                ShortSet changes = tracked.cwp$changes();
                if (changes != null && !changes.isEmpty()) {
                    LevelChunk chunk = writer.chunk(current.chunkX(), current.chunkZ());
                    LevelChunkSection section = chunk.getSection(index);
                    int baseX = chunk.getPos().getMinBlockX(), baseY = planned.sectionY() << 4, baseZ = chunk.getPos().getMinBlockZ();
                    for (short position : changes.toShortArray()) {
                        int x = PocketSnapshot.indexX(position), y = PocketSnapshot.indexY(position), z = PocketSnapshot.indexZ(position);
                        writer.place(chunk, section, baseX + x, baseY + y, baseZ + z, planned.states().get(x, y, z), null);
                    }
                    writer.patched();
                }
                // Also puts back the saved data of block entities the loop above just created.
                writer.resetBlockEntities(loaded, index, planned);
                TrackedSection.track(loaded.getSection(index), built);
                return;
            }
            LevelChunk chunk = writer.chunk(current.chunkX(), current.chunkZ());
            writer.placeSection(chunk, index, planned);
            TrackedSection.track(chunk.getSection(index), built);
        }
    }

    public static void initialize() {
        FastBlockWriter.initialize();
        PocketSnapshots.initialize();
        BuildingWrites.initialize();
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            JOBS.remove(server);
            BUILT.remove(server);
        });
    }

    /**
     * Queues a build for a slot; a newer build for the same slot replaces an older one. It counts as building from
     * now on, also while its plan is still being worked out. done runs once every section is in place; failed runs
     * instead when the plan could not be made.
     */
    static void start(MinecraftServer server, String key, ServerLevel level, CompletableFuture<SectionPlan> plan,
                      Consumer<LevelChunk> chunkDone, Runnable done, Consumer<RuntimeException> failed) {
        start(server, key, level, plan, chunkDone, done, failed, null, false);
    }

    /**
     * Like above. built is what the build writes, recorded for the slot once it is done. With restore (a wipe; the
     * plan must have been made for restoring) sections are put back only where they changed since the slot's last
     * build, but only when that build wrote the same pocket version at the same origin.
     */
    static void start(MinecraftServer server, String key, ServerLevel level, CompletableFuture<SectionPlan> plan,
                      Consumer<LevelChunk> chunkDone, Runnable done, Consumer<RuntimeException> failed, Built built,
                      boolean restore) {
        Map<String, Built> records = BUILT.computeIfAbsent(server, ignored -> new java.util.HashMap<>());
        Built previous = records.remove(key);
        boolean trust = restore && built != null && built.equals(previous);
        JOBS.computeIfAbsent(server, ignored -> new LinkedHashMap<>())
                .put(key, new Job(level, plan, chunkDone, done, failed, built, restore, trust));
    }

    static void cancel(MinecraftServer server, String key) {
        Map<String, Job> jobs = JOBS.get(server);
        if (jobs != null) jobs.remove(key);
        forget(server, key);
    }

    /** The slot no longer holds what its last build wrote (it was emptied or given to something else). */
    static void forget(MinecraftServer server, String key) {
        Map<String, Built> records = BUILT.get(server);
        if (records != null) records.remove(key);
    }

    /** Running builds and the blocks they still have to place, for the performance view. */
    public static int pending(MinecraftServer server) {
        Map<String, Job> jobs = JOBS.get(server);
        return jobs == null ? 0 : jobs.size();
    }

    public static long remainingBlocks(MinecraftServer server) {
        Map<String, Job> jobs = JOBS.get(server);
        if (jobs == null) return 0;
        long remaining = 0;
        for (Job job : jobs.values()) {
            SectionPlan plan = job.ready();
            if (plan != null) remaining += Math.max(0, plan.totalBlocks - job.placed);
        }
        return remaining;
    }

    public static boolean building(MinecraftServer server, String key) {
        Map<String, Job> jobs = JOBS.get(server);
        return jobs != null && jobs.containsKey(key);
    }

    /** True while the build still waits for its pocket to be read from disk and laid out. */
    public static boolean loading(MinecraftServer server, String key) {
        Job job = job(server, key);
        return job != null && !job.plan.isDone();
    }

    /** Fraction of blocks placed, 0 to 1 (1 when not building). */
    public static double progress(MinecraftServer server, String key) {
        Job job = job(server, key);
        if (job == null) return 1.0;
        SectionPlan plan = job.ready();
        if (plan == null) return 0.0;
        return plan.totalBlocks <= 0 ? 0.999 : Math.min(0.999, (double) job.placed / plan.totalBlocks);
    }

    public static long placed(MinecraftServer server, String key) {
        Job job = job(server, key);
        return job == null ? 0 : job.placed;
    }

    public static long total(MinecraftServer server, String key) {
        Job job = job(server, key);
        SectionPlan plan = job == null ? null : job.ready();
        return plan == null ? 0 : plan.totalBlocks;
    }

    private static Job job(MinecraftServer server, String key) {
        Map<String, Job> jobs = JOBS.get(server);
        return jobs == null ? null : jobs.get(key);
    }

    /** 0-99 while building, 100 when not building. */
    public static int percent(MinecraftServer server, String key) {
        Job job = job(server, key);
        if (job == null) return 100;
        SectionPlan plan = job.ready();
        return plan == null ? 0 : percent(job.placed, plan.totalBlocks);
    }

    static int percent(long placed, long total) {
        return total <= 0 ? 100 : (int) Math.min(99, placed * 100L / total);
    }

    /** Called from the portal tick after scripts have had their turn. */
    static void tick(MinecraftServer server) {
        Map<String, Job> jobs = JOBS.get(server);
        if (jobs == null || jobs.isEmpty()) return;
        Set<String> finished = new LinkedHashSet<>();
        Map<String, RuntimeException> failures = new LinkedHashMap<>();
        try (TickBudget.Slice slice = TickBudget.start(server, TickBudget.Priority.CREATION)) {
            boolean progress = true;
            while (progress && slice.hasTime()) {
                progress = false;
                for (Map.Entry<String, Job> entry : jobs.entrySet()) {
                    Job job = entry.getValue();
                    // Still being read or laid out off-thread; other builds go ahead meanwhile.
                    if (!job.plan.isDone() || finished.contains(entry.getKey()) || failures.containsKey(entry.getKey()))
                        continue;
                    SectionPlan plan;
                    try {
                        plan = job.plan.join();
                    } catch (RuntimeException exception) {
                        failures.put(entry.getKey(), unwrap(exception));
                        continue;
                    }
                    long turnStart = System.nanoTime();
                    int steps = 0;
                    try {
                        while (steps < TURN && job.column < plan.columns.length && slice.hasTime()) {
                            if (!job.step(plan)) break;
                            steps++;
                        }
                    } catch (RuntimeException exception) {
                        CrazyWorldProgression.LOGGER.error("Building instance {} failed", entry.getKey(), exception);
                        job.column = plan.columns.length;
                        job.broken = true;
                    }
                    job.writer.worked(System.nanoTime() - turnStart);
                    if (job.column >= plan.columns.length) finished.add(entry.getKey());
                    else if (steps > 0) progress = true;
                    if (!slice.hasTime()) break;
                }
            }
        }
        for (Map.Entry<String, RuntimeException> failure : failures.entrySet()) {
            Job job = jobs.remove(failure.getKey());
            if (job != null) job.failed.accept(failure.getValue());
        }
        for (String key : finished) {
            Job job = jobs.remove(key);
            if (job == null) continue;
            try {
                job.writer.finish();
                SectionPlan plan = job.plan.join();
                if (job.built != null && !job.broken) BUILT.computeIfAbsent(server, ignored -> new java.util.HashMap<>()).put(key, job.built);
                CrazyWorldProgression.LOGGER.info("{} instance {} ({}{}): {}", job.restore ? "Restored" : "Built", key,
                        plan.aligned ? "sections copied" : "sections rebuilt off-thread",
                        plan.lightCopied ? ", light copied" : "", job.writer.stats());
                job.done.run();
            } catch (RuntimeException exception) {
                CrazyWorldProgression.LOGGER.error("Finishing instance {} failed", key, exception);
            }
        }
    }

    private static RuntimeException unwrap(RuntimeException exception) {
        Throwable cause = exception;
        while ((cause instanceof java.util.concurrent.CompletionException
                || cause instanceof java.util.concurrent.ExecutionException) && cause.getCause() != null)
            cause = cause.getCause();
        return cause instanceof RuntimeException runtime ? runtime : new IllegalStateException(cause.getMessage(), cause);
    }
}
