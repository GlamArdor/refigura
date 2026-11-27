package org.figuramc.figura.mixin.render.renderers;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.avatar.AvatarJobs;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.ducks.FiguraEntityRenderStateExtension;
import org.figuramc.figura.ducks.FiguraSubmitCallBackExtension;
import org.figuramc.figura.ducks.LivingEntityRendererAccessor;
import org.figuramc.figura.ducks.NodeCollectorExtension;
import org.figuramc.figura.gui.PopupMenu;
import org.figuramc.figura.lua.api.vanilla_model.VanillaPart;
import org.figuramc.figura.math.matrix.FiguraMat4;
import org.figuramc.figura.model.rendering.PartFilterScheme;
import org.figuramc.figura.model.rendering.RenderShortcuts;
import org.figuramc.figura.permissions.Permissions;
import org.figuramc.figura.utils.RenderUtils;
import org.figuramc.figura.utils.ui.UIHelper;
import org.jetbrains.annotations.NotNull;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.List;
import org.figuramc.figura.model.rendering.nodeRenderer.FiguraSubmitter;
import org.figuramc.figura.model.rendering.nodeRenderer.SubmitCallbacks;

/**
 * Avatars on living entities. In 26.x the entity model is submitted before it is posed (the feature renderer
 * poses it later), so the avatar is drawn where the pose stack holds the model transform: the model is posed
 * here for Figura to read, the avatar is recorded and submitted, and the edits Figura makes to the vanilla
 * model travel with the model submit as callbacks.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin<T extends LivingEntity, S extends LivingEntityRenderState, M extends EntityModel<S>> extends EntityRenderer<T,S> implements RenderLayerParent<S, M> {

    protected LivingEntityRendererMixin(EntityRendererProvider.Context context) {
        super(context);
    }

    @Shadow @Final protected List<RenderLayer<S, M>> layers;

    @Shadow
    public static int getOverlayCoords(LivingEntityRenderState arg, float whiteOverlayProgress) {
        return 0;
    }

    @Shadow protected abstract float getWhiteOverlayProgress(S arg);

    @Shadow protected abstract boolean isBodyVisible(S livingEntityRenderState);

    @Shadow @Final protected ItemModelResolver itemModelResolver;

    @Shadow
    public abstract @NotNull M getModel();

    @Unique
    private Avatar currentAvatar;
    @Unique
    private Matrix4f lastPose;
    // the model holds this avatar's pose and edits from drawAvatar until popPose: vanilla's own setupAnim
    // before the layers would give the same pose, so it is skipped and the edits are not made again
    @Unique
    private boolean figura$posed;
    // whether drawAvatar changed the model, i.e. popPose has something to restore
    @Unique
    private boolean figura$edited;
    // a worker job held back until the layers ran (avatars with ITEM_RENDER), started at popPose
    @Unique
    private Runnable figura$pendingJob;

    @Unique
    private void figura$startPendingJob() {
        Runnable pending = figura$pendingJob;
        if (pending != null) {
            figura$pendingJob = null;
            pending.run();
        }
    }

    @Inject(at = @At("HEAD"), method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V")
    private void onRender(S state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera, CallbackInfo ci) {
        figura$startPendingJob(); // left over only if the last entity's submit threw
        currentAvatar = AvatarManager.getAvatar(state);
        if (currentAvatar == null)
            return;
        lastPose = new Matrix4f(poseStack.last().pose());
    }

    // the pose stack now holds the full model transform: pose the model, read it, draw the avatar
    @Inject(at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;isBodyVisible(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;)Z", ordinal = 0),
            method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", cancellable = true)
    private void figura$drawAvatar(S state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera, CallbackInfo ci) {
        Avatar avatar = currentAvatar;
        if (avatar == null)
            return;
        M model = getModel();
        // another player's avatar goes to a worker: the shared model is posed, edited and read here once
        boolean onWorker = AvatarJobs.canDispatch() && !FiguraSubmitter.isNested() && !Avatar.firstPerson && avatar.canDrawOnWorker()
                && ((FiguraEntityRenderStateExtension) state).figura$getEntityId() != null && Minecraft.getInstance().level != null;

        model.setupAnim(state);
        boolean edits = figura$transformParts(avatar, model);
        if (!onWorker) {
            avatar.updateMatrices(model, poseStack);
            if (avatar.luaRuntime != null)
                avatar.luaRuntime.vanilla_model.PLAYER.restore(model);
        }

        if (Avatar.firstPerson) {
            // only the matrices were wanted
            currentAvatar = null;
            lastPose = null;
            poseStack.popPose();
            ci.cancel();
            return;
        }

        boolean showBody = isBodyVisible(state);
        boolean translucent = !showBody && !state.isInvisibleToPlayer;
        boolean glowing = !showBody && state.appearsGlowing();
        boolean invisible = !translucent && !showBody && !glowing;
        Integer entityIdBoxed = ((FiguraEntityRenderStateExtension) state).figura$getEntityId();
        if (entityIdBoxed == null || Minecraft.getInstance().level == null)
            return;
        Entity entity = org.figuramc.figura.avatar.GuiPreviews.entityById(entityIdBoxed);
        float tickDelta = ((FiguraEntityRenderStateExtension) state).figura$getTickDelta();
        int overlay = getOverlayCoords(state, getWhiteOverlayProgress(state));
        Matrix4f diff = new Matrix4f(lastPose).invert().mul(poseStack.last().pose());

        if (onWorker) {
            PartFilterScheme filter = invisible ? PartFilterScheme.PIVOTS : PartFilterScheme.MODEL;
            FiguraMat4 poseMatrix = new FiguraMat4().set(diff);
            // the model still has the avatar's edits from above: read once for the pivots and the worker
            avatar.prepareWorkerDraw(entity, state.yRot, tickDelta, translucent ? 0.15f : 1f, poseStack, state.lightCoords, overlay, model, filter, translucent, glowing);
            if (RenderShortcuts.on) {
                // the pose stays for the layers (restored at popPose)
                if (edits)
                    figura$doPosTransform(avatar, model);
                figura$posed = true;
                figura$edited = edits;
            } else if (avatar.luaRuntime != null) {
                avatar.luaRuntime.vanilla_model.PLAYER.restore(model);
            }
            Runnable start = () -> AvatarJobs.dispatch(avatar, collector, recorder -> avatar.drawOnWorker(recorder, tickDelta, poseMatrix));
            // an avatar with ITEM_RENDER scripts is asked for the held and worn items by the layers right after
            // this, which waited for its whole job (the scripts cannot run on two threads): its job starts after
            // the layers instead (at popPose), so ITEM_RENDER now runs before the frame's RENDER event
            if (AvatarJobs.itemsBeforeJob && avatar.hasItemRenderEvent())
                figura$pendingJob = start;
            else
                start.run();
        } else FiguraSubmitter.submit(collector, avatar, state, (av, s, bufferSource) -> {
            PartFilterScheme filter = invisible ? PartFilterScheme.PIVOTS : PartFilterScheme.MODEL;
            FiguraMod.pushProfiler(FiguraMod.MOD_ID);
            FiguraMod.pushProfiler(av);
            FiguraMod.pushProfiler("render");
            FiguraMat4 poseMatrix = new FiguraMat4().set(diff);
            figura$transformParts(av, model);
            FiguraMod.popPushProfiler("renderEvent");
            av.renderEvent(tickDelta, poseMatrix);
            av.render(entity, s.yRot, tickDelta, translucent ? 0.15f : 1f, poseStack, bufferSource, s.lightCoords, overlay, model, filter, translucent, glowing);
            FiguraMod.popPushProfiler("postRenderEvent");
            av.postRenderEvent(tickDelta, poseMatrix);
            FiguraMod.popProfiler(3);
            if (av.luaRuntime != null)
                av.luaRuntime.vanilla_model.PLAYER.restore(model);
            return null;
        });

        // when vanilla later poses and draws the model, apply the avatar's edits to it again; the values are read
        // then, so edits from the render event are not a frame late. Nothing to do for avatars without edits
        if (!RenderShortcuts.on) {
            FiguraSubmitCallBackExtension callbacks = (FiguraSubmitCallBackExtension) model;
            callbacks.figura$addPreRenderingCallback((buffer, pose) -> {
                figura$transformParts(avatar, model);
                figura$doPosTransform(avatar, model);
                return true;
            });
            callbacks.figura$addPostRenderingCallback(() -> {
                if (avatar.luaRuntime != null)
                    avatar.luaRuntime.vanilla_model.PLAYER.restore(model);
            });
        } else if (edits) {
            VanillaPart player = avatar.luaRuntime.vanilla_model.PLAYER;
            FiguraSubmitCallBackExtension callbacks = (FiguraSubmitCallBackExtension) model;
            callbacks.figura$addPreRenderingCallback((buffer, pose) -> {
                player.applyEdits(model);
                return true;
            });
            callbacks.figura$addPostRenderingCallback(player::undoEdits);
        }
    }

    @WrapOperation(at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Ljava/lang/Object;)V"), method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V")
    private void figura$setupOnce(EntityModel<?> model, Object state, Operation<Void> original) {
        if (!figura$posed)
            original.call(model, state);
    }

    @ModifyArg(
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/texture/UvMapping;I)V"),
            method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            index = 5
    )
    private int customOverlay(int overlay) {
        return LivingEntityRendererAccessor.overrideOverlay.orElse(overlay);
    }

    // callbacks queued for the model submit must not leak to the next entity if vanilla skipped it (invisible body)
    @Inject(at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Ljava/lang/Object;)V"), method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V")
    private void figura$beforeLayers(S state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera, CallbackInfo ci) {
        if (currentAvatar != null)
            SubmitCallbacks.consume(getModel());
    }

    // layers (armor, items, elytra...) copy the model pose at submit time, so they must see the avatar's edits too
    @Inject(at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Ljava/lang/Object;)V", shift = At.Shift.AFTER), method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V")
    private void figura$layersSeeEdits(S state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera, CallbackInfo ci) {
        if (currentAvatar == null || figura$posed)
            return;
        figura$transformParts(currentAvatar, getModel());
        figura$doPosTransform(currentAvatar, getModel());
    }

    @Inject(at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;popPose()V"), method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V")
    private void nullifyAvatar(S state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera, CallbackInfo ci) {
        figura$startPendingJob();
        if (currentAvatar == null)
            return;
        if (currentAvatar.luaRuntime != null && (!figura$posed || figura$edited))
            currentAvatar.luaRuntime.vanilla_model.PLAYER.restore(getModel());
        SubmitCallbacks.consume(getModel());
        currentAvatar = null;
        lastPose = null;
        figura$posed = false;
        figura$edited = false;
    }

    @Inject(method = "shouldShowName(Lnet/minecraft/world/entity/LivingEntity;D)Z", at = @At("HEAD"), cancellable = true)
    private void shouldShowName(T livingEntity, double d, CallbackInfoReturnable<Boolean> cir) {
        if (UIHelper.paperdoll)
            cir.setReturnValue(Configs.PREVIEW_NAMEPLATE.value);
        else if (!!Minecraft.getInstance().gui.hud.isHidden() || livingEntity.getUUID().equals(PopupMenu.getEntityId()))
            cir.setReturnValue(false);
        else if (!AvatarManager.panic) {
            if (Configs.SELF_NAMEPLATE.value && livingEntity == Minecraft.getInstance().player)
                cir.setReturnValue(true);
            else if (Configs.NAMEPLATE_RENDER.value == 2 || (Configs.NAMEPLATE_RENDER.value == 1 && livingEntity != FiguraMod.extendedPickEntity))
                cir.setReturnValue(false);
        }
    }

    /** Saves the model for scripts and moves its parts; true when the avatar may and does edit it. */
    @Unique
    boolean figura$transformParts(Avatar currentAvatar, M model) {
        if (currentAvatar.luaRuntime != null) {
            VanillaPart part = currentAvatar.luaRuntime.vanilla_model.PLAYER;
            part.save(model);
            if (currentAvatar.permissions.get(Permissions.VANILLA_MODEL_EDIT) == 1 && (!RenderShortcuts.on || part.hasEdits())) {
                // this one basically does transformations such as rotation
                part.preTransform(model);
                return true;
            }
        }
        return false;
    }

    @Unique
    void figura$doPosTransform(Avatar currentAvatar, M model) {
        // this is responsible for visibility stuff
        if (currentAvatar.luaRuntime != null && currentAvatar.permissions.get(Permissions.VANILLA_MODEL_EDIT) == 1)
            currentAvatar.luaRuntime.vanilla_model.PLAYER.posTransform(model);
    }

    // Add the skull item back in after it being cleared
    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;clear()V", ordinal = 0, shift = At.Shift.AFTER))
    private void figura$restoreHeadItem(T entity, S livingEntityRenderState, float f, CallbackInfo ci) {
       this.itemModelResolver.updateForLiving(livingEntityRenderState.headItem, entity.getItemBySlot(EquipmentSlot.HEAD), ItemDisplayContext.HEAD, entity);
    }

    @Inject(method = "isEntityUpsideDown", at = @At("HEAD"), cancellable = true)
    private void isEntityUpsideDown(T entity, CallbackInfoReturnable<Boolean> cir) {
        Avatar avatar = AvatarManager.getAvatar(entity);
        if (RenderUtils.vanillaModelAndScript(avatar)) {
            Boolean upsideDown = avatar.luaRuntime.renderer.upsideDown;
            if (upsideDown != null)
                cir.setReturnValue(upsideDown);
        }
    }
}
