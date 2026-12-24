package ekuzo.crazyworldprogression.build;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.CwpPermissions;
import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.creative.CreativeAccess;
import ekuzo.crazyworldprogression.portals.PocketEditorService;
import ekuzo.crazyworldprogression.portals.PortalRegistry;
import ekuzo.crazyworldprogression.portals.PortalService;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.EnderChestBlock;

import java.util.List;
import java.util.Set;

/**
 * Build mode ({@code /build}): a builder's own inventory, creative or spectator, and edits only in workshops they may
 * edit ({@link BuildAccess}).
 * <ul>
 *     <li>Entering saves where the player is, their game mode, health, hunger and experience, and swaps in the build
 *     inventory. Leaving swaps the normal inventory back and returns them to the saved place exactly.</li>
 *     <li>In build mode the player is in creative ({@code /build spectator} and {@code /build creative} switch) and
 *     takes no damage. Outside their workshops they can look around but not break, place, use or attack anything,
 *     drop or pick up items. Ender chests and portals don't work in build mode at all.</li>
 *     <li>Outside build mode only admins may be in creative or spectator (spectators in instance worlds are left
 *     alone, raids down players that way). Builders who aren't admins are sent out of workshops.</li>
 * </ul>
 */
public final class BuildMode {
    /** Where and how the player was before build mode; present only while they are in it. */
    public record Saved(Identifier dimension, double x, double y, double z, float yaw, float pitch, String gameMode,
                        float health, int food, float saturation, int xpLevel, float xpProgress, int xpTotal) {
        static final Codec<Saved> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("dimension").forGetter(Saved::dimension),
                Codec.DOUBLE.fieldOf("x").forGetter(Saved::x),
                Codec.DOUBLE.fieldOf("y").forGetter(Saved::y),
                Codec.DOUBLE.fieldOf("z").forGetter(Saved::z),
                Codec.FLOAT.fieldOf("yaw").forGetter(Saved::yaw),
                Codec.FLOAT.fieldOf("pitch").forGetter(Saved::pitch),
                Codec.STRING.optionalFieldOf("game_mode", "survival").forGetter(Saved::gameMode),
                Codec.FLOAT.optionalFieldOf("health", 20.0F).forGetter(Saved::health),
                Codec.INT.optionalFieldOf("food", 20).forGetter(Saved::food),
                Codec.FLOAT.optionalFieldOf("saturation", 5.0F).forGetter(Saved::saturation),
                Codec.INT.optionalFieldOf("xp_level", 0).forGetter(Saved::xpLevel),
                Codec.FLOAT.optionalFieldOf("xp_progress", 0.0F).forGetter(Saved::xpProgress),
                Codec.INT.optionalFieldOf("xp_total", 0).forGetter(Saved::xpTotal)
        ).apply(instance, Saved::new));
    }

    public static final AttachmentType<Saved> SAVED = AttachmentRegistry.create(CrazyWorldProgression.id("build_mode"),
            builder -> builder.persistent(Saved.CODEC).copyOnDeath());
    /** Set once the player's old creative inventory (from before build mode existed) was turned into a build one. */
    private static final AttachmentType<Boolean> CONVERTED = AttachmentRegistry.create(
            CrazyWorldProgression.id("build_inventory_converted"), builder -> builder.persistent(Codec.BOOL).copyOnDeath());

    private BuildMode() { }

    public static void initialize() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.getPlayer();
            convertOldCreativeInventory(player);
            BuilderData.get(server).rememberName(player.getUUID(), player.getGameProfile().name());
            enforce(player);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers()))
                if (ekuzo.crazyworldprogression.cleanup.PlayerCadence.due(server, player, 20)) enforce(player);
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !(entity instanceof ServerPlayer player && active(player)));
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, entity) -> !blocked(player));
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) ->
                blocked(player) ? InteractionResult.FAIL : InteractionResult.PASS);
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (player instanceof ServerPlayer serverPlayer && active(serverPlayer)
                    && level.getBlockState(hit.getBlockPos()).getBlock() instanceof EnderChestBlock) {
                serverPlayer.sendOverlayMessage(Component.literal("Ender chests don't open in build mode."));
                return InteractionResult.FAIL;
            }
            return blocked(player) ? InteractionResult.FAIL : InteractionResult.PASS;
        });
        UseItemCallback.EVENT.register((player, level, hand) ->
                blocked(player) ? InteractionResult.FAIL : InteractionResult.PASS);
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                blocked(player) ? InteractionResult.FAIL : InteractionResult.PASS);
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                blocked(player) ? InteractionResult.FAIL : InteractionResult.PASS);
    }

    public static boolean active(ServerPlayer player) { return player.getAttached(SAVED) != null; }

    /** In build mode but somewhere they may not edit: the edit, use, attack, drop or pickup is refused. */
    public static boolean blocked(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer) || !active(serverPlayer)
                || BuildAccess.canEditHere(serverPlayer)) return false;
        serverPlayer.sendOverlayMessage(Component.literal("Build mode: you can only build in your own workshops."));
        return true;
    }

    /** In build mode where items may not be dropped (only in workshops the player may edit, admins anywhere). */
    public static boolean dropBlocked(Player player) {
        if (!(player instanceof ServerPlayer serverPlayer) || !active(serverPlayer)
                || BuildAccess.canMoveItemsHere(serverPlayer)) return false;
        serverPlayer.sendOverlayMessage(Component.literal("Build mode: items can only be dropped in workshops."));
        return true;
    }

    /** /build: enters or leaves build mode. */
    public static void toggle(ServerPlayer player) {
        if (active(player)) leave(player);
        else enter(player);
    }

    /** Enters build mode where the player stands. Throws with a reason the player can read when they can't. */
    public static void enter(ServerPlayer player) {
        if (active(player)) return;
        if (!CwpPermissions.isBuilder(player)) throw new IllegalStateException("Only builders can use build mode.");
        if (PortalService.inInstance(player)) throw new IllegalStateException("Leave the instance before building.");
        if (player.isDeadOrDying()) throw new IllegalStateException("You can't build while dead.");
        convertOldCreativeInventory(player);
        ekuzo.crazyworldprogression.currency.SandboxWallets.wipe(player.getUUID());
        player.setAttached(SAVED, new Saved(player.level().dimension().identifier(), player.getX(), player.getY(),
                player.getZ(), player.getYRot(), player.getXRot(), player.gameMode().getName(), player.getHealth(),
                player.getFoodData().getFoodLevel(), player.getFoodData().getSaturationLevel(), player.experienceLevel,
                player.experienceProgress, player.totalExperience));
        player.stopRiding();
        CreativeAccess.swap(player);
        player.setGameMode(GameType.CREATIVE);
        player.setHealth(player.getMaxHealth());
        player.getFoodData().setFoodLevel(20);
        player.sendSystemMessage(Component.literal("Build mode on. You have your build inventory now. Open the admin "
                + "panel (Ctrl+Shift+A) and enter one of your pockets to build; /build again takes you back here.")
                .withStyle(ChatFormatting.GOLD));
    }

    /** Leaves build mode: normal inventory, game mode, health, hunger, experience and place come back. */
    public static void leave(ServerPlayer player) {
        Saved saved = player.getAttached(SAVED);
        if (saved == null) return;
        MinecraftServer server = player.level().getServer();
        if (PocketEditorService.isEditorDimension(player.level().dimension().identifier()))
            PortalService.leavePocketEditor(player);
        player.stopRiding();
        player.closeContainer();
        CreativeAccess.swap(player);
        player.removeAttached(SAVED);
        ekuzo.crazyworldprogression.currency.SandboxWallets.wipe(player.getUUID());
        player.setGameMode(GameType.byName(saved.gameMode(), GameType.SURVIVAL));
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, saved.dimension()));
        boolean back = level != null && player.teleportTo(level, saved.x(), saved.y(), saved.z(), Set.of(),
                saved.yaw(), saved.pitch(), false);
        if (!back) {
            ServerLevel overworld = server.overworld();
            var spawn = overworld.getRespawnData().pos();
            player.teleportTo(overworld, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, Set.of(), 0.0F, 0.0F,
                    false);
        }
        player.resetFallDistance();
        player.setHealth(Math.min(player.getMaxHealth(), Math.max(1.0F, saved.health())));
        player.getFoodData().setFoodLevel(saved.food());
        player.getFoodData().setSaturation(saved.saturation());
        player.experienceProgress = saved.xpProgress();
        player.totalExperience = saved.xpTotal();
        player.setExperienceLevels(saved.xpLevel());
        player.sendSystemMessage(Component.literal(back ? "Build mode off. You're back where you started."
                : "Build mode off. Your old world is gone, so you're at spawn.").withStyle(ChatFormatting.GOLD));
    }

    /**
     * Any teleport into a workshop from elsewhere (an admin's /tp pulling a colleague in, too) is checked first: the
     * player must be allowed to edit that workshop's pocket, and is put into build mode before they leave, so the
     * place they come back to is where they stood outside. Returns false (with a message) when the teleport must not
     * happen.
     */
    public static boolean allowWorkshopTeleport(ServerPlayer player, ServerLevel destination) {
        if (!CwpModule.PORTALS.enabled() || destination == player.level()) return true;
        Identifier dimension = destination.dimension().identifier();
        if (!PocketEditorService.isEditorDimension(dimension)) return true;
        Identifier pocket = PocketEditorService.pocketForDimension(player.level().getServer(), dimension);
        if (pocket == null || !BuildAccess.canEdit(player, BuildAccess.POCKET, pocket.toString())) {
            player.sendSystemMessage(Component.literal("You may not enter the workshop of "
                    + (pocket == null ? dimension : pocket) + ".").withStyle(ChatFormatting.RED));
            return false;
        }
        if (active(player)) return true;
        try {
            enter(player);
            return true;
        } catch (IllegalStateException exception) {
            player.sendSystemMessage(Component.literal("You can't enter the workshop: " + exception.getMessage())
                    .withStyle(ChatFormatting.RED));
            return false;
        }
    }

    /** /build creative or /build spectator, only in build mode. */
    public static void setMode(ServerPlayer player, GameType mode) {
        if (!active(player)) throw new IllegalStateException("Enter build mode with /build first.");
        if (mode != GameType.CREATIVE && mode != GameType.SPECTATOR)
            throw new IllegalStateException("Build mode has creative and spectator.");
        player.setGameMode(mode);
    }

    /** Once a second and at login: keeps everyone in the modes and places their rank allows. */
    private static void enforce(ServerPlayer player) {
        Identifier dimension = player.level().dimension().identifier();
        boolean instance = CwpModule.PORTALS.enabled() && PortalRegistry.instanceSlots().contains(dimension);
        if (active(player)) {
            if (!CwpPermissions.isBuilder(player)) {
                leave(player);
                player.sendSystemMessage(Component.literal("You're no longer a builder.").withStyle(ChatFormatting.RED));
                return;
            }
            if (instance) {
                leave(player);
                return;
            }
            if (PocketEditorService.isEditorDimension(dimension) && !BuildAccess.canEditHere(player)) {
                PortalService.leavePocketEditor(player);
                player.sendSystemMessage(Component.literal("This workshop belongs to a builder who doesn't trust you.")
                        .withStyle(ChatFormatting.RED));
                return;
            }
            if (player.gameMode() != GameType.CREATIVE && player.gameMode() != GameType.SPECTATOR)
                player.setGameMode(GameType.CREATIVE);
            return;
        }
        // Nobody stays in a workshop outside build mode, admins included: their outside place would be lost.
        if (CwpModule.PORTALS.enabled() && PocketEditorService.isEditorDimension(dimension)) {
            PortalService.leavePocketEditor(player);
            player.sendSystemMessage(Component.literal("Workshops are only open in build mode.")
                    .withStyle(ChatFormatting.RED));
            return;
        }
        if (CwpPermissions.isAdmin(player)) return;
        GameType mode = player.gameMode();
        if (mode != GameType.CREATIVE && mode != GameType.SPECTATOR) return;
        if (mode == GameType.SPECTATOR && instance) return;
        player.setGameMode(GameType.SURVIVAL);
        player.sendSystemMessage(Component.translatable("message.crazy-world-progression.builder_only")
                .withStyle(ChatFormatting.RED));
    }

    /**
     * Before build mode, creative had its own inventory, swapped on every game mode change. A player found in
     * creative outside build mode still wears that creative inventory: swap once so they carry their normal one and
     * the creative one waits as their build inventory. In survival the stored one already is the creative one.
     */
    private static void convertOldCreativeInventory(ServerPlayer player) {
        if (Boolean.TRUE.equals(player.getAttached(CONVERTED))) return;
        if (!active(player) && player.gameMode() == GameType.CREATIVE && player.getAttached(CreativeAccess.OTHER_MODE) != null)
            CreativeAccess.swap(player);
        player.setAttached(CONVERTED, true);
    }
}
