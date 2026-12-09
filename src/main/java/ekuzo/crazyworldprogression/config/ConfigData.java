package ekuzo.crazyworldprogression.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Definitions built for a server (loot pools, fishing, mob loot, recipes, smithing and reforge tiers), kept as one
 * JSON file each in config/cwp/data instead of in the world, so they can be versioned, compared and shipped. They
 * are shared by every world of this game folder, like quests, NPCs and MobForge files.
 * <p>
 * Works like Minecraft's saved data: change the values, then {@link #setDirty()}; dirty files are written at the end
 * of the tick and when the server stops. A file that cannot be read is never overwritten; its content stays empty
 * until it is fixed and reloaded.
 */
public abstract class ConfigData {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Map<Type<?>, ConfigData> LOADED = new LinkedHashMap<>();

    private boolean dirty;
    /** True when the file could not be read: then it is left as it is. */
    private boolean broken;

    /** One file: config/cwp/data/NAME.json, written with {@code codec}; {@code empty} makes the value without a file. */
    public record Type<T extends ConfigData>(String name, Codec<T> codec, Supplier<T> empty) { }

    public void setDirty() { dirty = true; }

    public boolean isDirty() { return dirty; }

    public static Path folder() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve("cwp").resolve("data");
        } catch (RuntimeException | LinkageError exception) {
            // Unit tests run without Fabric Loader.
            return Path.of("config", "cwp", "data");
        }
    }

    /** The values of this file, read on first use. */
    @SuppressWarnings("unchecked")
    public static synchronized <T extends ConfigData> T get(Type<T> type) {
        ConfigData loaded = LOADED.get(type);
        if (loaded == null) {
            loaded = read(type);
            LOADED.put(type, loaded);
        }
        return (T) loaded;
    }

    private static <T extends ConfigData> T read(Type<T> type) {
        Path file = file(type);
        if (!Files.isRegularFile(file)) return type.empty().get();
        try {
            JsonElement json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            return type.codec().parse(JsonOps.INSTANCE, json).getOrThrow();
        } catch (IOException | RuntimeException exception) {
            CrazyWorldProgression.LOGGER.error("Could not read {}; it stays empty and is not overwritten until it is fixed "
                    + "(then /cwp reload): {}", file, exception.getMessage());
            T empty = type.empty().get();
            ((ConfigData) empty).broken = true;
            return empty;
        }
    }

    /** Writes every changed file. */
    public static synchronized void flush() {
        for (var entry : LOADED.entrySet()) {
            ConfigData data = entry.getValue();
            if (!data.dirty) continue;
            data.dirty = false;
            if (data.broken) {
                CrazyWorldProgression.LOGGER.warn("Not saving {}: the file could not be read, fix it first",
                        file(entry.getKey()));
                continue;
            }
            write(entry.getKey(), data);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends ConfigData> void write(Type<T> type, ConfigData data) {
        Path file = file(type);
        try {
            Files.createDirectories(file.getParent());
            JsonElement json = type.codec().encodeStart(JsonOps.INSTANCE, (T) data).getOrThrow();
            Path temporary = Files.createTempFile(file.getParent(), type.name() + "-", ".tmp");
            try {
                Files.writeString(temporary, GSON.toJson(json) + "\n", StandardCharsets.UTF_8);
                try {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException | RuntimeException exception) {
            data.dirty = true;
            CrazyWorldProgression.LOGGER.error("Could not save {}: {}", file, exception.getMessage());
        }
    }

    /** Saves changes, then reads every file again on next use (after editing them by hand). */
    public static synchronized void reload() {
        flush();
        LOADED.clear();
    }

    private static Path file(Type<?> type) {
        return folder().resolve(type.name() + ".json");
    }

    /** Writes changes at the end of each tick; a new world (or server) reads the files again. */
    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> flush());
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> reload());
    }
}
