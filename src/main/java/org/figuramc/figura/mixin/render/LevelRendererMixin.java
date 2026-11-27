package org.figuramc.figura.mixin.render;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.util.ARGB;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.ducks.FiguraEntityRenderStateExtension;
import org.figuramc.figura.math.vector.FiguraVec4;
import org.figuramc.figura.model.rendering.EntityRenderMode;
import org.figuramc.figura.model.rendering.nodeRenderer.FiguraSubmitter;
import org.figuramc.figura.utils.ColorUtils;
import org.figuramc.figura.utils.RenderUtils;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {

    @Shadow @Final private EntityRenderDispatcher entityRenderDispatcher;
    @org.spongepowered.asm.mixin.Unique
    private final Minecraft minecraft = Minecraft.getInstance();

    // avatars of other players are drawn on worker threads during the entity pass (AvatarJobs)
    @Inject(method = "submitEntities", at = @At("HEAD"))
    private void figura$beginWorldPass(PoseStack poseStack, LevelRenderState levelRenderState, SubmitNodeCollector collector, CallbackInfo ci) {
        org.figuramc.figura.avatar.AvatarJobs.beginWorldPass();
        org.figuramc.figura.avatar.AvatarJobs.heaviestFirst(levelRenderState.entityRenderStates);
    }

    @Inject(method = "submitFeatures", at = @At("HEAD"))
    private void figura$beginFeatures(CallbackInfo ci) {
        org.figuramc.figura.avatar.AvatarJobs.beginFeatures();
    }

    @Inject(method = "submitFeatures", at = @At("RETURN"))
    private void figura$endFeatures(CallbackInfo ci) {
        org.figuramc.figura.avatar.AvatarJobs.endFeatures();
    }

    @Inject(method = "submitEntities", at = @At("RETURN"))
    private void figura$endWorldPass(PoseStack poseStack, LevelRenderState levelRenderState, SubmitNodeCollector collector, CallbackInfo ci) {
        org.figuramc.figura.avatar.AvatarJobs.endWorldPass();
    }

    // per entity: render mode, outline colour, and the avatar's world parts
    @Inject(method = "submitEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/level/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
    private void figura$beforeEntity(PoseStack poseStack, LevelRenderState levelRenderState, SubmitNodeCollector collector, CallbackInfo ci, @Local EntityRenderState state) {
        Avatar avatar = AvatarManager.getAvatar(state);
        if (avatar == null)
            return;
        avatar.renderMode = EntityRenderMode.RENDER;

        if (state.outlineColor != 0 && RenderUtils.vanillaModelAndScript(avatar) && avatar.luaRuntime.renderer.outlineColor != null)
            state.outlineColor = ColorUtils.rgbToInt(avatar.luaRuntime.renderer.outlineColor) | 0xFF000000;

        // the world pass walks the whole model; skip it for avatars without world parts (nearly all of them)
        if (!avatar.hasWorldParts()) {
            avatar.resetPivots();
            return;
        }
        Integer entityId = ((FiguraEntityRenderStateExtension) state).figura$getEntityId();
        if (entityId == null || minecraft.level == null)
            return;
        Entity entity = org.figuramc.figura.avatar.GuiPreviews.entityById(entityId);
        float tickDelta = ((FiguraEntityRenderStateExtension) state).figura$getTickDelta();
        Vec3 cameraPos = levelRenderState.cameraRenderState.pos;
        FiguraSubmitter.submit(collector, avatar, state, (av, s, buffer) -> {
            FiguraMod.pushProfiler(FiguraMod.MOD_ID);
            FiguraMod.pushProfiler(av);
            FiguraMod.pushProfiler("worldRender");
            av.worldRender(entity, cameraPos.x(), cameraPos.y(), cameraPos.z(), poseStack, buffer, entityRenderDispatcher.getPackedLightCoords(entity, tickDelta), tickDelta, EntityRenderMode.WORLD);
            FiguraMod.popProfiler(3);
            return null;
        });
    }

    // the camera entity is not extracted in first person, but its world parts and part matrices are still wanted
    @Inject(method = "submitEntities", at = @At("RETURN"))
    private void figura$firstPerson(PoseStack poseStack, LevelRenderState levelRenderState, SubmitNodeCollector collector, CallbackInfo ci) {
        Camera camera = minecraft.gameRenderer.mainCamera();
        if (camera.isDetached() || minecraft.level == null)
            return;
        Entity entity = camera.entity();
        Avatar avatar = AvatarManager.getAvatar(entity);
        if (avatar == null || !(entity instanceof LivingEntity living))
            return;
        float tickDelta = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(!minecraft.level.tickRateManager().isEntityFrozen(entity));

        FiguraSubmitter.submit(collector, avatar, null, (av, s, buffer) -> {
            av.firstPersonWorldRender(entity, buffer, poseStack, camera, tickDelta);
            return null;
        });

        if (!Configs.FIRST_PERSON_MATRICES.value)
            return;
        // runs the entity renderer only for Figura to compute part matrices, nothing gets drawn (see Avatar.firstPerson)
        @SuppressWarnings("unchecked")
        EntityRenderer<LivingEntity, EntityRenderState> renderer = (EntityRenderer<LivingEntity, EntityRenderState>) entityRenderDispatcher.getRenderer(living);
        EntityRenderState state = entityRenderDispatcher.extractEntity(living, tickDelta);
        Vec3 cam = levelRenderState.cameraRenderState.pos;
        Vec3 offset = renderer.getRenderOffset(state);
        Avatar.firstPerson = true;
        poseStack.pushPose();
        try {
            poseStack.translate(state.x - cam.x + offset.x, state.y - cam.y + offset.y, state.z - cam.z + offset.z);
            renderer.submit(state, poseStack, collector, levelRenderState.cameraRenderState);
        } finally {
            poseStack.popPose();
            Avatar.firstPerson = false;
        }
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void figura$worldRenderEvent(CallbackInfo ci) {
        float delta = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        AvatarManager.executeAll("worldRender", avatar -> avatar.render(delta));
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void figura$postWorldRenderEvent(CallbackInfo ci) {
        float delta = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        AvatarManager.executeAll("postWorldRender", avatar -> avatar.postWorldRenderEvent(delta));
    }

    @ModifyArg(method = "submitBlockOutline", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;submitHitOutline(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/rendertype/RenderType;Lnet/minecraft/client/renderer/state/level/BlockOutlineRenderState;IFZ)V", ordinal = 1), index = 4)
    private int figura$blockOutlineColor(int colorInt) {
        Avatar avatar = AvatarManager.getAvatar(this.minecraft.getCameraEntity());
        FiguraVec4 color;
        if (avatar == null || avatar.luaRuntime == null || (color = avatar.luaRuntime.renderer.blockOutlineColor) == null)
            return colorInt;
        return ARGB.colorFromFloat((float) color.w, (float) color.x, (float) color.y, (float) color.z);
    }
}
