package ekuzo.crazyworldprogression.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.npc.NpcEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;

import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The renderer of cwp:npc. Without a body it hands the NPC to {@link NpcRenderer} (a player with a skin). With a body
 * (body: in its file) it draws that mob instead, by the mob's own renderer: like mini pets, the NPC has an invisible
 * copy of the mob on the client that takes over its place, turning, walk cycle, age and hurt flash, so mods that
 * animate by movement (GeckoLib idle and walk) play those; attacks and abilities of the mob do not happen. Downed, the
 * body tips onto its side. Skin and equipment are not shown with a body.
 * <p>
 * This is its own renderer with its own state because the game sends every player-shaped state
 * (AvatarRenderState) to the player renderer, never back to the renderer that made it.
 */
public final class NpcEntityRenderer extends EntityRenderer<NpcEntity, NpcEntityRenderer.State> {
    private static final Map<NpcEntity, Entity> BODIES = new WeakHashMap<>();
    /** Body types that could not be drawn, logged once each; those NPCs keep the player look. */
    private static final Set<EntityType<?>> BROKEN = ConcurrentHashMap.newKeySet();
    private static int nextBodyId = -3_000_000;

    private final NpcRenderer person;

    public static final class State extends EntityRenderState {
        /** The player look, or null when the body is drawn. */
        AvatarRenderState person;
        EntityRenderState body;
        float fall;
        float bodyRot;
    }

    public NpcEntityRenderer(EntityRendererProvider.Context context) {
        super(context);
        person = new NpcRenderer(context);
        shadowRadius = 0.5F;
    }

    @Override
    public State createRenderState() { return new State(); }

    @Override
    public void extractRenderState(NpcEntity npc, State state, float partialTick) {
        super.extractRenderState(npc, state, partialTick);
        state.body = null;
        state.person = null;
        state.fall = npc.fallTicks(partialTick);
        state.bodyRot = Mth.rotLerp(partialTick, npc.yBodyRotO, npc.yBodyRot);
        Entity body = npc.isInvisible() ? null : body(npc);
        if (body != null) {
            follow(body, npc);
            try {
                state.body = entityRenderDispatcher.extractEntity(body, partialTick);
                state.body.nameTag = null;
                state.body.lightCoords = state.lightCoords;
            } catch (RuntimeException exception) {
                broken(body.getType(), exception.toString());
                BODIES.remove(npc);
                state.body = null;
            }
        }
        if (state.body == null) {
            state.person = person.createRenderState(npc, partialTick);
            state.nameTag = null; // the player look draws its own
        }
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.person != null) {
            person.submit(state.person, poseStack, collector, camera);
            return;
        }
        if (state.body != null) {
            poseStack.pushPose();
            if (state.fall > 0) {
                // Tips over sideways like a dying mob (vanilla's curve) and stays lying.
                float progress = (float) Math.sqrt(Math.min(1, (Math.max(1, state.fall) - 1) / 20 * 1.6F));
                poseStack.mulPose(Axis.YP.rotationDegrees(-state.bodyRot));
                poseStack.mulPose(Axis.ZP.rotationDegrees(progress * 90));
                poseStack.mulPose(Axis.YP.rotationDegrees(state.bodyRot));
            }
            try {
                submitBody(entityRenderDispatcher, state.body, poseStack, collector, camera);
            } catch (RuntimeException exception) {
                broken(state.body.entityType, exception.toString());
            }
            poseStack.popPose();
        }
        super.submit(state, poseStack, collector, camera);
    }

    private static <S extends EntityRenderState> void submitBody(EntityRenderDispatcher dispatcher, S body, PoseStack poseStack,
                                                                 SubmitNodeCollector collector, CameraRenderState camera) {
        dispatcher.getRenderer(body).submit(body, poseStack, collector, camera);
    }

    /** The NPC's mob copy, made again when its body changes; null without a body or when the mob cannot be made. */
    private static Entity body(NpcEntity npc) {
        EntityType<?> type = npc.bodyType();
        Entity body = BODIES.get(npc);
        if (type == null || BROKEN.contains(type)) {
            if (body != null) BODIES.remove(npc);
            return null;
        }
        if (body != null && body.getType() == type) return body;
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
        if (type != null && BROKEN.add(type))
            CrazyWorldProgression.LOGGER.warn("NPC body {} cannot be drawn, using the player look: {}",
                    BuiltInRegistries.ENTITY_TYPE.getKey(type), why);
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
}
