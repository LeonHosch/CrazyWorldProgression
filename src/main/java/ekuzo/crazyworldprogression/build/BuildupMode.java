package ekuzo.crazyworldprogression.build;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.ConfigData;
import ekuzo.crazyworldprogression.npc.NpcEntity;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.clock.ClockTimeMarkers;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.PlaceOnWaterBlockItem;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.saveddata.WeatherData;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server buildup mode ({@code /cwp buildup on|off}): one server-wide switch for building up a server. While it is on
 * <ul>
 *     <li>no mob is added to any world (natural spawns, new chunks, spawners, breeding, raids, scripts, spawn eggs,
 *     /summon), except CWP NPCs and what a builder in build mode places with a spawn egg; mobs already there stay;</li>
 *     <li>only players in build mode change blocks: nobody else breaks or places blocks, uses items on blocks (buckets,
 *     flint and steel, bone meal, hoes, axes, ...), tramples farmland or hits or uses armor stands, item frames,
 *     paintings and other non-living entities. Chests, doors, buttons and the like still work;</li>
 *     <li>explosions and fire change no block, time stands at noon, the weather is clear, random ticks are off,
 *     inventories are kept, and players take no damage and stay fed;</li>
 *     <li>every player sees a boss bar saying so.</li>
 * </ul>
 * The game rules it changes are saved in {@link BuildupData} and put back when it is switched off.
 */
public final class BuildupMode {
    /** One game rule and the value buildup mode gives it. */
    private record Setting<T>(GameRule<T> rule, T value) {
        String id() { return rule.getIdentifierWithFallback().toString(); }

        String current(GameRules rules) { return rules.getAsString(rule); }

        void apply(GameRules rules, MinecraftServer server) { rules.set(rule, value, server); }

        void restore(GameRules rules, MinecraftServer server, String saved) {
            rule.deserialize(saved).ifSuccess(old -> rules.set(rule, old, server))
                    .ifError(error -> CrazyWorldProgression.LOGGER.warn("Could not restore game rule {} = {}: {}",
                            id(), saved, error.message()));
        }
    }

    private static final List<Setting<?>> SETTINGS = List.of(
            new Setting<>(GameRules.SPAWN_MOBS, false),
            new Setting<>(GameRules.SPAWN_MONSTERS, false),
            new Setting<>(GameRules.SPAWN_PATROLS, false),
            new Setting<>(GameRules.SPAWN_WANDERING_TRADERS, false),
            new Setting<>(GameRules.SPAWN_WARDENS, false),
            new Setting<>(GameRules.SPAWN_PHANTOMS, false),
            new Setting<>(GameRules.SPAWNER_BLOCKS_WORK, false),
            new Setting<>(GameRules.RAIDS, false),
            new Setting<>(GameRules.ADVANCE_TIME, false),
            new Setting<>(GameRules.ADVANCE_WEATHER, false),
            new Setting<>(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0),
            new Setting<>(GameRules.MOB_GRIEFING, false),
            new Setting<>(GameRules.TNT_EXPLODES, false),
            new Setting<>(GameRules.KEEP_INVENTORY, true),
            new Setting<>(GameRules.RANDOM_TICK_SPEED, 0));

    private static final Component BLOCKED = Component.literal("Server-Aufbau aktiv: Blöcke nur im Build-Modus (/build) ändern.");

    /** Read by mixins on every entity added, also from world generation threads. */
    private static volatile boolean active;
    /** True while a builder in build mode uses a spawn egg on this thread. */
    private static final ThreadLocal<Boolean> BUILDER_SPAWN_EGG = ThreadLocal.withInitial(() -> false);
    private static ServerBossEvent bossBar;

    private BuildupMode() { }

    public static boolean active() { return active; }

    public static void initialize() {
        ServerLifecycleEvents.SERVER_STARTING.register(server -> active = data().active());
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (active) apply(server);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            active = false;
            if (bossBar != null) bossBar.removeAllPlayers();
            bossBar = null;
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (active && bossBar != null) bossBar.addPlayer(handler.getPlayer());
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!active || server.getTickCount() % 20 != 0) return;
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                player.getFoodData().setFoodLevel(20);
                if (player.getFoodData().getSaturationLevel() < 5.0F) player.getFoodData().setSaturation(5.0F);
            }
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !(active && entity instanceof ServerPlayer && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)));
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> !refuse(player));
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) ->
                refuse(player) ? InteractionResult.FAIL : InteractionResult.PASS);
        UseItemCallback.EVENT.register((player, level, hand) -> {
            Item item = player.getItemInHand(hand).getItem();
            boolean changesWorld = item instanceof BucketItem || item instanceof PlaceOnWaterBlockItem
                    || item instanceof SpawnEggItem;
            return changesWorld && refuse(player) ? InteractionResult.FAIL : InteractionResult.PASS;
        });
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                (!(entity instanceof LivingEntity) || entity instanceof ArmorStand) && refuse(player)
                        ? InteractionResult.FAIL : InteractionResult.PASS);
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                (entity instanceof ArmorStand || entity instanceof BlockAttachedEntity) && refuse(player)
                        ? InteractionResult.FAIL : InteractionResult.PASS);
    }

    /** True when buildup mode keeps this player from changing blocks: on, and the player is not in build mode. */
    public static boolean locksBlocks(Player player) {
        return active && player instanceof ServerPlayer serverPlayer && !BuildMode.active(serverPlayer);
    }

    private static boolean refuse(Player player) {
        if (!locksBlocks(player)) return false;
        ((ServerPlayer) player).sendOverlayMessage(BLOCKED);
        return true;
    }

    /** True when this entity must not be added to a world now (see the class description). */
    public static boolean blocksSpawn(Entity entity) {
        return active && entity instanceof Mob && !(entity instanceof NpcEntity) && !BUILDER_SPAWN_EGG.get();
    }

    /** Spawn egg mixin: a builder in build mode starts or stops using a spawn egg. */
    public static void builderSpawnEgg(Player player, boolean using) {
        if (!using) BUILDER_SPAWN_EGG.set(false);
        else if (player instanceof ServerPlayer serverPlayer && BuildMode.active(serverPlayer)) BUILDER_SPAWN_EGG.set(true);
    }

    /** Turns buildup mode on or off; false when it already was. */
    public static boolean set(MinecraftServer server, boolean on) {
        BuildupData data = data();
        if (data.active() == on) return false;
        if (on) {
            GameRules rules = server.getGameRules();
            Map<String, String> current = new LinkedHashMap<>();
            for (Setting<?> setting : SETTINGS) current.put(setting.id(), setting.current(rules));
            data.begin(current);
            active = true;
            apply(server);
            CrazyWorldProgression.LOGGER.info("Server buildup mode on");
        } else {
            Map<String, String> saved = data.end();
            active = false;
            GameRules rules = server.getGameRules();
            for (Setting<?> setting : SETTINGS) {
                String old = saved.get(setting.id());
                if (old != null) setting.restore(rules, server, old);
            }
            if (bossBar != null) bossBar.removeAllPlayers();
            bossBar = null;
            CrazyWorldProgression.LOGGER.info("Server buildup mode off; game rules restored");
        }
        ConfigData.flush();
        return true;
    }

    /** Game rules, noon, clear weather and the boss bar (when switched on and after each start while on). */
    private static void apply(MinecraftServer server) {
        GameRules rules = server.getGameRules();
        for (Setting<?> setting : SETTINGS) setting.apply(rules, server);
        try {
            var clock = server.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(WorldClocks.OVERWORLD);
            server.clockManager().moveToTimeMarker(clock, ClockTimeMarkers.NOON);
        } catch (RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Buildup mode could not set the time to noon: {}", exception.getMessage());
        }
        ServerLevel overworld = server.overworld();
        WeatherData weather = overworld.getWeatherData();
        weather.setRaining(false);
        weather.setThundering(false);
        weather.setRainTime(0);
        weather.setThunderTime(0);
        if (bossBar == null) {
            bossBar = new ServerBossEvent(UUID.randomUUID(), Component.literal("Server-Aufbau aktiv"),
                    BossEvent.BossBarColor.YELLOW, BossEvent.BossBarOverlay.PROGRESS);
            bossBar.setProgress(1.0F);
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) bossBar.addPlayer(player);
    }

    /** For the admin panel and /cwp buildup: one line on the current state. */
    public static String describe() {
        return active ? "On: no mobs spawn, blocks change only in build mode, noon, clear weather, no damage or hunger."
                : "Off: the server runs normally.";
    }

    private static BuildupData data() { return ConfigData.get(BuildupData.TYPE); }
}
