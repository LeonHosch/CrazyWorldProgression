package ekuzo.crazyworldprogression.protection;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Exceptions scripts make to block protection (instances without building, and protected areas of the normal world):
 * players may break, or place, blocks in an area or anywhere in the world, all blocks or only certain types. Rules are
 * kept per world; in an instance slot they belong to the instance that was running when they were made and end with
 * it. Not saved: they also end with a server restart (the script sets them again when it runs again).
 */
public final class BreakRules {
    public enum Kind { BREAK, PLACE }

    /**
     * Where a rule holds: a box (min and max, both included) or an upright cylinder (center, radius, and height above
     * and below the center, like script areas).
     */
    public record Shape(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                        boolean cylinder, double radius) {
        public static Shape box(BlockPos a, BlockPos b) {
            return new Shape(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
                    Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()), false, 0);
        }

        public static Shape cylinder(double x, double y, double z, double radius, double height) {
            return new Shape(x - radius, y - height, z - radius, x + radius, y + height, z + radius, true, radius);
        }

        public boolean contains(BlockPos pos) {
            if (!cylinder) return pos.getX() >= minX && pos.getX() <= maxX && pos.getY() >= minY && pos.getY() <= maxY
                    && pos.getZ() >= minZ && pos.getZ() <= maxZ;
            double cx = (minX + maxX) / 2, cy = (minY + maxY) / 2, cz = (minZ + maxZ) / 2;
            double dx = pos.getX() + 0.5 - cx, dz = pos.getZ() + 0.5 - cz;
            return dx * dx + dz * dz <= radius * radius && Math.abs(pos.getY() + 0.5 - cy) <= (maxY - minY) / 2 + 0.5;
        }

        /** The blocks the shape covers, as min and max corners (for resetting them with the instance). */
        public BlockPos[] corners() {
            return new BlockPos[] {BlockPos.containing(minX, minY, minZ), BlockPos.containing(maxX, maxY, maxZ)};
        }
    }

    /**
     * One exception: {@code shape} null means the whole world; {@code blocks} block ids and #tags (empty: every
     * block); {@code drops} whether broken blocks drop items (break rules only).
     */
    public record Rule(Kind kind, String name, Shape shape, List<String> blocks, boolean drops) {
        public Rule {
            blocks = List.copyOf(blocks);
        }

        public boolean everywhere() { return shape == null; }

        /** Whether the block (its id and tags) is one of the rule's types. */
        public boolean covers(String blockId, Collection<String> tags) {
            if (blocks.isEmpty()) return true;
            for (String block : blocks)
                if (block.startsWith("#") ? tags.contains(block.substring(1)) : block.equals(blockId)) return true;
            return false;
        }

        public boolean matches(BlockPos pos, String blockId, Collection<String> tags) {
            return (shape == null || shape.contains(pos)) && covers(blockId, tags);
        }
    }

    /** The rules of one world, for the instance they were made in ("" outside instances); keyed by kind and name. */
    private record WorldRules(String instance, Map<String, Rule> rules) { }

    private static final Map<String, WorldRules> RULES = new ConcurrentHashMap<>();

    private BreakRules() { }

    /** Block ids and tags as rules store them: "stone" becomes minecraft:stone, "#logs" #minecraft:logs. */
    public static List<String> normalize(Collection<?> blocks) {
        List<String> normalized = new ArrayList<>();
        for (Object value : blocks) {
            String block = String.valueOf(value).trim().toLowerCase(Locale.ROOT);
            if (block.isEmpty()) continue;
            boolean tag = block.startsWith("#");
            String id = tag ? block.substring(1) : block;
            if (!id.contains(":")) id = "minecraft:" + id;
            if (!id.matches("[a-z0-9_.\\-]+:[a-z0-9_.\\-/]+")) throw new IllegalArgumentException("invalid block " + value);
            normalized.add(tag ? "#" + id : id);
        }
        return normalized;
    }

    private static String key(Kind kind, String name) { return kind + "|" + name; }

    /** Adds the rule, replacing one of the same kind and name in the world (and instance). */
    public static synchronized void put(String world, String instance, Rule rule) {
        WorldRules current = current(world, instance);
        if (current == null) {
            current = new WorldRules(instance, new LinkedHashMap<>());
            RULES.put(world, current);
        }
        current.rules().put(key(rule.kind(), rule.name()), rule);
    }

    /** Removes the rule of that kind and name, or with name null every rule of the kind; returns how many went. */
    public static synchronized int remove(String world, String instance, Kind kind, String name) {
        WorldRules current = current(world, instance);
        if (current == null) return 0;
        if (name != null) return current.rules().remove(key(kind, name)) == null ? 0 : 1;
        int before = current.rules().size();
        current.rules().values().removeIf(rule -> rule.kind() == kind);
        return before - current.rules().size();
    }

    /** The rules of the world that hold now (rules of an earlier instance of the slot are dropped). */
    public static synchronized List<Rule> rules(String world, String instance) {
        WorldRules current = current(world, instance);
        return current == null ? List.of() : List.copyOf(current.rules().values());
    }

    private static WorldRules current(String world, String instance) {
        WorldRules current = RULES.get(world);
        if (current == null) return null;
        if (!current.instance().equals(instance)) {
            RULES.remove(world);
            return null;
        }
        return current;
    }

    /** The first rule of the kind that covers this block here, or null. */
    public static Rule find(String world, String instance, Kind kind, BlockPos pos, String blockId, Collection<String> tags) {
        for (Rule rule : rules(world, instance))
            if (rule.kind() == kind && rule.matches(pos, blockId, tags)) return rule;
        return null;
    }

    /** Forgets every rule (tests, server stop). */
    public static synchronized void reset() { RULES.clear(); }
}
