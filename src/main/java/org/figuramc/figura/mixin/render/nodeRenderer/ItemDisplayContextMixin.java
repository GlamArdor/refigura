package org.figuramc.figura.mixin.render.nodeRenderer;

import com.mojang.blaze3d.vertex.PoseStack;
import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import org.figuramc.figura.ducks.FiguraSubmitCallBackExtension;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

// GOD HELP ME, what even, i hate hate hate this, i have no other way to pass the callbacks through
@Mixin(ItemDisplayContext.class)
public class ItemDisplayContextMixin implements FiguraSubmitCallBackExtension {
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

}
