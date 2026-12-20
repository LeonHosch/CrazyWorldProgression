package ekuzo.crazyworldprogression.config;

import ekuzo.crazyworldprogression.quest.QuestFiles;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Reading and writing the YAML files of one definition folder (NPCs, dialogs, ...) for the admin panel's editors:
 * the raw text for a file editor, the fields as a map for a form, and saving either. Every save is parsed as a
 * definition first, so a broken file is never written; after writing, the folder is reloaded.
 */
public final class DefinitionFiles<T> {
    public static final int MAX_SOURCE_LENGTH = 65_536;
    private final DefinitionFolder<T> folder;
    private final Function<T, String> idOf;
    private final Consumer<MinecraftServer> reload;

    public DefinitionFiles(DefinitionFolder<T> folder, Function<T, String> idOf, Consumer<MinecraftServer> reload) {
        this.folder = folder;
        this.idOf = idOf;
        this.reload = reload;
    }

    /** The definition's file, or where a new one with this ID is written. */
    public Path file(String id) {
        Path loaded = folder.file(id);
        return loaded != null ? loaded : folder.directory().resolve(id + ".yml");
    }

    public boolean exists(String id) {
        return validId(id) && (folder.get(id) != null || Files.isRegularFile(file(id)));
    }

    /** The file's text, or {@code fallback} when there is no file yet. */
    public String source(String id, String fallback) {
        Path file = file(id);
        try {
            if (Files.isRegularFile(file)) return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not read " + file.getFileName() + ": " + exception.getMessage(), exception);
        }
        return fallback;
    }

    /** The file's fields in file order (empty when there is no file or it does not parse as YAML). */
    public Map<String, Object> fields(String id) {
        try {
            return QuestFiles.load(source(id, ""));
        } catch (RuntimeException exception) {
            return new LinkedHashMap<>();
        }
    }

    /** Checks the text as the definition {@code id} (the id must stay the same) and writes it, then reloads. */
    public T save(MinecraftServer server, String id, String text) {
        if (!validId(id)) throw new IllegalArgumentException("Invalid id: " + id);
        if (text == null || text.length() > MAX_SOURCE_LENGTH)
            throw new IllegalArgumentException("The file is missing or longer than " + MAX_SOURCE_LENGTH + " characters");
        T parsed;
        try {
            parsed = folder.parse(text, id);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Not saved: " + message(exception), exception);
        }
        if (!idOf.apply(parsed).equals(id))
            throw new IllegalArgumentException("Not saved: the id must stay " + id + " (make a new one for another id)");
        Path file = file(id);
        try {
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temporary, text, StandardCharsets.UTF_8);
            Files.move(temporary, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not write " + file.getFileName() + ": " + exception.getMessage(), exception);
        }
        reload.accept(server);
        return parsed;
    }

    /** Saves the fields, rewritten as YAML (comments in the file are not kept); id comes first. */
    public T save(MinecraftServer server, String id, Map<String, Object> fields) {
        Map<String, Object> copy = new LinkedHashMap<>();
        copy.put("id", id);
        fields.forEach((key, value) -> { if (!key.equals("id")) copy.put(key, value); });
        return save(server, id, QuestFiles.dump(copy));
    }

    /** Deletes the definition's file and reloads. */
    public void delete(MinecraftServer server, String id) {
        Path file = folder.file(id);
        if (file == null) throw new IllegalArgumentException("Unknown id: " + id);
        try {
            Files.deleteIfExists(file);
        } catch (IOException exception) {
            throw new IllegalStateException("Could not delete " + file.getFileName() + ": " + exception.getMessage(), exception);
        }
        reload.accept(server);
    }

    public static boolean validId(String id) {
        return id != null && DefinitionFolder.SAFE_ID.matcher(id).matches() && !id.contains("/");
    }

    private static String message(Throwable exception) {
        Throwable cause = exception;
        while (cause.getCause() != null && cause.getMessage() == null) cause = cause.getCause();
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }
}
