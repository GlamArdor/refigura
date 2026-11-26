package com.glamardor.figurashare.crypto;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Полезная нагрузка канала: кто выложил, когда, чем подписано и сам аватар.
 * Целиком уезжает внутрь AES-GCM, поэтому снаружи не видно ни ников, ни размеров моделей.
 */
public record Envelope(String nickname, long timestamp, byte[] publicKey, byte[] avatar, byte[] signature) {

    /** Подписываем ник, время и данные — подменить одно поле, не сломав подпись, нельзя. */
    private static byte[] signedPart(String nickname, long timestamp, byte[] avatar) {
        byte[] nick = nickname.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(nick.length + 8 + avatar.length);
        out.writeBytes(nick);
        for (int i = 7; i >= 0; i--)
            out.write((int) (timestamp >> (i * 8)) & 0xff);
        out.writeBytes(avatar);
        return out.toByteArray();
    }

    public static Envelope create(String nickname, byte[] avatar, Identity identity) {
        long now = System.currentTimeMillis();
        byte[] signature = identity.sign(signedPart(nickname, now, avatar));
        return new Envelope(nickname, now, identity.publicKey(), avatar, signature);
    }

    public boolean signatureValid() {
        return Identity.verify(publicKey, signedPart(nickname, timestamp, avatar), signature);
    }

    /** Подпись сделана тем же ключом, что мы уже видели у этого игрока? */
    public boolean signedBy(byte[] knownPublicKey) {
        return java.util.Arrays.equals(publicKey, knownPublicKey) && signatureValid();
    }

    public String fingerprint() {
        return Identity.fingerprintOf(publicKey);
    }

    public byte[] pack() {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeUTF(nickname);
            out.writeLong(timestamp);
            writeBytes(out, publicKey);
            writeBytes(out, avatar);
            writeBytes(out, signature);
            out.flush();
            return buffer.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Не собрать конверт", e);
        }
    }

    public static Envelope unpack(byte[] data) throws Exception {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        String nickname = in.readUTF();
        long timestamp = in.readLong();
        byte[] publicKey = readBytes(in);
        byte[] avatar = readBytes(in);
        byte[] signature = readBytes(in);
        return new Envelope(nickname, timestamp, publicKey, avatar, signature);
    }

    private static void writeBytes(DataOutputStream out, byte[] data) throws Exception {
        out.writeInt(data.length);
        out.write(data);
    }

    private static byte[] readBytes(DataInputStream in) throws Exception {
        int length = in.readInt();
        if (length < 0 || length > 8 * 1024 * 1024)
            throw new IllegalArgumentException("Подозрительная длина блока: " + length);
        byte[] data = new byte[length];
        in.readFully(data);
        return data;
    }
}
