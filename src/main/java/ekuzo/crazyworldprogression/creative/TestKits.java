package ekuzo.crazyworldprogression.creative;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Kits for test runs of a pocket: inventories builders save in the admin panel (Build, Kits) and pick when they
 * press Test. During a test run the player's own inventory is stored away and the kit is put on; when the run is
 * over (they left the instance in any way) everything they carry is replaced by their own inventory again, so
 * nothing from the kit or the test comes back with them. A test is kept apart from the real game: currency goes to
 * a pretend wallet (SandboxWallets) wiped afterwards, postmaster mail is deleted, no skill XP, mount or pet unlocks, script achievements or journal finds, experience is reset
 * afterwards, and ender chests stay shut.
 */
public final class TestKits {
    /** A saved kit; {@code author} is who saved it (only they and admins delete it). */
    public record Kit(String id, String name, String author, CreativeAccess.Stash items) {
        static final Codec<Kit> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("id").forGetter(Kit::id),
                Codec.STRING.optionalFieldOf("name", "").forGetter(Kit::name),
                Codec.STRING.optionalFieldOf("author", "").forGetter(Kit::author),
                CreativeAccess.Stash.CODEC.fieldOf("items").forGetter(Kit::items)
        ).apply(instance, Kit::new));

        public String displayName() { return name.isBlank() ? id : name; }
    }

    /** A running test: the player's own inventory, and whether they have reached the instance yet. */
    record TestRun(CreativeAccess.Stash own, long startedTick, boolean entered, int xpLevel, float xpProgress,
                   int xpTotal) {
        static final Codec<TestRun> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                CreativeAccess.Stash.CODEC.fieldOf("own").forGetter(TestRun::own),
                Codec.LONG.optionalFieldOf("started", 0L).forGetter(TestRun::startedTick),
                Codec.BOOL.optionalFieldOf("entered", false).forGetter(TestRun::entered),
                Codec.INT.optionalFieldOf("xp_level", 0).forGetter(TestRun::xpLevel),
                Codec.FLOAT.optionalFieldOf("xp_progress", 0.0F).forGetter(TestRun::xpProgress),
                Codec.INT.optionalFieldOf("xp_total", 0).forGetter(TestRun::xpTotal)
        ).apply(instance, TestRun::new));

        TestRun markEntered() { return new TestRun(own, startedTick, true, xpLevel, xpProgress, xpTotal); }
    }

    private static final AttachmentType<TestRun> TEST_RUN = AttachmentRegistry.create(
            CrazyWorldProgression.id("test_run"), builder -> builder.persistent(TestRun.CODEC).copyOnDeath());
    /** Ticks a test may wait for its instance to be built before the player gets their inventory back. */
    private static final long BUILD_WAIT_TICKS = 20L * 60L * 5L;

    private static final class Data extends SavedData {
        static final Codec<Data> CODEC = Kit.CODEC.listOf().optionalFieldOf("kits", List.of())
                .xmap(Data::new, data -> List.copyOf(data.kits.values())).codec();
        static final SavedDataType<Data> TYPE = new SavedDataType<>(CrazyWorldProgression.id("test_kits"),
                Data::new, CODEC, null);
        final Map<String, Kit> kits = new LinkedHashMap<>();
        Data() { }
        Data(List<Kit> loaded) { loaded.forEach(kit -> kits.put(kit.id(), kit)); }
    }

    private TestKits() { }

    private static Data data(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(Data.TYPE);
    }

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 10 != 0) return;
            for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) check(player);
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (player instanceof ServerPlayer serverPlayer && testing(serverPlayer)
                    && level.getBlockState(hit.getBlockPos()).getBlock() instanceof EnderChestBlock) {
                serverPlayer.sendOverlayMessage(Component.literal("Ender chests don't open during a test run."));
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });
    }

    public static List<Kit> kits(MinecraftServer server) { return List.copyOf(data(server).kits.values()); }

    public static Kit kit(MinecraftServer server, String id) { return data(server).kits.get(id); }

    /** Saves what the player carries (in build mode: the build inventory) as a kit; the same ID replaces it. */
    public static Kit save(ServerPlayer player, String id, String name) {
        if (id == null || !id.matches("[a-z0-9_-]{1,48}"))
            throw new IllegalArgumentException("Kit IDs use lowercase letters, numbers, _ or -");
        Data data = data(player.level().getServer());
        Kit existing = data.kits.get(id);
        if (existing != null && !mayDelete(player, existing))
            throw new IllegalArgumentException("That kit belongs to another builder");
        Kit kit = new Kit(id, name == null ? "" : name.trim(), player.getUUID().toString(), CreativeAccess.take(player));
        data.kits.put(id, kit);
        data.setDirty();
        return kit;
    }

    /** Changes only the shown name; the ID and the items stay. */
    public static Kit rename(ServerPlayer player, String id, String name) {
        Data data = data(player.level().getServer());
        Kit kit = data.kits.get(id);
        if (kit == null) throw new IllegalArgumentException("Unknown kit " + id);
        if (!mayDelete(player, kit)) throw new IllegalArgumentException("That kit belongs to another builder");
        Kit renamed = new Kit(kit.id(), name.trim(), kit.author(), kit.items());
        data.kits.put(id, renamed);
        data.setDirty();
        return renamed;
    }

    public static boolean mayDelete(ServerPlayer player, Kit kit) {
        return ekuzo.crazyworldprogression.CwpPermissions.isAdmin(player) || kit.author().equals(player.getUUID().toString());
    }

    public static boolean delete(ServerPlayer player, String id) {
        Data data = data(player.level().getServer());
        Kit kit = data.kits.get(id);
        if (kit == null) return false;
        if (!mayDelete(player, kit)) throw new IllegalArgumentException("That kit belongs to another builder");
        data.kits.remove(id);
        data.setDirty();
        return true;
    }

    public static boolean testing(ServerPlayer player) { return player.getAttached(TEST_RUN) != null; }

    /** For code that only has a player ID (currency): true when that player is online and in a test run. */
    public static boolean testing(MinecraftServer server, java.util.UUID playerId) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        return player != null && testing(player);
    }

    /**
     * Puts the kit on (an empty inventory for null) and stores the player's own inventory until the test is over.
     * Call after build mode ended, so "own" is the normal inventory.
     */
    public static void begin(ServerPlayer player, Kit kit) {
        if (testing(player)) throw new IllegalStateException("You are already in a test run");
        ekuzo.crazyworldprogression.currency.SandboxWallets.wipe(player.getUUID());
        player.setAttached(TEST_RUN, new TestRun(CreativeAccess.take(player), player.level().getServer().getTickCount(),
                false, player.experienceLevel, player.experienceProgress, player.totalExperience));
        CreativeAccess.give(player, kit == null ? CreativeAccess.Stash.EMPTY : kit.items());
        player.inventoryMenu.broadcastChanges();
    }

    /** Gives the player's own inventory back if the test could not start after all. */
    public static void cancel(ServerPlayer player) { end(player); }

    private static void check(ServerPlayer player) {
        TestRun run = player.getAttached(TEST_RUN);
        if (run == null || !player.isAlive()) return;
        boolean inside = ekuzo.crazyworldprogression.portals.PortalService.inInstance(player);
        if (inside) {
            if (!run.entered()) player.setAttached(TEST_RUN, run.markEntered());
            return;
        }
        // Waiting for the instance to be built: keep the kit for a while; restarts reset the tick counter.
        long waited = player.level().getServer().getTickCount() - run.startedTick();
        if (!run.entered() && waited >= 0 && waited < BUILD_WAIT_TICKS) return;
        end(player);
    }

    private static void end(ServerPlayer player) {
        TestRun run = player.getAttached(TEST_RUN);
        if (run == null) return;
        player.closeContainer();
        CreativeAccess.give(player, run.own());
        // Experience gained or spent in the test does not count either.
        player.experienceProgress = run.xpProgress();
        player.totalExperience = run.xpTotal();
        player.setExperienceLevels(run.xpLevel());
        player.removeAttached(TEST_RUN);
        ekuzo.crazyworldprogression.currency.SandboxWallets.wipe(player.getUUID());
        player.inventoryMenu.broadcastChanges();
        player.sendSystemMessage(Component.literal("Test run over: you have your own inventory again.")
                .withStyle(ChatFormatting.GOLD));
    }
}
