package ekuzo.crazyworldprogression.client;

import com.mojang.blaze3d.vertex.PoseStack;
import ekuzo.crazyworldprogression.npc.NpcEntity;
import ekuzo.crazyworldprogression.npc.Npcs;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.core.ClientAsset;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Draws a CWP NPC as a player: the definition's skin texture (or a default player skin picked by its UUID), wide or
 * slim arms, armor and held items. A downed NPC falls over sideways like a dying mob and stays lying there.
 * <p>
 * An NPC with a body (body: in its file) is drawn as that mob instead, by the mob's own renderer: like mini pets it has
 * an invisible copy of the mob on the client that takes over its place, turning, walk cycle, age and hurt flash. Mods
 * that animate by movement (GeckoLib idle and walk) play those; attacks and abilities of the mob do not happen.
 * Downed, the body tips onto its side. Skin and equipment are not shown then.
 */
public final class NpcRenderer extends HumanoidMobRenderer<NpcEntity, AvatarRenderState, PlayerModel> {
    private static final Map<NpcEntity, Entity> BODIES = new WeakHashMap<>();
    private static int nextBodyId = -3_000_000;
    /** Body types that could not be drawn, logged once each; those NPCs keep the player look. */
    private static final java.util.Set<EntityType<?>> BROKEN = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** The player look, plus the mob look of a body. */
    public static final class State extends AvatarRenderState {
        EntityRenderState body;
        float fall;
    }

    private final PlayerModel wide;
    private final PlayerModel slim;

    public NpcRenderer(EntityRendererProvider.Context context) {
        this(context, new PlayerModel(context.bakeLayer(ModelLayers.PLAYER), false),
                new PlayerModel(context.bakeLayer(ModelLayers.PLAYER_SLIM), true));
    }

    private NpcRenderer(EntityRendererProvider.Context context, PlayerModel wide, PlayerModel slim) {
        super(context, wide, 0.5F);
        this.wide = wide;
        this.slim = slim;
        addLayer(new HumanoidArmorLayer<>(this,
                ArmorModelSet.bake(ModelLayers.PLAYER_ARMOR, context.getModelSet(), HumanoidModel::new),
                context.getEquipmentRenderer()));
    }

    static void initialize() {
        EntityRendererRegistry.register(Npcs.TYPE, NpcRenderer::new);
    }

    @Override
    public AvatarRenderState createRenderState() {
        AvatarRenderState state = new State();
        state.showHat = true;
        state.showJacket = true;
        state.showLeftPants = true;
        state.showRightPants = true;
        state.showLeftSleeve = true;
        state.showRightSleeve = true;
        state.skin = DefaultPlayerSkin.getDefaultSkin();
        return state;
    }

    @Override
    public void extractRenderState(NpcEntity npc, AvatarRenderState state, float partialTick) {
        super.extractRenderState(npc, state, partialTick);
        String skin = npc.skin();
        Identifier texture = skin.isEmpty() ? null : Identifier.tryParse(skin);
        if (texture != null) {
            ClientAsset.ResourceTexture asset = new ClientAsset.ResourceTexture(texture, texture);
            state.skin = PlayerSkin.insecure(asset, null, null, npc.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE);
        } else {
            state.skin = DefaultPlayerSkin.get(npc.getUUID());
        }
        // Lying on the ground: the vanilla fall-over of dying mobs, held at its end.
        float fall = npc.fallTicks(partialTick);
        if (!(state instanceof State npcState)) {
            if (fall > 0) state.deathTime = Math.max(1.01F, fall);
            return;
        }
        npcState.body = null;
        npcState.fall = fall;
        Entity body = npc.isInvisible() ? null : body(npc);
        if (body != null) {
            follow(body, npc);
            try {
                npcState.body = entityRenderDispatcher.extractEntity(body, partialTick);
            } catch (RuntimeException exception) {
                broken(body.getType(), exception.toString());
                BODIES.remove(npc);
                if (fall > 0) state.deathTime = Math.max(1.01F, fall);
                return;
            }
            npcState.body.nameTag = null;
            npcState.body.lightCoords = state.lightCoords;
        } else if (fall > 0) state.deathTime = Math.max(1.01F, fall);
    }

    /** The NPC's mob copy, made again when its body changes; null without a body or when the mob cannot be made. */
    private static Entity body(NpcEntity npc) {
        EntityType<?> type = npc.bodyType();
        Entity body = BODIES.get(npc);
        if (type == null) {
            if (body != null) BODIES.remove(npc);
            return null;
        }
        if (body != null && body.getType() == type) return body;
        if (BROKEN.contains(type)) return null;
        try {
            body = type.create(npc.level(), EntitySpawnReason.LOAD);
        } catch (RuntimeException exception) {
            broken(type, exception.toString());
            return null;
        }
        if (body == null) {
            broken(type, "the type cannot be created on the client");
            return null;
        }
        // Only the client knows the copy, so it gets an id the server never hands out.
        body.setId(nextBodyId--);
        body.setSilent(true);
        follow(body, npc);
        body.setOldPosAndRot();
        BODIES.put(npc, body);
        return body;
    }

    private static void broken(EntityType<?> type, String why) {
        if (BROKEN.add(type)) ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.warn(
                "NPC body {} cannot be drawn, using the player look: {}", net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(type), why);
    }

    /** Puts the copy where the NPC is, turned and moving the same way. */
    private static void follow(Entity body, NpcEntity npc) {
        body.xo = npc.xo;
        body.yo = npc.yo;
        body.zo = npc.zo;
        body.xOld = npc.xOld;
        body.yOld = npc.yOld;
        body.zOld = npc.zOld;
        body.setPos(npc.getX(), npc.getY(), npc.getZ());
        body.setOnGround(npc.onGround());
        body.setYRot(npc.getYRot());
        body.setXRot(npc.getXRot());
        body.yRotO = npc.yRotO;
        body.xRotO = npc.xRotO;
        body.tickCount = npc.tickCount;
        body.setPose(npc.getPose());
        if (body instanceof LivingEntity living) {
            living.yBodyRot = npc.yBodyRot;
            living.yBodyRotO = npc.yBodyRotO;
            living.yHeadRot = npc.yHeadRot;
            living.yHeadRotO = npc.yHeadRotO;
            living.hurtTime = npc.hurtTime;
            living.hurtDuration = npc.hurtDuration;
            var from = (ekuzo.crazyworldprogression.mixin.client.WalkAnimationStateAccessor) npc.walkAnimation;
            var to = (ekuzo.crazyworldprogression.mixin.client.WalkAnimationStateAccessor) living.walkAnimation;
            to.cwp$setSpeedOld(from.cwp$speedOld());
            to.cwp$setSpeed(from.cwp$speed());
            to.cwp$setPosition(from.cwp$position());
        }
    }

    private static <S extends EntityRenderState> void submitBody(net.minecraft.client.renderer.entity.EntityRenderDispatcher dispatcher,
                                                                 S body, PoseStack poseStack, SubmitNodeCollector collector,
                                                                 CameraRenderState camera) {
        dispatcher.getRenderer(body).submit(body, poseStack, collector, camera);
    }

    @Override
    public Identifier getTextureLocation(AvatarRenderState state) { return state.skin.body().texturePath(); }

    @Override
    public void submit(AvatarRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state instanceof State npcState && npcState.body != null) {
            poseStack.pushPose();
            if (npcState.fall > 0) {
                // Tips over sideways like a dying mob (vanilla's curve) and stays lying.
                float progress = (float) Math.sqrt(Math.min(1, (Math.max(1, npcState.fall) - 1) / 20 * 1.6F));
                poseStack.mulPose(Axis.YP.rotationDegrees(-state.bodyRot));
                poseStack.mulPose(Axis.ZP.rotationDegrees(progress * 90));
                poseStack.mulPose(Axis.YP.rotationDegrees(state.bodyRot));
            }
            submitBody(entityRenderDispatcher, npcState.body, poseStack, collector, camera);
            poseStack.popPose();
            if (state.nameTag != null) submitNameDisplay(state, poseStack, collector, camera);
            return;
        }
        model = state.skin.model() == PlayerModelType.SLIM ? slim : wide;
        super.submit(state, poseStack, collector, camera);
    }
}
