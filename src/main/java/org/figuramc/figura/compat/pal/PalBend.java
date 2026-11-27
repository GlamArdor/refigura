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
        // while an emote preview of the local player is drawn, its bends come from the mannequin playing that emote
        net.minecraft.world.entity.Entity preview = org.figuramc.figura.avatar.GuiPreviews.drawing();
        net.minecraft.world.entity.Avatar avatar;
        if (preview instanceof net.minecraft.world.entity.Avatar mannequin && mc.player != null && mc.player.getUUID().equals(playerId)) {
            avatar = mannequin;
        } else {
            Player player = mc.level.getPlayerByUUID(playerId);
            if (!(player instanceof net.minecraft.world.entity.Avatar a))
                return 0f;
            avatar = a;
        }
        PlayerAnimBone animBone = new PlayerAnimBone(bone);
        PlayerAnimationAccess.getPlayerAnimManager(avatar).get3DTransform(animBone);
        return animBone.bend;
    }
}
