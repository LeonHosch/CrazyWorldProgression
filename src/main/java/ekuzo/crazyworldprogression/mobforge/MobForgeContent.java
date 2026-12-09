package ekuzo.crazyworldprogression.mobforge;

import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.content.ContentEntry;
import ekuzo.crazyworldprogression.content.ContentRefs;
import ekuzo.crazyworldprogression.content.ContentSection;
import ekuzo.crazyworldprogression.content.YamlRefs;
import ekuzo.crazyworldprogression.content.YamlSection;
import ekuzo.crazyworldprogression.mobforge.script.MobScript;
import ekuzo.crazyworldprogression.mobforge.script.MobScriptCode;
import ekuzo.crazyworldprogression.mobforge.template.MobTemplate;
import ekuzo.crazyworldprogression.mobforge.template.MobTemplateValidator;
import ekuzo.crazyworldprogression.mobforge.template.MobTemplateYaml;
import ekuzo.crazyworldprogression.mobforge.template.TemplateValidationException;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** MobForge templates (YAML) and scripts (.mfs) as content pack sections. */
public final class MobForgeContent {
    private MobForgeContent() { }

    public static ContentSection templates() {
        return new YamlSection("mob_template", "mob templates", CwpModule.MOBFORGE::enabled,
                MobForge.TEMPLATES::directory,
                () -> {
                    Map<String, Path> files = new LinkedHashMap<>();
                    for (MobTemplate template : MobForge.TEMPLATES.all()) {
                        Path file = templateFile(template.id());
                        if (file != null) files.put(template.id(), file);
                    }
                    return files;
                },
                (text, baseName) -> {
                    MobTemplate template = new MobTemplateYaml().decode(text);
                    try {
                        MobTemplateValidator.validate(template);
                    } catch (TemplateValidationException exception) {
                        throw new IllegalArgumentException(exception.getMessage(), exception);
                    }
                    return template.id();
                },
                List.of(YamlSection.Link.of("loot_pool", "loot_pool")), List.of(),
                server -> MobForge.TEMPLATES.reload());
    }

    /** The YAML file a template was loaded from, or null. */
    static Path templateFile(String id) {
        for (String extension : List.of(".yml", ".yaml")) {
            Path file = MobForge.TEMPLATES.directory().resolve(id + extension).normalize();
            if (file.getParent().equals(MobForge.TEMPLATES.directory().normalize()) && Files.isRegularFile(file)) return file;
        }
        return null;
    }

    public static ContentSection scripts() { return new Scripts(); }

    /**
     * Scripts travel as their source. A renamed ID is changed where the script names it in quotes (the IDs of loot
     * pools, buildings, portals, mob templates, other scripts and quests), and in its first line for its own ID.
     */
    static final class Scripts extends ContentSection {
        private static final MobScriptCode CODE = new MobScriptCode();

        Scripts() { super("script", "scripts"); }

        @Override public boolean enabled() { return CwpModule.MOBFORGE.enabled(); }

        @Override public List<ContentEntry> exportAll(MinecraftServer server, List<String> notes) throws IOException {
            List<ContentEntry> entries = new ArrayList<>();
            for (MobScript script : MobForge.SCRIPTS.all())
                entries.add(ContentEntry.text(kind(), script.id(), "mfs", MobForge.SCRIPTS.source(script.id())));
            return entries;
        }

        @Override public ContentEntry export(MinecraftServer server, String id) throws IOException {
            if (MobForge.SCRIPTS.get(id).isEmpty()) return null;
            return ContentEntry.text(kind(), id, "mfs", MobForge.SCRIPTS.source(id));
        }

        @Override public String readId(String baseName, ContentEntry entry) {
            return CODE.decode(text(entry)).id();
        }

        @Override public ContentEntry rewrite(ContentEntry entry, String newId, ContentRefs.Mapper mapper) {
            String text = text(entry);
            // Every quoted ID the script uses, by the kind it belongs to.
            List<ContentRefs.Ref> refs = new ArrayList<>();
            try {
                for (MobScript.Step step : CODE.decode(text).steps()) {
                    if (step instanceof MobScript.PortalLocationStep portal) refs.add(new ContentRefs.Ref("portal", portal.portalId().toString()));
                    else if (step instanceof MobScript.BuildingStep building) refs.add(new ContentRefs.Ref("building", building.buildId().toString()));
                    else if (step instanceof MobScript.LootPoolStep loot) refs.add(new ContentRefs.Ref("loot_pool", loot.lootPoolId().toString()));
                    else if (step instanceof MobScript.SpawnStep spawn) refs.add(new ContentRefs.Ref("mob_template", spawn.template()));
                    else if (step instanceof MobScript.SpawnMobsStep spawn && spawn.mobId().getNamespace().equals(MobForge.MOD_ID))
                        refs.add(new ContentRefs.Ref("mob_template", spawn.mobId().getPath()));
                    else if (step instanceof MobScript.RunScriptStep run) refs.add(new ContentRefs.Ref("script", run.script()));
                    else if (step instanceof MobScript.StopScriptStep stop) refs.add(new ContentRefs.Ref("script", stop.script()));
                }
            } catch (RuntimeException unreadable) {
                // check() reports it; there is nothing to follow.
            }
            for (ContentRefs.Ref ref : refs) {
                if (ref.id() == null || ref.id().isBlank()) continue;
                String mapped = mapper.map(ref.kind(), ref.id());
                if (mapped.equals(ref.id())) continue;
                text = replaceQuoted(text, ref.id(), mapped);
                if (ref.kind().equals("mob_template"))
                    text = replaceQuoted(text, MobForge.MOD_ID + ":" + ref.id(), MobForge.MOD_ID + ":" + mapped);
            }
            text = YamlRefs.rewriteCalls(text, "quest_", quest -> mapper.map("quest", quest));
            if (!newId.equals(entry.id())) {
                Matcher first = Pattern.compile("(?m)^(\\s*script\\s+)" + Pattern.quote(entry.id()) + "(?![a-z0-9_-])").matcher(text);
                if (!first.find()) throw new IllegalArgumentException("its first line must be script " + entry.id());
                text = text.substring(0, first.start()) + first.group(1) + newId + text.substring(first.end());
            }
            return entry.with(newId, "mfs", text);
        }

        private static String replaceQuoted(String text, String from, String to) {
            return text.replace("\"" + from + "\"", "\"" + to + "\"").replace("'" + from + "'", "'" + to + "'");
        }

        @Override public void check(MinecraftServer server, ContentEntry entry) {
            String id = CODE.decode(text(entry)).id();
            if (!id.equals(entry.id())) throw new IllegalArgumentException("its ID reads as " + id + " instead of " + entry.id());
        }

        @Override public void write(MinecraftServer server, List<ContentEntry> entries, List<String> notes) {
            for (ContentEntry entry : entries) {
                try {
                    MobForge.SCRIPTS.saveSource(text(entry));
                } catch (IOException | RuntimeException exception) {
                    notes.add("Not imported script " + entry.id() + ": " + exception.getMessage());
                }
            }
        }

        @Override public boolean same(ContentEntry a, ContentEntry b) {
            return text(a).replace("\r\n", "\n").strip().equals(text(b).replace("\r\n", "\n").strip());
        }

        private static String text(ContentEntry entry) {
            String text = entry.text("mfs");
            if (text == null) throw new IllegalArgumentException("has no .mfs file");
            return text;
        }
    }
}
