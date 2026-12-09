package ekuzo.crazyworldprogression.content;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One piece of content in a content pack: its kind (such as loot_pool), its ID and its files by extension
 * ("json", "yml", "mfs", "nbt"). Only definitions travel in packs, never player progress.
 */
public record ContentEntry(String kind, String id, Map<String, byte[]> files) {
    public ContentEntry {
        files = Map.copyOf(files);
    }

    public static ContentEntry text(String kind, String id, String extension, String text) {
        return new ContentEntry(kind, id, Map.of(extension, text.getBytes(StandardCharsets.UTF_8)));
    }

    public String text(String extension) {
        byte[] bytes = files.get(extension);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    public byte[] bytes(String extension) { return files.get(extension); }

    /** This entry with another ID and one file replaced. */
    public ContentEntry with(String newId, String extension, String text) {
        Map<String, byte[]> copy = new LinkedHashMap<>(files);
        copy.put(extension, text.getBytes(StandardCharsets.UTF_8));
        return new ContentEntry(kind, newId, copy);
    }

    /** True when both hold byte-identical files. */
    public boolean sameBytes(ContentEntry other) {
        if (other == null || !files.keySet().equals(other.files.keySet())) return false;
        for (var file : files.entrySet()) if (!Arrays.equals(file.getValue(), other.files.get(file.getKey()))) return false;
        return true;
    }

    public String key() { return kind + " " + id; }
}
