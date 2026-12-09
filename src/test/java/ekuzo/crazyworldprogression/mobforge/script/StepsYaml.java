package ekuzo.crazyworldprogression.mobforge.script;

import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Tests only: reads {@code id} and a list of {@code command: inputs} maps (what MobScriptYaml.encode writes). */
final class StepsYaml {
    private static final MobScriptYaml COMMANDS = new MobScriptYaml();

    private StepsYaml() { }

    @SuppressWarnings("unchecked")
    static MobScript decode(String yaml) {
        Object root = new Load(LoadSettings.builder().build()).loadFromString(yaml);
        if (!(root instanceof Map<?, ?> map) || !(map.get("steps") instanceof List<?> raw))
            throw new IllegalArgumentException("steps must be a list");
        List<MobScript.Step> steps = new ArrayList<>();
        for (Object item : raw) {
            if (!(item instanceof Map<?, ?> step) || step.size() != 1) throw new IllegalArgumentException("Invalid step");
            String name = String.valueOf(step.keySet().iterator().next());
            Object body = step.get(name);
            Map<String, Object> inputs;
            if (body instanceof Map<?, ?> fields) inputs = (Map<String, Object>) fields;
            else if (Boolean.TRUE.equals(body)) inputs = Map.of();
            else throw new IllegalArgumentException(name + " needs named inputs");
            steps.add(COMMANDS.command(name, inputs));
        }
        return new MobScript(String.valueOf(map.get("id")), steps);
    }
}
