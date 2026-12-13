package ekuzo.crazyworldprogression.npc;

import ekuzo.crazyworldprogression.api.effects.VisualEffects;
import ekuzo.crazyworldprogression.mobforge.script.ScriptHost;
import ekuzo.crazyworldprogression.mobforge.script.ScriptNatives;
import ekuzo.crazyworldprogression.script.lang.Arguments;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The NPC functions of Python-style scripts:
 * <pre>
 * npc_spawn("miller", pos(10, 64, 3), tag="miller", mode="escort")
 * npc_mode("miller", "escort", target=pos(40, 64, 3))
 * npc_mode("miller", "follow", player="Steve")
 * npc_set("miller", vulnerability="mortal", combat="aggressive")
 * if npc_downed("miller"): ...
 * if npc_arrived("miller"): ...
 * p = npc_pos("miller")          # {x, y, z} of the first NPC under the tag, or None; same frame as pos()
 * npc_despawn("miller")
 * npc_spawn("miller", pos(10, 64, 3), effect="lightning")     # shows up after the effect (default: spawn_effect)
 * npc_despawn("miller", effect={"id": "portal", "count": 120}) # also: delay (ticks), radius, sound; "none" for none
 * play_effect("totem", pos(10, 64, 3), count=40)              # an effect on its own (radius=, sound= too)
 * </pre>
 * Positions are moved by the run's pocket offset like every other position. A tag works with dead() and alive();
 * a tag nothing was spawned under also finds NPCs in the script's world that carry it as an entity tag (/tag).
 */
public final class NpcNatives {
    private NpcNatives() { }

    public static void register() {
        ScriptNatives.register("npc_spawn", NpcNatives::spawn);
        ScriptNatives.register("npc_mode", NpcNatives::mode);
        ScriptNatives.register("npc_set", NpcNatives::set);
        ScriptNatives.register("npc_despawn", (host, args) -> {
            args.allowOnly(1, "tag", "effect");
            int count = 0;
            for (NpcEntity npc : npcs(host, args.requireString(0, "tag"))) {
                if (npc.vanishing()) continue;
                if (args.has("effect")) Npcs.remove(npc, VisualEffects.Use.parse(args.get(-1, "effect")));
                else Npcs.remove(npc);
                count++;
            }
            return (long) count;
        });
        ScriptNatives.register("play_effect", (host, args) -> {
            args.allowOnly(2, "effect", "location", "count", "radius", "sound");
            VisualEffects.Use use = VisualEffects.Use.parse(args.require(0, "effect"));
            if (use == null) return null;
            Vec3 at = host.position(args.require(1, "location"), "play_effect() location");
            VisualEffects.Params params = use.params();
            params = new VisualEffects.Params((int) args.getDouble(-1, "count", params.count()),
                    args.getDouble(-1, "radius", params.radius()), args.getString(-1, "sound", params.sound()));
            new VisualEffects.Use(use.id(), params, -1).play(host.level(), at);
            return null;
        });
        ScriptNatives.register("npc_downed", (host, args) -> {
            args.allowOnly(1, "tag");
            return npcs(host, args.requireString(0, "tag")).stream().anyMatch(NpcEntity::downed);
        });
        ScriptNatives.register("npc_pos", (host, args) -> {
            args.allowOnly(1, "tag");
            List<NpcEntity> npcs = npcs(host, args.requireString(0, "tag"));
            if (npcs.isEmpty()) return null;
            Vec3 at = npcs.getFirst().position();
            var offset = host.offset();
            java.util.Map<String, Object> position = new java.util.LinkedHashMap<>();
            position.put("x", at.x - offset.getX());
            position.put("y", at.y - offset.getY());
            position.put("z", at.z - offset.getZ());
            return position;
        });
        ScriptNatives.register("npc_arrived", (host, args) -> {
            args.allowOnly(1, "tag");
            List<NpcEntity> npcs = npcs(host, args.requireString(0, "tag"));
            return !npcs.isEmpty() && npcs.stream().allMatch(NpcEntity::arrived);
        });
    }

    private static Object spawn(ScriptHost host, Arguments args) {
        args.allowOnly(4, "npc", "location", "tag", "mode", "yaw", "target", "player", "effect");
        NpcDefinition definition = Npcs.definition(args.requireString(0, "npc"));
        Vec3 at = host.position(args.require(1, "location"), "npc_spawn() location");
        String tag = args.getString(2, "tag", null);
        String mode = args.getString(3, "mode", definition.mode());
        NpcSettings settings = NpcSettings.preset(mode, definition.settings());
        VisualEffects.Use effect = args.has("effect") ? VisualEffects.Use.parse(args.get(-1, "effect"))
                : Npcs.effect(definition.spawnEffect());
        NpcEntity npc = Npcs.spawn(host.level(), definition, at, (float) args.getDouble(-1, "yaw", 0), tag, settings, effect);
        npc.configure(settings, target(host, args), player(host, args, settings));
        if (tag != null) host.tag(tag, npc);
        return tag;
    }

    private static Object mode(ScriptHost host, Arguments args) {
        args.allowOnly(2, "tag", "mode", "target", "player");
        String mode = args.requireString(1, "mode");
        int count = 0;
        for (NpcEntity npc : npcs(host, args.requireString(0, "tag"))) {
            NpcSettings settings = NpcSettings.preset(mode, npc.settings());
            npc.configure(settings, target(host, args), player(host, args, settings, npc));
            count++;
        }
        return (long) count;
    }

    private static Object set(ScriptHost host, Arguments args) {
        args.allowOnly(1, "tag", "movement", "vulnerability", "combat", "target", "player");
        int count = 0;
        for (NpcEntity npc : npcs(host, args.requireString(0, "tag"))) {
            NpcSettings settings = npc.settings().with(args.getString(-1, "movement", null),
                    args.getString(-1, "vulnerability", null), args.getString(-1, "combat", null));
            npc.configure(settings, target(host, args), player(host, args, settings, npc));
            count++;
        }
        return (long) count;
    }

    private static Vec3 target(ScriptHost host, Arguments args) {
        Object target = args.get(-1, "target");
        return target == null ? null : host.position(target, args.function() + "() target");
    }

    private static UUID player(ScriptHost host, Arguments args, NpcSettings settings) { return player(host, args, settings, null); }

    /** The named player; follow without one keeps the followed player, or takes the nearest one. */
    private static UUID player(ScriptHost host, Arguments args, NpcSettings settings, NpcEntity npc) {
        Object spec = args.get(-1, "player");
        if (spec != null) {
            List<ServerPlayer> players = host.players(spec);
            if (players.isEmpty()) throw new IllegalArgumentException("no online player " + spec);
            return players.getFirst().getUUID();
        }
        if (settings.movement() != NpcSettings.Movement.FOLLOW || npc != null && npc.followedPlayer() != null) return null;
        ServerPlayer speaker = host.speaker();
        if (speaker != null) return speaker.getUUID();
        Vec3 from = npc != null ? npc.position() : null;
        ServerPlayer nearest = null;
        double best = Double.MAX_VALUE;
        for (ServerPlayer player : host.level().players()) {
            double distance = from == null ? 0 : player.distanceToSqr(from);
            if (!player.isSpectator() && distance < best) {
                best = distance;
                nearest = player;
            }
        }
        return nearest == null ? null : nearest.getUUID();
    }

    /** NPCs spawned under the tag, else NPCs in the world that carry it. */
    static List<NpcEntity> npcs(ScriptHost host, String tag) {
        List<NpcEntity> npcs = new ArrayList<>();
        for (Entity entity : host.tagged(tag)) if (entity instanceof NpcEntity npc) npcs.add(npc);
        if (npcs.isEmpty())
            for (NpcEntity npc : Npcs.loaded(host.level()))
                if (npc.entityTags().contains(tag) || npc.scriptTag().equals(tag)) npcs.add(npc);
        return npcs;
    }
}
