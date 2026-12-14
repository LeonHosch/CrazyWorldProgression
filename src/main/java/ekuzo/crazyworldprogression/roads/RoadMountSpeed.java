package ekuzo.crazyworldprogression.roads;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mount speed by the block underfoot (roads.yml): every few ticks, a living mount a player steers gets a movement
 * speed modifier for the block it walks on (a listed road block, else default_speed). The modifier is transient and
 * taken off again when the player gets off. Players on foot are not affected.
 */
public final class RoadMountSpeed {
    static final Identifier MODIFIER = CrazyWorldProgression.id("road_speed");
    /** The mount each player rode last time, to take the modifier off after they leave it. */
    private static final Map<UUID, LivingEntity> RIDDEN = new ConcurrentHashMap<>();

    private RoadMountSpeed() { }

    static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(RoadMountSpeed::tick);
    }

    private static void tick(MinecraftServer server) {
        if (server.getTickCount() % 4 != 0) return;
        RIDDEN.entrySet().removeIf(entry -> {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            LivingEntity mount = entry.getValue();
            if (player != null && player.getVehicle() == mount && mount.isAlive()) return false;
            clear(mount);
            return true;
        });
        RoadSettings.Values settings = RoadSettings.get();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player.getVehicle() instanceof LivingEntity mount) || mount.getControllingPassenger() != player) continue;
            RIDDEN.put(player.getUUID(), mount);
            // In the air (a jump) the speed of the last ground stays.
            if (!mount.onGround()) continue;
            int percent = speedUnder(mount, settings);
            apply(mount, percent / 100.0 - 1.0);
        }
    }

    /** The speed of the block the mount stands on: a road block at its feet (paths are lower) or the block below. */
    static int speedUnder(LivingEntity mount, RoadSettings.Values settings) {
        BlockPos feet = mount.blockPosition();
        BlockState state = mount.level().getBlockState(feet);
        String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        if (settings.road(id)) return settings.speed(id);
        BlockState below = mount.level().getBlockState(feet.below());
        return settings.speed(BuiltInRegistries.BLOCK.getKey(below.getBlock()).toString());
    }

    private static void apply(LivingEntity mount, double amount) {
        AttributeInstance speed = mount.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        AttributeModifier current = speed.getModifier(MODIFIER);
        if (Math.abs(amount) < 1.0E-4) {
            if (current != null) speed.removeModifier(MODIFIER);
            return;
        }
        if (current != null && Math.abs(current.amount() - amount) < 1.0E-4) return;
        if (current != null) speed.removeModifier(MODIFIER);
        speed.addTransientModifier(new AttributeModifier(MODIFIER, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    private static void clear(LivingEntity mount) {
        AttributeInstance speed = mount.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null && speed.getModifier(MODIFIER) != null) speed.removeModifier(MODIFIER);
    }
}
