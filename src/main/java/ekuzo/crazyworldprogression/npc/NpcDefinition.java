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
 * health: 40
 * equipment:
 *   mainhand: minecraft:iron_sword
 *   head: minecraft:iron_helmet
 * </pre>
 */
public record NpcDefinition(String id, String name, String skin, boolean slim, String dialog, String mode,
                            double health, Map<String, String> equipment) {
    public static final List<String> SLOTS = List.of("mainhand", "offhand", "head", "chest", "legs", "feet");

    public NpcDefinition {
        equipment = Map.copyOf(equipment);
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
        return new NpcDefinition(id, DefinitionFolder.string(fields, "name", id), skin,
                DefinitionFolder.bool(fields, "slim", false), DefinitionFolder.string(fields, "dialog", "").trim(),
                mode, health, equipment);
    }

    /** The settings a freshly spawned copy starts with. */
    public NpcSettings settings() { return NpcSettings.preset(mode, NpcSettings.NORMAL); }
}
