package org.figuramc.figura.mixin.render.feature;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import org.figuramc.figura.model.rendering.nodeRenderer.SubmitCallbacks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemFeatureRenderer.class)
public class ItemFeatureRendererMixin {
    @WrapOperation(method = "prepareSubmit", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/feature/ItemFeatureRenderer;prepareMainSubmit(Lnet/minecraft/client/renderer/feature/ItemFeatureRenderer$Submit;)V"))
    private void figura$itemCallbacks(ItemFeatureRenderer instance, ItemFeatureRenderer.Submit submit, Operation<Void> original) {
        SubmitCallbacks.Entry entry = SubmitCallbacks.take(submit);
        if (entry == null) {
            original.call(instance, submit);
            return;
        }
        if (!entry.runPre(new com.mojang.blaze3d.vertex.PoseStack()))
            return;
        try {
            original.call(instance, submit);
        } finally {
            entry.runPost();
        }
    }
}
