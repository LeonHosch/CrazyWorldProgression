package ekuzo.crazyworldprogression.requirements;

import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * /cwp stat: the hidden server stats.
 * <pre>
 * /cwp stat                    every stat (built-in ones too)
 * /cwp stat get NAME
 * /cwp stat set NAME VALUE
 * /cwp stat add NAME AMOUNT
 * /cwp stat remove NAME
 * /cwp stat season DATE|today  when season_day / season_week start counting (YYYY-MM-DD)
 * </pre>
 */
public final class ServerStatCommands {
    private ServerStatCommands() { }

    public static LiteralArgumentBuilder<CommandSourceStack> branch() {
        return Commands.literal("stat")
                .executes(ServerStatCommands::list)
                .then(Commands.literal("get").then(Commands.argument("name", StringArgumentType.word())
                        .executes(context -> {
                            String name = StringArgumentType.getString(context, "name");
                            tell(context, name + " = " + ServerStats.value(context.getSource().getServer(), name));
                            return 1;
                        })))
                .then(Commands.literal("set").then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("value", LongArgumentType.longArg()).executes(context -> run(context, () -> {
                            String name = StringArgumentType.getString(context, "name");
                            long value = LongArgumentType.getLong(context, "value");
                            ServerStats.get(context.getSource().getServer()).set(name, value);
                            return name + " = " + value;
                        })))))
                .then(Commands.literal("add").then(Commands.argument("name", StringArgumentType.word())
                        .then(Commands.argument("amount", LongArgumentType.longArg()).executes(context -> run(context, () -> {
                            String name = StringArgumentType.getString(context, "name");
                            long value = ServerStats.get(context.getSource().getServer()).add(name, LongArgumentType.getLong(context, "amount"));
                            return name + " = " + value;
                        })))))
                .then(Commands.literal("remove").then(Commands.argument("name", StringArgumentType.word())
                        .executes(context -> run(context, () -> {
                            String name = StringArgumentType.getString(context, "name");
                            return ServerStats.get(context.getSource().getServer()).remove(name) ? "Removed " + name : name + " was not set";
                        }))))
                .then(Commands.literal("season").then(Commands.argument("date", StringArgumentType.word())
                        .executes(context -> run(context, () -> {
                            LocalDate date = date(StringArgumentType.getString(context, "date"));
                            ServerStats.get(context.getSource().getServer()).seasonStart(date.toEpochDay());
                            return "The season started on " + date + ": season_week = "
                                    + ServerStats.value(context.getSource().getServer(), "season_week");
                        }))));
    }

    /** YYYY-MM-DD or today. */
    public static LocalDate date(String text) {
        if (text.equalsIgnoreCase("today")) return LocalDate.ofEpochDay(ServerStats.today());
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Use a date like 2026-12-01 (or today)");
        }
    }

    private static int list(CommandContext<CommandSourceStack> context) {
        var server = context.getSource().getServer();
        ServerStats stats = ServerStats.get(server);
        tell(context, "Server stats (season started " + LocalDate.ofEpochDay(stats.seasonStart()) + "):");
        for (String name : ServerStats.BUILT_IN)
            context.getSource().sendSystemMessage(Component.literal("  " + name + " = " + ServerStats.value(server, name) + " (built in)")
                    .withStyle(ChatFormatting.GRAY));
        stats.values().forEach((name, value) -> context.getSource().sendSystemMessage(
                Component.literal("  " + name + " = " + value).withStyle(ChatFormatting.WHITE)));
        if (stats.values().isEmpty())
            context.getSource().sendSystemMessage(Component.literal("  No own stats yet: /cwp stat set NAME VALUE").withStyle(ChatFormatting.GRAY));
        return 1;
    }

    private interface Change {
        String apply();
    }

    private static int run(CommandContext<CommandSourceStack> context, Change change) {
        try {
            tell(context, change.apply());
            return 1;
        } catch (IllegalArgumentException exception) {
            context.getSource().sendFailure(Component.literal(exception.getMessage()));
            return 0;
        }
    }

    private static void tell(CommandContext<CommandSourceStack> context, String text) {
        context.getSource().sendSuccess(() -> Component.literal(text).withStyle(ChatFormatting.AQUA), false);
    }
}
