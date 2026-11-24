package org.figuramc.figura.mixin.render.nodeRenderer;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.world.item.ItemDisplayContext;
import org.apache.commons.lang3.function.TriFunction;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.ducks.NodeCollectorExtension;
import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;
import org.figuramc.figura.model.rendering.nodeRenderer.FiguraSubmitter;
import org.figuramc.figura.model.rendering.nodeRenderer.SubmitCallbacks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Moves the callbacks Figura queued on a model (or a bare model part, or an item display context) onto the
 * submits vanilla creates for it, and draws avatars straight into this collection.
 */
@Mixin(SubmitNodeCollection.class)
public class SubmitNodeCollectionMixin implements NodeCollectorExtension {

    @Override
    public <S extends EntityRenderState> void submitFiguraModel(Avatar avatar, S renderState, TriFunction<Avatar, S, FiguraBufferSource, Void> renderer) {
        FiguraSubmitter.submit((SubmitNodeCollection) (Object) this, avatar, renderState, renderer);
    }

    @ModifyExpressionValue(method = "submitModel", at = @At(value = "NEW", target = "net/minecraft/client/renderer/feature/ModelFeatureRenderer$Submit"))
    private ModelFeatureRenderer.Submit<?> figura$attachModelCallbacks(ModelFeatureRenderer.Submit<?> submit) {
        Model<?> model = submit.model();
        SubmitCallbacks.attach(submit, model);
        // submitModelPart wraps the part in a throwaway Model.Simple, the callbacks live on the part itself
        if (model instanceof Model.Simple)
            SubmitCallbacks.attach(submit, model.root());
        return submit;
    }

    @Inject(method = "submitModel", at = @At("RETURN"))
    private void figura$consumeModelCallbacks(Model<?> model, Object state, com.mojang.blaze3d.vertex.PoseStack poseStack,
                                              net.minecraft.client.renderer.rendertype.RenderType renderType, int light, int overlay,
                                              int tint, net.minecraft.client.renderer.texture.UvMapping uvMapping, int outline, CallbackInfo ci) {
        SubmitCallbacks.consume(model);
        if (model instanceof Model.Simple)
            SubmitCallbacks.consume(model.root());
    }

    @ModifyExpressionValue(method = "submitItem", at = @At(value = "NEW", target = "net/minecraft/client/renderer/feature/ItemFeatureRenderer$Submit"))
    private ItemFeatureRenderer.Submit figura$attachItemCallbacks(ItemFeatureRenderer.Submit submit) {
        SubmitCallbacks.attach(submit, submit.displayContext());
        return submit;
    }

    @Inject(method = "submitItem", at = @At("RETURN"))
    private void figura$consumeItemCallbacks(com.mojang.blaze3d.vertex.PoseStack poseStack, ItemDisplayContext displayContext, int light, int overlay,
                                             int outline, int[] tints, net.minecraft.client.resources.model.geometry.ItemQuads quads,
                                             net.minecraft.client.renderer.item.ItemStackRenderState.FoilType foil, CallbackInfo ci) {
        SubmitCallbacks.consume(displayContext);
    }
}
