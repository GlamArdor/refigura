package org.figuramc.figura.compat.pal;

import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranimcore.bones.PlayerAnimBone;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

import java.util.UUID;

/** Only loaded when PlayerAnimationLib is present (see ExtraBoneAPI). */
public final class PalBend {
    private PalBend() {
    }

    public static float bend(UUID playerId, String bone) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null)
            return 0f;
        Player player = mc.level.getPlayerByUUID(playerId);
        if (!(player instanceof net.minecraft.world.entity.Avatar avatar))
            return 0f;
        PlayerAnimBone animBone = new PlayerAnimBone(bone);
        PlayerAnimationAccess.getPlayerAnimManager(avatar).get3DTransform(animBone);
        return animBone.bend;
    }
}
