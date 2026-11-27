package org.figuramc.figura.mixin.render.renderers;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.ducks.CameraRenderStateExtension;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.spongepowered.asm.mixin.Unique;
import org.figuramc.figura.ducks.FiguraEntityRenderStateExtension;
import org.figuramc.figura.permissions.Permissions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.lua.api.nameplate.EntityNameplateCustomization;
import org.figuramc.figura.utils.TextUtils;
import org.figuramc.figura.avatar.Badges;
import org.figuramc.figura.FiguraMod;
import net.minecraft.client.Minecraft;
import java.util.regex.Pattern;

@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin<T extends Entity, S extends EntityRenderState> {

    @Inject(at = @At("HEAD"), method = "shouldRender", cancellable = true)
    private void shouldRender(T entity, Frustum frustum, double d, double e, double f, float partialTicks, CallbackInfoReturnable<Boolean> cir) {
        Avatar avatar = AvatarManager.getAvatar(entity);
        if (avatar != null && avatar.permissions.get(Permissions.OFFSCREEN_RENDERING) == 1)
            cir.setReturnValue(true);
    }

    // a copy of the local player in a screen (Emotecraft's emote previews): the player's avatar, fully lit; every
    // way of drawing an entity in a screen extracts its state here (states can be reused, so the tag is always set)
    @Inject(at = @At("TAIL"), method = "extractRenderState")
    private void markGuiPreview(T entity, S entityRenderState, float f, CallbackInfo ci) {
        if (org.figuramc.figura.avatar.GuiPreviews.isOwnPreview(entity))
            org.figuramc.figura.avatar.GuiPreviews.mark(entity, entityRenderState);
        else if (((FiguraEntityRenderStateExtension) entityRenderState).figura$getGuiPreview() != null)
            ((FiguraEntityRenderStateExtension) entityRenderState).figura$setGuiPreview(null);
    }

    @Inject(at = @At("HEAD"), method = "extractRenderState")
    private void extractRenderState(T entity, S entityRenderState, float f, CallbackInfo ci) {
        ((FiguraEntityRenderStateExtension)entityRenderState).figura$setEntityId(entity.getId());
        ((FiguraEntityRenderStateExtension)entityRenderState).figura$setTickDelta(f);
    }


    // nameplates: hidden by the avatar, text and badges for players, and the camera state tagged for SubmitNodeCollectionNameTagMixin
    @Inject(method = "submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V", at = @At("HEAD"), cancellable = true)
    private void figura$hideNameplate(EntityRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera, int offset, CallbackInfo ci) {
        if (Configs.ENTITY_NAMEPLATE.value == 0 || AvatarManager.panic)
            return;
        Avatar avatar = AvatarManager.getAvatar(state);
        EntityNameplateCustomization custom = avatar == null || avatar.luaRuntime == null ? null : avatar.luaRuntime.nameplate.ENTITY;
        if (custom == null)
            return;
        if (avatar.permissions.get(Permissions.NAMEPLATE_EDIT) == 0) {
            avatar.noPermissions.add(Permissions.NAMEPLATE_EDIT);
            return;
        }
        avatar.noPermissions.remove(Permissions.NAMEPLATE_EDIT);
        if (!custom.visible)
            ci.cancel();
    }

    @ModifyArg(method = "submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitNameTag(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/phys/Vec3;ILnet/minecraft/network/chat/Component;ZILnet/minecraft/client/renderer/state/level/CameraRenderState;)V", ordinal = 1), index = 3)
    private Component figura$playerNameText(Component text, @Local(argsOnly = true) EntityRenderState state) {
        int config = Configs.ENTITY_NAMEPLATE.value;
        if (config == 0 || AvatarManager.panic || !(state instanceof AvatarRenderState player) || player.nameTag == null)
            return text;

        // built once per tick: within a tick the result is the same object, so the layout cache downstream hits too
        org.figuramc.figura.utils.NameCache cached = org.figuramc.figura.utils.NameCache.CACHE.get(player.id);
        if (cached != null && cached.tick() == FiguraMod.ticks && org.figuramc.figura.model.rendering.RenderShortcuts.on)
            return cached.result();

        Avatar avatar = AvatarManager.getAvatar(player);
        EntityNameplateCustomization custom = avatar == null || avatar.luaRuntime == null ? null : avatar.luaRuntime.nameplate.ENTITY;
        boolean hasCustom = custom != null && avatar.permissions.get(Permissions.NAMEPLATE_EDIT) == 1;

        Component name = player.nameTag;
        Component json = hasCustom ? custom.getJson() : null;
        // the text replacing walks and rebuilds the whole component every frame for every player; the
        // inputs rarely change, so the last result per entity is kept
        Component replacement;
        if (cached != null && cached.json() == json && cached.name().equals(name)) {
            replacement = cached.replacement();
        } else {
            replacement = json != null ? json.copy() : name;
            replacement = TextUtils.replaceInText(replacement, "\\$\\{name\\}", name);
            cached = null;
        }
        Component named = replacement;

        Entity entity = Minecraft.getInstance().level == null ? null : org.figuramc.figura.avatar.GuiPreviews.entityById(player.id);
        if (entity != null) // null while dead
            replacement = Badges.appendBadgesCached(replacement, entity.getUUID(), config > 1);

        Component result;
        if (cached != null && cached.text().equals(text) && cached.badged().equals(replacement))
            result = cached.result();
        else
            result = TextUtils.replaceInText(text, "\\b" + Pattern.quote(name.getString()) + "\\b", replacement);
        org.figuramc.figura.utils.NameCache.put(player.id, new org.figuramc.figura.utils.NameCache(json, name, named, text, replacement, result, FiguraMod.ticks));
        return result;
    }


    @ModifyArg(method = "submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitNameTag(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/phys/Vec3;ILnet/minecraft/network/chat/Component;ZILnet/minecraft/client/renderer/state/level/CameraRenderState;)V", ordinal = 0), index = 6)
    private CameraRenderState figura$tagScoreCamera(CameraRenderState camera, @Local(argsOnly = true) EntityRenderState state) {
        return figura$tagCamera(camera, state, false);
    }

    @ModifyArg(method = "submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitNameTag(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/phys/Vec3;ILnet/minecraft/network/chat/Component;ZILnet/minecraft/client/renderer/state/level/CameraRenderState;)V", ordinal = 1), index = 6)
    private CameraRenderState figura$tagNameCamera(CameraRenderState camera, @Local(argsOnly = true) EntityRenderState state) {
        return figura$tagCamera(camera, state, state instanceof AvatarRenderState);
    }

    @Unique
    private static CameraRenderState figura$tagCamera(CameraRenderState camera, EntityRenderState state, boolean wholeName) {
        Avatar avatar = AvatarManager.getAvatar(state);
        if (avatar == null)
            return camera;
        // one tagged copy per avatar and kind, refilled: the copy is only read while the tag is submitted
        CameraRenderState replacement = avatar.nameplateCamera(wholeName);
        replacement.pos = camera.pos;
        replacement.blockPos = camera.blockPos;
        replacement.initialized = camera.initialized;
        replacement.orientation = camera.orientation;
        ((CameraRenderStateExtension) replacement).figura$setAvatar(avatar);
        ((CameraRenderStateExtension) replacement).figura$setRenderingNameTag(wholeName);
        return replacement;
    }
}
