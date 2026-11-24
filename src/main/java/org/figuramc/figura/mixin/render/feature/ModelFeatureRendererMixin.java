package org.figuramc.figura.mixin.render.feature;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import org.figuramc.figura.model.rendering.nodeRenderer.SubmitCallbacks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

// runs the callbacks Figura attached to a model submit around vanilla posing and drawing it
@Mixin(ModelFeatureRenderer.class)
public class ModelFeatureRendererMixin {

    @WrapOperation(method = "prepareModel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/Model;setupAnim(Ljava/lang/Object;)V"))
    private void figura$setupAnim(Model<?> model, Object state, Operation<Void> original,
                                  @Local(argsOnly = true) ModelFeatureRenderer.Submit<?> submit,
                                  @Share("figura$callbacks") LocalRef<SubmitCallbacks.Entry> callbacks) {
        SubmitCallbacks.Entry entry = SubmitCallbacks.take(submit);
        callbacks.set(entry);
        if (entry == null || !entry.preventAnimSetup())
            original.call(model, state);
    }

    @WrapOperation(method = "prepareModel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/Model;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"))
    private void figura$renderToBuffer(Model<?> model, PoseStack poseStack, VertexConsumer buffer, int light, int overlay, int color,
                                       Operation<Void> original, @Share("figura$callbacks") LocalRef<SubmitCallbacks.Entry> callbacks) {
        SubmitCallbacks.Entry entry = callbacks.get();
        if (entry == null) {
            original.call(model, poseStack, buffer, light, overlay, color);
            return;
        }
        if (!entry.runPre(poseStack))
            return;
        try {
            original.call(model, poseStack, buffer, light, overlay, color);
        } finally {
            entry.runPost();
        }
    }
}
