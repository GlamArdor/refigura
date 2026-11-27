package org.figuramc.figura.mixin.render.renderers;

import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.figuramc.figura.ducks.FiguraEntityRenderStateExtension;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.UUID;

@Mixin(EntityRenderState.class)
public class EntityRenderStateMixin implements FiguraEntityRenderStateExtension {

    @Unique
    Integer figura$entityId = null;
    @Unique
    float figura$tickDelta = 1.0f;
    @Unique
    Object figura$avatar;
    @Unique
    long figura$avatarFrame = -1;

    @Unique
    Object figura$guiPreview;

    @Override
    public Object figura$getGuiPreview() {
        return figura$guiPreview;
    }

    @Override
    public void figura$setGuiPreview(Object mannequin) {
        figura$guiPreview = mannequin;
    }

    @Override
    public Object figura$getAvatar() {
        return figura$avatar;
    }

    @Override
    public long figura$getAvatarFrame() {
        return figura$avatarFrame;
    }

    @Override
    public void figura$setAvatar(Object avatar, long frame) {
        figura$avatar = avatar;
        figura$avatarFrame = frame;
    }


    @Override
    public Integer figura$getEntityId() {
        return figura$entityId;
    }

    @Override
    public void figura$setEntityId(int id) {
        this.figura$entityId = id;
    }

    @Override
    public float figura$getTickDelta() {
        return figura$tickDelta;
    }

    @Override
    public void figura$setTickDelta(float tickDelta) {
        this.figura$tickDelta = tickDelta;
    }
}
