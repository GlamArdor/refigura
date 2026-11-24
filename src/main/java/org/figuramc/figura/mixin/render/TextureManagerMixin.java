package org.figuramc.figura.mixin.render;

import net.minecraft.client.renderer.texture.TextureManager;
import org.figuramc.figura.model.rendering.texture.FiguraTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// while vanilla closes every texture at once, Figura textures must not unregister themselves from the map it walks
@Mixin(TextureManager.class)
public class TextureManagerMixin {
    @Inject(method = "close", at = @At("HEAD"))
    private void figura$closingAll(CallbackInfo ci) {
        FiguraTexture.managerClosing = true;
    }

    @Inject(method = "close", at = @At("RETURN"))
    private void figura$closedAll(CallbackInfo ci) {
        FiguraTexture.managerClosing = false;
    }
}
