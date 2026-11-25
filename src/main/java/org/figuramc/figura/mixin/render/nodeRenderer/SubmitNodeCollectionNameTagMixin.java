package org.figuramc.figura.mixin.render.nodeRenderer;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.feature.TextFeatureRenderer;
import net.minecraft.client.renderer.feature.phase.SimpleFeatureRenderPhase;
import net.minecraft.client.renderer.feature.phase.TranslucentFeatureRenderPhase;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.Vec3;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.ducks.CameraRenderStateExtension;
import org.figuramc.figura.lua.api.nameplate.EntityNameplateCustomization;
import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.figura.permissions.Permissions;
import org.figuramc.figura.utils.TextUtils;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Custom entity nameplates (pivot, position, scale, light, background, shadow, outline, several lines). The
 * entity renderer tags the camera state with the avatar; when that avatar edits its nameplate the whole tag is
 * laid out here the same way vanilla does it, with the avatar's values swapped in.
 */
@Mixin(SubmitNodeCollection.class)
public class SubmitNodeCollectionNameTagMixin {
    @Shadow @Final public SimpleFeatureRenderPhase solid;
    @Shadow @Final public SimpleFeatureRenderPhase nameTags;
    @Shadow @Final public TranslucentFeatureRenderPhase seeThrough;

    @Inject(method = "submitNameTag", at = @At("HEAD"), cancellable = true)
    private void figura$customNameplate(PoseStack poseStack, @Nullable Vec3 attachment, int offset, Component name, boolean seeThrough,
                                        int lightCoords, CameraRenderState camera, CallbackInfo ci) {
        CameraRenderStateExtension ext = (CameraRenderStateExtension) camera;
        Avatar avatar = ext.figura$getAvatar();
        if (avatar == null || attachment == null)
            return;
        boolean wholeName = ext.figura$isRenderingNameTag();
        EntityNameplateCustomization custom = avatar.luaRuntime == null ? null : avatar.luaRuntime.nameplate.ENTITY;
        if (Configs.ENTITY_NAMEPLATE.value <= 0 || AvatarManager.panic)
            return;
        if (custom == null || avatar.permissions.get(Permissions.NAMEPLATE_EDIT) != 1) {
            // the score line is a new text every frame, only the name line gains from the cache
            if (wholeName && org.figuramc.figura.model.rendering.RenderShortcuts.on) {
                ci.cancel();
                figura$plainNameplate(poseStack, attachment, offset, name, seeThrough, lightCoords, camera);
            }
            return;
        }
        ci.cancel();

        FiguraMod.pushProfiler(FiguraMod.MOD_ID);
        FiguraMod.pushProfiler("nameplate");
        Minecraft minecraft = Minecraft.getInstance();
        Font font = minecraft.font;

        poseStack.pushPose();
        FiguraVec3 pivot = custom.getPivot();
        if (pivot != null)
            poseStack.translate(pivot.x, pivot.y, pivot.z);
        else
            poseStack.translate(attachment.x, attachment.y + 0.5, attachment.z);
        poseStack.rotate(camera.orientation);
        FiguraVec3 pos = custom.getPos();
        if (pos != null)
            poseStack.translate(pos.x, pos.y, pos.z);
        FiguraVec3 scale = FiguraVec3.of(0.025, -0.025, 0.025);
        if (custom.getScale() != null)
            scale.multiply(custom.getScale());
        poseStack.scale((float) scale.x, (float) scale.y, (float) scale.z);
        Matrix4f pose = new Matrix4f(poseStack.last().pose());
        poseStack.popPose();

        int light = custom.light != null ? custom.light : lightCoords;
        float backgroundAlpha = minecraft.gameRenderer.gameRenderState().optionsRenderState.getBackgroundOpacity(0.25F);
        int background = custom.background != null ? custom.background : ARGB.color(backgroundAlpha, 0xFF000000);
        int textColor = ARGB.color(Math.max((backgroundAlpha + 0.75F) * 0.5F, 0.5F), -1);
        int outline = custom.outline ? (custom.outlineColor != null ? custom.outlineColor : 0x202020) | 0xFF000000 : 0;

        // split, measured and ordered once per text (NameplateLayout), not every frame
        org.figuramc.figura.utils.NameplateLayout layout = org.figuramc.figura.utils.NameplateLayout.of(name, wholeName, font);
        int count = layout.lines().length;
        for (int i = 0; i < count; i++) {
            if (layout.strings()[i].isEmpty())
                continue;
            float x = -layout.widths()[i] / 2f;
            float y = offset + (font.lineHeight + 1) * (i - count + 1);
            var text = layout.lines()[i];
            if (seeThrough) {
                figura$part(new TextFeatureRenderer.Submit(pose, Font.DisplayMode.NORMAL, LightCoordsUtil.lightCoordsWithEmission(light, 2),
                        new TextFeatureRenderer.Content.Text(x, y, text, custom.shadow, -1, 0, outline)));
                this.seeThrough.submit(new TextFeatureRenderer.Submit(pose, Font.DisplayMode.SEE_THROUGH, light,
                        new TextFeatureRenderer.Content.Text(x, y, text, false, textColor, background, 0)));
            } else {
                figura$part(new TextFeatureRenderer.Submit(pose, Font.DisplayMode.NORMAL, light,
                        new TextFeatureRenderer.Content.Text(x, y, text, custom.shadow, textColor, background, outline)));
            }
        }
        FiguraMod.popProfiler(2);
    }

    /**
     * What vanilla does, with the width and the ordered text taken from NameplateLayout: the name of a player with
     * an avatar is the same object for a whole tick (EntityRendererMixin), so it is not measured every frame.
     */
    @Unique
    private void figura$plainNameplate(PoseStack poseStack, Vec3 attachment, int offset, Component name, boolean seeThrough, int lightCoords, CameraRenderState camera) {
        Minecraft minecraft = Minecraft.getInstance();
        poseStack.pushPose();
        poseStack.translate(attachment.x, attachment.y + 0.5, attachment.z);
        poseStack.rotate(camera.orientation);
        poseStack.scale(0.025F, -0.025F, 0.025F);
        Matrix4f pose = new Matrix4f(poseStack.last().pose());
        poseStack.popPose();
        org.figuramc.figura.utils.NameplateLayout layout = org.figuramc.figura.utils.NameplateLayout.of(name, false, minecraft.font);
        float x = -layout.widths()[0] / 2f;
        float backgroundAlpha = minecraft.gameRenderer.gameRenderState().optionsRenderState.getBackgroundOpacity(0.25F);
        int background = ARGB.color(backgroundAlpha, 0xFF000000);
        int textColor = ARGB.color(Math.max((backgroundAlpha + 0.75F) * 0.5F, 0.5F), -1);
        var text = layout.lines()[0];
        if (seeThrough) {
            figura$part(new TextFeatureRenderer.Submit(pose, Font.DisplayMode.NORMAL, LightCoordsUtil.lightCoordsWithEmission(lightCoords, 2),
                    new TextFeatureRenderer.Content.Text(x, offset, text, false, -1, 0, 0)));
            this.seeThrough.submit(new TextFeatureRenderer.Submit(pose, Font.DisplayMode.SEE_THROUGH, lightCoords,
                    new TextFeatureRenderer.Content.Text(x, offset, text, false, textColor, background, 0)));
        } else {
            figura$part(new TextFeatureRenderer.Submit(pose, Font.DisplayMode.NORMAL, lightCoords,
                    new TextFeatureRenderer.Content.Text(x, offset, text, false, textColor, background, 0)));
        }
    }

    @Unique
    private void figura$part(TextFeatureRenderer.Submit submit) {
        if (submit.content() instanceof TextFeatureRenderer.Content.Text text && ARGB.alpha(text.color()) == 255
                && ARGB.alpha(text.backgroundColor()) == 0 && RenderSystem.isRenderingLevel)
            solid.submit(submit);
        else
            nameTags.submit(submit);
    }
}
