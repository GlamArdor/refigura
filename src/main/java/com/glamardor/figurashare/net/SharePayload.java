package com.glamardor.figurashare.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Пакет, которым мод разговаривает с плагином на сервере.
 *
 * Содержимое для сети — просто байты: разбирает их принимающая сторона.
 * Так плагин на сервере может ничего не знать о том, что внутри, и его
 * не придётся обновлять каждый раз, когда мы что-то добавим в мод.
 */
public record SharePayload(byte[] data) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<SharePayload> ID =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath("figurashare", "v1"));

    public static final StreamCodec<FriendlyByteBuf, SharePayload> CODEC = StreamCodec.ofMember(
            (payload, buf) -> buf.writeBytes(payload.data()),
            buf -> {
                byte[] data = new byte[buf.readableBytes()];
                buf.readBytes(data);
                return new SharePayload(data);
            });

    @Override
    public CustomPacketPayload.Type<SharePayload> type() {
        return ID;
    }
}
