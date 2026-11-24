package org.figuramc.figura.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.ducks.GameRendererAccessor;
import org.figuramc.figura.gui.FiguraHudRenderer;
import org.figuramc.figura.gui.FiguraPortraitRenderer;
import org.figuramc.figura.lua.api.ClientAPI;
import org.figuramc.figura.utils.RenderUtils;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin implements GameRendererAccessor {

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private GuiRenderer guiRenderer;
    @Shadow @Final private List<Identifier> requestedPostEffects;

    @Unique
    private Avatar figura$cameraAvatar() {
        Entity entity = this.minecraft.getCameraEntity();
        return AvatarManager.getAvatar(entity == null ? this.minecraft.player : entity);
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void figura$countFrame(CallbackInfo ci) {
        org.figuramc.figura.FiguraMod.frames++;
        org.figuramc.figura.avatar.CrowdControl.onFrame(org.figuramc.figura.FiguraMod.frames);
    }

    // the avatar's post shader joins vanilla's list of requested effects, like the spectator ones
    @Inject(method = "update", at = @At("RETURN"))
    private void figura$requestAvatarPostEffect(CallbackInfo ci) {
        Avatar avatar = figura$cameraAvatar();
        if (!RenderUtils.vanillaModelAndScript(avatar))
            return;
        Identifier shader = avatar.luaRuntime.renderer.postShader;
        if (shader != null && !requestedPostEffects.contains(shader))
            requestedPostEffects.add(shader);
    }

    // scripts that move the camera turn view bobbing off, unless a shader pack does its own (bobbing fix idea from Iris)
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;bobView(Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;)V"))
    private void figura$stopBobView(GameRenderer instance, CameraRenderState state, PoseStack stack, Operation<Void> original) {
        if (!RenderUtils.vanillaModelAndScript(figura$cameraAvatar()) || ClientAPI.hasShaderPack())
            original.call(instance, state, stack);
    }

    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;bobHurt(Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;)V"))
    private void figura$stopBobHurt(GameRenderer instance, CameraRenderState state, PoseStack stack, Operation<Void> original) {
        if (!RenderUtils.vanillaModelAndScript(figura$cameraAvatar()) || ClientAPI.hasShaderPack())
            original.call(instance, state, stack);
    }

    @ModifyArg(method = "<init>", index = 2,
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/render/GuiRenderer;<init>(Lnet/minecraft/client/renderer/state/gui/GuiRenderState;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;Ljava/util/List;)V"))
    private List<PictureInPictureRenderer<?>> figura$addRenderers(List<PictureInPictureRenderer<?>> list) {
        List<PictureInPictureRenderer<?>> newList = new ArrayList<>(list);
        newList.add(new FiguraPortraitRenderer());
        newList.add(new FiguraHudRenderer());
        return newList;
    }

    @Override
    public GuiRenderer figura$getGuiRenderer() {
        return guiRenderer;
    }
}
