package org.figuramc.figura.gui;

import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.world.entity.Entity;
import org.figuramc.figura.avatar.Avatar;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2f;

/** The avatar's HUD parts, drawn over the whole screen in GUI coordinates. */
public record FiguraHudRenderState(Avatar avatar, Entity entity, float tickDelta, Matrix3x2f guiPose, int x0, int y0, int x1, int y1)
        implements PictureInPictureRenderState {
    @Override
    public float scale() {
        return 1f;
    }

    @Override
    public @Nullable ScreenRectangle scissorArea() {
        return null;
    }

    @Override
    public @Nullable ScreenRectangle bounds() {
        return new ScreenRectangle(x0, y0, x1 - x0, y1 - y0);
    }
}
