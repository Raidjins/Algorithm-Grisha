package dev.raidjins.aiminecraft.gui;

import dev.raidjins.aiminecraft.task.GrishaEntity;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;

public final class GrishaRenderer extends MobRenderer<GrishaEntity, AvatarRenderState, PlayerModel> {
    private static final Identifier TEXTURE = Identifier.parse("ai_minecraft:textures/entity/grisha.png");
    private static int orbitPreviewEntityId = -1;
    private static float orbitBodyYaw;
    private static float orbitHeadYaw;
    private static float orbitPitch;

    public GrishaRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel(context.bakeLayer(ModelLayers.PLAYER), false), 0.5F);
    }

    @Override
    public AvatarRenderState createRenderState() {
        return new AvatarRenderState();
    }

    @Override
    public Identifier getTextureLocation(AvatarRenderState state) {
        return TEXTURE;
    }

    public static void beginOrbitPreview(GrishaEntity entity, float bodyYaw, float headYaw, float pitch) {
        orbitPreviewEntityId = entity.getId();
        orbitBodyYaw = bodyYaw;
        orbitHeadYaw = headYaw;
        orbitPitch = pitch;
    }

    public static void endOrbitPreview(GrishaEntity entity) {
        if (orbitPreviewEntityId == entity.getId()) {
            orbitPreviewEntityId = -1;
        }
    }

    @Override
    public void extractRenderState(GrishaEntity entity, AvatarRenderState state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        state.bodyRot = entity.yBodyRot;
        state.yRot = entity.getYRot();
        state.xRot = entity.getXRot();
        if (entity.getId() == orbitPreviewEntityId) {
            state.bodyRot = orbitBodyYaw;
            state.yRot = orbitHeadYaw;
            state.xRot = orbitPitch;
        }
        state.isCrouching = entity.isCrouching();
        state.showHat = true;
        state.showJacket = true;
        state.showLeftPants = true;
        state.showRightPants = true;
        state.showLeftSleeve = true;
        state.showRightSleeve = true;
        state.walkAnimationPos = entity.walkAnimation.position(partialTick);
        state.walkAnimationSpeed = entity.walkAnimation.speed(partialTick);
    }
}
