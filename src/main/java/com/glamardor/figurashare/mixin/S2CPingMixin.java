package com.glamardor.figurashare.mixin;

import com.glamardor.figurashare.net.ShareNet;
import org.figuramc.figura.backend2.websocket.S2CMessageHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;

/**
 * Перехват пинга, пришедшего с бэкенда Figura.
 *
 * Сюда попадают пинги лицензионных игроков — в том числе тех, у кого нашего мода нет.
 * До пиратов они не доходят никак: пинг уходит в вебсокет Figura, а туда пиратский
 * клиент не подключён. Зато любой лицензионный игрок с нашим модом такой пинг получает
 * и может переслать дальше.
 *
 * Буфер читаем через duplicate(): у копии своя позиция, поэтому сама Figura разберёт
 * сообщение так, будто мы его не касались.
 */
@Mixin(value = S2CMessageHandler.class, remap = false)
public class S2CPingMixin {

    @Inject(method = "ping", at = @At("HEAD"), cancellable = true)
    private static void figurashare$bridgePing(ByteBuffer buffer, CallbackInfo ci) {
        try {
            ShareNet.bridgeBackendPing(buffer.duplicate());
            // в режиме плагина пинги чужих аватаров идут через сервер, и бэкенд их только
            // продублировал бы: решаем, выполнять ли этот здесь
            if (!ShareNet.runBackendPingHere(buffer.duplicate()))
                ci.cancel();
        } catch (Throwable ignored) {
            // чужой мод ронять из-за пинга нельзя
        }
    }
}
