package ekuzo.crazyworldprogression.quest;

import com.mojang.math.Transformation;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.mixin.ChunkMapAccessor;
import ekuzo.crazyworldprogression.mixin.DisplayInvoker;
import ekuzo.crazyworldprogression.mixin.InteractionInvoker;
import ekuzo.crazyworldprogression.mixin.ItemDisplayInvoker;
import ekuzo.crazyworldprogression.mixin.TrackedEntityInvoker;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Placed finds of search steps (QuestDefinition.Placed) as props in the world: an item display (lying on the ground or
 * hanging on a wall) and an interaction box to right-click. They are made while their chunk is loaded and gone with
 * it (copies saved with a chunk are removed when it loads again). Each player only gets them sent while on the step
 * and before they (or for a clan quest their clan) found them (QuestPropVisibilityMixin), so several players can do
 * the same quest at once without taking anything from each other; a change of their quest shows or hides them again.
 */
public final class QuestProps {
    /** Entity tag of every quest prop. */
    public static final String TAG = "cwp_quest_prop";
    private static final float GROUND_SCALE = 0.55F, WALL_SCALE = 0.5F;

    /** One placed find: the quest, step and find number, and what is placed. */
    record Key(String quest, String step, int find) { }

    private record Prop(ServerLevel level, QuestDefinition.Find find, UUID display, UUID box) { }

    private static final Map<Key, Prop> PROPS = new HashMap<>();
    private static final Map<UUID, Key> ENTITIES = new HashMap<>();

    private QuestProps() { }

    static void initialize() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            // A copy saved with its chunk: the live prop is made anew, so this one goes.
            if (entity.entityTags().contains(TAG) && !ENTITIES.containsKey(entity.getUUID()))
                level.getServer().execute(entity::discard);
        });
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (!entity.entityTags().contains(TAG)) return InteractionResult.PASS;
            if (hand != net.minecraft.world.InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer serverPlayer))
                return InteractionResult.SUCCESS;
            Key key = ENTITIES.get(entity.getUUID());
            if (key != null) take(serverPlayer, key);
            return InteractionResult.SUCCESS;
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            PROPS.values().forEach(QuestProps::remove);
            PROPS.clear();
            ENTITIES.clear();
        });
    }

    /** Whether the player may see this prop entity (QuestPropVisibilityMixin): on its step, its find not found yet. */
    public static boolean visible(Entity entity, ServerPlayer player) {
        Key key = ENTITIES.get(entity.getUUID());
        if (key == null) return false;
        QuestDefinition quest = QuestService.DEFINITIONS.get(key.quest());
        QuestDefinition.Step step = quest == null ? null : quest.step(key.step());
        if (step == null || !key.step().equals(QuestService.view(player).step(key.quest()))) return false;
        return !QuestService.found(player, quest, step).contains(key.find());
    }

    /** Right-click: the player gets the quest item and the find counts (if they may see it and have room). */
    private static void take(ServerPlayer player, Key key) {
        QuestDefinition quest = QuestService.DEFINITIONS.get(key.quest());
        QuestDefinition.Step step = quest == null ? null : quest.step(key.step());
        Prop prop = PROPS.get(key);
        if (step == null || prop == null || key.find() >= step.finds().size()) return;
        Entity display = prop.level().getEntity(prop.display());
        if (display == null || !visible(display, player)) return;
        QuestDefinition.Find find = step.finds().get(key.find());
        ItemStack item;
        try {
            item = QuestItems.make(quest, step, find);
        } catch (RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Quest {} find {}: {}", quest.id(), find.name(), exception.getMessage());
            return;
        }
        if (player.getInventory().getFreeSlot() < 0) {
            player.sendOverlayMessage(Component.literal("Make room in your inventory first.").withStyle(ChatFormatting.RED));
            return;
        }
        // The item first: a find that ends the quest takes it again (unless keep) like every quest item.
        player.getInventory().add(item.copy());
        QuestItems.collect(player, item);
        QuestService.searched(Set.of(player), prop.level().dimension().identifier().toString(),
                find.placed().x() + 0.5, find.placed().z() + 0.5, candidate -> candidate == find);
        player.level().playSound(null, player.blockPosition(), SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 0.6F, 1.1F);
        refresh(player);
    }

    /**
     * Every second: props of loaded places are made (or remade when their find changed), props of finds that are
     * gone are removed, and players near props are checked again.
     */
    static void tick(MinecraftServer server) {
        Set<Key> wanted = new HashSet<>();
        for (QuestDefinition quest : QuestService.DEFINITIONS.all()) {
            for (QuestDefinition.Step step : quest.steps()) {
                if (step.type() != QuestDefinition.Type.SEARCH || step.area() == null) continue;
                for (int index = 0; index < step.finds().size(); index++) {
                    QuestDefinition.Find find = step.finds().get(index);
                    if (find.placed() == null) continue;
                    Key key = new Key(quest.id(), step.id(), index);
                    wanted.add(key);
                    ServerLevel level = level(server, step.area().dimension());
                    BlockPos pos = new BlockPos(find.placed().x(), find.placed().y(), find.placed().z());
                    Prop prop = PROPS.get(key);
                    boolean loaded = level != null && level.isPositionEntityTicking(pos);
                    if (prop != null && (!loaded || prop.level() != level || !prop.find().equals(find) || !alive(prop))) {
                        remove(prop);
                        PROPS.remove(key);
                        prop = null;
                    }
                    if (prop == null && loaded) {
                        try {
                            PROPS.put(key, spawn(level, key, quest, step, find));
                        } catch (RuntimeException exception) {
                            CrazyWorldProgression.LOGGER.warn("Could not place quest find {} of {}: {}", find.name(), quest.id(), exception.toString());
                        }
                    }
                }
            }
        }
        PROPS.entrySet().removeIf(entry -> {
            if (wanted.contains(entry.getKey())) return false;
            remove(entry.getValue());
            return true;
        });
        for (ServerPlayer player : server.getPlayerList().getPlayers()) refresh(player);
    }

    /** Shows or hides the props in the player's world for them again (after their quest changed). */
    public static void refresh(ServerPlayer player) {
        if (PROPS.isEmpty() || !(player.level() instanceof ServerLevel level)) return;
        var tracked = ((ChunkMapAccessor) level.getChunkSource().chunkMap).cwp$entityMap();
        for (Prop prop : PROPS.values()) {
            if (prop.level() != level) continue;
            for (UUID id : new UUID[] {prop.display(), prop.box()}) {
                Entity entity = level.getEntity(id);
                if (entity == null || entity.distanceToSqr(player) > 160 * 160) continue;
                Object entry = tracked.get(entity.getId());
                if (entry instanceof TrackedEntityInvoker invoker) invoker.cwp$updatePlayer(player);
            }
        }
    }

    private static boolean alive(Prop prop) {
        Entity display = prop.level().getEntity(prop.display()), box = prop.level().getEntity(prop.box());
        return display != null && !display.isRemoved() && box != null && !box.isRemoved();
    }

    private static void remove(Prop prop) {
        for (UUID id : new UUID[] {prop.display(), prop.box()}) {
            ENTITIES.remove(id);
            Entity entity = prop.level().getEntity(id);
            if (entity != null) entity.discard();
        }
    }

    private static ServerLevel level(MinecraftServer server, String dimension) {
        Identifier id = Identifier.tryParse(dimension.contains(":") ? dimension : "minecraft:" + dimension);
        return id == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
    }

    /** Yaw (degrees, Minecraft's: 0 south, 90 west) that faces the given way. */
    static float yaw(String facing) {
        return switch (facing) {
            case "west" -> 90F;
            case "north" -> 180F;
            case "east" -> -90F;
            default -> 0F;
        };
    }

    /**
     * Where a placed find's item sits: {x, y, z} of the display. On the ground it lies just above the block's floor
     * in its middle; on a wall it hangs at the middle of the wall side (the side away from {@code facing}).
     */
    static double[] position(QuestDefinition.Placed placed) {
        double x = placed.x() + 0.5, y = placed.y(), z = placed.z() + 0.5;
        if (!placed.wall()) return new double[] {x, y + 0.035, z};
        double inset = 0.46;
        switch (placed.facing()) {
            case "north" -> z += inset;
            case "south" -> z -= inset;
            case "east" -> x -= inset;
            case "west" -> x += inset;
            default -> { }
        }
        return new double[] {x, y + 0.5, z};
    }

    private static Prop spawn(ServerLevel level, Key key, QuestDefinition quest, QuestDefinition.Step step, QuestDefinition.Find find) {
        QuestDefinition.Placed placed = find.placed();
        ItemStack item = QuestItems.make(quest, step, find);
        double[] at = position(placed);
        Display.ItemDisplay display = net.minecraft.world.entity.EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.LOAD);
        Interaction box = net.minecraft.world.entity.EntityTypes.INTERACTION.create(level, EntitySpawnReason.LOAD);
        if (display == null || box == null) throw new IllegalStateException("no display entity");
        ((ItemDisplayInvoker) display).cwp$setItemStack(item);
        ((ItemDisplayInvoker) display).cwp$setItemTransform(ItemDisplayContext.FIXED);
        float scale = placed.wall() ? WALL_SCALE : GROUND_SCALE;
        // Lying flat: the item turned onto its back; hanging: upright against the wall.
        Quaternionf turn = placed.wall() ? new Quaternionf() : new Quaternionf().rotationX((float) Math.toRadians(-90));
        ((DisplayInvoker) display).cwp$setTransformation(new Transformation(new Vector3f(), turn,
                new Vector3f(scale, scale, scale), new Quaternionf()));
        ((DisplayInvoker) display).cwp$setViewRange(0.6F);
        display.setPos(at[0], at[1], at[2]);
        display.setYRot(placed.wall() || !placed.facing().isEmpty() ? yaw(placed.facing())
                : (float) Math.floorMod((placed.x() * 31 + placed.z() * 17) * 37, 360));
        display.addTag(TAG);
        float width = placed.wall() ? 0.55F : 0.6F, height = placed.wall() ? 0.55F : 0.2F;
        ((InteractionInvoker) box).cwp$setWidth(width);
        ((InteractionInvoker) box).cwp$setHeight(height);
        ((InteractionInvoker) box).cwp$setResponse(true);
        box.setPos(at[0], placed.wall() ? at[1] - height / 2 : placed.y(), at[2]);
        box.addTag(TAG);
        ENTITIES.put(display.getUUID(), key);
        ENTITIES.put(box.getUUID(), key);
        level.addFreshEntity(display);
        level.addFreshEntity(box);
        return new Prop(level, find, display.getUUID(), box.getUUID());
    }
}
