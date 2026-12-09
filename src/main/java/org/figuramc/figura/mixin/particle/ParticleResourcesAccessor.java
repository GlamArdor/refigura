package org.figuramc.figura.mixin.particle;

import net.minecraft.client.particle.ParticleResources;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Intrinsic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(ParticleResources.class)
public interface ParticleResourcesAccessor {

    // 26.4: one static map for all, keyed by the particle provider's registry key
    @Accessor("SPRITE_SETS")
    static Map<net.minecraft.resources.ResourceKey<net.minecraft.client.particle.ParticleProvider<?>>, ParticleResources.MutableSpriteSet> figura$getSpriteSets() {
        throw new AssertionError();
    }

}
