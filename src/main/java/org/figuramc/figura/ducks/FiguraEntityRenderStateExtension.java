package org.figuramc.figura.ducks;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

import java.util.UUID;

public interface FiguraEntityRenderStateExtension {
    Integer figura$getEntityId();
    void figura$setEntityId(int id);
    float figura$getTickDelta();
    void figura$setTickDelta(float tickDelta);
    /** The avatar AvatarManager found for this state in frame {@code frame}, see figura$getAvatarFrame. */
    Object figura$getAvatar();
    long figura$getAvatarFrame();
    void figura$setAvatar(Object avatar, long frame);
    /** The mannequin this state was extracted from when it is a copy of the local player in a screen (avatar.GuiPreviews). */
    Object figura$getGuiPreview();
    void figura$setGuiPreview(Object mannequin);
}
