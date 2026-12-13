package ekuzo.crazyworldprogression.npc;

import ekuzo.crazyworldprogression.config.DefinitionFolder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One NPC from config/cwp/npcs/ID.yml:
 * <pre>
 * id: gate_guard
 * name: Gate Guard
 * skin: echelon:textures/entity/npc/guard.png   # empty: a default player skin
 * slim: false
 * dialog: guard_intro
 * mode: normal                                  # normal, escort, follow or mortal
 * reputation: true                              # players collect reputation with it (0 to 1000),
 *                                               # or {min: -100, max: 500} for other bounds
 * health: 40
 * body: echelon-core:brazier_witch                # optional: looks like this mob (entity id, MobForge
 *                                               # definition or template); skin and equipment are not shown
 * spawn_effect: lightning                       # optional: played where it appears (see VisualEffects)
 * despawn_effect: poof                          # optional: played where it is removed
 * equipment:
 *   mainhand: minecraft:iron_sword
 *   head: minecraft:iron_helmet
 * </pre>
 */
public record NpcDefinition(String id, String name, String skin, boolean slim, String dialog, String mode,
                            double health, Map<String, String> equipment, Reputation reputation, String body,
                            String spawnEffect, String despawnEffect) {
    public static final List<String> SLOTS = List.of("mainhand", "offhand", "head", "chest", "legs", "feet");

    public NpcDefinition {
        equipment = Map.copyOf(equipment);
    }

    /** Whether players collect reputation with the NPC, and its bounds (a new player starts at 0, clamped). */
    public record Reputation(boolean enabled, long min, long max) {
        public static final Reputation OFF = new Reputation(false, 0, 0);
        public static final long DEFAULT_MAX = 1000;

        public long clamp(long value) { return Math.max(min, Math.min(max, value)); }

        static Reputation parse(Object value) {
            if (value == null || value instanceof Boolean flag && !flag) return OFF;
            if (value instanceof Boolean || "true".equals(String.valueOf(value).trim())) return new Reputation(true, 0, DEFAULT_MAX);
            Map<String, Object> fields = DefinitionFolder.map(value, "reputation");
            long min = DefinitionFolder.integer(fields, "min", 0), max = DefinitionFolder.integer(fields, "max", (int) DEFAULT_MAX);
            if (min > 0 || max < 0 || min >= max) throw new IllegalArgumentException("reputation needs min <= 0 <= max and min < max");
            return new Reputation(true, min, max);
        }
    }

    public static NpcDefinition parse(Map<String, Object> fields) {
        String id = DefinitionFolder.id(fields);
        String mode = DefinitionFolder.string(fields, "mode", "normal").trim().toLowerCase(java.util.Locale.ROOT);
        NpcSettings.preset(mode, NpcSettings.NORMAL); // fails on an unknown mode
        double health = DefinitionFolder.decimal(fields, "health", 20);
        if (health <= 0 || health > 100_000) throw new IllegalArgumentException("health must be between 0 and 100000");
        Map<String, String> equipment = new LinkedHashMap<>();
        DefinitionFolder.map(fields.get("equipment"), "equipment").forEach((slot, item) -> {
            if (!SLOTS.contains(slot)) throw new IllegalArgumentException("unknown equipment slot " + slot + " (use " + String.join(", ", SLOTS) + ")");
            if (item != null && !String.valueOf(item).isBlank()) equipment.put(slot, String.valueOf(item).trim());
        });
        String skin = DefinitionFolder.string(fields, "skin", "").trim();
        if (!skin.isEmpty() && !skin.matches("[a-z0-9_.\\-]+:[a-z0-9_.\\-/]+"))
            throw new IllegalArgumentException("skin must be a texture id such as mymod:textures/entity/npc/guard.png");
        String body = DefinitionFolder.string(fields, "body", "").trim().toLowerCase(java.util.Locale.ROOT);
        if (!body.isEmpty() && !body.matches("([a-z0-9_.\\-]+:)?[a-z0-9_.\\-/]+"))
            throw new IllegalArgumentException("body must be an entity id such as echelon-core:brazier_witch");
        String spawnEffect = effect(fields, "spawn_effect"), despawnEffect = effect(fields, "despawn_effect");
        return new NpcDefinition(id, DefinitionFolder.string(fields, "name", id), skin,
                DefinitionFolder.bool(fields, "slim", false), DefinitionFolder.string(fields, "dialog", "").trim(),
                mode, health, equipment, Reputation.parse(fields.get("reputation")), body, spawnEffect, despawnEffect);
    }

    /** An effect id; unknown ones fail when the file loads. */
    private static String effect(Map<String, Object> fields, String key) {
        String id = DefinitionFolder.string(fields, key, "").trim().toLowerCase(java.util.Locale.ROOT);
        try {
            ekuzo.crazyworldprogression.api.effects.VisualEffects.check(id);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(key + ": " + exception.getMessage());
        }
        return id.equals("none") ? "" : id;
    }

    /** The settings a freshly spawned copy starts with. */
    public NpcSettings settings() { return NpcSettings.preset(mode, NpcSettings.NORMAL); }
}
