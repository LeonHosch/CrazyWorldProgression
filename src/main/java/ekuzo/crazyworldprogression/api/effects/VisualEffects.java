package ekuzo.crazyworldprogression.api.effects;

import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.PowerParticleOption;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Named visual effects for places in the world: NPCs appearing and vanishing ({@code npc_spawn(..., effect="lightning")},
 * {@code spawn_effect:} in an NPC file, {@code /cwp npc spawn ID POS EFFECT}) and the script function
 * {@code play_effect("totem", pos(...))}. Effects only show and sound: no damage, no fire, no broken blocks.
 * <p>
 * Built in (ids without a namespace, {@code cwp:lightning} means the same): lightning, explosion, smoke, poof, portal,
 * flame, soul_fire, end_rod, totem, dragon_breath, firework, magic, and sound-only thunder, explosion_sound,
 * teleport_sound and sound (plays the {@code sound} parameter).
 * <p>
 * Other mods add their own once at start (their mod initializer), with their namespace:
 * <pre>
 * VisualEffects.register("mymod:black_hole", new VisualEffects.Effect() {
 *     public void play(ServerLevel level, Vec3 at, VisualEffects.Params params) { ... }
 *     public int delay() { return 30; }   // ticks until an NPC appears or vanishes
 * });
 * </pre>
 * Parameters every effect may read (0 or null means its own default): {@code count} (how many particles),
 * {@code radius} (how far they spread) and {@code sound} (a sound id instead of its own, "none" for silence).
 */
public final class VisualEffects {
    private static final Map<String, Effect> EFFECTS = new ConcurrentHashMap<>();

    /** One effect, played on the server at a position (the feet of an NPC). */
    @FunctionalInterface
    public interface Effect {
        void play(ServerLevel level, Vec3 at, Params params);

        /** Ticks between the effect and an NPC appearing or vanishing (for effects that build up). */
        default int delay() { return 0; }
    }

    /** Optional settings of one use; 0 or null means the effect's own default. */
    public record Params(int count, double radius, String sound) {
        public static final Params DEFAULT = new Params(0, 0, null);

        public int count(int fallback) { return count > 0 ? count : fallback; }
        public double radius(double fallback) { return radius > 0 ? radius : fallback; }

        /** The sound to play instead of {@code fallback}; null for silence. */
        public Holder<SoundEvent> sound(Holder<SoundEvent> fallback) {
            if (sound == null || sound.isBlank()) return fallback;
            if (sound.equals("none")) return null;
            return Holder.direct(SoundEvent.createVariableRangeEvent(Identifier.parse(sound)));
        }
    }

    /**
     * One use of an effect, as written in a script ({@code "lightning"} or {@code {"id": "portal", "count": 80,
     * "delay": 20}}) or an NPC file. {@code delay} -1 takes the effect's own.
     */
    public record Use(String id, Params params, int delay) {
        /** "none", "" and null mean no effect (null result); an unknown id fails. */
        public static Use parse(Object spec) {
            if (spec == null) return null;
            if (spec instanceof Map<?, ?> map) {
                for (Object key : map.keySet())
                    if (!List.of("id", "count", "radius", "sound", "delay").contains(String.valueOf(key)))
                        throw new IllegalArgumentException("unknown effect setting " + key + " (use id, count, radius, sound, delay)");
                Object id = map.get("id");
                if (id == null) throw new IllegalArgumentException("an effect needs an id, for example {\"id\": \"portal\"}");
                Use base = parse(String.valueOf(id));
                if (base == null) return null;
                Object sound = map.get("sound");
                if (sound != null && !String.valueOf(sound).equals("none") && Identifier.tryParse(String.valueOf(sound)) == null)
                    throw new IllegalArgumentException("effect sound must be a sound id such as minecraft:entity.evoker.cast_spell");
                int count = integer(map.get("count"), "count"), delay = map.containsKey("delay") ? integer(map.get("delay"), "delay") : -1;
                double radius = number(map.get("radius"), "radius");
                if (count < 0 || count > 2000) throw new IllegalArgumentException("effect count must be between 0 and 2000");
                if (radius < 0 || radius > 32) throw new IllegalArgumentException("effect radius must be between 0 and 32");
                if (delay < -1 || delay > 20 * 60) throw new IllegalArgumentException("effect delay must be between 0 and 1200 ticks");
                return new Use(base.id(), new Params(count, radius, sound == null ? null : String.valueOf(sound)), delay);
            }
            String text = String.valueOf(spec).trim().toLowerCase(Locale.ROOT);
            if (text.isEmpty() || text.equals("none")) return null;
            String id = normalize(text);
            if (!EFFECTS.containsKey(id)) throw new IllegalArgumentException("unknown effect " + text + " (known: " + String.join(", ", ids()) + ")");
            return new Use(id, Params.DEFAULT, -1);
        }

        /** Plays it; returns the ticks until the NPC should appear or vanish. */
        public int play(ServerLevel level, Vec3 at) {
            Effect effect = EFFECTS.get(id);
            if (effect == null) return 0;
            effect.play(level, at, params);
            return delay >= 0 ? delay : Math.max(0, effect.delay());
        }

        private static int integer(Object value, String name) { return (int) number(value, name); }

        private static double number(Object value, String name) {
            if (value == null) return 0;
            if (value instanceof Number number) return number.doubleValue();
            try {
                return Double.parseDouble(String.valueOf(value).trim());
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("effect " + name + " must be a number");
            }
        }
    }

    private VisualEffects() { }

    /** Adds an effect; ids of other mods need their namespace ("mymod:black_hole"). Replaces one with the same id. */
    public static void register(String id, Effect effect) {
        if (id == null || effect == null) throw new IllegalArgumentException("effect id and effect are needed");
        String key = id.trim().toLowerCase(Locale.ROOT);
        if (!key.contains(":") || key.startsWith("cwp:") || key.startsWith("minecraft:") || Identifier.tryParse(key) == null)
            throw new IllegalArgumentException("effect ids of other mods look like mymod:name, not " + id);
        EFFECTS.put(key, effect);
    }

    /**
     * The load-time check of scripts and NPC files: like {@link Use#parse}, but ids of a mod that registered no
     * effect at all (not installed here, or a test without it) pass; they fail when played if still unknown.
     */
    public static void check(Object spec) {
        Object id = spec instanceof Map<?, ?> map ? map.get("id") : spec;
        String text = id == null ? "" : String.valueOf(id).trim().toLowerCase(Locale.ROOT);
        int colon = text.indexOf(':');
        if (colon > 0 && !text.startsWith("cwp:") && !EFFECTS.containsKey(text)) {
            String namespace = text.substring(0, colon + 1);
            if (EFFECTS.keySet().stream().noneMatch(known -> known.startsWith(namespace))) {
                if (spec instanceof Map<?, ?> map) {
                    Map<Object, Object> copy = new LinkedHashMap<>(map);
                    copy.put("id", "poof");
                    Use.parse(copy);
                }
                return;
            }
        }
        Use.parse(spec);
    }

    public static boolean exists(String id) { return id != null && EFFECTS.containsKey(normalize(id.trim().toLowerCase(Locale.ROOT))); }

    /** Every id, built-in ones first, then the others sorted. */
    public static List<String> ids() {
        List<String> builtIn = new ArrayList<>(), other = new ArrayList<>();
        for (String id : EFFECTS.keySet()) (id.contains(":") ? other : builtIn).add(id);
        Collections.sort(builtIn);
        Collections.sort(other);
        builtIn.addAll(other);
        return builtIn;
    }

    /** Plays an effect once (an unknown id fails). */
    public static void play(String id, ServerLevel level, Vec3 at, Params params) {
        Use use = Use.parse(id);
        if (use != null) new Use(use.id(), params == null ? Params.DEFAULT : params, -1).play(level, at);
    }

    private static String normalize(String id) { return id.startsWith("cwp:") ? id.substring(4) : id; }

    // ---- built-in effects ----

    private static void builtIn(String id, Effect effect) { EFFECTS.put(id, effect); }

    static {
        builtIn("lightning", (level, at, params) -> {
            LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.TRIGGERED);
            if (bolt != null) {
                bolt.setVisualOnly(true);
                bolt.setPos(at.x, at.y, at.z);
                level.addFreshEntity(bolt);
            }
            sound(level, at, params.sound(null), 1.0F, 1.0F);
        });
        builtIn("explosion", (level, at, params) -> {
            level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, at.x, at.y + 0.5, at.z, 1, 0, 0, 0, 0);
            burst(level, ParticleTypes.LARGE_SMOKE, at, params.count(20), params.radius(1.2), 0.05);
            sound(level, at, params.sound(SoundEvents.GENERIC_EXPLODE), 2.0F, 1.0F);
        });
        builtIn("smoke", (level, at, params) -> particles(ParticleTypes.LARGE_SMOKE, 40, 0.6, 0.02, SoundEvents.FIRE_EXTINGUISH, 0.6F).play(level, at, params));
        builtIn("poof", (level, at, params) -> particles(ParticleTypes.POOF, 30, 0.5, 0.05, (SoundEvent) null, 1).play(level, at, params));
        builtIn("portal", (level, at, params) -> {
            burst(level, ParticleTypes.PORTAL, at, params.count(90), params.radius(0.8), 0.6);
            burst(level, ParticleTypes.REVERSE_PORTAL, at, params.count(90) / 3, params.radius(0.8), 0.05);
            sound(level, at, params.sound(direct(SoundEvents.ENDERMAN_TELEPORT)), 1.0F, 1.0F);
        });
        builtIn("flame", (level, at, params) -> {
            burst(level, ParticleTypes.FLAME, at, params.count(50), params.radius(0.7), 0.06);
            burst(level, ParticleTypes.LAVA, at, Math.max(1, params.count(50) / 8), params.radius(0.7), 0);
            sound(level, at, params.sound(direct(SoundEvents.FIRECHARGE_USE)), 1.0F, 1.0F);
        });
        builtIn("soul_fire", (level, at, params) -> {
            burst(level, ParticleTypes.SOUL_FIRE_FLAME, at, params.count(50), params.radius(0.7), 0.05);
            burst(level, ParticleTypes.SOUL, at, Math.max(1, params.count(50) / 4), params.radius(0.7), 0.03);
            sound(level, at, params.sound(SoundEvents.SOUL_ESCAPE), 1.5F, 0.9F);
        });
        builtIn("end_rod", (level, at, params) -> particles(ParticleTypes.END_ROD, 40, 0.7, 0.08, SoundEvents.AMETHYST_BLOCK_CHIME, 1.2F).play(level, at, params));
        builtIn("totem", (level, at, params) -> particles(ParticleTypes.TOTEM_OF_UNDYING, 80, 0.6, 0.5, SoundEvents.TOTEM_USE, 0.6F).play(level, at, params));
        builtIn("dragon_breath", (level, at, params) -> particles(PowerParticleOption.create(ParticleTypes.DRAGON_BREATH, 1.0F), 60, 0.8, 0.03,
                SoundEvents.DRAGON_FIREBALL_EXPLODE, 0.5F).play(level, at, params));
        builtIn("firework", (level, at, params) -> {
            level.sendParticles(ColorParticleOption.create(ParticleTypes.FLASH, -1), at.x, at.y + 1.2, at.z, 1, 0, 0, 0, 0);
            burst(level, ParticleTypes.FIREWORK, at, params.count(70), params.radius(0.4), 0.25);
            sound(level, at, params.sound(direct(SoundEvents.FIREWORK_ROCKET_BLAST)), 1.5F, 1.0F);
        });
        builtIn("magic", (level, at, params) -> particles(ParticleTypes.WITCH, 50, 0.6, 0.1, SoundEvents.ILLUSIONER_MIRROR_MOVE, 1).play(level, at, params));
        builtIn("thunder", (level, at, params) -> sound(level, at, params.sound(direct(SoundEvents.LIGHTNING_BOLT_THUNDER)), 2.0F, 1.0F));
        builtIn("explosion_sound", (level, at, params) -> sound(level, at, params.sound(SoundEvents.GENERIC_EXPLODE), 2.0F, 1.0F));
        builtIn("teleport_sound", (level, at, params) -> sound(level, at, params.sound(direct(SoundEvents.ENDERMAN_TELEPORT)), 1.0F, 1.0F));
        builtIn("sound", (level, at, params) -> sound(level, at, params.sound(null), 1.0F, 1.0F));
    }

    /** Particles around the body plus a sound. */
    private static Effect particles(ParticleOptions particle, int count, double radius, double speed, SoundEvent sound, float volume) {
        return particles(particle, count, radius, speed, sound == null ? null : direct(sound), volume);
    }

    private static Effect particles(ParticleOptions particle, int count, double radius, double speed, Holder<SoundEvent> sound, float volume) {
        return (level, at, params) -> {
            burst(level, particle, at, params.count(count), params.radius(radius), speed);
            sound(level, at, params.sound(sound), volume, 1.0F);
        };
    }

    /** {@code count} particles spread {@code radius} around the middle of a person standing at {@code at}. */
    public static void burst(ServerLevel level, ParticleOptions particle, Vec3 at, int count, double radius, double speed) {
        if (count <= 0) return;
        level.sendParticles(particle, at.x, at.y + 1.0, at.z, count, radius, radius * 1.3, radius, speed);
    }

    public static void sound(ServerLevel level, Vec3 at, Holder<SoundEvent> sound, float volume, float pitch) {
        if (sound != null) level.playSound(null, at.x, at.y, at.z, sound, SoundSource.NEUTRAL, volume, pitch);
    }

    private static Holder<SoundEvent> direct(SoundEvent sound) { return Holder.direct(sound); }

    /** For checks and tests: the settings a use was parsed into. */
    public static Map<String, Object> describe(Use use) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", use.id());
        out.put("count", use.params().count());
        out.put("radius", use.params().radius());
        out.put("sound", use.params().sound());
        out.put("delay", use.delay());
        return out;
    }
}
