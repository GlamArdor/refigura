package org.figuramc.figura.mixin.render.feature;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.feature.FlameFeatureRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.utils.RenderUtils;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

// avatars can swap the burning textures for their own
@Mixin(FlameFeatureRenderer.class)
public class FlameFeatureRendererMixin {
    @WrapOperation(method = "buildGroup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/feature/FlameFeatureRenderer;prepare(Lnet/minecraft/client/renderer/feature/FlameFeatureRenderer$Submit;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;)V"))
    private void figura$fireTextures(FlameFeatureRenderer instance, FlameFeatureRenderer.Submit submit, VertexConsumer buffer,
                                     TextureAtlasSprite fire1, TextureAtlasSprite fire2, Operation<Void> original) {
        Avatar avatar = AvatarManager.getAvatar(submit.entityRenderState());
        if (avatar != null) {
            TextureAtlasSprite first = RenderUtils.firstFireLayer(avatar);
            TextureAtlasSprite second = RenderUtils.secondFireLayer(avatar);
            if (first != null) fire1 = first;
            if (second != null) fire2 = second;
        }
        original.call(instance, submit, buffer, fire1, fire2);
    }
}
