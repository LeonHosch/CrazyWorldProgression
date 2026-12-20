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

/**
 * Draws a CWP NPC as a player: the definition's skin texture (or a default player skin picked by its UUID), wide or
 * slim arms, armor and held items, for NPCs without a body ({@link NpcEntityRenderer}). A downed NPC falls over sideways like a dying mob and stays lying there.
 */
public final class NpcRenderer extends HumanoidMobRenderer<NpcEntity, AvatarRenderState, PlayerModel> {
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
        EntityRendererRegistry.register(Npcs.TYPE, NpcEntityRenderer::new);
    }

    @Override
    public AvatarRenderState createRenderState() {
        AvatarRenderState state = new AvatarRenderState();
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
        if (fall > 0) state.deathTime = Math.max(1.01F, fall);
    }

    @Override
    public Identifier getTextureLocation(AvatarRenderState state) { return state.skin.body().texturePath(); }

    @Override
    public void submit(AvatarRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        model = state.skin.model() == PlayerModelType.SLIM ? slim : wide;
        super.submit(state, poseStack, collector, camera);
    }
}
