package ekuzo.crazyworldprogression.buildings;

import com.google.gson.JsonObject;
import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentEntry;
import ekuzo.crazyworldprogression.content.ContentRefs;
import ekuzo.crazyworldprogression.content.ContentSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Saved buildings (their size and author as JSON, their blocks as the structure .nbt) as a content pack section. */
public final class BuildingContent extends ContentSection {
    private BuildingContent() { super("building", "buildings"); }

    public static ContentSection buildings() { return new BuildingContent(); }

    @Override public boolean enabled() { return CwpModule.PORTALS.enabled(); }

    @Override public List<ContentEntry> exportAll(MinecraftServer server, List<String> notes) throws IOException {
        List<ContentEntry> entries = new ArrayList<>();
        for (BuildingService.BuildingInfo building : BuildingService.buildings(server)) entries.add(entry(server, building));
        return entries;
    }

    @Override public ContentEntry export(MinecraftServer server, String id) throws IOException {
        Identifier parsed = Identifier.tryParse(id);
        BuildingService.BuildingInfo building = parsed == null ? null : BuildingService.building(server, parsed);
        return building == null ? null : entry(server, building);
    }

    private ContentEntry entry(MinecraftServer server, BuildingService.BuildingInfo building) throws IOException {
        JsonObject json = new JsonObject();
        json.addProperty("id", building.id().toString());
        json.addProperty("size_x", building.sizeX());
        json.addProperty("size_y", building.sizeY());
        json.addProperty("size_z", building.sizeZ());
        json.addProperty("author", building.author());
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("json", CodecSection.GSON.toJson(json).getBytes(StandardCharsets.UTF_8));
        Path blocks = structurePath(server, building.id());
        // A building created by name but never saved has no blocks yet.
        if (Files.isRegularFile(blocks)) files.put("nbt", Files.readAllBytes(blocks));
        return new ContentEntry(kind(), building.id().toString(), files);
    }

    @Override public String readId(String baseName, ContentEntry entry) {
        return CodecSection.json(entry).get("id").getAsString();
    }

    @Override public ContentEntry rewrite(ContentEntry entry, String newId, ContentRefs.Mapper mapper) {
        JsonObject json = CodecSection.json(entry);
        json.addProperty("id", newId);
        return entry.with(newId, "json", CodecSection.GSON.toJson(json));
    }

    @Override public void check(MinecraftServer server, ContentEntry entry) {
        JsonObject json = CodecSection.json(entry);
        Identifier.parse(json.get("id").getAsString());
        for (String field : List.of("size_x", "size_y", "size_z", "author"))
            if (json.get(field) == null) throw new IllegalArgumentException("has no " + field);
        boolean empty = json.get("size_x").getAsInt() == 0 && json.get("size_y").getAsInt() == 0 && json.get("size_z").getAsInt() == 0;
        if (!empty && entry.bytes("nbt") == null) throw new IllegalArgumentException("has no blocks (.nbt file)");
    }

    @Override public void write(MinecraftServer server, List<ContentEntry> entries, List<String> notes) throws IOException {
        for (ContentEntry entry : entries) {
            JsonObject json = CodecSection.json(entry);
            Identifier id = Identifier.parse(entry.id());
            byte[] blocks = entry.bytes("nbt");
            if (blocks != null) {
                Path destination = structurePath(server, id);
                Files.createDirectories(destination.getParent());
                Files.write(destination, blocks);
                server.getStructureManager().remove(BuildingService.structureId(id));
            }
            try {
                BuildingService.register(server, id, json.get("size_x").getAsInt(), json.get("size_y").getAsInt(),
                        json.get("size_z").getAsInt(), json.get("author").getAsString());
            } catch (RuntimeException exception) {
                notes.add("Not imported building " + id + ": " + exception.getMessage());
            }
        }
    }

    @Override public boolean same(ContentEntry a, ContentEntry b) {
        return CodecSection.json(a).equals(CodecSection.json(b)) && Arrays.equals(a.bytes("nbt"), b.bytes("nbt"));
    }

    static Path structurePath(MinecraftServer server, Identifier id) throws IOException {
        Identifier structure = BuildingService.structureId(id);
        Path generated = server.getWorldPath(LevelResource.GENERATED_DIR).toAbsolutePath().normalize();
        Path path = generated.resolve(structure.getNamespace()).resolve("structure").resolve(structure.getPath() + ".nbt").normalize();
        if (!path.startsWith(generated)) throw new IOException("Unsafe structure path for " + id);
        return path;
    }
}
