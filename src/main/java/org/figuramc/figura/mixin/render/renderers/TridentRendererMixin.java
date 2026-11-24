package org.figuramc.figura.mixin.render.renderers;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.object.projectile.TridentModel;
import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.ThrownTridentRenderer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.ThrownTridentRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.ducks.FiguraEntityRenderStateExtension;
import org.figuramc.figura.ducks.FiguraProjectileRenderStateExtension;
import org.figuramc.figura.ducks.FiguraSubmitCallBackExtension;
import org.figuramc.figura.lua.api.entity.EntityAPI;
import org.figuramc.figura.permissions.Permissions;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.figuramc.figura.model.rendering.nodeRenderer.FiguraSubmitter;
import org.spongepowered.asm.mixin.Unique;

// tridents thrown by an avatar can be replaced by its trident parts
@Mixin(ThrownTridentRenderer.class)
public abstract class TridentRendererMixin<T extends ThrownTrident, S extends ThrownTridentRenderState> extends EntityRenderer<T, S> {

    protected TridentRendererMixin(EntityRendererProvider.Context ctx) {
        super(ctx);
    }

    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/entity/state/ThrownTridentRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;III)V"))
    private void figura$foilTrident(SubmitNodeCollector collector, Model<?> model, Object unit, PoseStack poseStack, RenderType renderType, int light, int overlay, int outline,
                                    Operation<Void> original, @Local(argsOnly = true) ThrownTridentRenderState state) {
        if (!figura$replaced(state, poseStack, collector))
            original.call(collector, model, unit, poseStack, renderType, light, overlay, outline);
    }

    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/entity/state/ThrownTridentRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/resources/Identifier;III)V"))
    private void figura$plainTrident(SubmitNodeCollector collector, Model<?> model, Object unit, PoseStack poseStack, Identifier texture, int light, int overlay, int outline,
                                     Operation<Void> original, @Local(argsOnly = true) ThrownTridentRenderState state) {
        if (!figura$replaced(state, poseStack, collector))
            original.call(collector, model, unit, poseStack, texture, light, overlay, outline);
    }

    @Unique
    private static boolean figura$replaced(ThrownTridentRenderState state, PoseStack poseStack, SubmitNodeCollector collector) {
        Integer id = ((FiguraEntityRenderStateExtension) state).figura$getEntityId();
        if (id == null || Minecraft.getInstance().level == null)
            return false;
        Projectile trident = (Projectile) AvatarManager.ENTITY_CACHE.computeIfAbsent(id, (id2) -> Minecraft.getInstance().level.getEntity(id2));
        Entity owner = trident == null ? null : trident.getOwner();
        Avatar avatar = owner == null ? null : AvatarManager.getAvatar(owner);
        if (avatar == null || avatar.permissions.get(Permissions.VANILLA_MODEL_EDIT) == 0)
            return false;

        float tickDelta = ((FiguraProjectileRenderStateExtension) state).figura$getTickDelta();
        boolean[] handled = new boolean[1];
        FiguraSubmitter.submit(collector, avatar, null, (av, s, buffer) -> {
            FiguraMod.pushProfiler(FiguraMod.MOD_ID);
            FiguraMod.pushProfiler(av);
            FiguraMod.pushProfiler("tridentRender");
            handled[0] = av.tridentRenderEvent(tickDelta, EntityAPI.wrap(trident)) || av.renderTrident(poseStack, buffer, tickDelta, state.lightCoords);
            FiguraMod.popProfiler(3);
            return null;
        });
        return handled[0];
    }

    @Inject(at = @At("HEAD"), method = "extractRenderState(Lnet/minecraft/world/entity/projectile/arrow/ThrownTrident;Lnet/minecraft/client/renderer/entity/state/ThrownTridentRenderState;F)V")
    void appendFiguraProperties(T trident, S tridentState, float f, CallbackInfo ci) {
        ((FiguraProjectileRenderStateExtension)tridentState).figura$setTickDelta(f);
    }
}
