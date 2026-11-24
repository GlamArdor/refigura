package org.figuramc.figura.mixin.render.renderers;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.entity.ArrowRenderer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.ArrowRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.ducks.FiguraEntityRenderStateExtension;
import org.figuramc.figura.ducks.FiguraProjectileRenderStateExtension;
import org.figuramc.figura.ducks.FiguraSubmitCallBackExtension;
import org.figuramc.figura.ducks.FiguraSubmitCallBackExtension;
import org.figuramc.figura.ducks.NodeCollectorExtension;
import org.figuramc.figura.lua.api.entity.EntityAPI;
import org.figuramc.figura.permissions.Permissions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.resources.Identifier;
import org.figuramc.figura.model.rendering.nodeRenderer.FiguraSubmitter;
import com.mojang.blaze3d.vertex.PoseStack;

// arrows shot by an avatar can be replaced by its arrow parts
@Mixin(ArrowRenderer.class)
public abstract class ArrowRendererMixin<T extends AbstractArrow, S extends ArrowRenderState> extends EntityRenderer<T, S> {

    protected ArrowRendererMixin(EntityRendererProvider.Context ctx) {
        super(ctx);
    }

    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/entity/state/ArrowRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/resources/Identifier;III)V"))
    private void figura$arrow(SubmitNodeCollector collector, Model<?> model, Object state, PoseStack poseStack, Identifier texture, int light, int overlay, int outline, Operation<Void> original) {
        S arrowState = (S) state;
        Integer id = ((FiguraEntityRenderStateExtension) arrowState).figura$getEntityId();
        Projectile arrow = id == null || Minecraft.getInstance().level == null ? null
                : (Projectile) AvatarManager.ENTITY_CACHE.computeIfAbsent(id, (id2) -> Minecraft.getInstance().level.getEntity(id2));
        Avatar avatar = arrow == null ? null : AvatarManager.getAvatar(arrow.getOwner());
        if (avatar == null || avatar.permissions.get(Permissions.VANILLA_MODEL_EDIT) == 0) {
            original.call(collector, model, state, poseStack, texture, light, overlay, outline);
            return;
        }

        float tickDelta = ((FiguraProjectileRenderStateExtension) arrowState).figura$getTickDelta();
        boolean[] handled = new boolean[1];
        FiguraSubmitter.submit(collector, avatar, null, (av, s, buffer) -> {
            FiguraMod.pushProfiler(FiguraMod.MOD_ID);
            FiguraMod.pushProfiler(av);
            FiguraMod.pushProfiler("arrowRender");
            handled[0] = av.arrowRenderEvent(tickDelta, EntityAPI.wrap(arrow)) || av.renderArrow(poseStack, buffer, tickDelta, light);
            FiguraMod.popProfiler(3);
            return null;
        });
        if (!handled[0])
            original.call(collector, model, state, poseStack, texture, light, overlay, outline);
    }

    @Inject(at = @At("HEAD"), method = "extractRenderState(Lnet/minecraft/world/entity/projectile/arrow/AbstractArrow;Lnet/minecraft/client/renderer/entity/state/ArrowRenderState;F)V")
    void appendFiguraProperties(T abstractArrow, S arrowRenderState, float f, CallbackInfo ci) {
        ((FiguraProjectileRenderStateExtension)arrowRenderState).figura$setTickDelta(f);
    }
}
