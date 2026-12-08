package ekuzo.crazyworldprogression.protection;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.mobforge.script.ScriptHost;
import ekuzo.crazyworldprogression.mobforge.script.ScriptNatives;
import ekuzo.crazyworldprogression.script.lang.Arguments;
import ekuzo.crazyworldprogression.script.lang.Values;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;

/**
 * Script-made exceptions to block protection ({@link BreakRules}) in the game: the protections of instances
 * (PortalBuildProtection) and of protected areas (RestrictionService) ask here before they refuse a player, and the
 * script functions that make the rules:
 * <pre>
 * allow_break("mine", blocks=["stone", "#minecraft:coal_ores", "#minecraft:iron_ores"])   # a named area or event box
 * allow_break(min=pos(10, 60, 10), max=pos(20, 70, 20), name="cave", drops=False)       # a box, no drops
 * allow_break(center=pos(0, 64, 0), radius=6, blocks=["#minecraft:logs"])                # a cylinder (height = radius)
 * allow_break(blocks=["#minecraft:leaves"])                                              # the whole world (instance)
 * allow_place("bridge", blocks=["#minecraft:planks"])                                    # placing, the same way
 * deny_break("mine")                                                                     # one rule; deny_break() all
 * deny_place()
 * </pre>
 * Rules hold in the script's world; in an instance until it ends. Drops and skill XP work as usual (drops=False:
 * the block just vanishes). Placed blocks are removed when the instance closes; broken pocket blocks come back with
 * the next instance.
 */
public final class BreakProtection {
    private BreakProtection() { }

    /** The world and instance rules of this level are kept under. */
    static String world(ServerLevel level) { return level.dimension().identifier().toString(); }

    static String instance(ServerLevel level) {
        if (!CwpModule.PORTALS.enabled()) return "";
        String dimension = world(level);
        for (var instance : ekuzo.crazyworldprogression.portals.PortalService.activeInstances(level.getServer()))
            if (instance.slotDimension().toString().equals(dimension)) return instance.instanceId().toString();
        return "";
    }

    private static List<String> tags(Block block) {
        return block.builtInRegistryHolder().tags().map(tag -> tag.location().toString()).toList();
    }

    /**
     * A protection is about to refuse the player breaking this block: true when a rule allows it after all. With a
     * rule without drops the block is removed here (no drops) and the break itself is refused.
     */
    public static boolean allowsBreak(ServerPlayer player, BlockPos pos, BlockState state) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        BreakRules.Rule rule = BreakRules.find(world(level), instance(level), BreakRules.Kind.BREAK, pos,
                BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), tags(state.getBlock()));
        if (rule == null) return false;
        if (rule.drops()) return true;
        level.destroyBlock(pos, false, player);
        return false;
    }

    /** A protection is about to refuse the player using a block item here: true when a rule lets them place it. */
    public static boolean allowsPlace(ServerPlayer player, InteractionHand hand, BlockHitResult hit) {
        if (!(player.level() instanceof ServerLevel level) || !(player.getItemInHand(hand).getItem() instanceof BlockItem item))
            return false;
        BlockPos pos = level.getBlockState(hit.getBlockPos()).canBeReplaced() ? hit.getBlockPos()
                : hit.getBlockPos().relative(hit.getDirection());
        BreakRules.Rule rule = BreakRules.find(world(level), instance(level), BreakRules.Kind.PLACE, pos,
                BuiltInRegistries.BLOCK.getKey(item.getBlock()).toString(), tags(item.getBlock()));
        if (rule == null) return false;
        // Placed blocks go with the instance (rules with an area recorded their whole area already).
        if (rule.everywhere()) ekuzo.crazyworldprogression.buildings.BuildingService.recordScriptEdit(level, pos, pos);
        return true;
    }

    // ---- script functions ----

    public static void registerNatives() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> BreakRules.reset());
        ScriptNatives.register("allow_break", (host, args) -> allow(host, args, BreakRules.Kind.BREAK));
        ScriptNatives.register("allow_place", (host, args) -> allow(host, args, BreakRules.Kind.PLACE));
        ScriptNatives.register("deny_break", (host, args) -> deny(host, args, BreakRules.Kind.BREAK));
        ScriptNatives.register("deny_place", (host, args) -> deny(host, args, BreakRules.Kind.PLACE));
    }

    private static Object allow(ScriptHost host, Arguments args, BreakRules.Kind kind) {
        if (kind == BreakRules.Kind.BREAK)
            args.allowOnly(2, "area", "blocks", "drops", "min", "max", "center", "radius", "height", "name");
        else args.allowOnly(2, "area", "blocks", "min", "max", "center", "radius", "height", "name");
        Object area = args.get(0, "area");
        BreakRules.Shape shape;
        String name;
        if (area instanceof String areaName) {
            shape = host.area(areaName);
            if (shape == null) throw new IllegalArgumentException("unknown area or event box " + areaName);
            name = areaName;
        } else {
            Map<?, ?> inline = area instanceof Map<?, ?> map ? map : Map.of();
            shape = shape(host, value(args, inline, "min"), value(args, inline, "max"), value(args, inline, "center"),
                    value(args, inline, "radius"), value(args, inline, "height"));
            name = shape == null ? "*" : "box " + (int) shape.minX() + " " + (int) shape.minY() + " " + (int) shape.minZ()
                    + " " + (int) shape.maxX() + " " + (int) shape.maxY() + " " + (int) shape.maxZ();
        }
        if (args.has("name")) name = Values.str(args.get(-1, "name"));
        Object blocks = args.get(1, "blocks");
        List<String> types = blocks == null ? List.of()
                : BreakRules.normalize(blocks instanceof List<?> list ? list : List.of(blocks));
        boolean drops = kind != BreakRules.Kind.BREAK || args.getBoolean(-1, "drops", true);
        ServerLevel level = host.level();
        BreakRules.put(world(level), instance(level), new BreakRules.Rule(kind, name, shape, types, drops));
        if (kind == BreakRules.Kind.PLACE && shape != null) {
            BlockPos[] corners = shape.corners();
            ekuzo.crazyworldprogression.buildings.BuildingService.recordScriptEdit(level, corners[0], corners[1]);
        }
        return name;
    }

    private static Object value(Arguments args, Map<?, ?> inline, String key) {
        Object named = args.get(-1, key);
        return named != null ? named : inline.get(key);
    }

    /** The rule's shape from min and max (a box) or center and radius (a cylinder), or null: the whole world. */
    static BreakRules.Shape shape(ScriptHost host, Object min, Object max, Object center, Object radius, Object height) {
        if (min != null || max != null) {
            if (min == null || max == null) throw new IllegalArgumentException("a box needs both min and max");
            Vec3 a = host.position(min, "min"), b = host.position(max, "max");
            return BreakRules.Shape.box(BlockPos.containing(a), BlockPos.containing(b));
        }
        if (center != null) {
            if (!(radius instanceof Number r) || r.doubleValue() <= 0) throw new IllegalArgumentException("center needs a radius above 0");
            double h = height instanceof Number number ? number.doubleValue() : r.doubleValue();
            Vec3 c = host.position(center, "center");
            return BreakRules.Shape.cylinder(c.x, c.y, c.z, r.doubleValue(), h);
        }
        if (radius != null) throw new IllegalArgumentException("radius needs a center");
        return null;
    }

    private static Object deny(ScriptHost host, Arguments args, BreakRules.Kind kind) {
        args.allowOnly(1, "area");
        Object area = args.get(0, "area");
        ServerLevel level = host.level();
        return (long) BreakRules.remove(world(level), instance(level), kind, area == null ? null : Values.str(area));
    }
}
