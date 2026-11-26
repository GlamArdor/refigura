package com.glamardor.figurashare.mixin;

import com.glamardor.figurashare.net.ShareNet;
import org.figuramc.figura.backend2.NetworkStuff;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Перехват отправки пинга.
 *
 * Внутри самой Figura этот метод для пиратов не делает ничего: он первым же условием
 * проверяет связь с бэкендом, а её нет. Мы забираем те же самые аргументы и отправляем
 * их через плагин на сервере. Оригинальный метод при этом не трогаем — у лицензионных
 * игроков он продолжает работать как работал.
 */
@Mixin(value = NetworkStuff.class, remap = false)
public class NetworkStuffMixin {

    @Inject(method = "sendPing", at = @At("HEAD"))
    private static void figurashare$relayPing(int id, boolean sync, byte[] data, CallbackInfo ci) {
        try {
            ShareNet.outgoingPing(id, sync, data);
        } catch (Throwable ignored) {
            // пинг — не то, ради чего стоит ронять чужой мод
        }
    }
}
