package ekuzo.crazyworldprogression.npc;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.DefinitionFolder;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * CWP's NPCs: the cwp:npc entity type, the definitions in config/cwp/npcs, spawning, reviving downed NPCs and the
 * callbacks other parts listen to (talking, dying for real, arriving). World NPCs are ordinary persistent entities;
 * dungeon and pocket instances get their own copies from their scripts (npc_spawn).
 */
public final class Npcs {
    public static final ResourceKey<EntityType<?>> KEY = ResourceKey.create(Registries.ENTITY_TYPE, CrazyWorldProgression.id("npc"));
    /** Registered when this class loads (CwpContent), so saved NPCs load even while the part is off. */
    public static final EntityType<NpcEntity> TYPE = Registry.register(BuiltInRegistries.ENTITY_TYPE, KEY,
            EntityType.Builder.<NpcEntity>of(NpcEntity::new, MobCategory.MISC).sized(0.6F, 1.8F).eyeHeight(1.62F)
                    .clientTrackingRange(10).build(KEY));
    public static final DefinitionFolder<NpcDefinition> DEFINITIONS = new DefinitionFolder<>("NPC",
            configDir().resolve("npcs"), NpcDefinition::parse, NpcDefinition::id);

    /** How long a player holds right-click on a downed NPC to get it up, and how close they must stay. */
    public static final int REVIVE_TICKS = 5 * 20;
    public static final double REVIVE_RANGE = 3.0;

    private static final List<BiConsumer<ServerPlayer, NpcEntity>> TALK = new CopyOnWriteArrayList<>();
    private static final List<DeathListener> DEATH = new CopyOnWriteArrayList<>();
    private static final List<Consumer<NpcEntity>> ARRIVAL = new CopyOnWriteArrayList<>();
    private static final Map<UUID, Revive> REVIVES = new HashMap<>();
    /** Loaded NPCs per world, kept by the entity events; null until {@link #initialize()}. */
    private static ekuzo.crazyworldprogression.cleanup.LoadedEntityIndex<NpcEntity> index;

    static {
        FabricDefaultAttributeRegistry.register(TYPE, NpcEntity.createAttributes());
    }

    /** A mortal NPC died for real: its definition id, its script tag (may be empty), where. */
    @FunctionalInterface
    public interface DeathListener {
        void died(NpcEntity npc, String npcId, String tag, ServerLevel level, Vec3 position);
    }

    private record Revive(UUID npc, long started, long lastHeld) { }

    private Npcs() { }

    /** config/cwp, where NPCs, quests and dialogs live. */
    public static Path configDir() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve("cwp");
        } catch (RuntimeException | LinkageError exception) {
            // Unit tests run without Fabric Loader.
            return Path.of("config", "cwp");
        }
    }

    public static void initialize() {
        index = ekuzo.crazyworldprogression.cleanup.LoadedEntityIndex.track(NpcEntity.class);
        if (ekuzo.crazyworldprogression.config.CwpModule.MOBFORGE.enabled()) NpcNatives.register();
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (!(entity instanceof NpcEntity npc) || npc.settings().vulnerability() != NpcSettings.Vulnerability.DOWNABLE
                    || source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) return true;
            npc.down();
            return false;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof NpcEntity npc && npc.level() instanceof ServerLevel level)
                for (DeathListener listener : DEATH) {
                    try {
                        listener.died(npc, npc.definitionId(), npc.scriptTag(), level, npc.position());
                    } catch (RuntimeException exception) {
                        CrazyWorldProgression.LOGGER.warn("NPC death listener failed for {}: {}", npc.label(), exception.getMessage());
                    }
                }
        });
        ServerTickEvents.END_SERVER_TICK.register(Npcs::tickRevives);
        ServerLifecycleEvents.SERVER_STARTED.register(server -> reload(server));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> REVIVES.clear());
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> REVIVES.remove(handler.player.getUUID()));
    }

    /** Reads config/cwp/npcs again and gives every loaded NPC its definition's look. */
    public static int reload(MinecraftServer server) {
        int count = DEFINITIONS.reload();
        if (server != null) for (NpcEntity npc : loaded(server)) {
            NpcDefinition definition = DEFINITIONS.get(npc.definitionId());
            if (definition != null) npc.applyDefinition(definition, false);
        }
        return count;
    }

    // ---- listeners ----

    public static void onTalk(BiConsumer<ServerPlayer, NpcEntity> listener) { TALK.add(listener); }
    public static void onDeath(DeathListener listener) { DEATH.add(listener); }
    public static void onArrival(Consumer<NpcEntity> listener) { ARRIVAL.add(listener); }

    static void talk(ServerPlayer player, NpcEntity npc) {
        for (BiConsumer<ServerPlayer, NpcEntity> listener : TALK) listener.accept(player, npc);
    }

    static void arrived(NpcEntity npc) {
        for (Consumer<NpcEntity> listener : ARRIVAL) listener.accept(npc);
    }

    // ---- spawning and finding ----

    /** Spawns a copy of the definition with its spawn effect; {@code settings} null uses the definition's mode. */
    public static NpcEntity spawn(ServerLevel level, NpcDefinition definition, Vec3 position, float yaw, String tag,
                                  NpcSettings settings) {
        return spawn(level, definition, position, yaw, tag, settings, effect(definition.spawnEffect()));
    }

    /** Spawns a copy of the definition; {@code effect} (null for none) plays first, the NPC shows up after its delay. */
    public static NpcEntity spawn(ServerLevel level, NpcDefinition definition, Vec3 position, float yaw, String tag,
                                  NpcSettings settings, ekuzo.crazyworldprogression.api.effects.VisualEffects.Use effect) {
        NpcEntity npc = TYPE.create(level, EntitySpawnReason.COMMAND);
        if (npc == null) throw new IllegalStateException("Could not create an NPC");
        npc.snapTo(position.x, position.y, position.z, yaw, 0);
        npc.setYHeadRot(yaw);
        npc.setYBodyRot(yaw);
        npc.applyDefinition(definition, true);
        npc.setHome(position);
        if (settings != null) npc.configure(settings, null, null);
        if (tag != null && !tag.isBlank()) {
            npc.scriptTag(tag);
            npc.addTag(tag);
        }
        if (effect != null) npc.appearAfter(effect.play(level, position));
        if (!level.addFreshEntity(npc)) throw new IllegalStateException("The world refused the NPC");
        return npc;
    }

    /** Removes the NPC with its definition's despawn effect. */
    public static void remove(NpcEntity npc) {
        NpcDefinition definition = DEFINITIONS.get(npc.definitionId());
        remove(npc, definition == null ? null : effect(definition.despawnEffect()));
    }

    /** Removes the NPC; {@code effect} (null for none) plays first, the NPC goes after its delay. */
    public static void remove(NpcEntity npc, ekuzo.crazyworldprogression.api.effects.VisualEffects.Use effect) {
        if (npc.vanishing() || npc.isRemoved()) return;
        npc.vanishAfter(effect != null && npc.level() instanceof ServerLevel level ? effect.play(level, npc.position()) : 0);
    }

    /** An effect id of a definition (checked when it loaded); null for none or one that is gone. */
    public static ekuzo.crazyworldprogression.api.effects.VisualEffects.Use effect(String id) {
        try {
            return ekuzo.crazyworldprogression.api.effects.VisualEffects.Use.parse(id);
        } catch (IllegalArgumentException exception) {
            CrazyWorldProgression.LOGGER.warn("NPC effect: {}", exception.getMessage());
            return null;
        }
    }

    /**
     * The entity type id a definition's body looks like: a MobForge definition's type, a template's entity, or an
     * entity type itself; empty for none, for an unknown one (logged) and for cwp:npc.
     */
    public static String bodyTypeId(String body) {
        if (body == null || body.isBlank()) return "";
        net.minecraft.resources.Identifier id = net.minecraft.resources.Identifier.tryParse(body.contains(":") ? body : "minecraft:" + body);
        EntityType<?> type = null;
        if (id != null) {
            var mob = ekuzo.crazyworldprogression.mobforge.MobForge.mobs().get(id);
            if (mob.isPresent()) type = mob.get().entityType();
            else {
                var template = ekuzo.crazyworldprogression.mobforge.MobForge.TEMPLATES.get(body.contains(":") ? id.getPath() : body);
                if (template.isPresent() && (!body.contains(":") || id.getNamespace().equals(CrazyWorldProgression.MOD_ID))) {
                    net.minecraft.resources.Identifier entity = net.minecraft.resources.Identifier.tryParse(template.get().entity());
                    type = entity == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(entity).orElse(null);
                } else type = BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
            }
        }
        if (type == null || type == TYPE) {
            if (type == null) CrazyWorldProgression.LOGGER.warn("NPC body {} is no entity type, MobForge mob or template", body);
            return "";
        }
        return BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
    }

    public static NpcDefinition definition(String id) {
        NpcDefinition definition = DEFINITIONS.get(id);
        if (definition == null) throw new IllegalArgumentException("unknown NPC " + id + " (config/cwp/npcs/" + id + ".yml)");
        return definition;
    }

    /** Every NPC in a loaded chunk of any world. */
    public static List<NpcEntity> loaded(MinecraftServer server) {
        List<NpcEntity> npcs = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) npcs.addAll(loaded(level));
        return npcs;
    }

    public static List<NpcEntity> loaded(ServerLevel level) {
        List<NpcEntity> npcs = new ArrayList<>();
        if (index != null) {
            for (NpcEntity npc : index.in(level)) if (npc.isAlive()) npcs.add(npc);
            return npcs;
        }
        for (Entity entity : level.getAllEntities()) if (entity instanceof NpcEntity npc && npc.isAlive()) npcs.add(npc);
        return npcs;
    }

    public static NpcEntity find(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) if (level.getEntity(id) instanceof NpcEntity npc) return npc;
        return null;
    }

    /** The NPC the player looks at, within 8 blocks, or null. */
    public static NpcEntity lookedAt(ServerPlayer player) {
        Vec3 eye = player.getEyePosition();
        Vec3 view = player.getViewVector(1);
        Vec3 end = eye.add(view.scale(8));
        var hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(player, eye, end,
                player.getBoundingBox().expandTowards(view.scale(8)).inflate(1), entity -> entity instanceof NpcEntity, 64);
        return hit != null && hit.getEntity() instanceof NpcEntity npc ? npc : null;
    }

    // ---- reviving ----

    /** A player right-clicks a downed NPC (repeats about every 4 ticks while they hold the button). */
    static void reviving(ServerPlayer player, NpcEntity npc) {
        if (player.isSpectator() || player.distanceTo(npc) > REVIVE_RANGE) return;
        long now = player.level().getServer().getTickCount();
        Revive current = REVIVES.get(player.getUUID());
        if (current == null || !current.npc().equals(npc.getUUID())) REVIVES.put(player.getUUID(), new Revive(npc.getUUID(), now, now));
        else REVIVES.put(player.getUUID(), new Revive(current.npc(), current.started(), now));
    }

    /** Progress on the action bar; stops when the player lets go (no click for 8 ticks) or walks away. */
    private static void tickRevives(MinecraftServer server) {
        if (REVIVES.isEmpty()) return;
        long now = server.getTickCount();
        REVIVES.entrySet().removeIf(entry -> {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            Revive revive = entry.getValue();
            if (player == null) return true;
            Entity entity = ((ServerLevel) player.level()).getEntity(revive.npc());
            if (!(entity instanceof NpcEntity npc) || !npc.downed()) return true;
            if (player.distanceTo(npc) > REVIVE_RANGE || now - revive.lastHeld() > 8) {
                player.sendOverlayMessage(Component.literal("Revive canceled").withStyle(ChatFormatting.RED));
                return true;
            }
            int progress = ReviveProgress.percent(now - revive.started(), REVIVE_TICKS);
            if (progress >= 100) {
                npc.revive(false);
                player.sendOverlayMessage(Component.literal(npc.getName().getString() + " is back on their feet").withStyle(ChatFormatting.GREEN));
                return true;
            }
            player.sendOverlayMessage(Component.literal("Reviving " + npc.getName().getString() + " " + ReviveProgress.bar(progress))
                    .withStyle(ChatFormatting.YELLOW));
            return false;
        });
    }
}
