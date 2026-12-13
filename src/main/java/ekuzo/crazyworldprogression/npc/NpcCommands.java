package ekuzo.crazyworldprogression.npc;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * /cwp npc spawn ID [pos [effect]] · /cwp npc remove [effect] · /cwp npc mode MODE [pos] · /cwp npc revive · /cwp npc reload ·
 * /cwp npc list. remove, mode and revive act on the NPC the player looks at. For escort the NPC walks to pos (default:
 * where the player stands); for follow it follows the player. Without an effect, spawn and remove use the NPC file's
 * spawn_effect and despawn_effect; "none" plays nothing.
 */
public final class NpcCommands {
    private NpcCommands() { }

    public static LiteralArgumentBuilder<CommandSourceStack> branch() {
        return Commands.literal("npc")
                .then(Commands.literal("spawn").then(Commands.argument("id", StringArgumentType.word())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(Npcs.DEFINITIONS.ids(), builder))
                        .executes(context -> spawn(context, null, null))
                        .then(Commands.argument("pos", Vec3Argument.vec3())
                                .executes(context -> spawn(context, Vec3Argument.getVec3(context, "pos"), null))
                                .then(effectArgument().executes(context -> spawn(context, Vec3Argument.getVec3(context, "pos"),
                                        StringArgumentType.getString(context, "effect")))))))
                .then(Commands.literal("remove").executes(context -> remove(context, null))
                        .then(effectArgument().executes(context -> remove(context, StringArgumentType.getString(context, "effect")))))
                .then(Commands.literal("revive").executes(NpcCommands::revive))
                .then(Commands.literal("reload").executes(context -> {
                    int count = Npcs.reload(context.getSource().getServer());
                    context.getSource().sendSuccess(() -> Component.literal("Loaded " + count + " NPC definition(s)"
                            + problems()), true);
                    return count;
                }))
                .then(Commands.literal("list").executes(NpcCommands::list))
                .then(Commands.literal("mode").then(Commands.argument("mode", StringArgumentType.word())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(NpcSettings.MODES, builder))
                        .executes(context -> mode(context, null))
                        .then(Commands.argument("pos", Vec3Argument.vec3())
                                .executes(context -> mode(context, Vec3Argument.getVec3(context, "pos"))))));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> effectArgument() {
        return Commands.argument("effect", StringArgumentType.greedyString()).suggests((context, builder) -> {
            java.util.List<String> ids = new java.util.ArrayList<>(ekuzo.crazyworldprogression.api.effects.VisualEffects.ids());
            ids.add("none");
            return SharedSuggestionProvider.suggest(ids, builder);
        });
    }

    private static String problems() {
        var problems = Npcs.DEFINITIONS.problems();
        return problems.isEmpty() ? "" : "; " + problems.size() + " file(s) failed: " + String.join("; ", problems);
    }

    private static int spawn(CommandContext<CommandSourceStack> context, Vec3 position, String effect) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        String id = StringArgumentType.getString(context, "id");
        try {
            NpcDefinition definition = Npcs.definition(id);
            Vec3 at = position != null ? position : source.getPosition();
            float yaw = source.getEntity() == null ? 0 : source.getEntity().getYRot() + 180;
            NpcEntity npc = effect == null ? Npcs.spawn(source.getLevel(), definition, at, yaw, null, null)
                    : Npcs.spawn(source.getLevel(), definition, at, yaw, null, null,
                    ekuzo.crazyworldprogression.api.effects.VisualEffects.Use.parse(effect));
            source.sendSuccess(() -> Component.literal("Spawned " + npc.label()), true);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException exception) {
            source.sendFailure(Component.literal(exception.getMessage()));
            return 0;
        }
    }

    private static NpcEntity looked(CommandSourceStack source) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        NpcEntity npc = Npcs.lookedAt(player);
        if (npc == null) source.sendFailure(Component.literal("Look at an NPC (within 8 blocks)"));
        return npc;
    }

    private static int remove(CommandContext<CommandSourceStack> context, String effect) throws CommandSyntaxException {
        NpcEntity npc = looked(context.getSource());
        if (npc == null) return 0;
        try {
            if (effect == null) Npcs.remove(npc);
            else Npcs.remove(npc, ekuzo.crazyworldprogression.api.effects.VisualEffects.Use.parse(effect));
        } catch (IllegalArgumentException exception) {
            context.getSource().sendFailure(Component.literal(exception.getMessage()));
            return 0;
        }
        context.getSource().sendSuccess(() -> Component.literal("Removed " + npc.label()), true);
        return 1;
    }

    private static int revive(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        NpcEntity npc = looked(context.getSource());
        if (npc == null) return 0;
        if (!npc.downed()) {
            context.getSource().sendFailure(Component.literal(npc.label() + " is not downed"));
            return 0;
        }
        npc.revive(false);
        context.getSource().sendSuccess(() -> Component.literal("Revived " + npc.label()), true);
        return 1;
    }

    private static int mode(CommandContext<CommandSourceStack> context, Vec3 position) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        NpcEntity npc = looked(source);
        if (npc == null) return 0;
        try {
            NpcSettings settings = NpcSettings.preset(StringArgumentType.getString(context, "mode"), npc.settings());
            ServerPlayer player = source.getPlayerOrException();
            Vec3 target = settings.movement() == NpcSettings.Movement.GOTO ? (position != null ? position : player.position())
                    : settings.movement() == NpcSettings.Movement.STAND ? position : null;
            npc.configure(settings, target, settings.movement() == NpcSettings.Movement.FOLLOW ? player.getUUID() : null);
            source.sendSuccess(() -> Component.literal(npc.label() + ": " + settings.modeName() + " (" + settings.describe() + ")"), true);
            return 1;
        } catch (IllegalArgumentException exception) {
            source.sendFailure(Component.literal(exception.getMessage()));
            return 0;
        }
    }

    private static int list(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var npcs = Npcs.loaded(source.getServer());
        source.sendSuccess(() -> Component.literal(Npcs.DEFINITIONS.all().size() + " definition(s), " + npcs.size() + " loaded NPC(s)"), false);
        for (NpcEntity npc : npcs) {
            String line = " " + npc.label() + " in " + npc.level().dimension().identifier() + " at "
                    + npc.blockPosition().toShortString() + " · " + npc.settings().modeName() + " · " + npc.state();
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return npcs.size();
    }
}
