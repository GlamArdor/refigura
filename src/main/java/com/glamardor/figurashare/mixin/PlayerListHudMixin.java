package com.glamardor.figurashare.mixin;

import com.glamardor.figurashare.channel.ChannelBadges;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Значок рядом с ником в списке игроков.
 *
 * Здесь важен способ вмешательства. Сама Figura дописывает свои значки в этот же метод
 * обычным @Inject с cancellable и вызывает setReturnValue — а это немедленный выход,
 * после которого никакие другие перехваты того же метода уже не выполняются.
 * Поэтому берём @ModifyReturnValue: он оборачивает результат на каждом возврате,
 * включая тот, который создала Figura, и наш значок аккуратно дописывается к её.
 */
@Mixin(value = PlayerTabOverlay.class, priority = 1500)
public class PlayerListHudMixin {

    @ModifyReturnValue(method = "getNameForDisplay", at = @At("RETURN"))
    private Component figurashare$addBadge(Component original, PlayerInfo entry) {
        ChannelBadges.tabHookAlive = true;

        if (original == null || entry == null || entry.getProfile() == null
                || !ChannelBadges.has(entry.getProfile().id()))
            return original;

        return Component.empty().append(original).append(Component.literal(" ")).append(ChannelBadges.badge());
    }
}
