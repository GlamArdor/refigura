package org.figuramc.figura.lua.api.extrabone;

import org.figuramc.figura.lua.LuaWhitelist;
import org.figuramc.figura.lua.docs.LuaMethodDoc;
import org.figuramc.figura.lua.docs.LuaMethodOverload;
import org.figuramc.figura.lua.docs.LuaTypeDoc;
import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.figura.utils.PlatformUtils;

import java.util.UUID;

/**
 * Built-in replacement for the Figura ExtraBone add-on by AsamiKafune (CC BY-NC-SA 4.0): avatars made with its
 * "blend" model ask how far an Emotecraft emote bends an elbow or knee, through the {@code ExtraBone} global
 * and its bundled extrabone_lib script. The bend comes from PlayerAnimationLib; without it every bend is 0.
 */
@LuaWhitelist
@LuaTypeDoc(
        name = "ExtraBone",
        value = "extra_bone"
)
public class ExtraBoneAPI {
    public static final ExtraBoneAPI INSTANCE = new ExtraBoneAPI();
    private static final boolean PAL = PlatformUtils.isModLoaded("player_animation_library");

    @LuaWhitelist
    @LuaMethodDoc(
            overloads = @LuaMethodOverload(
                    argumentTypes = {String.class, String.class},
                    argumentNames = {"uuid", "modelPart"}
            ),
            value = "extra_bone.get_blend"
    )
    public static FiguraVec3 getBone(String uuid, String modelPart) {
        if (!PAL || uuid == null || modelPart == null)
            return FiguraVec3.of(0, 0, 0);
        String bone = switch (modelPart) {
            case "leftArm" -> "left_arm";
            case "rightArm" -> "right_arm";
            case "leftLeg" -> "left_leg";
            case "rightLeg" -> "right_leg";
            default -> modelPart;
        };
        try {
            return FiguraVec3.of(0, org.figuramc.figura.compat.pal.PalBend.bend(UUID.fromString(uuid), bone), 0);
        } catch (Throwable e) {
            return FiguraVec3.of(0, 0, 0);
        }
    }

    @Override
    public String toString() {
        return "ExtraBoneAPI";
    }
}
