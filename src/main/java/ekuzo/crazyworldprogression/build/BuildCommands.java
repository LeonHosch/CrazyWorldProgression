package ekuzo.crazyworldprogression.build;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import ekuzo.crazyworldprogression.CwpPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.GameType;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * /build for builders (build mode, its game modes, the trust list) and /cwp builder for admins (the builder role and
 * handing objects to a builder).
 */
public final class BuildCommands {
    private BuildCommands() { }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("build")
                .requires(source -> source.getPlayer() != null && CwpPermissions.isBuilder(source.getPlayer()))
                .executes(context -> run(context, () -> BuildMode.toggle(context.getSource().getPlayerOrException())))
                .then(Commands.literal("creative").executes(context -> run(context, () ->
                        BuildMode.setMode(context.getSource().getPlayerOrException(), GameType.CREATIVE))))
                .then(Commands.literal("spectator").executes(context -> run(context, () ->
                        BuildMode.setMode(context.getSource().getPlayerOrException(), GameType.SPECTATOR))))
                // In a workshop: play its saved build alone in a fresh instance (see PortalService.startTest).
                .then(Commands.literal("test").executes(context -> test(context, null))
                        .then(Commands.argument("kit", com.mojang.brigadier.arguments.StringArgumentType.word())
                                .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                                        ekuzo.crazyworldprogression.creative.TestKits.kits(context.getSource().getServer())
                                                .stream().map(ekuzo.crazyworldprogression.creative.TestKits.Kit::id), builder))
                                .executes(context -> test(context,
                                        com.mojang.brigadier.arguments.StringArgumentType.getString(context, "kit")))))
                .then(Commands.literal("trust").then(Commands.argument("players", GameProfileArgument.gameProfile())
                        .executes(context -> trust(context, true))))
                .then(Commands.literal("untrust").then(Commands.argument("players", GameProfileArgument.gameProfile())
                        .executes(context -> trust(context, false))))
                .then(Commands.literal("trusted").executes(BuildCommands::trusted))
                .then(Commands.literal("mine").executes(BuildCommands::mine)));
        dispatcher.register(Commands.literal("cwp").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("buildup").executes(BuildCommands::buildupStatus)
                        .then(Commands.literal("on").executes(context -> buildup(context, true)))
                        .then(Commands.literal("off").executes(context -> buildup(context, false)))));
        dispatcher.register(Commands.literal("cwp").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("builder")
                        .then(Commands.literal("add").then(Commands.argument("players", GameProfileArgument.gameProfile())
                                .executes(context -> role(context, true))
                                .then(Commands.literal("world").executes(context -> worldRank(context, true)))))
                        .then(Commands.literal("remove").then(Commands.argument("players", GameProfileArgument.gameProfile())
                                .executes(context -> role(context, false))
                                .then(Commands.literal("world").executes(context -> worldRank(context, false)))))
                        .then(Commands.literal("list").executes(BuildCommands::list))
                        .then(Commands.literal("owner").then(Commands.argument("player", GameProfileArgument.gameProfile())
                                .then(Commands.argument("kind", StringArgumentType.word())
                                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(BuildAccess.KINDS, builder))
                                        .then(Commands.argument("id", StringArgumentType.greedyString())
                                                .executes(BuildCommands::owner)))))));
    }

    /** /build test [kit]: in a workshop, play its saved build alone in a fresh instance (PortalService.startTest). */
    private static int test(CommandContext<CommandSourceStack> context, String kitId) throws CommandSyntaxException {
        return run(context, () -> {
            var player = context.getSource().getPlayerOrException();
            var pocket = BuildAccess.editableWorkshop(player);
            if (pocket == null) throw new IllegalStateException("Stand in a workshop you may edit to test it.");
            var kit = kitId == null ? null : ekuzo.crazyworldprogression.creative.TestKits.kit(player.level().getServer(), kitId);
            if (kitId != null && kit == null) throw new IllegalStateException("Unknown kit " + kitId);
            ekuzo.crazyworldprogression.portals.PortalService.startTest(player, pocket, kit);
        });
    }

    private interface Action { void run() throws CommandSyntaxException; }

    private static int run(CommandContext<CommandSourceStack> context, Action action) throws CommandSyntaxException {
        try {
            action.run();
            return 1;
        } catch (IllegalStateException exception) {
            context.getSource().sendFailure(Component.literal(exception.getMessage()));
            return 0;
        }
    }

    private static int trust(CommandContext<CommandSourceStack> context, boolean add) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        MinecraftServer server = context.getSource().getServer();
        BuilderData data = BuilderData.get(server);
        int changed = 0;
        for (NameAndId target : GameProfileArgument.getGameProfiles(context, "players")) {
            if (target.id().equals(player.getUUID())) {
                context.getSource().sendFailure(Component.literal("You can always edit your own things."));
                continue;
            }
            if (add && !isBuilder(server, target.id())) {
                context.getSource().sendFailure(Component.literal(target.name() + " isn't a builder."));
                continue;
            }
            boolean done = add ? data.trust(player.getUUID(), target.id()) : data.untrust(player.getUUID(), target.id());
            if (done) changed++;
            context.getSource().sendSuccess(() -> Component.literal(add
                    ? (done ? target.name() + " can now edit what you created." : target.name() + " is already trusted.")
                    : (done ? target.name() + " can no longer edit what you created." : target.name() + " wasn't trusted.")),
                    false);
        }
        return changed;
    }

    private static boolean isBuilder(MinecraftServer server, UUID id) {
        ServerPlayer online = server.getPlayerList().getPlayer(id);
        return online != null ? CwpPermissions.isBuilder(online) : BuilderData.get(server).isBuilder(id);
    }

    private static int trusted(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        BuilderData data = BuilderData.get(context.getSource().getServer());
        List<UUID> trusted = data.trusted(player.getUUID());
        List<String> trustedBy = data.builders().keySet().stream().filter(owner -> data.trusts(owner, player.getUUID()))
                .map(data::name).toList();
        context.getSource().sendSuccess(() -> Component.literal("You trust: " + (trusted.isEmpty() ? "nobody"
                : String.join(", ", trusted.stream().map(data::name).toList()))
                + "\nYou may edit what these builders created: " + (trustedBy.isEmpty() ? "nobody" : String.join(", ", trustedBy))), false);
        return trusted.size();
    }

    private static int mine(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        List<String> owned = BuilderData.get(context.getSource().getServer()).owned(player.getUUID());
        context.getSource().sendSuccess(() -> Component.literal(owned.isEmpty() ? "You haven't created anything yet."
                : "You created: " + String.join(", ", owned.stream().map(key -> key.replace('|', ' ')).toList())), false);
        return owned.size();
    }

    private static int role(CommandContext<CommandSourceStack> context, boolean add) throws CommandSyntaxException {
        MinecraftServer server = context.getSource().getServer();
        BuilderData data = BuilderData.get(server);
        Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(context, "players");
        int changed = 0;
        for (NameAndId target : targets) {
            boolean done = add ? data.addBuilder(target.id(), target.name()) : data.removeBuilder(target.id());
            if (done) changed++;
            ServerPlayer online = server.getPlayerList().getPlayer(target.id());
            if (online != null) {
                server.getCommands().sendCommands(online);
                if (done) online.sendSystemMessage(Component.literal(add
                        ? "You're a builder now. Use /build to enter build mode."
                        : "You're no longer a builder."));
            }
            context.getSource().sendSuccess(() -> Component.literal(add
                    ? (done ? target.name() + " is a builder now." : target.name() + " already is a builder.")
                    : (done ? target.name() + " is no longer a builder." : target.name() + " wasn't a builder.")), true);
        }
        return changed;
    }

    /** /cwp builder add <players> world gives the world rank (and the role); remove … world takes only the rank. */
    private static int worldRank(CommandContext<CommandSourceStack> context, boolean add) throws CommandSyntaxException {
        MinecraftServer server = context.getSource().getServer();
        BuilderData data = BuilderData.get(server);
        int changed = 0;
        for (NameAndId target : GameProfileArgument.getGameProfiles(context, "players")) {
            boolean done = data.setWorldBuilder(target.id(), target.name(), add);
            if (done) changed++;
            ServerPlayer online = server.getPlayerList().getPlayer(target.id());
            if (online != null) {
                server.getCommands().sendCommands(online);
                if (done) online.sendSystemMessage(Component.literal(add
                        ? "You're a world builder now: in build mode (/build) you can also build in the main worlds."
                        : "You're no longer a world builder. You can still build in your own workshops."));
            }
            context.getSource().sendSuccess(() -> Component.literal(add
                    ? (done ? target.name() + " is a world builder now." : target.name() + " already is a world builder.")
                    : (done ? target.name() + " is no longer a world builder." : target.name() + " wasn't a world builder.")),
                    true);
        }
        return changed;
    }

    /** /cwp buildup: whether the server buildup mode is on. */
    private static int buildupStatus(CommandContext<CommandSourceStack> context) {
        context.getSource().sendSuccess(() -> Component.literal("Server buildup mode: " + BuildupMode.describe()), false);
        return BuildupMode.active() ? 1 : 0;
    }

    /** /cwp buildup on|off. */
    private static int buildup(CommandContext<CommandSourceStack> context, boolean on) {
        boolean changed = BuildupMode.set(context.getSource().getServer(), on);
        String message = !changed ? "Server buildup mode is already " + (on ? "on." : "off.")
                : on ? "Server buildup mode on: no mobs spawn, blocks change only in build mode (/build)."
                : "Server buildup mode off: game rules restored.";
        context.getSource().sendSuccess(() -> Component.literal(message), changed);
        return changed ? 1 : 0;
    }

    private static int list(CommandContext<CommandSourceStack> context) {
        BuilderData data = BuilderData.get(context.getSource().getServer());
        var builders = data.builders();
        context.getSource().sendSuccess(() -> Component.literal(builders.isEmpty()
                ? "No players have the builder role. Admins (operator level 2) can always build."
                : "Builders: " + String.join(", ", builders.entrySet().stream().map(entry -> entry.getValue()
                        + (data.isWorldBuilder(entry.getKey()) ? " (world)" : "")).toList())), false);
        return builders.size();
    }

    private static int owner(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        MinecraftServer server = context.getSource().getServer();
        String kind = StringArgumentType.getString(context, "kind");
        String id = StringArgumentType.getString(context, "id").trim();
        if (!BuildAccess.KINDS.contains(kind)) {
            context.getSource().sendFailure(Component.literal("Kind must be one of " + String.join(", ", BuildAccess.KINDS)));
            return 0;
        }
        if ((kind.equals(BuildAccess.MOB) || kind.equals(BuildAccess.SCRIPT)) ? false : !id.contains(":"))
            id = ekuzo.crazyworldprogression.CrazyWorldProgression.id(id).toString();
        if (!BuildAccess.exists(server, kind, id)) {
            context.getSource().sendFailure(Component.literal("There is no " + kind + " " + id));
            return 0;
        }
        Collection<NameAndId> targets = GameProfileArgument.getGameProfiles(context, "player");
        if (targets.size() != 1) {
            context.getSource().sendFailure(Component.literal("Name exactly one player"));
            return 0;
        }
        NameAndId target = targets.iterator().next();
        BuilderData.get(server).setOwner(kind, id, target.id());
        String shown = id;
        context.getSource().sendSuccess(() -> Component.literal(target.name() + " now owns " + kind + " " + shown), true);
        return 1;
    }
}
