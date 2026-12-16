package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.buildings.BuildingService;
import ekuzo.crazyworldprogression.api.mobforge.MobForgeApi;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Wipe, revive, and per-attempt entry rules for private raid instances. */
public final class RaidService {
    private static final String MARKER = "cwp.raid.revive.";
    private RaidService() { }

    /** Seconds between a wipe and the encounter reset; an encounter_end in this window is a clutch clear. */
    public static final int WIPE_DELAY_SECONDS = 5;
    private static final java.util.Map<MinecraftServer, java.util.Map<String, Long>> PENDING_WIPES = new java.util.WeakHashMap<>();
    /** Instances rebuilding after a wipe; their players see the rebuild progress. */
    private static final java.util.Map<MinecraftServer, java.util.Set<String>> RESETTING = new java.util.WeakHashMap<>();
    /** Ticks between progress updates while an instance rebuilds after a wipe. */
    private static final int RESET_PROGRESS_INTERVAL = 10;

    /** Tick at which a wipe started at the given tick resets the encounter. */
    static long wipeResetTick(long wipeTick) {
        return wipeTick + WIPE_DELAY_SECONDS * 20L;
    }

    /** What happens to a pending wipe: still waiting, reset now, or none pending. */
    enum WipeState { NONE, WAITING, RESET }

    static WipeState wipeState(Long resetTick, long now) {
        if (resetTick == null) return WipeState.NONE;
        return now >= resetTick ? WipeState.RESET : WipeState.WAITING;
    }

    public static boolean wipePending(MinecraftServer server, Identifier slot) {
        return PENDING_WIPES.getOrDefault(server, java.util.Map.of()).containsKey(slot.toString());
    }

    /**
     * The wipe step (and /cwp wipe): every participant still standing is downed in place as a spectator, without
     * dying, so nothing drops. Then the same 5-second window as a natural wipe starts.
     */
    public static void forceWipe(ServerLevel level) {
        MinecraftServer server = level.getServer();
        Identifier slot = level.dimension().identifier();
        if (!isRaid(server, slot)) throw new IllegalStateException("A wipe requires a raid instance");
        PortalData.StoredInstance instance = PortalData.get(server).instances().get(slot.toString());
        RaidData data = RaidData.get(server);
        RaidData.Attempt before = data.get(slot.toString());
        if (before == null) before = RaidData.Attempt.first();
        Map<String, RaidData.Spot> deaths = new HashMap<>(before.deaths());
        Map<String, String> modes = new HashMap<>(before.originalModes());
        for (ServerPlayer player : List.copyOf(level.players())) {
            String id = player.getUUID().toString();
            if (!instance.admittedPlayers().contains(id) || player.isDeadOrDying() || deaths.containsKey(id)) continue;
            deaths.put(id, deathSpot(player, instance));
            modes.putIfAbsent(id, player.gameMode.getGameModeForPlayer().getName());
            player.setGameMode(GameType.SPECTATOR);
        }
        data.put(slot.toString(), new RaidData.Attempt(before.number(), deaths, before.spentRevives(),
                before.portalEntries(), before.pendingRespawn(), modes, before.encounterActive()));
        scheduleWipe(server, instance);
    }

    private static void scheduleWipe(MinecraftServer server, PortalData.StoredInstance instance) {
        java.util.Map<String, Long> pending = PENDING_WIPES.computeIfAbsent(server, ignored -> new HashMap<>());
        if (pending.containsKey(instance.slotDimension().toString())) return;
        pending.put(instance.slotDimension().toString(), wipeResetTick(server.getTickCount()));
        ServerLevel level = level(server, instance.slotDimension());
        if (level != null) clearMarkers(level);
        EncounterBanner.show(onlineParticipants(server, instance), EncounterBanner.Kind.FAILED,
                Integer.toString(WIPE_DELAY_SECONDS));
    }

    private static void tickWipes(MinecraftServer server) {
        if (server.getTickCount() % RESET_PROGRESS_INTERVAL == 0) showResetProgress(server);
        java.util.Map<String, Long> pending = PENDING_WIPES.get(server);
        if (pending == null || pending.isEmpty()) return;
        for (String slot : List.copyOf(pending.keySet())) {
            if (wipeState(pending.get(slot), server.getTickCount()) != WipeState.RESET) continue;
            pending.remove(slot);
            PortalData.StoredInstance instance = PortalData.get(server).instances().get(slot);
            RaidData.Attempt attempt = RaidData.get(server).get(slot);
            if (instance != null && attempt != null) wipe(server, instance, attempt);
        }
    }

    /** A downed raid player: their revive point and when they went down. Lost on restart (rebuilt on join). */
    private record Down(String slot, Vec3 point, long downedTick) { }
    private static final Map<MinecraftServer, Map<UUID, Down>> DOWNS = new java.util.WeakHashMap<>();
    private static final Map<MinecraftServer, Map<UUID, Long>> LAST_REVIVE = new java.util.WeakHashMap<>();
    private static final Map<MinecraftServer, Map<UUID, Vec3>> LAST_SAFE = new java.util.WeakHashMap<>();

    /** revive_point(...): where a player goes down instead of where they fell, per instance slot. */
    private record RevivePoint(String slot, Vec3 point) { }
    private static final Map<MinecraftServer, Map<UUID, RevivePoint>> REVIVE_POINTS = new java.util.WeakHashMap<>();

    /**
     * From now on, until it is cleared or the encounter starts, ends or wipes, this player goes down at
     * {@code point} in this instance (null clears it).
     */
    public static void setRevivePoint(ServerPlayer player, Vec3 point) {
        Map<UUID, RevivePoint> points = REVIVE_POINTS.computeIfAbsent(player.level().getServer(), ignored -> new HashMap<>());
        if (point == null) points.remove(player.getUUID());
        else points.put(player.getUUID(), new RevivePoint(player.level().dimension().identifier().toString(), point));
    }

    private static Vec3 revivePoint(ServerPlayer player) {
        RevivePoint point = REVIVE_POINTS.getOrDefault(player.level().getServer(), Map.of()).get(player.getUUID());
        return point != null && point.slot().equals(player.level().dimension().identifier().toString()) ? point.point() : null;
    }

    private static void clearRevivePoints(MinecraftServer server, Identifier slot) {
        Map<UUID, RevivePoint> points = REVIVE_POINTS.get(server);
        if (points != null) points.values().removeIf(point -> point.slot().equals(slot.toString()));
    }

    private static Map<UUID, Down> downs(MinecraftServer server) {
        return DOWNS.computeIfAbsent(server, ignored -> new HashMap<>());
    }

    /** The checkpoint spawn: the last encounter_end spawn, or the pocket's own spawn. */
    private static Vec3 rallyPoint(MinecraftServer server, PortalData.StoredInstance instance) {
        RaidData.Spot moved = spawnPoint(server, instance);
        if (moved != null) return new Vec3(moved.x(), moved.y(), moved.z());
        PortalTemplateService.TemplateInfo template = PortalTemplateService.template(server, instance.templateId());
        if (template == null) return new Vec3(instance.originX() + 0.5, instance.originY() + 1.0, instance.originZ() + 0.5);
        return new Vec3(instance.originX() + template.spawnX() + 0.5, instance.originY() + template.spawnY(),
                instance.originZ() + template.spawnZ() + 0.5);
    }

    /**
     * Raid deaths do not kill: the player is downed as a spectator at a revive point. Returns true when the
     * death was replaced this way (the death itself is then cancelled).
     */
    private static boolean down(ServerPlayer player, net.minecraft.world.damagesource.DamageSource source) {
        MinecraftServer server = player.level().getServer();
        Identifier slot = player.level().dimension().identifier();
        PortalData.StoredInstance instance = PortalData.get(server).instances().get(slot.toString());
        PortalDefinition portal = portalOf(server, slot);
        if (instance == null || portal == null) return false;
        String playerId = player.getUUID().toString();
        // Private instances only handle their own party; public ones everyone inside.
        if (!instance.admittedPlayers().isEmpty() && !instance.admittedPlayers().contains(playerId)) return false;
        PortalDefinition.InstanceMode instanceMode = portal.instanceMode();
        if (instanceMode == PortalDefinition.InstanceMode.NO_REVIVE) {
            kickOut(player, portal, "You died and were sent out of the instance.");
            return true;
        }
        player.setHealth(player.getMaxHealth());
        if (player.isSpectator()) return true;
        ServerLevel level = player.level();
        boolean fellOut = source.is(net.minecraft.world.damagesource.DamageTypes.FELL_OUT_OF_WORLD)
                || player.getY() < level.getMinY();
        boolean drowned = source.is(net.minecraft.world.damagesource.DamageTypes.DROWN);
        long now = server.getTickCount();
        Long revived = LAST_REVIVE.computeIfAbsent(server, ignored -> new HashMap<>()).get(player.getUUID());
        Vec3 point;
        Vec3 scripted = revivePoint(player);
        if (RaidDowns.useCheckpoint(revived == null ? -1L : now - revived, fellOut || drowned)) point = rallyPoint(server, instance);
        else if (scripted != null) point = scripted;
        else if (fellOut) point = LAST_SAFE.computeIfAbsent(server, ignored -> new HashMap<>())
                .getOrDefault(player.getUUID(), rallyPoint(server, instance));
        else point = player.position();
        player.clearFire();
        player.setAirSupply(player.getMaxAirSupply());
        player.removeAllEffects();
        player.setDeltaMovement(Vec3.ZERO);
        RaidData data = RaidData.get(server);
        RaidData.Attempt before = data.get(slot.toString());
        if (before == null) before = RaidData.Attempt.first();
        Map<String, String> modes = new HashMap<>(before.originalModes());
        modes.putIfAbsent(playerId, player.gameMode.getGameModeForPlayer().getName());
        player.setGameMode(GameType.SPECTATOR);
        player.teleportTo(level, point.x, point.y, point.z, Set.of(), player.getYRot(), player.getXRot(), false);
        player.resetFallDistance();
        downs(server).put(player.getUUID(), new Down(slot.toString(), point, now));
        RaidData.Spot spot = new RaidData.Spot(point.x, point.y, point.z);
        boolean encounter = inEncounter(server, slot);
        Map<String, RaidData.Spot> deaths = new HashMap<>(before.deaths());
        if (encounter) deaths.put(playerId, spot);
        RaidData.Attempt after = new RaidData.Attempt(before.number(), deaths, before.spentRevives(),
                before.portalEntries(), before.pendingRespawn(), modes, before.encounterActive());
        data.put(slot.toString(), after);
        if (encounter && allDown(server, instance, after)) {
            scheduleWipe(server, instance);
        } else {
            spawnMarker(player, spot);
            long delay = RaidDowns.selfReviveDelay(instanceMode.encounters(), encounter,
                    instanceMode == PortalDefinition.InstanceMode.RAID, strictEncounters(server, slot));
            if (instanceMode == PortalDefinition.InstanceMode.PLAYER_REVIVE)
                player.sendSystemMessage(Component.translatableWithFallback("message.crazy-world-progression.raid.down_player",
                        "You are down. Another player can revive you at your marker within 60 seconds."));
            else if (delay < 0) player.sendSystemMessage(Component.translatableWithFallback(
                    "message.crazy-world-progression.raid.down_encounter", "You are down. A teammate can revive you at your marker."));
            else player.sendSystemMessage(Component.translatableWithFallback("message.crazy-world-progression.raid.down_delay",
                    "You are down. Fly into your revive point after %s seconds, or let a teammate revive you.", delay / 20L));
        }
        return true;
    }

    /** Someone reviving a downed player: who, at which marker, since when. */
    private record Channel(UUID target, Entity marker, long started) { }
    private static final Map<MinecraftServer, Map<UUID, Channel>> CHANNELS = new java.util.WeakHashMap<>();

    /** Reviving takes 2 seconds of staying within 5 blocks of the marker. */
    private static void startRevive(ServerPlayer reviver, UUID target, Entity marker) {
        MinecraftServer server = reviver.level().getServer();
        Map<UUID, Channel> channels = CHANNELS.computeIfAbsent(server, ignored -> new HashMap<>());
        Channel current = channels.get(reviver.getUUID());
        if (current != null && current.target().equals(target)) return;
        if (reviver.isSpectator()) {
            reviver.sendOverlayMessage(Component.literal("Only a living teammate can revive"));
            return;
        }
        channels.put(reviver.getUUID(), new Channel(target, marker, server.getTickCount()));
        ServerPlayer downed = server.getPlayerList().getPlayer(target);
        if (downed != null) downed.sendOverlayMessage(Component.literal(reviver.getGameProfile().name() + " is reviving you…"));
    }

    private static void tickRevives(MinecraftServer server, long now) {
        Map<UUID, Channel> channels = CHANNELS.get(server);
        if (channels == null || channels.isEmpty()) return;
        for (var entry : List.copyOf(channels.entrySet())) {
            ServerPlayer reviver = server.getPlayerList().getPlayer(entry.getKey());
            Channel channel = entry.getValue();
            if (reviver == null || reviver.isSpectator() || reviver.isDeadOrDying() || channel.marker().isRemoved()
                    || reviver.level() != channel.marker().level() || reviver.distanceToSqr(channel.marker()) > 25.0) {
                channels.remove(entry.getKey());
                if (reviver != null) reviver.sendOverlayMessage(Component.literal("Revive cancelled"));
                continue;
            }
            long elapsed = now - channel.started();
            if (elapsed < RaidDowns.REVIVE_DURATION_TICKS) {
                reviver.sendOverlayMessage(Component.literal(String.format(java.util.Locale.ROOT, "Reviving… %.1f s",
                        (RaidDowns.REVIVE_DURATION_TICKS - elapsed) / 20.0)));
                continue;
            }
            channels.remove(entry.getKey());
            try { revive(reviver, channel.target(), channel.marker()); }
            catch (RuntimeException exception) { reviver.sendOverlayMessage(Component.literal(exception.getMessage())); }
        }
    }

    /**
     * No Revive deaths, and Player Revive downs nobody revived in time: the player leaves the instance with full
     * health. Without keep-inventory their items stay where they died.
     */
    private static void kickOut(ServerPlayer player, PortalDefinition portal, String message) {
        MinecraftServer server = player.level().getServer();
        Identifier slot = player.level().dimension().identifier();
        String mode = null;
        RaidData data = RaidData.get(server);
        RaidData.Attempt before = data.get(slot.toString());
        if (before != null) {
            Map<String, String> modes = new HashMap<>(before.originalModes());
            mode = modes.remove(player.getUUID().toString());
            Map<String, RaidData.Spot> deaths = new HashMap<>(before.deaths());
            deaths.remove(player.getUUID().toString());
            data.put(slot.toString(), new RaidData.Attempt(before.number(), deaths, before.spentRevives(),
                    before.portalEntries(), before.pendingRespawn(), modes, before.encounterActive()));
        }
        downs(server).remove(player.getUUID());
        removeMarker(player.level(), player.getUUID());
        if (player.isSpectator()) restoreMode(player, mode);
        player.setHealth(player.getMaxHealth());
        player.clearFire();
        player.removeAllEffects();
        player.setAirSupply(player.getMaxAirSupply());
        player.resetFallDistance();
        if (!portal.keepInventory()) {
            // Divine Protection: protected items stay with the player (one charge each).
            var kept = ekuzo.crazyworldprogression.divine.DivineProtection.preserve(player);
            player.getInventory().dropAll();
            ekuzo.crazyworldprogression.divine.DivineProtection.restore(player, kept);
        }
        PortalService.sendOut(player);
        player.sendSystemMessage(Component.literal(message));
    }

    private static void reviveSelf(ServerPlayer player, Down down) {
        MinecraftServer server = player.level().getServer();
        RaidData data = RaidData.get(server);
        RaidData.Attempt before = data.get(down.slot());
        String mode = null;
        if (before != null) {
            Map<String, String> modes = new HashMap<>(before.originalModes());
            mode = modes.remove(player.getUUID().toString());
            Map<String, RaidData.Spot> deaths = new HashMap<>(before.deaths());
            deaths.remove(player.getUUID().toString());
            data.put(down.slot(), new RaidData.Attempt(before.number(), deaths, before.spentRevives(),
                    before.portalEntries(), before.pendingRespawn(), modes, before.encounterActive()));
        }
        finishRevive(player, down.point(), mode);
        ekuzo.crazyworldprogression.respawn.RespawnFeedback.returned(player);
        player.sendOverlayMessage(Component.translatableWithFallback("message.crazy-world-progression.raid.revived",
                "You got back up."));
    }

    /** Shared end of every revive: back in the old game mode at the point, remembered for the quick-death rule. */
    private static void finishRevive(ServerPlayer player, Vec3 point, String mode) {
        MinecraftServer server = player.level().getServer();
        player.teleportTo(player.level(), point.x, point.y, point.z, Set.of(), player.getYRot(), player.getXRot(), false);
        restoreMode(player, mode);
        player.setHealth(player.getMaxHealth());
        player.resetFallDistance();
        removeMarker(player.level(), player.getUUID());
        downs(server).remove(player.getUUID());
        LAST_REVIVE.computeIfAbsent(server, ignored -> new HashMap<>()).put(player.getUUID(), (long) server.getTickCount());
    }

    /** Leash, self-revive hints and checks, and last safe ground positions for void deaths. */
    private static void tickDowns(MinecraftServer server) {
        long now = server.getTickCount();
        Map<UUID, Down> downs = downs(server);
        Set<UUID> leashed = new java.util.HashSet<>();
        tickRevives(server, now);
        for (PortalData.StoredInstance instance : PortalData.get(server).instances().values()) {
            PortalDefinition portal = portalOf(server, instance.slotDimension());
            if (portal == null || portal.instanceMode() == PortalDefinition.InstanceMode.NO_REVIVE) continue;
            PortalDefinition.InstanceMode instanceMode = portal.instanceMode();
            ServerLevel level = level(server, instance.slotDimension());
            if (level == null) continue;
            boolean encounter = inEncounter(server, instance.slotDimension());
            RaidData.Attempt attempt = RaidData.get(server).get(instance.slotDimension().toString());
            for (ServerPlayer player : List.copyOf(level.players())) {
                if (!player.isSpectator()) {
                    if (player.onGround() && !player.isInWater() && !player.isInLava())
                        LAST_SAFE.computeIfAbsent(server, ignored -> new HashMap<>()).put(player.getUUID(), player.position());
                    continue;
                }
                Down down = downs.get(player.getUUID());
                if (down == null && attempt != null && attempt.deaths().containsKey(player.getUUID().toString())) {
                    RaidData.Spot spot = attempt.deaths().get(player.getUUID().toString());
                    down = new Down(instance.slotDimension().toString(), new Vec3(spot.x(), spot.y(), spot.z()), now);
                    downs.put(player.getUUID(), down);
                }
                if (down == null) continue;
                if (player.getCamera() != player) player.setCamera(player);
                leashed.add(player.getUUID());
                syncLeash(player, down.point(), now);
                Vec3 clamped = RaidDowns.leash(down.point(), player.position(),
                        RaidDowns.LEASH_RADIUS + RaidDowns.LEASH_SAFETY);
                if (clamped != player.position()) {
                    player.setDeltaMovement(Vec3.ZERO);
                    player.teleportTo(level, clamped.x, clamped.y, clamped.z, Set.of(), player.getYRot(), player.getXRot(), false);
                }
                long ticksDown = now - down.downedTick();
                if (instanceMode == PortalDefinition.InstanceMode.PLAYER_REVIVE) {
                    long left = RaidDowns.PLAYER_REVIVE_WINDOW_TICKS - ticksDown;
                    if (left <= 0) kickOut(player, portal, "Nobody revived you in time; you were sent out of the instance.");
                    else if (now % 10L == 0L) player.sendOverlayMessage(Component.translatableWithFallback(
                            "message.crazy-world-progression.raid.revive_wait", "Waiting for a revive… %s s", (left + 19L) / 20L));
                    continue;
                }
                long delay = RaidDowns.selfReviveDelay(instanceMode.encounters(), encounter,
                        instanceMode == PortalDefinition.InstanceMode.RAID, strictEncounters(server, instance.slotDimension()));
                if (delay < 0) continue;
                double distance = player.position().distanceTo(down.point());
                if (RaidDowns.canSelfRevive(ticksDown, distance, delay)) {
                    reviveSelf(player, down);
                } else if (now % 10L == 0L) {
                    long seconds = (delay - ticksDown + 19L) / 20L;
                    player.sendOverlayMessage(seconds > 0
                            ? Component.translatableWithFallback("message.crazy-world-progression.raid.revive_in",
                                    "You can revive in %s s", seconds)
                            : Component.translatableWithFallback("message.crazy-world-progression.raid.revive_now",
                                    "Fly into your revive point to revive"));
                }
            }
        }
        downs.values().removeIf(down -> !PortalData.get(server).instances().containsKey(down.slot()));
        // Players no longer downed (revived, sent out, left) get their normal spectator or survival movement back.
        Map<UUID, Vec3> sent = SENT_LEASH.computeIfAbsent(server, ignored -> new HashMap<>());
        sent.keySet().removeIf(id -> {
            if (leashed.contains(id)) return false;
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null) ekuzo.crazyworldprogression.CwpPayloads.send(player, RaidLeashPayload.NONE);
            return true;
        });
    }

    /** Revive points last sent to each downed player's client. */
    private static final Map<MinecraftServer, Map<UUID, Vec3>> SENT_LEASH = new java.util.WeakHashMap<>();

    /** Sends the revive point and leash radius when it changed, and every 5 seconds (rejoins, missed packets). */
    private static void syncLeash(ServerPlayer player, Vec3 point, long now) {
        Map<UUID, Vec3> sent = SENT_LEASH.computeIfAbsent(player.level().getServer(), ignored -> new HashMap<>());
        if (point.equals(sent.get(player.getUUID())) && now % 100L != 0L) return;
        sent.put(player.getUUID(), point);
        ekuzo.crazyworldprogression.CwpPayloads.send(player,
                new RaidLeashPayload(true, point.x, point.y, point.z, RaidDowns.LEASH_RADIUS));
    }

    /** Clears down records of one instance after a wipe or a completed encounter restored everyone. */
    private static void clearDowns(MinecraftServer server, Identifier slot) {
        downs(server).values().removeIf(down -> down.slot().equals(slot.toString()));
        clearRevivePoints(server, slot);
    }

    public static void initialize() {
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.clientboundPlay()
                .register(RaidLeashPayload.TYPE, RaidLeashPayload.CODEC);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(RaidService::tickWipes);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(RaidService::tickDowns);
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) ->
                !(entity instanceof ServerPlayer player) || !down(player, source));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(PENDING_WIPES::remove);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) onDeath(player);
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> onRespawn(newPlayer));
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (!(player instanceof ServerPlayer reviver) || !(world instanceof ServerLevel)
                    || !(entity instanceof ArmorStand)) return InteractionResult.PASS;
            if (RaidSnapshots.isOrb(entity)) {
                RaidSnapshots.claim(reviver, entity);
                return InteractionResult.SUCCESS;
            }
            String tag = entity.entityTags().stream().filter(value -> value.startsWith(MARKER)).findFirst().orElse(null);
            if (tag == null) return InteractionResult.PASS;
            startRevive(reviver, UUID.fromString(tag.substring(MARKER.length())), entity);
            return InteractionResult.SUCCESS;
        });
    }

    /** Spawn moved by encounter_end(spawn=...) or finish_instance(spawn=...), or null for the template spawn. */
    static RaidData.Spot spawnPoint(MinecraftServer server, PortalData.StoredInstance instance) {
        return RaidData.get(server).spawn(instance.slotDimension().toString());
    }

    /**
     * Makes this position the instance's rally, respawn and rejoin point. With movePlayers (resuming from a
     * checkpoint) everyone in the instance is moved there now.
     */
    public static void moveSpawn(ServerLevel level, double x, double y, double z, boolean movePlayers) {
        MinecraftServer server = level.getServer();
        if (!PortalData.get(server).instances().containsKey(level.dimension().identifier().toString())) return;
        RaidData.get(server).spawn(level.dimension().identifier().toString(), new RaidData.Spot(x, y, z));
        if (!movePlayers) return;
        for (ServerPlayer player : List.copyOf(level.players())) {
            player.teleportTo(level, x, y, z, Set.of(), player.getYRot(), player.getXRot(), false);
            player.resetFallDistance();
        }
    }

    static void prepare(MinecraftServer server, PortalData.StoredInstance instance) {
        RaidData.get(server).spawn(instance.slotDimension().toString(), null);
        RaidData.get(server).put(instance.slotDimension().toString(), RaidData.Attempt.first()
                .withActive(!hasScriptedStart(server, instance.templateId())));
    }

    private static boolean hasScriptedStart(MinecraftServer server, Identifier templateId) {
        return PocketEditorService.scripts(server, templateId).stream()
                .map(id -> ekuzo.crazyworldprogression.mobforge.MobForge.SCRIPTS.get(id).orElse(null))
                .filter(java.util.Objects::nonNull)
                .anyMatch(script -> script.steps().stream().anyMatch(
                        step -> step instanceof ekuzo.crazyworldprogression.mobforge.script.MobScript.EncounterStartStep));
    }

    public static void start(ServerLevel level) {
        MinecraftServer server = level.getServer();
        Identifier slot = level.dimension().identifier();
        if (!isRaid(server, slot)) throw new IllegalStateException("Encounter start requires a raid instance");
        RaidData data = RaidData.get(server);
        RaidData.Attempt before = data.get(slot.toString());
        if (before == null) before = RaidData.Attempt.first();
        if (!before.deaths().isEmpty()) throw new IllegalStateException("Cannot start an encounter while players are down");
        clearRevivePoints(server, slot);
        Map<String, RaidData.Spot> stillDown = new HashMap<>();
        for (Map.Entry<UUID, Down> entry : downs(server).entrySet())
            if (entry.getValue().slot().equals(slot.toString())) stillDown.put(entry.getKey().toString(),
                    new RaidData.Spot(entry.getValue().point().x, entry.getValue().point().y, entry.getValue().point().z));
        data.put(slot.toString(), new RaidData.Attempt(before.number(), stillDown, List.of(),
                Map.of(), before.pendingRespawn(), before.originalModes(), true));
        PortalData.StoredInstance started = PortalData.get(server).instances().get(slot.toString());
        List<String> present = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            String id = player.getUUID().toString();
            if (started != null && started.admittedPlayers().contains(id)) present.add(id);
        }
        data.encounterPlayers(slot.toString(), present);
        PortalDefinition bannerPortal = portalOf(server, slot);
        EncounterBanner.show(level.players(), bannerPortal != null && bannerPortal.raidMode() ? EncounterBanner.Kind.STARTED
                : EncounterBanner.Kind.STARTED_UNLIMITED, "");
    }

    public static boolean inEncounterPublic(MinecraftServer server, PortalData.StoredInstance instance) {
        return inEncounter(server, instance.slotDimension());
    }

    /** True while an encounter runs in this instance dimension. */
    public static boolean inEncounterAt(MinecraftServer server, Identifier dimension) {
        return inEncounter(server, dimension);
    }

    private static boolean inEncounter(MinecraftServer server, Identifier dimension) {
        if (!isRaid(server, dimension)) return false;
        RaidData.Attempt attempt = RaidData.get(server).get(dimension.toString());
        return attempt != null && attempt.encounterActive();
    }

    static void remove(MinecraftServer server, Identifier slot) {
        RaidSnapshots.instanceEnded(server, slot.toString());
        clearRevivePoints(server, slot);
        java.util.Map<String, Long> pendingWipes = PENDING_WIPES.get(server);
        if (pendingWipes != null) pendingWipes.remove(slot.toString());
        ServerLevel instanceLevel = level(server, slot);
        if (instanceLevel != null && isRaid(server, slot)) clearEffects(instanceLevel);
        RaidData.Attempt attempt = RaidData.get(server).get(slot.toString());
        if (attempt != null) {
            for (String id : attempt.deaths().keySet()) {
                ServerPlayer player = server.getPlayerList().getPlayer(UUID.fromString(id));
                if (player != null && !player.isDeadOrDying()) restoreMode(player, attempt.originalModes().get(id));
            }
        }
        RaidData.get(server).remove(slot.toString());
    }

    public static boolean isRaidInstance(MinecraftServer server, PortalData.StoredInstance instance) {
        return isRaid(server, instance.slotDimension());
    }

    /** Raids and dungeons share encounters, downs, wipes and checkpoints. */
    static boolean isRaid(MinecraftServer server, Identifier dimension) {
        return isRaidPortal(portalOf(server, dimension));
    }

    public static boolean isRaidPortal(PortalDefinition portal) {
        return portal != null && portal.instanceMode().encounters();
    }

    private static PortalDefinition portalOf(MinecraftServer server, Identifier dimension) {
        PortalData.StoredInstance instance = PortalData.get(server).instances().get(dimension.toString());
        return instance == null ? null : PortalService.portal(server, instance.portalId());
    }

    /**
     * Strict encounters (raids, and dungeons without keep-inventory): one teammate revive each and no
     * self-revive. Dungeons that keep inventory have unlimited revives during encounters.
     */
    static boolean strictEncounters(MinecraftServer server, Identifier dimension) {
        PortalDefinition portal = portalOf(server, dimension);
        return strictEncounters(portal != null && portal.raidMode(), portal == null || portal.keepInventory());
    }

    static boolean strictEncounters(boolean raidMode, boolean keepInventory) {
        return raidMode || !keepInventory;
    }

    static boolean canUse(ServerPlayer player, PortalDefinition portal) {
        MinecraftServer server = player.level().getServer();
        if (!inEncounter(server, player.level().dimension().identifier())) return true;
        RaidData.Attempt attempt = RaidData.get(server).get(player.level().dimension().identifier().toString());
        if (attempt == null) return true;
        if (attempt.deaths().containsKey(player.getUUID().toString())
                || attempt.pendingRespawn().contains(player.getUUID().toString())) return false;
        if (portal.isExit()) return true;
        return portal.entryPolicy() != PortalDefinition.EntryPolicy.ONCE_PER_ATTEMPT
                || !attempt.portalEntries().getOrDefault(portal.id().toString(), List.of())
                        .contains(player.getUUID().toString());
    }

    /** True while this player is recorded as down or waiting to respawn in the active encounter here. */
    static boolean isDown(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        if (!inEncounter(server, player.level().dimension().identifier())) return false;
        RaidData.Attempt attempt = RaidData.get(server).get(player.level().dimension().identifier().toString());
        return attempt != null && (attempt.deaths().containsKey(player.getUUID().toString())
                || attempt.pendingRespawn().contains(player.getUUID().toString()));
    }

    static void portalUsed(ServerPlayer player, ServerLevel source, Identifier portalId,
                           PortalDefinition.EntryPolicy policy) {
        if (policy != PortalDefinition.EntryPolicy.ONCE_PER_ATTEMPT || !inEncounter(source.getServer(), source.dimension().identifier())) return;
        RaidData data = RaidData.get(source.getServer());
        RaidData.Attempt before = data.get(source.dimension().identifier().toString());
        if (before == null) return;
        Map<String, List<String>> entries = new HashMap<>(before.portalEntries());
        List<String> players = new ArrayList<>(entries.getOrDefault(portalId.toString(), List.of()));
        if (!players.contains(player.getUUID().toString())) players.add(player.getUUID().toString());
        entries.put(portalId.toString(), players);
        data.put(source.dimension().identifier().toString(), new RaidData.Attempt(before.number(), before.deaths(),
                before.spentRevives(), entries, before.pendingRespawn(), before.originalModes(), before.encounterActive()));
    }

    /**
     * Vanilla removes a dead player's body from the world about a second after death, so an instance looks
     * empty while its only player is on the death screen. Keep it while any admitted, online player is dead
     * or is recorded as down / waiting to respawn here, whether or not the encounter is active.
     */
    public static boolean retainEmpty(MinecraftServer server, PortalData.StoredInstance instance) {
        if (!isRaid(server, instance.slotDimension())) return false;
        RaidData.Attempt attempt = RaidData.get(server).get(instance.slotDimension().toString());
        java.util.Set<String> dead = new java.util.HashSet<>();
        java.util.Set<String> online = new java.util.HashSet<>();
        for (String id : instance.admittedPlayers()) {
            ServerPlayer player;
            try { player = server.getPlayerList().getPlayer(UUID.fromString(id)); }
            catch (IllegalArgumentException ignored) { continue; }
            if (player == null) continue;
            online.add(id);
            if (player.isDeadOrDying()) dead.add(id);
        }
        return keepWhileRespawning(online, dead, attempt == null ? java.util.Set.of() : attempt.deaths().keySet(),
                attempt == null ? List.of() : attempt.pendingRespawn());
    }

    static boolean keepWhileRespawning(java.util.Set<String> online, java.util.Set<String> dead,
                                       java.util.Set<String> down, List<String> pendingRespawn) {
        for (String id : online)
            if (dead.contains(id) || down.contains(id) || pendingRespawn.contains(id)) return true;
        return false;
    }

    private static List<ServerPlayer> onlineParticipants(MinecraftServer server, PortalData.StoredInstance instance) {
        List<ServerPlayer> players = new ArrayList<>();
        for (String id : instance.admittedPlayers()) {
            try {
                ServerPlayer player = server.getPlayerList().getPlayer(UUID.fromString(id));
                if (player != null) players.add(player);
            } catch (IllegalArgumentException ignored) { }
        }
        return players;
    }

    static void onJoin(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        Identifier slot = player.level().dimension().identifier();
        if (!isRaid(server, slot)) return;
        RaidData.Attempt attempt = RaidData.get(server).get(slot.toString());
        String id = player.getUUID().toString();
        if (attempt != null && attempt.deaths().containsKey(id)) {
            RaidData.Spot spot = attempt.deaths().get(id);
            player.setGameMode(GameType.SPECTATOR);
            player.teleportTo(player.level(), spot.x(), spot.y(), spot.z(), Set.of(), player.getYRot(), player.getXRot(), false);
            downs(server).put(player.getUUID(), new Down(slot.toString(), new Vec3(spot.x(), spot.y(), spot.z()),
                    server.getTickCount()));
        } else if (player.isSpectator() && attempt != null && attempt.originalModes().containsKey(id)
                && !downs(server).containsKey(player.getUUID())) {
            Map<String, String> modes = new HashMap<>(attempt.originalModes());
            restoreMode(player, modes.remove(id));
            RaidData.get(server).put(slot.toString(), new RaidData.Attempt(attempt.number(), attempt.deaths(),
                    attempt.spentRevives(), attempt.portalEntries(), attempt.pendingRespawn(), modes, attempt.encounterActive()));
            rally(player);
        }
    }

    private static void onDeath(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        Identifier slot = player.level().dimension().identifier();
        if (!isRaid(server, slot)) return;
        PortalData.StoredInstance instance = PortalData.get(server).instances().get(slot.toString());
        if (instance == null || !instance.admittedPlayers().contains(player.getUUID().toString())) return;
        RaidData data = RaidData.get(server);
        RaidData.Attempt before = data.get(slot.toString());
        if (before == null) before = RaidData.Attempt.first();
        String playerId = player.getUUID().toString();
        if (!inEncounter(server, slot)) {
            // Before the encounter starts, any death (void, fall, /kill) just respawns at the raid's rally point.
            List<String> pending = new ArrayList<>(before.pendingRespawn());
            if (!pending.contains(playerId)) pending.add(playerId);
            Map<String, String> modes = new HashMap<>(before.originalModes());
            modes.putIfAbsent(playerId, player.gameMode.getGameModeForPlayer().getName());
            data.put(slot.toString(), new RaidData.Attempt(before.number(), before.deaths(), before.spentRevives(),
                    before.portalEntries(), pending, modes, before.encounterActive()));
            return;
        }
        Map<String, RaidData.Spot> deaths = new HashMap<>(before.deaths());
        deaths.put(playerId, deathSpot(player, instance));
        Map<String, String> modes = new HashMap<>(before.originalModes());
        modes.putIfAbsent(player.getUUID().toString(), player.gameMode.getGameModeForPlayer().getName());
        RaidData.Attempt after = new RaidData.Attempt(before.number(), deaths, before.spentRevives(),
                before.portalEntries(), before.pendingRespawn(), modes, before.encounterActive());
        data.put(slot.toString(), after);
        if (allDown(server, instance, after)) scheduleWipe(server, instance);
        else spawnMarker(player, after.deaths().get(player.getUUID().toString()));
    }

    /** Where the revive marker goes: the death position, or the rally point when the player fell out of the world. */
    static RaidData.Spot deathSpot(ServerPlayer player, PortalData.StoredInstance instance) {
        Vec3 scripted = revivePoint(player);
        if (scripted != null) return new RaidData.Spot(scripted.x, scripted.y, scripted.z);
        if (player.getY() >= player.level().getMinY()) return new RaidData.Spot(player.getX(), player.getY(), player.getZ());
        RaidData.Spot moved = spawnPoint(player.level().getServer(), instance);
        if (moved != null) return moved;
        PortalTemplateService.TemplateInfo template = PortalTemplateService.template(player.level().getServer(),
                instance.templateId());
        if (template == null) return new RaidData.Spot(instance.originX() + 0.5, instance.originY() + 1.0,
                instance.originZ() + 0.5);
        return new RaidData.Spot(instance.originX() + template.spawnX() + 0.5, instance.originY() + template.spawnY(),
                instance.originZ() + template.spawnZ() + 0.5);
    }

    private static boolean allDown(MinecraftServer server, PortalData.StoredInstance instance, RaidData.Attempt attempt) {
        boolean participant = false;
        for (String id : instance.admittedPlayers()) {
            ServerPlayer player;
            try { player = server.getPlayerList().getPlayer(UUID.fromString(id)); }
            catch (IllegalArgumentException ignored) { continue; }
            if (player == null) continue;
            if (!player.level().dimension().identifier().equals(instance.slotDimension())
                    && !attempt.deaths().containsKey(id)) continue;
            participant = true;
            if (!attempt.deaths().containsKey(id)) return false;
        }
        return participant;
    }

    private static void onRespawn(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        String id = player.getUUID().toString();
        for (PortalData.StoredInstance instance : PortalData.get(server).instances().values()) {
            if (!isRaid(server, instance.slotDimension())) continue;
            RaidData data = RaidData.get(server);
            RaidData.Attempt attempt = data.get(instance.slotDimension().toString());
            if (attempt == null) continue;
            if (attempt.deaths().containsKey(id)) {
                player.setGameMode(GameType.SPECTATOR);
                rally(player, instance);
                player.sendSystemMessage(Component.literal("Your team can revive you at your death marker."));
                return;
            }
            if (attempt.pendingRespawn().contains(id)) {
                restoreMode(player, attempt.originalModes().get(id));
                rally(player, instance);
                List<String> pending = new ArrayList<>(attempt.pendingRespawn()); pending.remove(id);
                Map<String, String> modes = new HashMap<>(attempt.originalModes()); modes.remove(id);
                data.put(instance.slotDimension().toString(), new RaidData.Attempt(attempt.number(),
                        attempt.deaths(), attempt.spentRevives(), attempt.portalEntries(), pending, modes,
                        attempt.encounterActive()));
                return;
            }
        }
    }

    private static void revive(ServerPlayer reviver, UUID targetId, Entity marker) {
        MinecraftServer server = reviver.level().getServer();
        Identifier slot = reviver.level().dimension().identifier();
        PortalDefinition portal = portalOf(server, slot);
        if (portal == null || portal.instanceMode() == PortalDefinition.InstanceMode.NO_REVIVE)
            throw new IllegalStateException("Nobody can be revived here");
        RaidData data = RaidData.get(server);
        RaidData.Attempt before = data.get(slot.toString());
        if (before == null) before = RaidData.Attempt.first();
        String reviverId = reviver.getUUID().toString(), targetKey = targetId.toString();
        if (before.deaths().containsKey(reviverId) || reviver.isSpectator())
            throw new IllegalStateException("Only a living teammate can revive");
        // Only raids limit revives: one per player per attempt, during encounters.
        boolean strict = inEncounter(server, slot) && portal.instanceMode() == PortalDefinition.InstanceMode.RAID;
        if (strict && before.spentRevives().contains(reviverId)) throw new IllegalStateException("Your revive is already spent this attempt");
        Down down = downs(server).get(targetId);
        RaidData.Spot spot = down != null ? new RaidData.Spot(down.point().x, down.point().y, down.point().z)
                : before.deaths().get(targetKey);
        if (spot == null) throw new IllegalStateException("That teammate is no longer down");
        ServerPlayer target = server.getPlayerList().getPlayer(targetId);
        if (target == null || target.isDeadOrDying() || !target.isSpectator()
                || !target.level().dimension().identifier().equals(slot)) {
            throw new IllegalStateException("Wait for that teammate to respawn at the rally point");
        }
        if (reviver.distanceToSqr(marker) > 25.0) throw new IllegalStateException("Move closer to the revive marker");
        List<String> spent = new ArrayList<>(before.spentRevives()); if (strict) spent.add(reviverId);
        Map<String, RaidData.Spot> deaths = new HashMap<>(before.deaths()); deaths.remove(targetKey);
        Map<String, String> modes = new HashMap<>(before.originalModes()); String mode = modes.remove(targetKey);
        if (!target.teleportTo((ServerLevel) reviver.level(), spot.x(), spot.y(), spot.z(), Set.of(),
                target.getYRot(), target.getXRot(), false)) {
            throw new IllegalStateException("Revive teleport was rejected");
        }
        data.put(slot.toString(), new RaidData.Attempt(before.number(), deaths, spent,
                before.portalEntries(), before.pendingRespawn(), modes, before.encounterActive()));
        marker.discard();
        finishRevive(target, new Vec3(spot.x(), spot.y(), spot.z()), mode);
        reviver.sendSystemMessage(Component.literal("Revived " + target.getGameProfile().name()
                + (strict ? ". Your revive is spent." : ".")));
        target.sendSystemMessage(Component.literal("You were revived by " + reviver.getGameProfile().name()));
    }

    private static void wipe(MinecraftServer server, PortalData.StoredInstance instance, RaidData.Attempt before) {
        ServerLevel level = level(server, instance.slotDimension());
        if (level == null) return;
        RESETTING.computeIfAbsent(server, ignored -> new java.util.HashSet<>()).add(instance.slotDimension().toString());
        EncounterBanner.show(onlineParticipants(server, instance), EncounterBanner.Kind.RESETTING, "0");
        clearDowns(server, instance.slotDimension());
        clearEffects(level);
        clearMarkers(level);
        resetEncounter(server, instance, () -> finishWipe(server, instance, before, level));
    }

    private static void finishWipe(MinecraftServer server, PortalData.StoredInstance instance,
                                   RaidData.Attempt before, ServerLevel level) {
        java.util.Set<String> resetting = RESETTING.get(server);
        if (resetting != null) resetting.remove(instance.slotDimension().toString());
        clearDowns(server, instance.slotDimension());
        PortalDefinition portal = PortalService.portal(server, instance.portalId());
        if (portal != null && !portal.keepInventory()) {
            java.util.Set<String> wiped = new java.util.LinkedHashSet<>(RaidData.get(server)
                    .encounterPlayers(instance.slotDimension().toString()));
            wiped.addAll(before.deaths().keySet());
            Vec3 rally = rallyPoint(server, instance);
            for (String id : wiped) {
                RaidData.Spot marker = before.deaths().getOrDefault(id, new RaidData.Spot(rally.x, rally.y, rally.z));
                ServerPlayer player;
                try { player = server.getPlayerList().getPlayer(UUID.fromString(id)); }
                catch (IllegalArgumentException ignored) { continue; }
                if (player != null && player.level() == level) RaidSnapshots.wipe(player, level, marker);
                // Logged out during the encounter: the orb is made from their logout inventory now.
                else if (player == null) RaidSnapshots.wipeOffline(server, id, instance, level, marker);
            }
        }
        List<String> pending = new ArrayList<>();
        for (String id : before.deaths().keySet()) {
            ServerPlayer player = server.getPlayerList().getPlayer(UUID.fromString(id));
            if (player != null && player.isDeadOrDying()) pending.add(id);
        }
        Map<String, String> pendingModes = new HashMap<>(before.originalModes());
        pendingModes.keySet().retainAll(pending);
        RaidData.get(server).put(instance.slotDimension().toString(), new RaidData.Attempt(before.number() + 1,
                Map.of(), List.of(), Map.of(), pending, pendingModes,
                !hasScriptedStart(server, instance.templateId())));
        for (ServerPlayer player : List.copyOf(level.players())) {
            if (player.isDeadOrDying()) continue;
            if (before.originalModes().containsKey(player.getUUID().toString()))
                restoreMode(player, before.originalModes().get(player.getUUID().toString()));
            rally(player, instance);
        }
        // Dead players get the banner too; it is still showing when they respawn quickly.
        EncounterBanner.show(onlineParticipants(server, instance), EncounterBanner.Kind.WIPED,
                Integer.toString(before.number() + 1));
    }

    /**
     * Keeps the "Resetting" banner up with the rebuild's progress (0 while the old build is still being cleared).
     * An instance that was closed during its reset is dropped.
     */
    private static void showResetProgress(MinecraftServer server) {
        java.util.Set<String> resetting = RESETTING.get(server);
        if (resetting == null || resetting.isEmpty()) return;
        for (String slot : List.copyOf(resetting)) {
            PortalData.StoredInstance instance = PortalData.get(server).instances().get(slot);
            if (instance == null) {
                resetting.remove(slot);
                continue;
            }
            int percent = InstanceBuilds.building(server, slot) ? InstanceBuilds.percent(server, slot) : 0;
            EncounterBanner.show(onlineParticipants(server, instance), EncounterBanner.Kind.RESETTING,
                    Integer.toString(Math.min(99, percent)));
        }
    }

    /** Scripted encounter completion releases entry locks and revive charges without destroying the instance. */
    public static void complete(ServerLevel level) {
        MinecraftServer server = level.getServer();
        Identifier slot = level.dimension().identifier();
        if (!isRaid(server, slot)) throw new IllegalStateException("Raid completion requires a raid instance");
        clearRevivePoints(server, slot);
        RaidData data = RaidData.get(server);
        RaidData.Attempt before = data.get(slot.toString());
        if (before == null) return;
        java.util.Map<String, Long> pendingWipes = PENDING_WIPES.get(server);
        boolean clutch = pendingWipes != null && pendingWipes.remove(slot.toString()) != null;
        clearDowns(server, slot);
        clearEffects(level);
        ekuzo.crazyworldprogression.mobforge.MobForge.SCRIPT_EXECUTOR.clearPocketState(
                PortalService.instanceId(PortalData.get(server).instances().get(slot.toString())));
        clearMarkers(level);
        List<String> pending = new ArrayList<>();
        for (String id : before.deaths().keySet()) {
            ServerPlayer player = server.getPlayerList().getPlayer(UUID.fromString(id));
            if (player != null && player.isDeadOrDying()) pending.add(id);
        }
        Map<String, String> pendingModes = new HashMap<>(before.originalModes());
        pendingModes.keySet().retainAll(pending);
        data.put(slot.toString(), new RaidData.Attempt(before.number() + 1, Map.of(), List.of(), Map.of(),
                pending, pendingModes, false));
        for (ServerPlayer player : List.copyOf(level.players())) {
            if (player.isDeadOrDying()) continue;
            if (before.originalModes().containsKey(player.getUUID().toString()))
                restoreMode(player, before.originalModes().get(player.getUUID().toString()));
            // After a clutch clear everyone goes to the (new) spawn; otherwise only downed players do.
            if (clutch || before.deaths().containsKey(player.getUUID().toString()))
                rally(player, PortalData.get(server).instances().get(slot.toString()));
        }
        PortalData.StoredInstance current = PortalData.get(server).instances().get(slot.toString());
        EncounterBanner.show(current == null ? level.players() : onlineParticipants(server, current),
                clutch ? EncounterBanner.Kind.CLUTCH : EncounterBanner.Kind.COMPLETE, "");
    }

    private static void resetEncounter(MinecraftServer server, PortalData.StoredInstance instance,
                                       Runnable afterReset) {
        UUID instanceId = PortalService.instanceId(instance);
        MobForgeApi.cancelPocketRuns(instanceId);
        ServerLevel level = level(server, instance.slotDimension());
        if (level == null) return;
        net.minecraft.core.BlockPos instanceOrigin = new net.minecraft.core.BlockPos(instance.originX(), instance.originY(), instance.originZ());
        // Buildings inside the area the restore puts back go with it; only those reaching outside are cleared first.
        net.minecraft.core.BlockPos[] restored = PortalTemplateService.restoredArea(server, instance.templateId(), instanceOrigin);
        if (restored != null) BuildingService.forgetPlacementsInside(level, restored[0], restored[1]);
        BuildingService.clearInstanceThen(level, () -> {
            if (PortalService.cleanupPending(server, instance.slotDimension())
                    || !PortalData.get(server).instances().containsKey(instance.slotDimension().toString())) return;
            // Boats, minecarts and MobForge mobs go; dropped items stay so players keep their death drops.
            PortalTemplateService.discardEntitiesExceptDrops(level);
            PortalTemplateService.restoreThen(server, level, instance.templateId(), instanceOrigin, () -> {
                if (!PortalData.get(server).instances().containsKey(instance.slotDimension().toString())) return;
                PortalService.resetRuntimeLocations(server, instance.slotDimension());
                PocketEditorService.startScripts(server, instance.templateId(), level,
                        new net.minecraft.core.BlockPos(instance.originX(), instance.originY(), instance.originZ()), instanceId,
                        RaidCheckpoints.resumeFor(server, instance));
                afterReset.run();
            });
        });
    }

    /** Removes effects and stops sounds the scripts started, on wipes, encounter ends and instance ends. */
    private static void clearEffects(ServerLevel level) {
        for (ServerPlayer player : List.copyOf(level.players())) player.removeAllEffects();
        ekuzo.crazyworldprogression.mobforge.MobForge.SCRIPT_EXECUTOR.stopSounds(level);
    }

    private static void spawnMarker(ServerPlayer player, RaidData.Spot spot) {
        ServerLevel level = player.level();
        removeMarker(level, player.getUUID());
        ArmorStand stand = new ArmorStand(level, spot.x(), spot.y(), spot.z());
        stand.setNoGravity(true);
        stand.setInvulnerable(true);
        stand.setCustomName(Component.literal("Revive " + player.getGameProfile().name()));
        stand.setCustomNameVisible(true);
        stand.addTag(MARKER + player.getUUID());
        level.addFreshEntity(stand);
    }

    private static void removeMarker(ServerLevel level, UUID playerId) {
        String tag = MARKER + playerId;
        for (Entity entity : level.getAllEntities()) if (entity.entityTags().contains(tag)) entity.discard();
    }

    private static void clearMarkers(ServerLevel level) {
        for (Entity entity : level.getAllEntities())
            if (entity.entityTags().stream().anyMatch(tag -> tag.startsWith(MARKER))) entity.discard();
    }

    private static void rally(ServerPlayer player) {
        PortalData.StoredInstance instance = PortalData.get(player.level().getServer()).instances()
                .get(player.level().dimension().identifier().toString());
        if (instance != null) rally(player, instance);
    }

    private static void rally(ServerPlayer player, PortalData.StoredInstance instance) {
        ServerLevel level = level(player.level().getServer(), instance.slotDimension());
        RaidData.Spot moved = spawnPoint(player.level().getServer(), instance);
        if (level != null && moved != null) {
            player.teleportTo(level, moved.x(), moved.y(), moved.z(), Set.of(), player.getYRot(), player.getXRot(), false);
            player.resetFallDistance();
            return;
        }
        PortalTemplateService.TemplateInfo template = PortalTemplateService.template(player.level().getServer(), instance.templateId());
        if (level == null || template == null) return;
        player.teleportTo(level, instance.originX() + template.spawnX() + 0.5,
                instance.originY() + template.spawnY(), instance.originZ() + template.spawnZ() + 0.5,
                Set.of(), player.getYRot(), player.getXRot(), false);
        player.resetFallDistance();
    }

    private static ServerLevel level(MinecraftServer server, Identifier id) {
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
    }

    private static void restoreMode(ServerPlayer player, String name) {
        player.setGameMode(name == null ? GameType.SURVIVAL : GameType.byName(name));
    }
}
