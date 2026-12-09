package ekuzo.crazyworldprogression.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.CwpConfig;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Content packs: everything built for a server (loot pools, fishing, recipes, buildings, pockets and their portals,
 * MobForge templates and scripts, quests, NPCs and dialogs) as one .cwppack file (a zip), so it can be built in
 * singleplayer and moved to a server, or later be shipped by a content mod. Only definitions travel, never player
 * progress.
 * <p>
 * Export writes to config/cwp/export. Import reads what was dropped into config/cwp/import: .cwppack files, folders
 * with the same layout, or loose files in kind folders (import/quest/rescue_miller.yml). An import is shown first and
 * runs only when confirmed. Content that already exists with the same ID is reused when it is the same, and otherwise
 * imported under a numbered ID (fire_boss_2), with every reference inside the pack changed to match. Imported sources
 * move to import/done (or import/failed) with a log of what happened.
 */
public final class ContentPacks {
    public static final String EXTENSION = ".cwppack";
    private static final String MANIFEST = "pack.json";
    private static final int FORMAT = 1;
    private static final long MAX_ENTRY_BYTES = 256L * 1024 * 1024;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final Set<String> RESERVED = Set.of("done", "failed");

    private ContentPacks() { }

    // ---------------------------------------------------------------- folders

    public static Path root() { return ekuzo.crazyworldprogression.npc.Npcs.configDir(); }

    public static Path importFolder() { return root().resolve("import"); }

    public static Path exportFolder() { return root().resolve("export"); }

    public static Path backupFolder() { return exportFolder().resolve("backups"); }

    /** Makes the folders when a server starts, so admins find where to drop and pick up files. */
    public static void initialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            try {
                Files.createDirectories(importFolder());
                Files.createDirectories(exportFolder());
            } catch (IOException exception) {
                CrazyWorldProgression.LOGGER.warn("Could not make the content pack folders: {}", exception.getMessage());
            }
        });
    }

    // ---------------------------------------------------------------- export

    public record ExportResult(Path file, Map<String, Integer> counts, List<String> notes) {
        public int total() { return counts.values().stream().mapToInt(Integer::intValue).sum(); }

        public String summary() {
            List<String> parts = new ArrayList<>();
            counts.forEach((kind, count) -> {
                ContentSection section = ContentSections.get(kind);
                parts.add(count + " " + (section == null ? kind : section.label()));
            });
            return parts.isEmpty() ? "nothing" : String.join(", ", parts);
        }
    }

    /** Everything on this server into export/all_DATE.cwppack. */
    public static ExportResult exportAll(MinecraftServer server) throws IOException {
        List<String> notes = new ArrayList<>();
        Path file = exportFolder().resolve("all_" + LocalDateTime.now().format(STAMP) + EXTENSION);
        return write(file, "All content", collectAll(server, notes), notes);
    }

    /**
     * Every entry of one kind ({@code id} null) or one entry, together with everything it uses (the loot pools a
     * quest rewards, the scripts and buildings of a pocket, ...), so the pack works on its own.
     */
    public static ExportResult exportSelection(MinecraftServer server, String kind, String id) throws IOException {
        ContentSection section = ContentSections.get(kind);
        if (section == null || !section.enabled()) throw new IllegalArgumentException("Unknown content kind " + kind);
        List<String> notes = new ArrayList<>();
        List<ContentEntry> start;
        if (id == null) start = section.exportAll(server, notes);
        else {
            ContentEntry entry = section.export(server, id);
            if (entry == null) throw new IllegalArgumentException("No " + kind + " " + id + " on this server");
            start = List.of(entry);
        }
        if (start.isEmpty()) throw new IllegalArgumentException("There is no " + section.label() + " to export");
        List<ContentEntry> entries = withDependencies(server, start, notes);
        String name = id == null ? kind : kind + "_" + YamlSection.fileName(id);
        Path file = exportFolder().resolve(name + "_" + LocalDateTime.now().format(STAMP) + EXTENSION);
        return write(file, id == null ? "All " + section.label() : kind + " " + id, entries, notes);
    }

    /** A full export into export/backups, keeping only the newest files there. */
    static ExportResult snapshot(MinecraftServer server, String prefix) throws IOException {
        List<String> notes = new ArrayList<>();
        Path file = backupFolder().resolve(prefix + "_" + LocalDateTime.now().format(STAMP) + EXTENSION);
        ExportResult result = write(file, "Backup (" + prefix + ")", collectAll(server, notes), notes);
        prune();
        return result;
    }

    private static void prune() throws IOException {
        int keep = CwpConfig.get().contentBackupsKept();
        if (!Files.isDirectory(backupFolder())) return;
        List<Path> files;
        try (Stream<Path> stream = Files.list(backupFolder())) {
            files = stream.filter(path -> path.getFileName().toString().endsWith(EXTENSION))
                    .sorted(Comparator.comparingLong((Path path) -> path.toFile().lastModified()).reversed()).toList();
        }
        for (int index = keep; index < files.size(); index++) Files.deleteIfExists(files.get(index));
    }

    private static List<ContentEntry> collectAll(MinecraftServer server, List<String> notes) throws IOException {
        List<ContentEntry> entries = new ArrayList<>();
        for (ContentSection section : ContentSections.enabled()) {
            try {
                entries.addAll(section.exportAll(server, notes));
            } catch (IOException | RuntimeException exception) {
                notes.add("Could not export " + section.label() + ": " + exception.getMessage());
            }
        }
        return entries;
    }

    private static List<ContentEntry> withDependencies(MinecraftServer server, List<ContentEntry> start,
                                                       List<String> notes) throws IOException {
        Map<String, ContentEntry> result = new LinkedHashMap<>();
        ArrayDeque<ContentEntry> pending = new ArrayDeque<>(start);
        Set<String> missing = new LinkedHashSet<>();
        while (!pending.isEmpty()) {
            ContentEntry entry = pending.removeFirst();
            if (result.putIfAbsent(entry.key(), entry) != null) continue;
            ContentSection section = ContentSections.get(entry.kind());
            for (ContentRefs.Ref ref : section.references(entry)) {
                ContentSection target = ContentSections.get(ref.kind());
                if (target == null || !target.enabled() || result.containsKey(ref.kind() + " " + ref.id())) continue;
                ContentEntry used = target.export(server, ref.id());
                if (used != null) pending.add(used);
                else if (ref.kind().equals(entry.kind())) missing.add(ref.kind() + " " + ref.id());
            }
        }
        for (String key : missing) notes.add("Not on this server, so not in the pack: " + key);
        // Write in section order, like a full export.
        List<ContentEntry> ordered = new ArrayList<>();
        for (ContentSection section : ContentSections.all())
            for (ContentEntry entry : result.values()) if (entry.kind().equals(section.kind())) ordered.add(entry);
        return ordered;
    }

    private static ExportResult write(Path file, String title, List<ContentEntry> entries, List<String> notes) throws IOException {
        Map<String, Integer> counts = new LinkedHashMap<>();
        JsonObject manifest = new JsonObject();
        manifest.addProperty("format", FORMAT);
        manifest.addProperty("title", title);
        manifest.addProperty("created", LocalDateTime.now().toString());
        JsonArray list = new JsonArray();
        Map<String, byte[]> files = new LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        for (ContentEntry entry : entries) {
            String base = entry.kind() + "/" + YamlSection.fileName(entry.id());
            String name = base;
            for (int number = 2; used.contains(name); number++) name = base + "-" + number;
            used.add(name);
            for (var file2 : entry.files().entrySet()) files.put(name + "." + file2.getKey(), file2.getValue());
            JsonObject item = new JsonObject();
            item.addProperty("kind", entry.kind());
            item.addProperty("id", entry.id());
            item.addProperty("file", name);
            list.add(item);
            counts.merge(entry.kind(), 1, Integer::sum);
        }
        manifest.add("entries", list);
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "export-", ".tmp");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary))) {
            put(zip, MANIFEST, CodecSection.GSON.toJson(manifest).getBytes(StandardCharsets.UTF_8));
            for (var file2 : files.entrySet()) put(zip, file2.getKey(), file2.getValue());
        } catch (IOException | RuntimeException exception) {
            Files.deleteIfExists(temporary);
            throw exception;
        }
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
        return new ExportResult(file, counts, notes);
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    // ---------------------------------------------------------------- reading the import folder

    /** One thing dropped into the import folder: a pack file, a pack folder, or the loose files in kind folders. */
    public record Source(String name, List<Path> paths, List<ContentEntry> entries, List<String> problems) { }

    static List<Source> sources() throws IOException {
        Path folder = importFolder();
        Files.createDirectories(folder);
        List<Source> sources = new ArrayList<>();
        List<Path> children;
        try (Stream<Path> stream = Files.list(folder)) {
            children = stream.sorted().toList();
        }
        Map<String, Map<String, byte[]>> loose = new LinkedHashMap<>();
        List<Path> loosePaths = new ArrayList<>();
        for (Path child : children) {
            String name = child.getFileName().toString();
            if (RESERVED.contains(name) || name.startsWith(".")) continue;
            if (Files.isDirectory(child) && ContentSections.get(name) != null) {
                // import/quest/... : loose files of one kind.
                try (Stream<Path> files = Files.walk(child)) {
                    for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                        String relative = folder.relativize(file).toString().replace('\\', '/');
                        loose.computeIfAbsent("", ignored -> new LinkedHashMap<>()).put(relative, Files.readAllBytes(file));
                        loosePaths.add(file);
                    }
                }
            } else if (Files.isDirectory(child)) {
                Map<String, byte[]> files = new LinkedHashMap<>();
                try (Stream<Path> walk = Files.walk(child)) {
                    for (Path file : walk.filter(Files::isRegularFile).sorted().toList())
                        files.put(child.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
                }
                sources.add(source(name, List.of(child), files));
            } else if (name.endsWith(EXTENSION) || name.endsWith(".zip")) {
                try {
                    sources.add(source(name, List.of(child), readZip(child)));
                } catch (IOException exception) {
                    sources.add(new Source(name, List.of(child), List.of(), List.of("Could not read the file: " + exception.getMessage())));
                }
            } else if (Files.isRegularFile(child) && !name.endsWith(".log.txt")) {
                sources.add(new Source(name, List.of(child), List.of(), List.of(
                        "Not a content pack. Put single files in a folder named after their kind, such as import/quest/")));
            }
        }
        if (!loose.isEmpty()) sources.add(source("loose files", loosePaths, loose.get("")));
        return sources;
    }

    /** Reads kind/NAME.ext files into entries; each entry's ID comes from its own files. */
    private static Source source(String name, List<Path> paths, Map<String, byte[]> files) {
        List<String> problems = new ArrayList<>();
        Map<String, Map<String, byte[]>> grouped = new LinkedHashMap<>();
        for (var file : files.entrySet()) {
            String path = file.getKey();
            if (path.equals(MANIFEST) || path.endsWith(".log.txt")) continue;
            int slash = path.indexOf('/');
            int dot = path.lastIndexOf('.');
            if (slash < 0 || dot < slash) {
                problems.add("Ignored " + path + ": files belong in a folder named after their kind");
                continue;
            }
            String kind = path.substring(0, slash);
            if (ContentSections.get(kind) == null) {
                problems.add("Ignored " + path + ": unknown kind " + kind);
                continue;
            }
            String extension = path.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
            if (extension.equals("yaml")) extension = "yml";
            grouped.computeIfAbsent(path.substring(0, dot), ignored -> new LinkedHashMap<>()).put(extension, file.getValue());
        }
        List<ContentEntry> entries = new ArrayList<>();
        for (var group : grouped.entrySet()) {
            String path = group.getKey();
            String kind = path.substring(0, path.indexOf('/'));
            String baseName = path.substring(path.lastIndexOf('/') + 1);
            ContentSection section = ContentSections.get(kind);
            ContentEntry unread = new ContentEntry(kind, baseName, group.getValue());
            try {
                entries.add(new ContentEntry(kind, section.readId(baseName, unread), group.getValue()));
            } catch (RuntimeException exception) {
                problems.add("Could not read " + path + ": " + exception.getMessage());
            }
        }
        return new Source(name, paths, entries, problems);
    }

    /** Every entry of a zip, refusing paths that leave it and entries larger than any real content. */
    private static Map<String, byte[]> readZip(Path file) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(file))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("/") || name.contains("..")) throw new IOException("Unsafe entry in pack: " + name);
                entries.put(name, readLimited(zip));
            }
        }
        return entries;
    }

    private static byte[] readLimited(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[65536];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) > 0) {
            total += read;
            if (total > MAX_ENTRY_BYTES) throw new IOException("A file in the pack is too large");
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    // ---------------------------------------------------------------- planning

    public enum Action { NEW, RENAMED, SAME, SKIPPED, BROKEN }

    /** What the import does with one entry; {@code entry} is the entry as it will be written (references changed). */
    public record Decision(String kind, String id, Action action, String newId, ContentEntry entry, String reason) { }

    public record SourcePlan(Source source, List<Decision> decisions) {
        public long count(Action action) { return decisions.stream().filter(d -> d.action() == action).count(); }

        public boolean writes() { return count(Action.NEW) + count(Action.RENAMED) > 0; }
    }

    public record Plan(List<SourcePlan> sources, String fingerprint) {
        public boolean empty() { return sources.isEmpty(); }
    }

    /** What an import of everything in the import folder would do, without changing anything. */
    public static Plan plan(MinecraftServer server) throws IOException {
        List<Source> sources = sources();
        Map<String, Map<String, ContentEntry>> existing = new HashMap<>();
        Map<String, Map<String, ContentEntry>> overlay = new HashMap<>();
        List<SourcePlan> plans = new ArrayList<>();
        for (Source source : sources) plans.add(plan(server, source, existing, overlay));
        return new Plan(plans, fingerprint(sources));
    }

    private static SourcePlan plan(MinecraftServer server, Source source, Map<String, Map<String, ContentEntry>> existing,
                                   Map<String, Map<String, ContentEntry>> overlay) {
        record Item(ContentEntry entry, ContentSection section) { }
        Map<String, Item> items = new LinkedHashMap<>();
        Map<String, Decision> decisions = new LinkedHashMap<>();
        for (ContentEntry entry : source.entries()) {
            ContentSection section = ContentSections.get(entry.kind());
            if (!section.enabled()) {
                decisions.put(entry.key(), broken(entry, "that part of CWP is switched off"));
            } else if (items.containsKey(entry.key()) || decisions.containsKey(entry.key())) {
                decisions.put(entry.key() + " #" + decisions.size(), broken(entry, "the pack holds it twice"));
            } else {
                items.put(entry.key(), new Item(entry, section));
            }
        }

        // Which IDs are taken: on the server, by an earlier source of this import, or by a new ID given here.
        Map<String, Set<String>> claimed = new HashMap<>();
        for (Item item : items.values()) {
            ContentEntry entry = item.entry();
            ContentEntry current = current(server, item.section(), entry.id(), existing, overlay);
            boolean taken = current != null || item.section().taken(server, entry.id())
                    || claimed.getOrDefault(entry.kind(), Set.of()).contains(entry.id());
            if (!taken) {
                claim(claimed, entry.kind(), entry.id());
                decisions.put(entry.key(), new Decision(entry.kind(), entry.id(), Action.NEW, entry.id(), entry, ""));
            } else if (current != null && item.section().same(current, entry)) {
                decisions.put(entry.key(), new Decision(entry.kind(), entry.id(), Action.SAME, entry.id(), entry, ""));
            } else {
                decisions.put(entry.key(), renameOrSkip(server, item.section(), entry, existing, overlay, claimed));
            }
        }

        ContentRefs.Mapper mapper = (kind, id) -> {
            Decision decision = decisions.get(kind + " " + id);
            if (decision == null && id.indexOf(':') < 0) {
                // Files may name namespaced content without its namespace (dungeon: miller_cave).
                Decision namespaced = decisions.get(kind + " minecraft:" + id);
                if (namespaced != null && namespaced.action() != Action.BROKEN)
                    return namespaced.newId().startsWith("minecraft:") ? namespaced.newId().substring(10) : namespaced.newId();
            }
            return decision == null || decision.action() == Action.BROKEN ? id : decision.newId();
        };
        // Content that is here already but points to something that gets a new ID is no longer the same.
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Item item : items.values()) {
                ContentEntry entry = item.entry();
                Decision decision = decisions.get(entry.key());
                if (decision.action() != Action.SAME) continue;
                ContentEntry current = current(server, item.section(), entry.id(), existing, overlay);
                if (current != null && item.section().same(current, item.section().rewrite(entry, entry.id(), mapper))) continue;
                decisions.put(entry.key(), renameOrSkip(server, item.section(), entry, existing, overlay, claimed));
                changed = true;
            }
        }

        // The entries as they will be written, checked before anything is written.
        for (Item item : items.values()) {
            ContentEntry entry = item.entry();
            Decision decision = decisions.get(entry.key());
            if (decision.action() != Action.NEW && decision.action() != Action.RENAMED) continue;
            try {
                ContentEntry written = item.section().rewrite(entry, decision.newId(), mapper);
                item.section().check(server, written);
                decisions.put(entry.key(), new Decision(decision.kind(), decision.id(), decision.action(), decision.newId(),
                        written, decision.reason()));
                overlay.computeIfAbsent(entry.kind(), ignored -> new HashMap<>()).put(decision.newId(), written);
            } catch (RuntimeException exception) {
                decisions.put(entry.key(), broken(entry, exception.getMessage()));
            }
        }
        return new SourcePlan(source, List.copyOf(decisions.values()));
    }

    private static Decision renameOrSkip(MinecraftServer server, ContentSection section, ContentEntry entry,
                                         Map<String, Map<String, ContentEntry>> existing,
                                         Map<String, Map<String, ContentEntry>> overlay, Map<String, Set<String>> claimed) {
        if (!section.renamable())
            return new Decision(entry.kind(), entry.id(), Action.SKIPPED, entry.id(), entry,
                    "this server already has a different one");
        for (int number = 2; ; number++) {
            String candidate = section.numbered(entry.id(), number);
            if (current(server, section, candidate, existing, overlay) != null || section.taken(server, candidate)
                    || claimed.getOrDefault(entry.kind(), Set.of()).contains(candidate)) continue;
            claim(claimed, entry.kind(), candidate);
            return new Decision(entry.kind(), entry.id(), Action.RENAMED, candidate, entry,
                    "a different one with this ID exists");
        }
    }

    private static ContentEntry current(MinecraftServer server, ContentSection section, String id,
                                        Map<String, Map<String, ContentEntry>> existing,
                                        Map<String, Map<String, ContentEntry>> overlay) {
        ContentEntry pending = overlay.getOrDefault(section.kind(), Map.of()).get(id);
        if (pending != null) return pending;
        Map<String, ContentEntry> onServer = existing.computeIfAbsent(section.kind(), kind -> {
            Map<String, ContentEntry> all = new HashMap<>();
            try {
                for (ContentEntry entry : section.exportAll(server, new ArrayList<>())) all.put(entry.id(), entry);
            } catch (IOException | RuntimeException exception) {
                CrazyWorldProgression.LOGGER.warn("Could not read existing {}: {}", section.label(), exception.getMessage());
            }
            return all;
        });
        return onServer.get(id);
    }

    private static void claim(Map<String, Set<String>> claimed, String kind, String id) {
        claimed.computeIfAbsent(kind, ignored -> new HashSet<>()).add(id);
    }

    private static Decision broken(ContentEntry entry, String reason) {
        return new Decision(entry.kind(), entry.id(), Action.BROKEN, entry.id(), entry, reason);
    }

    private static String fingerprint(List<Source> sources) {
        StringBuilder out = new StringBuilder();
        for (Source source : sources) {
            out.append(source.name()).append('|');
            for (Path path : source.paths()) out.append(path.toFile().length()).append(':').append(path.toFile().lastModified()).append(',');
            out.append(source.entries().size()).append(';');
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- import

    public record RunResult(List<String> lines) { }

    /** Writes what the plan says, then moves each source to import/done or import/failed with a log. */
    public static RunResult run(MinecraftServer server, Plan plan) throws IOException {
        List<String> lines = new ArrayList<>();
        if (plan.sources().stream().anyMatch(SourcePlan::writes)) {
            try {
                ExportResult backup = snapshot(server, "before_import");
                lines.add("Saved everything as it was before the import: " + backup.file().getFileName());
            } catch (IOException | RuntimeException exception) {
                lines.add("Could not save a copy before the import: " + exception.getMessage());
            }
        }
        String stamp = LocalDateTime.now().format(STAMP);
        for (SourcePlan source : plan.sources()) {
            List<String> notes = new ArrayList<>(source.source().problems());
            for (ContentSection section : ContentSections.all()) {
                List<ContentEntry> entries = new ArrayList<>();
                for (Decision decision : source.decisions())
                    if (decision.kind().equals(section.kind())
                            && (decision.action() == Action.NEW || decision.action() == Action.RENAMED))
                        entries.add(decision.entry());
                if (entries.isEmpty()) continue;
                try {
                    section.write(server, entries, notes);
                } catch (IOException | RuntimeException exception) {
                    notes.add("Writing " + section.label() + " failed: " + exception.getMessage());
                    CrazyWorldProgression.LOGGER.error("Content import could not write {}", section.label(), exception);
                }
            }
            for (ContentSection section : ContentSections.all()) {
                try {
                    section.finish(server, notes);
                } catch (RuntimeException exception) {
                    notes.add("Finishing " + section.label() + " failed: " + exception.getMessage());
                }
            }
            boolean failed = !source.writes() && source.count(Action.SAME) == 0;
            List<String> log = new ArrayList<>(describe(source));
            if (!notes.isEmpty()) {
                log.add("Notes:");
                for (String note : notes) log.add("  " + note);
            }
            Path moved = move(source.source(), failed ? "failed" : "done", stamp, log);
            lines.add(summary(source) + (failed ? " (nothing imported)" : "") + " -> " + importFolder().relativize(moved));
            for (String note : notes) lines.add("  " + note);
        }
        return new RunResult(lines);
    }

    private static Path move(Source source, String folderName, String stamp, List<String> log) throws IOException {
        Path folder = importFolder().resolve(folderName);
        Files.createDirectories(folder);
        String name = stamp + "_" + source.name().replaceAll("[^A-Za-z0-9_.-]", "_");
        Path destination = folder.resolve(name);
        if (source.name().equals("loose files")) {
            for (Path path : source.paths()) {
                Path target = destination.resolve(importFolder().relativize(path).toString());
                Files.createDirectories(target.getParent());
                Files.move(path, target, StandardCopyOption.REPLACE_EXISTING);
            }
            // Empty kind folders stay for the next files.
        } else {
            for (Path path : source.paths()) Files.move(path, destination, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.write(folder.resolve(name + ".log.txt"), log, StandardCharsets.UTF_8);
        return destination;
    }

    // ---------------------------------------------------------------- text

    public static String summary(SourcePlan plan) {
        return plan.source().name() + ": " + plan.count(Action.NEW) + " new, " + plan.count(Action.RENAMED) + " renamed, "
                + plan.count(Action.SAME) + " already here, " + plan.count(Action.SKIPPED) + " skipped, "
                + plan.count(Action.BROKEN) + " broken";
    }

    /** Every line of a source's plan, for the preview and the log. */
    public static List<String> describe(SourcePlan plan) {
        List<String> lines = new ArrayList<>();
        lines.add(summary(plan));
        for (String problem : plan.source().problems()) lines.add("  " + problem);
        for (Decision decision : plan.decisions()) {
            String what = decision.kind() + " " + decision.id();
            switch (decision.action()) {
                case NEW -> lines.add("  new " + what);
                case RENAMED -> lines.add("  renamed " + what + " -> " + decision.newId() + " (" + decision.reason() + ")");
                case SAME -> lines.add("  already here " + what);
                case SKIPPED -> lines.add("  skipped " + what + ": " + decision.reason());
                case BROKEN -> lines.add("  broken " + what + ": " + decision.reason());
            }
        }
        return lines;
    }
}
