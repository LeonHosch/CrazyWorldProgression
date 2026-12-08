package ekuzo.crazyworldprogression.mobforge.script;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;

/**
 * What a game function registered with {@link ScriptNatives} sees of the script that calls it: its world, how far it
 * was moved (pocket instances), its tags and player lists, and the player talking to an NPC when the code was started
 * from a dialog.
 */
public interface ScriptHost {
    ServerLevel level();

    /** How far the script was moved from where it was written; positions in it are moved by this. */
    BlockPos offset();

    String scriptId();

    /** Adds the entity to the tag (dead(), alive(), and the npc_ functions find it). */
    void tag(String tag, Entity entity);

    /** Loaded entities under the tag. */
    List<Entity> tagged(String tag);

    /**
     * The players a function acts on: {@code spec} null means everyone online in the script's world; a text is one of
     * the script's player lists or a player name; a list holds player names (or UUIDs).
     */
    List<ServerPlayer> players(Object spec);

    /** The player whose dialog started this code, or null. */
    ServerPlayer speaker();

    /** The script's named area (a cylinder) or event box, in world positions, or null when it has none of that name. */
    default ekuzo.crazyworldprogression.protection.BreakRules.Shape area(String name) { return null; }

    /** A position written in the script, moved by {@link #offset()}: pos(x, y, z), [x, y, z] or a dict. */
    default Vec3 position(Object value, String what) {
        double x, y, z;
        if (value instanceof Map<?, ?> map && map.get("x") instanceof Number px && map.get("y") instanceof Number py
                && map.get("z") instanceof Number pz) {
            x = px.doubleValue(); y = py.doubleValue(); z = pz.doubleValue();
        } else if (value instanceof List<?> list && list.size() == 3 && list.get(0) instanceof Number px
                && list.get(1) instanceof Number py && list.get(2) instanceof Number pz) {
            x = px.doubleValue(); y = py.doubleValue(); z = pz.doubleValue();
        } else throw new IllegalArgumentException(what + " needs a position such as pos(10, 64, -3)");
        BlockPos offset = offset();
        return new Vec3(x + offset.getX(), y + offset.getY(), z + offset.getZ());
    }
}
