package ekuzo.crazyworldprogression.content;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * /cwp content export [kind] [id], /cwp content import (shows what would happen) and /cwp content import confirm.
 */
public final class ContentCommands {
    private static final int DETAIL_LINES = 12;
    /** What the last preview showed; confirm only runs that same import. */
    private static volatile String previewed;

    private ContentCommands() { }

    public static LiteralArgumentBuilder<CommandSourceStack> branch() {
        return Commands.literal("content")
                .executes(ContentCommands::help)
                .then(Commands.literal("export")
                        .executes(context -> export(context, null, null))
                        .then(Commands.argument("kind", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                        ContentSections.enabled().stream().map(ContentSection::kind), builder))
                                .executes(context -> export(context, StringArgumentType.getString(context, "kind"), null))
                                .then(Commands.argument("id", StringArgumentType.greedyString())
                                        .executes(context -> export(context, StringArgumentType.getString(context, "kind"),
                                                StringArgumentType.getString(context, "id").trim())))))
                .then(Commands.literal("import")
                        .executes(ContentCommands::preview)
                        .then(Commands.literal("confirm").executes(ContentCommands::confirm)));
    }

    private static int help(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        info(source, "Content packs move everything built for the server (no player progress) as .cwppack files.");
        info(source, "/cwp content export: everything, into " + shown(ContentPacks.exportFolder()));
        info(source, "/cwp content export <kind> [id]: one kind or one entry, with everything it uses");
        info(source, "/cwp content import: shows what the files in " + shown(ContentPacks.importFolder()) + " would import");
        info(source, "/cwp content import confirm: imports them");
        info(source, "Kinds: " + String.join(", ", ContentSections.enabled().stream().map(ContentSection::kind).toList()));
        return 1;
    }

    private static int export(CommandContext<CommandSourceStack> context, String kind, String id) {
        try {
            ContentPacks.ExportResult result = kind == null
                    ? ContentPacks.exportAll(context.getSource().getServer())
                    : ContentPacks.exportSelection(context.getSource().getServer(), kind, id);
            success(context.getSource(), "Exported " + result.summary() + " to " + shown(result.file()));
            for (String note : result.notes()) warn(context.getSource(), note);
            return 1;
        } catch (IOException | RuntimeException exception) {
            context.getSource().sendFailure(Component.literal("Export failed: " + exception.getMessage()));
            return 0;
        }
    }

    private static int preview(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        try {
            ContentPacks.Plan plan = ContentPacks.plan(source.getServer());
            show(source, plan);
            return 1;
        } catch (IOException | RuntimeException exception) {
            source.sendFailure(Component.literal("Could not read the import folder: " + exception.getMessage()));
            return 0;
        }
    }

    private static int confirm(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        try {
            ContentPacks.Plan plan = ContentPacks.plan(source.getServer());
            if (plan.empty()) {
                info(source, "The import folder " + shown(ContentPacks.importFolder()) + " is empty.");
                return 0;
            }
            if (!plan.fingerprint().equals(previewed)) {
                warn(source, "The import folder changed since the last check (or was not checked yet). Check again:");
                show(source, plan);
                return 0;
            }
            previewed = null;
            ContentPacks.RunResult result = ContentPacks.run(source.getServer(), plan);
            success(source, "Import finished:");
            for (String line : result.lines()) info(source, line);
            return 1;
        } catch (IOException | RuntimeException exception) {
            source.sendFailure(Component.literal("Import failed: " + exception.getMessage()));
            return 0;
        }
    }

    private static void show(CommandSourceStack source, ContentPacks.Plan plan) throws IOException {
        if (plan.empty()) {
            info(source, "Nothing to import. Drop .cwppack files (or folders like quest/ with single files) into "
                    + shown(ContentPacks.importFolder()) + ".");
            previewed = null;
            return;
        }
        List<String> all = new ArrayList<>();
        for (ContentPacks.SourcePlan source2 : plan.sources()) all.addAll(ContentPacks.describe(source2));
        Path file = ContentPacks.root().resolve("import-preview.txt");
        Files.write(file, all, StandardCharsets.UTF_8);
        info(source, "Import preview (" + plan.sources().size() + " source" + (plan.sources().size() == 1 ? "" : "s") + "):");
        for (ContentPacks.SourcePlan source2 : plan.sources()) {
            info(source, ContentPacks.summary(source2));
            // Show what needs attention; new and identical content is only counted.
            int shown = 0;
            List<String> lines = ContentPacks.describe(source2);
            for (String line : lines.subList(1, lines.size())) {
                if (line.startsWith("  new ") || line.startsWith("  already here ")) continue;
                if (shown++ == DETAIL_LINES) {
                    info(source, "  ... (see " + shown(file) + ")");
                    break;
                }
                info(source, line);
            }
        }
        info(source, "Every line is in " + shown(file) + ". Run /cwp content import confirm to import.");
        previewed = plan.fingerprint();
    }

    private static String shown(Path path) {
        Path base = ContentPacks.root().getParent() == null ? ContentPacks.root() : ContentPacks.root().getParent().getParent();
        try {
            return base == null ? path.toString() : base.relativize(path).toString().replace('\\', '/');
        } catch (IllegalArgumentException exception) {
            return path.toString();
        }
    }

    private static void info(CommandSourceStack source, String text) {
        source.sendSystemMessage(Component.literal(text));
    }

    private static void warn(CommandSourceStack source, String text) {
        source.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.YELLOW));
    }

    private static void success(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(text).withStyle(ChatFormatting.GREEN), true);
    }
}
