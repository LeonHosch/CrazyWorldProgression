package ekuzo.crazyworldprogression.progression.skilltrees;

import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public record SkillTreeDefinition(
        Identifier id,
        String name,
        String germanName,
        String icon,
        SkillTreeType type,
        int priority,
        List<SkillNode> skills
) {
    // Resolve a client-requested node ID inside this immutable tree definition.
    public SkillNode findSkill(String skillId) {
        return skills.stream().filter(skill -> skill.id().equals(skillId)).findFirst().orElse(null);
    }

    // Build the namespaced storage key that prevents equal node IDs in different trees from colliding.
    public String persistedKey(SkillNode skill) {
        return id + "/" + skill.id();
    }

    public enum SkillTreeType { GLOBAL, PERSONAL }

    public record SkillNode(
            String id,
            String name,
            String germanName,
            String description,
            String germanDescription,
            String icon,
            List<String> previous,
            int following,
            List<String> stats,
            Map<Identifier, Long> costs,
            Map<String, Integer> requires
    ) {
        // Preserve YAML cost order for predictable GUI rendering and reject reward-like negative costs.
        public SkillNode {
            costs = Collections.unmodifiableMap(new LinkedHashMap<>(costs));
            requires = Collections.unmodifiableMap(new LinkedHashMap<>(requires));
            if (costs.values().stream().anyMatch(value -> value < 0L)) {
                throw new IllegalArgumentException("Skill costs must not be negative");
            }
        }

        public SkillNode(String id, String name, String germanName, String description, String germanDescription,
                         String icon, List<String> previous, int following, List<String> stats, Map<Identifier, Long> costs) {
            this(id, name, germanName, description, germanDescription, icon, previous, following, stats, costs, Map.of());
        }
    }
}
