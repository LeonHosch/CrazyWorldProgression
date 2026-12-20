package ekuzo.crazyworldprogression.encounter;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Area;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Boss;
import ekuzo.crazyworldprogression.encounter.BossEncounterData.Encounter;
import ekuzo.crazyworldprogression.encounter.BossEncounterRuns.Run;
import ekuzo.crazyworldprogression.encounter.BossEncounterRuns.State;
import ekuzo.crazyworldprogression.loot.LootPoolService;
import ekuzo.crazyworldprogression.worldboundary.restriction.AreaProtection;
import ekuzo.crazyworldprogression.worldboundary.restriction.Restriction;
import ekuzo.crazyworldprogression.worldboundary.restriction.RestrictionService;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Boss encounters: bosses placed in an area of the open world. The definitions are files
 * ({@link BossEncounterData}, config/cwp/data/boss_encounters.json); each encounter's area is a restriction it
 * keeps in step with its definition ({@link #areaId}), and what a fight is doing is saved with the world
 * ({@link BossEncounterRuns}).
 *
 * <ul>
 *     <li>The area is hidden and passable for everyone and protects its blocks. Entering it shows the encounter's
 *     name.</li>
 *     <li>Bosses only fight players inside the area: they drop targets outside it, walk back when they stray, and
 *     players outside cannot hurt them.</li>
 *     <li>The fight starts once a player inside comes within the aggro radius of a boss or hurts one; until then
 *     the bosses leave everyone alone. During the fight each boss has a boss bar for the players inside, and whoever
 *     stays outside the area for more than 10 seconds in total cannot come back in: the area turns solid and visible
 *     for that player only, and pushes them away.</li>
 *     <li>Once nobody is inside, the encounter resets: bosses come back at full health and everyone may enter.</li>
 *     <li>When all its bosses are dead, every player inside gets the encounter's loot pools. The encounter is then
 *     cleared: the area stays open and safe, and the bosses come back after its respawn time, once nobody is inside.</li>
 * </ul>
 * Other mods can listen for changes ({@link #onChange}, for maps) and ask whether a boss belongs to an encounter
 * ({@link #manages}, {@link #mayTarget}).
 */
public final class BossEncounters {
    /** Tag on every spawned boss; one no encounter knows any more is removed when it loads. */
    static final String TAG = "cwp_encounter_boss";
    /** Path prefix of the restrictions encounters own. */
    public static final String AREA_PREFIX = "encounter/";
    /** The area as everyone else sees it. */
    static final Restriction.RestrictionState OPEN = new Restriction.RestrictionState(0, Restriction.Collision.PASSABLE,
            Restriction.Visibility.HIDDEN, Restriction.BlockInteraction.PROTECTED);
    /** The area as a player who left a fight sees it. */
    private static final Restriction.RestrictionState SHUT = new Restriction.RestrictionState(0, Restriction.Collision.SOLID,
            Restriction.Visibility.TRANSLUCENT, Restriction.BlockInteraction.PROTECTED);
    private static final double HALF_WIDTH = 0.3, HALF_HEIGHT = 0.9;
    /** Blocks past the area's edge a boss may stray before it is put back where it stands. */
    private static final double STRAY = 8.0;
    /**
     * Ticks (10 seconds) each player may spend outside the area during one fight, added up over all their trips out
     * (coming back in does not refill it), before the fight locks them out.
     */
    private static final long LEAVE_GRACE_TICKS = 200L;

    /** Players inside each encounter's area (for the entry title, and in a fight the ones locked out on leaving). */
    private static final Map<Identifier, Set<UUID>> INSIDE = new HashMap<>();
    /** Players in each fight: those inside when it started or who came in since. */
    private static final Map<Identifier, Set<UUID>> PRESENT = new HashMap<>();
    /** Players locked out of each fight. */
    private static final Map<Identifier, Set<UUID>> LOCKED = new HashMap<>();
    /** Boss slots killed in each fight (not saved: a restart resets a fight anyway). */
    private static final Map<Identifier, Set<Integer>> DEAD = new HashMap<>();
    /** Which encounter each spawned boss belongs to. */
    private static final Map<UUID, Identifier> BOSSES = new HashMap<>();
    /** Each fighting boss's bar. */
    private static final Map<UUID, ServerBossEvent> BARS = new HashMap<>();
    /** Hostile mobs found in an encounter's area during its fight (summoned adds): like bosses, they drop outside targets. */
    private static final Map<UUID, Identifier> ADDS = new HashMap<>();
    /** Ticks each player of a fight has spent outside the area so far; gone when the encounter resets or is cleared. */
    private static final Map<Identifier, Map<UUID, Long>> LEFT = new HashMap<>();
    /** Players of each fight who were outside at the last check (for the "back in the arena" message). */
    private static final Map<Identifier, Set<UUID>> OUTSIDE_NOW = new HashMap<>();
    private static final List<Consumer<MinecraftServer>> LISTENERS = new CopyOnWriteArrayList<>();
    private static boolean changed;

    private BossEncounters() { }

    // ---------------------------------------------------------------- API for other mods

    /** Called (at the end of the tick) after an encounter changed: area, name, bosses, cleared or back. */
    public static void onChange(Consumer<MinecraftServer> listener) { LISTENERS.add(listener); }

    /** Every encounter's definition. */
    public static List<Encounter> list(MinecraftServer server) { return List.copyOf(BossEncounterData.get().all().values()); }

    public static Encounter get(MinecraftServer server, Identifier id) { return BossEncounterData.get().get(id); }

    /** What the encounter is doing in this world. */
    public static State state(MinecraftServer server, Identifier id) { return run(server, id).state; }

    /** Seconds until a cleared encounter's bosses may come back (0 when they may now or it is not cleared). */
    public static long respawnIn(MinecraftServer server, Identifier id) {
        Run run = run(server, id);
        if (run.state != State.CLEARED) return 0;
        return Math.max(0, (run.clearedUntil - server.overworld().getGameTime()) / 20);
    }

    /** True for restrictions owned by an encounter (other lists of areas leave them out). */
    public static boolean ownsArea(Identifier restriction) { return restriction.getPath().startsWith(AREA_PREFIX); }

    /** Whether this boss's health bar and targets are controlled by an encounter. */
    public static boolean manages(Mob boss) {
        return BOSSES.containsKey(boss.getUUID()) || boss.entityTags().contains(TAG);
    }

    /** A standalone boss may fight normally; encounter bosses only fight players inside an active arena. */
    public static boolean mayTarget(Mob boss, ServerPlayer player) {
        Identifier id = BOSSES.get(boss.getUUID());
        if (id == null) return !boss.entityTags().contains(TAG);
        MinecraftServer server = boss.level().getServer();
        if (server == null) return false;
        Restriction area = area(server, id);
        return run(server, id).state == State.ACTIVE && area != null && inside(area, player);
    }

    /**
     * True when a boss, or an add it summoned, must not take this target: a player outside the arena, and for bosses
     * also anyone before the fight starts. Mob.setTarget asks this (BossEncounterTargetMixin), so a target is refused
     * the moment it is chosen instead of being dropped a tick later.
     */
    public static boolean blocksTarget(Mob mob, LivingEntity target) {
        if (target == null || mob.level().isClientSide()) return false;
        Identifier id = BOSSES.get(mob.getUUID());
        boolean boss = id != null;
        if (!boss) id = ADDS.get(mob.getUUID());
        if (id == null) return false;
        MinecraftServer server = mob.level().getServer();
        if (server == null) return false;
        Restriction area = area(server, id);
        if (area == null) return false;
        if (!inside(area, target)) return true;
        return boss && run(server, id).state != State.ACTIVE;
    }

    // ---------------------------------------------------------------- events

    public static void initialize() {
        BossSpawnHelpers.register();
        // The area plus its protection radius: no block damage (explosions, fire, players) and no natural spawns.
        AreaProtection.registerBlockGuard((level, pos) -> inProtectedZone(level, pos.getX() + 0.5, pos.getY() + 0.5,
                pos.getZ() + 0.5));
        AreaProtection.registerSpawnGuard(BossEncounters::inProtectedZone);
        ServerLifecycleEvents.SERVER_STARTED.register(BossEncounters::started);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            INSIDE.clear();
            PRESENT.clear();
            LOCKED.clear();
            DEAD.clear();
            BOSSES.clear();
            BARS.clear();
            ADDS.clear();
            LEFT.clear();
            OUTSIDE_NOW.clear();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            // Once a second the areas follow the definitions (a file edited by hand and /cwp reload).
            boolean sync = server.getTickCount() % 20 == 0;
            for (Encounter encounter : list(server)) {
                try {
                    if (sync && syncArea(server, encounter)) changed = true;
                    tick(server, encounter);
                }
                catch (RuntimeException exception) {
                    if (server.getTickCount() % 600 == 0)
                        CrazyWorldProgression.LOGGER.warn("Boss encounter {} failed to tick", encounter.id, exception);
                }
            }
            if (changed) {
                changed = false;
                LISTENERS.forEach(listener -> listener.accept(server));
            }
        });
        // Players outside the area cannot hurt its bosses (their arrows neither).
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            Identifier id = BOSSES.get(entity.getUUID());
            if (id == null || !(source.getEntity() instanceof Player player)) return true;
            Restriction area = area(entity.level().getServer(), id);
            return area == null || inside(area, player);
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            Identifier id = BOSSES.get(entity.getUUID());
            if (id != null && source.getEntity() instanceof ServerPlayer && taken > 0) engage(entity.level().getServer(), id);
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            ADDS.remove(entity.getUUID());
            Identifier id = BOSSES.remove(entity.getUUID());
            removeBar(entity.getUUID());
            if (id == null) return;
            MinecraftServer server = entity.level().getServer();
            Encounter encounter = get(server, id);
            if (encounter == null) return;
            Run run = run(server, id);
            int slot = run.spawned.indexOf(entity.getUUID());
            if (slot < 0) return;
            run.spawned.set(slot, null);
            runChanged(server);
            // Killed in one blow: the fight started with that blow.
            if (source.getEntity() instanceof ServerPlayer) engage(server, id);
            // Outside a fight (lava, a command) the boss simply comes back; in a fight it stays dead until a reset.
            if (run.state != State.ACTIVE) return;
            dead(id).add(slot);
            if (dead(id).size() >= encounter.bosses.size()) clear(server, encounter);
        });
        // A boss nobody knows any more (its encounter was deleted or reset while it was unloaded) goes away.
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity.entityTags().contains(TAG) && !BOSSES.containsKey(entity.getUUID())) entity.discard();
        });
    }

    private static Set<Integer> dead(Identifier id) { return DEAD.computeIfAbsent(id, key -> new HashSet<>()); }

    static Run run(MinecraftServer server, Identifier id) {
        Run run = BossEncounterRuns.get(server).run(id);
        Encounter encounter = get(server, id);
        if (encounter != null) run.fit(encounter.bosses.size());
        return run;
    }

    private static void runChanged(MinecraftServer server) {
        BossEncounterRuns.get(server).setDirty();
        changed = true;
    }

    /** After a definition changed: saved to its file, the area follows, maps hear of it. */
    private static void definitionChanged(MinecraftServer server, Encounter encounter) {
        BossEncounterData.get().setDirty();
        syncArea(server, encounter);
        changed = true;
    }

    // ---------------------------------------------------------------- lifecycle

    private static void started(MinecraftServer server) {
        BossEncounterRuns runs = BossEncounterRuns.get(server);
        // Areas follow the definitions; areas and runs of encounters that are gone are removed.
        for (Restriction restriction : RestrictionService.restrictions(server)) {
            if (!ownsArea(restriction.id())) continue;
            boolean known = list(server).stream().anyMatch(encounter -> areaId(encounter.id).equals(restriction.id()));
            if (!known) RestrictionService.remove(server, restriction.id());
        }
        for (Identifier id : runs.ids()) if (get(server, id) == null) runs.remove(id);
        for (Encounter encounter : list(server)) {
            syncArea(server, encounter);
            Run run = run(server, encounter.id);
            for (UUID boss : run.spawned) if (boss != null) BOSSES.put(boss, encounter.id);
            // A fight does not survive a restart: start over with fresh bosses.
            if (run.state == State.ACTIVE) reset(server, encounter);
        }
        changed = true;
    }

    private static void tick(MinecraftServer server, Encounter encounter) {
        Restriction area = area(server, encounter.id);
        if (area == null) return;
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, area.dimension()));
        if (level == null) return;
        Run run = run(server, encounter.id);
        controlBosses(level, encounter, run, area);
        if (server.getTickCount() % 5 != 0) return;
        List<ServerPlayer> inside = level.players().stream()
                .filter(player -> player.isAlive() && !player.isSpectator() && inside(area, player)).toList();
        greet(encounter, inside);
        switch (run.state) {
            case IDLE -> {
                spawnMissing(level, encounter, run);
                for (Mob boss : bosses(level, run)) {
                    if (inside.stream().anyMatch(player -> !player.isCreative()
                            && player.distanceTo(boss) <= encounter.aggroRadius)) {
                        engage(server, encounter.id);
                        break;
                    }
                }
            }
            case ACTIVE -> {
                Set<UUID> present = PRESENT.computeIfAbsent(encounter.id, id -> new HashSet<>());
                Set<UUID> now = new HashSet<>();
                inside.forEach(player -> now.add(player.getUUID()));
                // Someone who steps out has a few seconds in total (all trips out added up) to be back.
                Map<UUID, Long> outside = LEFT.computeIfAbsent(encounter.id, id -> new HashMap<>());
                Set<UUID> wasOutside = OUTSIDE_NOW.computeIfAbsent(encounter.id, id -> new HashSet<>());
                boolean returning = false;
                for (UUID uuid : List.copyOf(present)) {
                    if (now.contains(uuid)) {
                        if (wasOutside.remove(uuid)) {
                            ServerPlayer back = server.getPlayerList().getPlayer(uuid);
                            if (back != null) back.sendOverlayMessage(Component.translatableWithFallback(
                                    "message.crazy-world-progression.encounter.returned", "Back in the arena")
                                    .withStyle(ChatFormatting.GREEN));
                        }
                        continue;
                    }
                    ServerPlayer online = server.getPlayerList().getPlayer(uuid);
                    // The check runs every 5 ticks.
                    long spent = outside.merge(uuid, 5L, Long::sum);
                    long remaining = LEAVE_GRACE_TICKS - spent;
                    if (online == null || remaining <= 0) {
                        present.remove(uuid);
                        wasOutside.remove(uuid);
                        lockOut(server, encounter, uuid);
                    } else {
                        returning = true;
                        wasOutside.add(uuid);
                        online.sendOverlayMessage(Component.translatableWithFallback(
                                "message.crazy-world-progression.encounter.leaving",
                                "Return to the arena: %s s", (remaining + 19L) / 20L).withStyle(ChatFormatting.RED));
                    }
                }
                present.addAll(now);
                updateBars(level, run, inside);
                // The fight only resets once nobody is inside and nobody is still on their way back.
                if (inside.isEmpty() && !returning) reset(server, encounter);
            }
            case CLEARED -> {
                if (level.getGameTime() < run.clearedUntil || !inside.isEmpty()) return;
                run.state = State.IDLE;
                runChanged(server);
                spawnMissing(level, encounter, run);
            }
        }
    }

    /** The encounter's name on screen, once each time a player comes into its area. */
    private static void greet(Encounter encounter, List<ServerPlayer> inside) {
        Set<UUID> before = INSIDE.computeIfAbsent(encounter.id, id -> new HashSet<>());
        Set<UUID> now = new HashSet<>();
        for (ServerPlayer player : inside) {
            now.add(player.getUUID());
            if (before.contains(player.getUUID())) continue;
            player.connection.send(new ClientboundSetTitlesAnimationPacket(10, 50, 15));
            player.connection.send(new ClientboundSetSubtitleTextPacket(Component.translatableWithFallback(
                    "title.crazy-world-progression.encounter.entered", "Boss encounter entered")
                    .withStyle(ChatFormatting.GRAY)));
            player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(encounter.displayName())
                    .withStyle(ChatFormatting.DARK_PURPLE)));
        }
        before.clear();
        before.addAll(now);
    }

    /** The fight starts: everyone inside now is in it. */
    static void engage(MinecraftServer server, Identifier id) {
        Encounter encounter = get(server, id);
        if (encounter == null) return;
        Run run = run(server, id);
        if (run.state != State.IDLE) return;
        Restriction area = area(server, id);
        if (area == null) return;
        run.state = State.ACTIVE;
        runChanged(server);
        Set<UUID> present = PRESENT.computeIfAbsent(id, key -> new HashSet<>());
        present.clear();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isSpectator() && inside(area, player)) {
                present.add(player.getUUID());
                player.sendSystemMessage(Component.translatableWithFallback("message.crazy-world-progression.encounter.engaged",
                        "The fight has begun. Spend more than 10 seconds outside the area in total and you cannot come "
                                + "back until it resets.").withStyle(ChatFormatting.DARK_PURPLE));
            }
        }
    }

    /** A player left the fight: the area shuts for them until it resets. */
    private static void lockOut(MinecraftServer server, Encounter encounter, UUID player) {
        LOCKED.computeIfAbsent(encounter.id, id -> new HashSet<>()).add(player);
        RestrictionService.setPlayerState(server, player, areaId(encounter.id), SHUT);
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online != null) {
            BARS.values().forEach(bar -> bar.removePlayer(online));
            online.sendSystemMessage(Component.translatableWithFallback("message.crazy-world-progression.encounter.locked_out",
                    "You left the fight. The area will not let you back in until the encounter resets.")
                    .withStyle(ChatFormatting.GRAY));
        }
    }

    /** Bosses back at full health, lockouts lifted. */
    static void reset(MinecraftServer server, Encounter encounter) {
        Run run = run(server, encounter.id);
        for (int slot = 0; slot < run.spawned.size(); slot++) {
            UUID boss = run.spawned.get(slot);
            if (boss == null) continue;
            BOSSES.remove(boss);
            removeBar(boss);
            Entity entity = find(server, boss);
            if (entity != null) entity.discard();
            run.spawned.set(slot, null);
        }
        open(server, encounter.id);
        run.state = State.IDLE;
        runChanged(server);
    }

    /** All bosses dead: the players inside get the loot pools, and the encounter waits out its respawn time. */
    private static void clear(MinecraftServer server, Encounter encounter) {
        Restriction area = area(server, encounter.id);
        List<ServerPlayer> inside = area == null ? List.of() : server.getPlayerList().getPlayers().stream()
                .filter(player -> player.isAlive() && !player.isSpectator() && inside(area, player)).toList();
        for (ServerPlayer player : inside) {
            player.sendSystemMessage(Component.translatableWithFallback("message.crazy-world-progression.encounter.cleared",
                    "%s cleared!", encounter.displayName()).withStyle(ChatFormatting.GOLD));
            for (Identifier pool : encounter.lootPools) {
                if (LootPoolService.get(server, pool) == null) continue;
                try { LootPoolService.roll(server, player, pool); }
                catch (RuntimeException exception) {
                    CrazyWorldProgression.LOGGER.warn("Boss encounter {}: could not roll loot pool {}", encounter.id, pool,
                            exception);
                }
            }
        }
        open(server, encounter.id);
        Run run = run(server, encounter.id);
        run.state = State.CLEARED;
        run.clearedUntil = server.overworld().getGameTime() + encounter.respawnSeconds * 20L;
        runChanged(server);
    }

    /** Everyone may come in again. */
    private static void open(MinecraftServer server, Identifier id) {
        if (RestrictionService.get(server, areaId(id)) != null) RestrictionService.clearPlayerStates(server, areaId(id));
        LEFT.remove(id);
        OUTSIDE_NOW.remove(id);
        ADDS.values().removeIf(id::equals);
        LOCKED.remove(id);
        PRESENT.remove(id);
        DEAD.remove(id);
    }

    // ---------------------------------------------------------------- bosses

    /** Spawns the bosses that are missing (where their spot is loaded). */
    private static void spawnMissing(ServerLevel level, Encounter encounter, Run run) {
        for (int slot = 0; slot < encounter.bosses.size(); slot++) {
            Boss boss = encounter.bosses.get(slot);
            Restriction area = area(level.getServer(), encounter.id);
            Vec3 spot = new Vec3(boss.x(), boss.y(), boss.z());
            if (area != null && !area.contains(spot, 0, 0)) spot = new Vec3(area.centerX(), area.centerY(), area.centerZ());
            if (dead(encounter.id).contains(slot) || !level.isLoaded(BlockPos.containing(spot))) continue;
            UUID existing = run.spawned.get(slot);
            if (existing != null && level.getEntity(existing) != null) continue;
            if (existing != null) BOSSES.remove(existing);
            Entity spawned = spawn(level, boss, encounter.id, area);
            run.spawned.set(slot, spawned == null ? null : spawned.getUUID());
            runChanged(level.getServer());
        }
    }

    /** A boss made from a MobForge template is stored as "mobforge:TEMPLATE_ID". */
    static final String TEMPLATE_NAMESPACE = "mobforge";

    /** Bosses are monsters (Echelon's too), never mounts, pets, animals or other entities; or MobForge templates. */
    static boolean bossType(Identifier type) {
        if (type.getNamespace().equals(TEMPLATE_NAMESPACE))
            return ekuzo.crazyworldprogression.config.CwpModule.MOBFORGE.enabled()
                    && ekuzo.crazyworldprogression.mobforge.MobForge.TEMPLATES.get(type.getPath()).isPresent();
        EntityType<?> entityType = BuiltInRegistries.ENTITY_TYPE.getOptional(type).orElse(null);
        return entityType != null && entityType.canSummon()
                && entityType.getCategory() == net.minecraft.world.entity.MobCategory.MONSTER;
    }

    /** What the boss field offers: monster types (the client shows their names) and MobForge templates by name. */
    static List<String> bossSuggestions() {
        List<String> suggestions = new ArrayList<>();
        BuiltInRegistries.ENTITY_TYPE.keySet().stream().filter(BossEncounters::bossType).map(Identifier::toString)
                .sorted().forEach(suggestions::add);
        if (ekuzo.crazyworldprogression.config.CwpModule.MOBFORGE.enabled())
            ekuzo.crazyworldprogression.mobforge.MobForge.TEMPLATES.all().forEach(template -> {
                if (Identifier.tryBuild(TEMPLATE_NAMESPACE, template.id()) == null) return;
                String name = template.name() == null || template.name().isBlank() ? template.id() : template.name();
                suggestions.add(ekuzo.crazyworldprogression.config.Named.of(TEMPLATE_NAMESPACE + ":" + template.id(), name));
            });
        return suggestions;
    }

    /** The boss's name: a template's name, or the entity type's ID. */
    static String bossName(Identifier type) {
        if (type.getNamespace().equals(TEMPLATE_NAMESPACE))
            return ekuzo.crazyworldprogression.mobforge.MobForge.TEMPLATES.get(type.getPath())
                    .map(template -> template.name() == null || template.name().isBlank() ? template.id() : template.name())
                    .orElse(type.getPath() + " (missing template)");
        return BuiltInRegistries.ENTITY_TYPE.getOptional(type).map(entityType -> entityType.getDescription().getString())
                .orElse(type.toString());
    }

    private static Entity spawnTemplate(ServerLevel level, Boss boss) {
        var template = ekuzo.crazyworldprogression.mobforge.MobForge.TEMPLATES.get(boss.type().getPath()).orElse(null);
        if (template == null || !ekuzo.crazyworldprogression.config.CwpModule.MOBFORGE.enabled()) return null;
        try {
            return ekuzo.crazyworldprogression.mobforge.entity.MobForgeSpawner.spawn(level, template, boss.x(), boss.y(), boss.z());
        } catch (RuntimeException exception) {
            ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.warn("Could not spawn boss template {}: {}",
                    boss.type().getPath(), exception.getMessage());
            return null;
        }
    }

    private static Entity spawn(ServerLevel level, Boss boss, Identifier encounter, Restriction area) {
        if (boss.type().getNamespace().equals(TEMPLATE_NAMESPACE)) {
            // MobForge spawns and adds the mob itself; it becomes a boss right after.
            Entity entity = spawnTemplate(level, boss);
            if (entity == null) return null;
            Vec3 spot = spawnSpot(level, entity, area, new Vec3(boss.x(), boss.y(), boss.z()));
            if (spot == null) spot = new Vec3(boss.x(), boss.y(), boss.z());
            entity.snapTo(spot.x, spot.y, spot.z, boss.yaw(), 0.0F);
            HOMES.put(entity.getUUID(), spot);
            if (entity instanceof Mob mob) {
                mob.setPersistenceRequired();
                mob.setYHeadRot(boss.yaw());
                mob.setYBodyRot(boss.yaw());
            }
            BOSSES.put(entity.getUUID(), encounter);
            entity.addTag(TAG);
            return entity;
        }
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(boss.type()).orElse(null);
        if (type == null) return null;
        Entity entity = type.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (entity == null) return null;
        Vec3 spot = spawnSpot(level, entity, area, new Vec3(boss.x(), boss.y(), boss.z()));
        if (spot == null) {
            if (NO_SPOT_WARNED.add(encounter))
                CrazyWorldProgression.LOGGER.warn("Boss encounter {}: no free ground for {} inside its area, so it is not spawned"
                        + " (move the boss or the area)", encounter, boss.type());
            return null;
        }
        NO_SPOT_WARNED.remove(encounter);
        entity.snapTo(spot.x, spot.y, spot.z, boss.yaw(), 0.0F);
        HOMES.put(entity.getUUID(), spot);
        if (entity instanceof Mob mob) {
            mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()), EntitySpawnReason.MOB_SUMMONED, null);
            mob.setPersistenceRequired();
            mob.setYHeadRot(boss.yaw());
            mob.setYBodyRot(boss.yaw());
        }
        entity.addTag(TAG);
        // Known before it loads, so the clean-up of unknown bosses leaves it be.
        BOSSES.put(entity.getUUID(), encounter);
        if (!level.addFreshEntity(entity)) {
            BOSSES.remove(entity.getUUID());
            return null;
        }
        return entity;
    }

    /** Where each spawned boss returns to when it leaves its area (found once per boss). */
    private static final Map<UUID, Vec3> HOMES = new java.util.concurrent.ConcurrentHashMap<>();
    /** Encounters already warned about having no spot for a boss (until one is found again). */
    private static final java.util.Set<Identifier> NO_SPOT_WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Where a boss stands: its own spot if it lies inside the area with free room and solid ground; otherwise the first
     * such spot inside the area, searched from the boss's spot (or the area's center if the spot is outside it) column by
     * column outwards, each column from the spot's height up and down. Null if the area has none (or it is not loaded):
     * the boss then is not spawned, never somewhere outside its area.
     */
    static Vec3 spawnSpot(ServerLevel level, Entity entity, Restriction area, Vec3 wanted) {
        if (area == null) return wanted;
        if (fits(level, entity, area, wanted)) return wanted;
        Vec3 start = area.contains(wanted, 0, 0) ? wanted : new Vec3(area.centerX(), area.centerY(), area.centerZ());
        net.minecraft.world.phys.AABB bounds = area.bounds();
        int startX = net.minecraft.util.Mth.floor(start.x), startY = net.minecraft.util.Mth.floor(start.y),
                startZ = net.minecraft.util.Mth.floor(start.z);
        int minY = net.minecraft.util.Mth.floor(bounds.minY), maxY = net.minecraft.util.Mth.floor(bounds.maxY);
        int reach = Math.min(64, (int) Math.ceil(Math.max(bounds.getXsize(), bounds.getZsize())));
        for (int ring = 0; ring <= reach; ring++)
            for (int dx = -ring; dx <= ring; dx++)
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int x = startX + dx, z = startZ + dz;
                    if (!level.isLoaded(new BlockPos(x, startY, z))) continue;
                    for (int step = 0; step <= maxY - minY + 1; step++) {
                        int y = startY + (step % 2 == 0 ? step / 2 : -(step + 1) / 2);
                        if (y < minY || y > maxY) continue;
                        Vec3 spot = new Vec3(x + 0.5, y, z + 0.5);
                        if (fits(level, entity, area, spot)) return spot;
                    }
                }
        return null;
    }

    /** Inside the area, the boss's box free of blocks and liquids, and solid ground right below it. */
    private static boolean fits(ServerLevel level, Entity entity, Restriction area, Vec3 spot) {
        if (!area.contains(spot, 0, 0)) return false;
        BlockPos below = BlockPos.containing(spot.x, spot.y - 0.5, spot.z);
        if (!level.isLoaded(below)) return false;
        if (!level.getBlockState(below).isFaceSturdy(level, below, net.minecraft.core.Direction.UP)) return false;
        net.minecraft.world.phys.AABB box = entity.getType().getDimensions().makeBoundingBox(spot);
        return level.noCollision(entity, box) && !level.containsAnyLiquid(box);
    }

    /**
     * Bosses only fight players inside the area (before the fight, nobody at all: whoever comes close or hits one
     * starts it), and stay in it.
     */
    private static void controlBosses(ServerLevel level, Encounter encounter, Run run, Restriction area) {
        if (run.state == State.ACTIVE && level.getGameTime() % 10 == 0) registerAdds(level, encounter, area);
        // Adds drop targets outside the area too (setTarget already refuses them; this clears older ones).
        if (run.state == State.ACTIVE) {
            for (var entry : List.copyOf(ADDS.entrySet())) {
                if (!entry.getValue().equals(encounter.id) || !(level.getEntity(entry.getKey()) instanceof Mob add)) continue;
                LivingEntity target = add.getTarget();
                if (target != null && !inside(area, target)) add.setTarget(null);
            }
        }
        for (int slot = 0; slot < run.spawned.size() && slot < encounter.bosses.size(); slot++) {
            UUID id = run.spawned.get(slot);
            if (id == null || !(level.getEntity(id) instanceof Mob mob) || !mob.isAlive()) continue;
            LivingEntity target = mob.getTarget();
            if (target != null && (run.state != State.ACTIVE || !inside(area, target))) mob.setTarget(null);
            if (area.contains(mob.position(), 0.0, 0.0)) continue;
            Boss boss = encounter.bosses.get(slot);
            // Back to its spot, or (when that is outside the area or blocked) the free ground found for it inside.
            Vec3 home = HOMES.get(id);
            if (home == null) {
                home = spawnSpot(level, mob, area, new Vec3(boss.x(), boss.y(), boss.z()));
                if (home == null) continue;
                HOMES.put(id, home);
            }
            if (area.contains(mob.position(), STRAY, STRAY)) {
                if (mob.tickCount % 20 == 0) mob.getNavigation().moveTo(home.x, home.y, home.z, 1.2);
            } else {
                mob.teleportTo(home.x, home.y, home.z);
            }
        }
    }

    /** Hostile mobs inside the area during the fight that are not bosses: the adds summoned by the bosses. */
    private static void registerAdds(ServerLevel level, Encounter encounter, Restriction area) {
        double reach = Math.max(area.sizeX(), Math.max(area.sizeY(), area.sizeZ())) + 2.0;
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(area.centerX() - reach,
                area.centerY() - reach, area.centerZ() - reach, area.centerX() + reach, area.centerY() + reach,
                area.centerZ() + reach);
        for (Mob mob : level.getEntitiesOfClass(Mob.class, box, mob -> mob.isAlive()
                && mob instanceof net.minecraft.world.entity.monster.Enemy
                && !BOSSES.containsKey(mob.getUUID()) && area.contains(mob.position(), 0.0, 0.0)))
            ADDS.putIfAbsent(mob.getUUID(), encounter.id);
    }

    /** One bar per living boss, shown to the players inside. */
    private static void updateBars(ServerLevel level, Run run, List<ServerPlayer> inside) {
        for (Mob boss : bosses(level, run)) {
            ServerBossEvent bar = BARS.computeIfAbsent(boss.getUUID(), id -> new ServerBossEvent(UUID.randomUUID(),
                    boss.getDisplayName(), BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.NOTCHED_10));
            bar.setName(boss.getDisplayName());
            bar.setProgress(boss.getHealth() / boss.getMaxHealth());
            for (ServerPlayer player : List.copyOf(bar.getPlayers())) if (!inside.contains(player)) bar.removePlayer(player);
            for (ServerPlayer player : inside) if (!bar.getPlayers().contains(player)) bar.addPlayer(player);
        }
    }

    private static void removeBar(UUID boss) {
        ServerBossEvent bar = BARS.remove(boss);
        if (bar != null) bar.removeAllPlayers();
    }

    private static List<Mob> bosses(ServerLevel level, Run run) {
        List<Mob> out = new ArrayList<>();
        for (UUID id : run.spawned)
            if (id != null && level.getEntity(id) instanceof Mob mob && mob.isAlive()) out.add(mob);
        return out;
    }

    private static Entity find(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) return entity;
        }
        return null;
    }

    // ---------------------------------------------------------------- the area

    /** The ID of the restriction an encounter owns as its area. */
    public static Identifier areaId(Identifier encounter) {
        return Identifier.fromNamespaceAndPath(encounter.getNamespace(), AREA_PREFIX + encounter.getPath());
    }

    /** The encounter's area, or null when it (or the encounter) is gone. */
    public static Restriction area(MinecraftServer server, Identifier encounterId) {
        return get(server, encounterId) == null ? null : RestrictionService.get(server, areaId(encounterId));
    }

    /** Makes the encounter's restriction match its definition; true when it had to change. */
    private static boolean syncArea(MinecraftServer server, Encounter encounter) {
        Area area = encounter.area;
        Restriction wanted = new Restriction(areaId(encounter.id), area.dimension(), area.shape(), area.x(), area.y(),
                area.z(), area.sizeX(), area.sizeY(), area.sizeZ(), Restriction.BoundaryMode.KEEP_OUT, List.of(OPEN));
        Restriction current = RestrictionService.get(server, wanted.id());
        if (current == null) RestrictionService.create(server, wanted);
        else if (!current.equals(wanted)) RestrictionService.update(server, wanted);
        else return false;
        return true;
    }

    /** True inside any encounter's area grown by its protection radius. */
    static boolean inProtectedZone(ServerLevel level, double x, double y, double z) {
        MinecraftServer server = level.getServer();
        Identifier dimension = level.dimension().identifier();
        Vec3 point = new Vec3(x, y, z);
        for (Encounter encounter : BossEncounterData.get().all().values()) {
            if (!encounter.area.dimension().equals(dimension)) continue;
            Restriction area = RestrictionService.get(server, areaId(encounter.id));
            if (area == null) continue;
            double margin = Math.max(0.0, encounter.protectionMargin);
            if (area.contains(point, margin, margin)) return true;
        }
        return false;
    }

    /** True when the entity's body center is inside the area (the same point restrictions test players by). */
    static boolean inside(Restriction area, Entity entity) {
        if (!entity.level().dimension().identifier().equals(area.dimension())) return false;
        return area.contains(entity.position().add(0, Math.min(HALF_HEIGHT, entity.getBbHeight() / 2), 0), HALF_WIDTH, 0);
    }

    // ---------------------------------------------------------------- editing (admin panel, commands, content packs)

    /** Creates an encounter around {@code area}. */
    static Encounter create(MinecraftServer server, Identifier id, String name, Area area) {
        if (get(server, id) != null) throw new IllegalArgumentException("Encounter already exists: " + id);
        Encounter encounter = new Encounter(id, name, area);
        BossEncounterData.get().put(encounter);
        definitionChanged(server, encounter);
        return encounter;
    }

    /** Saves an encounter as it is given (a content pack import): replaces one with the same ID and resets it. */
    static void save(MinecraftServer server, Encounter encounter) {
        Encounter old = get(server, encounter.id);
        if (old != null) reset(server, old);
        BossEncounterData.get().put(encounter);
        definitionChanged(server, encounter);
    }

    /** Changes the area's shape, size, center or world (resets a fight). */
    static void setArea(MinecraftServer server, Encounter encounter, Area area) {
        if (area.equals(encounter.area)) return;
        reset(server, encounter);
        encounter.area = area;
        definitionChanged(server, encounter);
    }

    static boolean delete(MinecraftServer server, Identifier id) {
        Encounter encounter = get(server, id);
        if (encounter == null) return false;
        reset(server, encounter);
        BossEncounterData.get().remove(id);
        BossEncounterRuns.get(server).remove(id);
        INSIDE.remove(id);
        RestrictionService.remove(server, areaId(id));
        changed = true;
        return true;
    }

    static void setName(MinecraftServer server, Encounter encounter, String name) {
        encounter.name = name.trim();
        definitionChanged(server, encounter);
    }

    static void addBoss(MinecraftServer server, Encounter encounter, Boss boss) {
        reset(server, encounter);
        encounter.bosses.add(boss);
        definitionChanged(server, encounter);
    }

    static boolean removeBoss(MinecraftServer server, Encounter encounter, int index) {
        if (index < 0 || index >= encounter.bosses.size()) return false;
        reset(server, encounter);
        encounter.bosses.remove(index);
        definitionChanged(server, encounter);
        return true;
    }

    /** Moves one boss's spot (resets the encounter, so the boss comes back there). */
    static boolean moveBoss(MinecraftServer server, Encounter encounter, int index, double dx, double dy, double dz) {
        if (index < 0 || index >= encounter.bosses.size()) return false;
        reset(server, encounter);
        Boss boss = encounter.bosses.get(index);
        encounter.bosses.set(index, new Boss(boss.type(), boss.x() + dx, boss.y() + dy, boss.z() + dz, boss.yaw()));
        definitionChanged(server, encounter);
        return true;
    }

    static boolean addLootPool(MinecraftServer server, Encounter encounter, Identifier pool) {
        if (encounter.lootPools.contains(pool)) return false;
        encounter.lootPools.add(pool);
        definitionChanged(server, encounter);
        return true;
    }

    static boolean removeLootPool(MinecraftServer server, Encounter encounter, Identifier pool) {
        boolean removed = encounter.lootPools.remove(pool);
        if (removed) definitionChanged(server, encounter);
        return removed;
    }

    static void setRespawn(MinecraftServer server, Encounter encounter, int seconds) {
        encounter.respawnSeconds = seconds;
        definitionChanged(server, encounter);
    }

    static void setAggroRadius(MinecraftServer server, Encounter encounter, double radius) {
        encounter.aggroRadius = radius;
        definitionChanged(server, encounter);
    }

    static void setProtectionMargin(MinecraftServer server, Encounter encounter, double margin) {
        encounter.protectionMargin = margin;
        definitionChanged(server, encounter);
    }

    /** Resets a fight or ends a cleared encounter's wait: fresh bosses at once. */
    static void forceReset(MinecraftServer server, Encounter encounter) {
        reset(server, encounter);
        run(server, encounter.id).clearedUntil = 0;
    }

    static int locked(Identifier id) { return LOCKED.getOrDefault(id, Set.of()).size(); }

    static int present(Identifier id) { return PRESENT.getOrDefault(id, Set.of()).size(); }
}
