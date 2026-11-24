
package org.figuramc.figura.mixin.render.model;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;
import org.figuramc.figura.ducks.FiguraSubmitCallBackExtension;
import org.figuramc.figura.ducks.PartPoseExtension;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

// i hate this sooo much
@Mixin(ModelPart.class)
public class ModelPartMixin implements FiguraSubmitCallBackExtension {
    @Unique
    private List<BiFunction<FiguraBufferSource, PoseStack, Boolean>> figura$preRenderingCallback;
    @Unique
    private List<Runnable> figura$postRenderingCallback;
    @Unique
    private boolean figura$preventAnimSetup;
    @Unique
    private boolean figura$keepCallbacks;

    // allocated on first use: there are thousands of these and almost none ever carry a callback
    @Override
    public void figura$addPreRenderingCallback(BiFunction<FiguraBufferSource, PoseStack, Boolean> callback) {
        if (figura$preRenderingCallback == null)
            figura$preRenderingCallback = new ArrayList<>(2);
        this.figura$preRenderingCallback.add(callback);
    }

    @Override
    public void figura$addPostRenderingCallback(Runnable callback) {
        if (figura$postRenderingCallback == null)
            figura$postRenderingCallback = new ArrayList<>(2);
        this.figura$postRenderingCallback.add(callback);
    }

    @Override
    public List<Runnable> figura$getPostRenderingCallbacks() {
        return figura$postRenderingCallback == null ? List.of() : figura$postRenderingCallback;
    }

    @Override
    public List<BiFunction<FiguraBufferSource, PoseStack, Boolean>> figura$getPreRenderingCallbacks() {
        return figura$preRenderingCallback == null ? List.of() : figura$preRenderingCallback;
    }

    @Override
    public boolean figura$getPreventAnimSetup() {
        return figura$preventAnimSetup;
    }

    @Override
    public void figura$setPreventAnimSetup(boolean prevent) {
        figura$preventAnimSetup = prevent;
    }

    @Override
    public boolean figura$keepCallbacks() {
        return figura$keepCallbacks;
    }

    @Override
    public void figura$setKeepCallbacks(boolean keep) {
        figura$keepCallbacks = keep;
    }

    @Shadow
    public boolean visible;

    // yipee store visibility in pose
    @ModifyReturnValue(method = "storePose", at = @At("TAIL"))
    public PartPose figura$storeVisibility(PartPose original) {
        ((PartPoseExtension)(Object)original).figura$setVisible(this.visible);
        return original;
    }

    @Inject(method = "loadPose", at = @At("HEAD"))
    public void figura$loadVisibility(PartPose pose, CallbackInfo ci) {
        if (((PartPoseExtension)(Object)pose).figura$isVisible() != null)
            this.visible = ((PartPoseExtension)(Object)pose).figura$isVisible();
    }
}
