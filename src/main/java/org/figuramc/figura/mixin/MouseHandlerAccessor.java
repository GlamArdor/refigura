package org.figuramc.figura.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The cursor in window pixels; 26.4 only exposes it scaled to the GUI. */
@Mixin(MouseHandler.class)
public interface MouseHandlerAccessor {
    @Accessor("xpos")
    double figura$xpos();

    @Accessor("ypos")
    double figura$ypos();
}
