package org.figuramc.figura.mixin.render.nodeRenderer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import net.minecraft.client.renderer.feature.phase.SimpleFeatureRenderPhase;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Custom geometry only knows two phases, solid and translucent. Glint and portal style types ask for the solid
 * model phase, and with "improved transparency" on the translucent phase is the OIT one, which throws for any
 * render type without OIT pipelines. Both cases go to the solid phase here, so avatars using those types neither
 * draw in the wrong order nor crash the frame.
 */
@Mixin(SubmitNodeCollection.class)
public class SubmitNodeCollectionCustomGeometryMixin {
    @Shadow @Final public SimpleFeatureRenderPhase solid;
    @Shadow @Final public SimpleFeatureRenderPhase oitTranslucent;
    @Shadow @Final public SimpleFeatureRenderPhase translucentCustomGeometry;

    @Inject(method = "submitCustomGeometry", at = @At("HEAD"), cancellable = true)
    private void figura$solidPhaseFallback(PoseStack poseStack, RenderType renderType, SubmitNodeCollector.CustomGeometryRenderer renderer, CallbackInfo ci) {
        if (renderType.isOutline() || !renderType.hasBlending())
            return;
        boolean oit = translucentCustomGeometry == oitTranslucent;
        if (renderType.forceSolidModelPhase() || (oit && renderType.prepare().pipelineProvider().apply(net.minecraft.client.renderer.oit.OitStage.ACCUMULATE) == null)) {
            solid.submit(new CustomFeatureRenderer.Submit(poseStack.last().copy(), renderType, renderer));
            ci.cancel();
        }
    }
}
