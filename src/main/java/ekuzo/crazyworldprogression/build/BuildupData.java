package ekuzo.crazyworldprogression.build;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.config.ConfigData;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The server buildup mode's state, in config/cwp/data/buildup.json: whether it is on, and the game rule values it
 * replaced (rule id -> value as text), so turning it off puts back exactly what was there before.
 */
public final class BuildupData extends ConfigData {
    static final Codec<BuildupData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.BOOL.optionalFieldOf("active", false).forGetter(data -> data.active),
            Codec.unboundedMap(Codec.STRING, Codec.STRING).optionalFieldOf("saved_rules", Map.of())
                    .forGetter(data -> data.savedRules)
    ).apply(instance, BuildupData::new));
    public static final Type<BuildupData> TYPE = new Type<>("buildup", CODEC, BuildupData::new);

    private boolean active;
    private final Map<String, String> savedRules = new LinkedHashMap<>();

    public BuildupData() { }

    BuildupData(boolean active, Map<String, String> savedRules) {
        this.active = active;
        this.savedRules.putAll(savedRules);
    }

    public boolean active() { return active; }

    /** The rule values from before buildup mode (empty while it is off). */
    public Map<String, String> savedRules() { return Map.copyOf(savedRules); }

    /**
     * Turns buildup mode on, remembering the current value of each rule it is about to change. A rule already
     * remembered keeps its first value, so applying the mode again (after a restart) never saves its own values.
     */
    public void begin(Map<String, String> currentRules) {
        active = true;
        currentRules.forEach(savedRules::putIfAbsent);
        setDirty();
    }

    /** Turns buildup mode off and hands back the remembered rule values to restore. */
    public Map<String, String> end() {
        Map<String, String> restore = new LinkedHashMap<>(savedRules);
        active = false;
        savedRules.clear();
        setDirty();
        return restore;
    }
}
