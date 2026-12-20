package ekuzo.crazyworldprogression.admin;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.config.ConfigData;
import net.minecraft.server.MinecraftServer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shown names of things built in the panel whose own data has no name (pockets, buildings, scripts, anomalies …).
 * Their ID was made from the first name and never changes; the name can. Saved in config/cwp/data/admin_names.json.
 * Any module can use it for its own kinds.
 */
public final class AdminNames {
    private AdminNames() { }

    private static final class Data extends ConfigData {
        static final Codec<Data> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.unboundedMap(Codec.STRING, Codec.STRING).optionalFieldOf("names", Map.of()).forGetter(data -> data.names)
        ).apply(instance, Data::new));
        static final Type<Data> TYPE = new Type<>("admin_names", CODEC, Data::new);
        /** "kind|id" -> name. */
        final Map<String, String> names = new LinkedHashMap<>();
        Data() { }
        Data(Map<String, String> names) { this.names.putAll(names); }
    }

    private static Data data() { return ConfigData.get(Data.TYPE); }

    /** The shown name, or {@code fallback} when none was set (things made before names existed). */
    public static String get(MinecraftServer server, String kind, String id, String fallback) {
        String name = data().names.get(kind + "|" + id);
        return name == null || name.isBlank() ? fallback : name;
    }

    public static void set(MinecraftServer server, String kind, String id, String name) {
        Data data = data();
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) data.names.remove(kind + "|" + id);
        else data.names.put(kind + "|" + id, clean);
        data.setDirty();
    }

    public static void remove(MinecraftServer server, String kind, String id) {
        set(server, kind, id, "");
    }
}
