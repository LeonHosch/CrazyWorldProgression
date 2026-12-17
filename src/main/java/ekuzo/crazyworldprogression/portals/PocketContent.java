package ekuzo.crazyworldprogression.portals;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.content.CodecSection;
import ekuzo.crazyworldprogression.content.ContentEntry;
import ekuzo.crazyworldprogression.content.ContentRefs;
import ekuzo.crazyworldprogression.content.ContentSection;
import ekuzo.crazyworldprogression.content.JsonPaths;
import ekuzo.crazyworldprogression.mobforge.MobForge;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pockets (their blocks, size, spawn, where they were built and their scripts) and portals as content pack
 * sections. A pocket is rebuilt in a free workshop where it was built, so the coordinates of its scripts and of the
 * portals placed inside it stay right. Portals keep only placements inside pockets; a portal standing in the normal
 * world arrives unplaced, to be placed on the new server.
 */
public final class PocketContent {
    private PocketContent() { }

    public static ContentSection pockets() { return new Pockets(); }

    public static ContentSection portals() { return new Portals(); }

    static final class Pockets extends ContentSection {
        /** Scripts to attach once the scripts are imported (they come after pockets). */
        private final Map<Identifier, List<String>> pendingScripts = new LinkedHashMap<>();

        Pockets() { super("pocket", "pockets"); }

        @Override public boolean enabled() { return CwpModule.PORTALS.enabled(); }

        @Override public List<ContentEntry> exportAll(MinecraftServer server, List<String> notes) throws IOException {
            List<ContentEntry> entries = new ArrayList<>();
            for (PortalTemplateService.TemplateInfo template : PortalTemplateService.templates(server)) {
                try {
                    entries.add(entry(server, template));
                } catch (IllegalStateException | IllegalArgumentException | IOException exception) {
                    notes.add("Skipped pocket " + template.id() + ": " + exception.getMessage());
                }
            }
            return entries;
        }

        @Override public ContentEntry export(MinecraftServer server, String id) throws IOException {
            Identifier parsed = Identifier.tryParse(id);
            PortalTemplateService.TemplateInfo template = parsed == null ? null : PortalTemplateService.template(server, parsed);
            return template == null ? null : entry(server, template);
        }

        @Override public boolean taken(MinecraftServer server, String id) {
            Identifier parsed = Identifier.tryParse(id);
            return parsed != null && (PocketEditorService.exists(server, parsed) || PortalTemplateService.template(server, parsed) != null);
        }

        private ContentEntry entry(MinecraftServer server, PortalTemplateService.TemplateInfo template) throws IOException {
            Identifier id = template.id();
            if (PocketCaptures.capturing(server, id))
                throw new IllegalStateException("it is being saved; try again in a moment");
            if (PocketEditorService.autoSaveStatus(server, id).startsWith("Build changes are waiting"))
                throw new IllegalStateException("it has unsaved build changes; leave its workshop so they save");
            Path blocks = structurePath(server, id);
            if (!Files.isRegularFile(blocks)) throw new IllegalStateException("its blocks were never saved");
            PocketEditorData editorData = PocketEditorData.get(server);
            BlockPos origin = editorData.captureOrigin(id);
            BlockPos entry = editorData.entry(id);
            if (origin == null) origin = entry == null ? new BlockPos(0, 64, 0)
                    : entry.offset(-template.spawnX(), -template.spawnY(), -template.spawnZ());
            if (entry == null) entry = origin.offset(template.spawnX(), template.spawnY(), template.spawnZ());
            JsonObject json = new JsonObject();
            json.addProperty("id", id.toString());
            json.addProperty("size_x", template.sizeX());
            json.addProperty("size_y", template.sizeY());
            json.addProperty("size_z", template.sizeZ());
            json.addProperty("spawn_x", template.spawnX());
            json.addProperty("spawn_y", template.spawnY());
            json.addProperty("spawn_z", template.spawnZ());
            json.addProperty("author", template.author());
            json.add("capture_origin", position(origin));
            json.add("entry", position(entry));
            JsonArray scripts = new JsonArray();
            for (String script : PocketEditorService.scripts(server, id)) scripts.add(script);
            json.add("scripts", scripts);
            Map<String, byte[]> files = new LinkedHashMap<>();
            files.put("json", CodecSection.GSON.toJson(json).getBytes(StandardCharsets.UTF_8));
            files.put("nbt", Files.readAllBytes(blocks));
            return new ContentEntry(kind(), id.toString(), files);
        }

        @Override public String readId(String baseName, ContentEntry entry) {
            return CodecSection.json(entry).get("id").getAsString();
        }

        @Override public ContentEntry rewrite(ContentEntry entry, String newId, ContentRefs.Mapper mapper) {
            JsonObject json = CodecSection.json(entry);
            json.addProperty("id", newId);
            JsonPaths.replace(json, "scripts", script -> mapper.map("script", script));
            return entry.with(newId, "json", CodecSection.GSON.toJson(json));
        }

        @Override public void check(MinecraftServer server, ContentEntry entry) {
            JsonObject json = CodecSection.json(entry);
            Identifier.parse(json.get("id").getAsString());
            for (String field : List.of("size_x", "size_y", "size_z", "spawn_x", "spawn_y", "spawn_z", "author",
                    "capture_origin", "entry"))
                if (json.get(field) == null) throw new IllegalArgumentException("has no " + field);
            if (entry.bytes("nbt") == null) throw new IllegalArgumentException("has no blocks (.nbt file)");
        }

        @Override public void write(MinecraftServer server, List<ContentEntry> entries, List<String> notes) throws IOException {
            for (ContentEntry entry : entries) {
                JsonObject json = CodecSection.json(entry);
                Identifier id = Identifier.parse(entry.id());
                try {
                    PortalTemplateData.PortalTemplate template = new PortalTemplateData.PortalTemplate(id,
                            json.get("size_x").getAsInt(), json.get("size_y").getAsInt(), json.get("size_z").getAsInt(),
                            json.get("spawn_x").getAsInt(), json.get("spawn_y").getAsInt(), json.get("spawn_z").getAsInt(),
                            json.get("author").getAsString());
                    Path file = structurePath(server, id);
                    Files.createDirectories(file.getParent());
                    Files.write(file, entry.bytes("nbt"));
                    server.getStructureManager().remove(id);
                    // A snapshot of the pocket this one replaces must not be built from; the next save writes one.
                    PocketSnapshots.forget(server, id);
                    PortalTemplateData.get(server).put(template);
                    // The workshop is rebuilt where the pocket was built, so script and portal coordinates stay right.
                    PocketEditorService.importEditor(server, id, blockPos(json.getAsJsonObject("capture_origin")),
                            blockPos(json.getAsJsonObject("entry")));
                    List<String> scripts = new ArrayList<>();
                    if (json.get("scripts") instanceof JsonArray array) for (JsonElement script : array) scripts.add(script.getAsString());
                    if (!scripts.isEmpty()) pendingScripts.put(id, scripts);
                } catch (RuntimeException exception) {
                    notes.add("Not imported pocket " + id + ": " + exception.getMessage());
                }
            }
        }

        @Override public void finish(MinecraftServer server, List<String> notes) {
            for (var pocket : pendingScripts.entrySet())
                for (String script : pocket.getValue()) {
                    if (MobForge.SCRIPTS.get(script).isEmpty()) notes.add("Pocket " + pocket.getKey() + ": script " + script + " is missing");
                    else PocketEditorService.attachScript(server, pocket.getKey(), script);
                }
            pendingScripts.clear();
        }

        @Override public boolean same(ContentEntry a, ContentEntry b) {
            return CodecSection.json(a).equals(CodecSection.json(b)) && Arrays.equals(a.bytes("nbt"), b.bytes("nbt"));
        }
    }

    static final class Portals extends ContentSection {
        Portals() { super("portal", "portals"); }

        @Override public boolean enabled() { return CwpModule.PORTALS.enabled(); }

        @Override public List<ContentEntry> exportAll(MinecraftServer server, List<String> notes) {
            List<ContentEntry> entries = new ArrayList<>();
            for (PortalDefinition portal : PortalService.portals(server)) entries.add(entry(server, portal));
            return entries;
        }

        @Override public ContentEntry export(MinecraftServer server, String id) {
            Identifier parsed = Identifier.tryParse(id);
            PortalDefinition portal = parsed == null ? null : PortalService.portal(server, parsed);
            return portal == null ? null : entry(server, portal);
        }

        private ContentEntry entry(MinecraftServer server, PortalDefinition portal) {
            JsonObject json = new JsonObject();
            json.addProperty("id", portal.id().toString());
            json.add("definition", PortalDefinition.CODEC.encodeStart(JsonOps.INSTANCE, portal).getOrThrow());
            JsonObject locations = new JsonObject();
            PortalService.locations(server, portal.id()).forEach((name, location) -> {
                Identifier pocket = PocketEditorService.pocketForDimension(server, location.dimension());
                if (pocket == null) return;
                JsonObject point = new JsonObject();
                point.addProperty("pocket", pocket.toString());
                point.addProperty("x", location.x());
                point.addProperty("y", location.y());
                point.addProperty("z", location.z());
                locations.add(name, point);
            });
            json.add("locations", locations);
            return ContentEntry.text(kind(), portal.id().toString(), "json", CodecSection.GSON.toJson(json));
        }

        @Override public String readId(String baseName, ContentEntry entry) {
            return CodecSection.json(entry).get("id").getAsString();
        }

        @Override public ContentEntry rewrite(ContentEntry entry, String newId, ContentRefs.Mapper mapper) {
            JsonObject json = CodecSection.json(entry);
            json.addProperty("id", newId);
            if (json.get("definition") instanceof JsonObject definition) definition.addProperty("id", newId);
            JsonPaths.replace(json, "definition.template", pocket -> mapper.map("pocket", pocket));
            JsonPaths.replace(json, "locations{}.pocket", pocket -> mapper.map("pocket", pocket));
            return entry.with(newId, "json", CodecSection.GSON.toJson(json));
        }

        @Override public void check(MinecraftServer server, ContentEntry entry) { definition(entry); }

        private static PortalDefinition definition(ContentEntry entry) {
            JsonObject json = CodecSection.json(entry);
            try {
                return PortalDefinition.CODEC.parse(JsonOps.INSTANCE, json.get("definition")).getOrThrow();
            } catch (IllegalStateException exception) {
                throw new IllegalArgumentException(exception.getMessage(), exception);
            }
        }

        @Override public void write(MinecraftServer server, List<ContentEntry> entries, List<String> notes) {
            for (ContentEntry entry : entries) {
                PortalDefinition definition = definition(entry);
                JsonObject locations = CodecSection.json(entry).getAsJsonObject("locations");
                try {
                    record Placement(String name, Identifier dimension, Vec3 center) { }
                    List<Placement> placements = new ArrayList<>();
                    if (locations != null) for (String name : locations.keySet()) {
                        JsonObject point = locations.getAsJsonObject(name);
                        Identifier pocketId = Identifier.parse(point.get("pocket").getAsString());
                        Identifier dimension = PocketEditorService.exists(server, pocketId)
                                ? PocketEditorService.contentDimension(server, pocketId) : null;
                        if (dimension == null) {
                            notes.add("Portal " + definition.id() + ": its place " + name + " is in a pocket that is not here");
                            continue;
                        }
                        placements.add(new Placement(name, dimension, new Vec3(point.get("x").getAsDouble(),
                                point.get("y").getAsDouble(), point.get("z").getAsDouble())));
                    }
                    PortalService.createUnplaced(server, placements.isEmpty() ? definition
                            : definition.withPlacement(placements.getFirst().dimension(), placements.getFirst().center()));
                    for (Placement placement : placements)
                        PortalService.setLocation(server, definition.id(), placement.name(), placement.dimension(), placement.center());
                    if (placements.isEmpty() && (locations == null || locations.isEmpty()))
                        notes.add("Portal " + definition.id() + " arrived unplaced; place it where it belongs on this server");
                } catch (RuntimeException exception) {
                    notes.add("Not imported portal " + definition.id() + ": " + exception.getMessage());
                }
            }
        }

        @Override public boolean same(ContentEntry a, ContentEntry b) {
            return CodecSection.json(a).equals(CodecSection.json(b));
        }
    }

    // ---------------------------------------------------------------- files

    static Path structurePath(MinecraftServer server, Identifier id) throws IOException {
        Path generated = server.getWorldPath(LevelResource.GENERATED_DIR).toAbsolutePath().normalize();
        Path path = generated.resolve(id.getNamespace()).resolve("structure").resolve(id.getPath() + ".nbt").normalize();
        if (!path.startsWith(generated)) throw new IOException("Unsafe structure path for " + id);
        return path;
    }

    private static JsonObject position(BlockPos pos) {
        JsonObject value = new JsonObject();
        value.addProperty("x", pos.getX());
        value.addProperty("y", pos.getY());
        value.addProperty("z", pos.getZ());
        return value;
    }

    private static BlockPos blockPos(JsonObject value) {
        return new BlockPos(value.get("x").getAsInt(), value.get("y").getAsInt(), value.get("z").getAsInt());
    }
}
