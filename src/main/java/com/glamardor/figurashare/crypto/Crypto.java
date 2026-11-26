package com.glamardor.figurashare.crypto;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/**
 * Шифрование содержимого канала: AES-256-GCM, ключ общий для всех участников.
 * Имена файлов не раскрывают ников: это HMAC от ника на том же ключе.
 */
public final class Crypto {

    private static final byte[] MAGIC = {'F', 'G', 'S', '1'};
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec aesKey;
    private final SecretKeySpec macKey;

    public Crypto(String base64Key) {
        byte[] key = Base64.getDecoder().decode(base64Key);
        if (key.length != 32)
            throw new IllegalArgumentException("Ключ канала должен быть 32 байта, а он " + key.length);
        this.aesKey = new SecretKeySpec(key, "AES");
        // для имён файлов берём отдельный производный ключ, чтобы не смешивать назначения
        this.macKey = new SecretKeySpec(sha256(concat(key, "names".getBytes(StandardCharsets.UTF_8))), "HmacSHA256");
    }

    /**
     * Ник в том виде, в каком он участвует в именах файлов и сравнениях.
     *
     * Раньше мы срезали по краям всё, кроме букв и цифр: у нас пиратам сервер дописывает
     * «+», а в лаунчере этого плюса нет, и файл выкладывался не под тем именем, под которым
     * его искали. Теперь публикуемся под именем из мира — тем же, что видят остальные, —
     * и срезать ничего не нужно. Больше того, срезать нельзя: «Contik» и «Contik+» это
     * два разных человека, и с обрезкой они дерутся за один файл в канале.
     */
    public static String normalize(String nickname) {
        if (nickname == null)
            return "";
        return nickname.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean sameNickname(String a, String b) {
        return normalize(a).equals(normalize(b));
    }

    /** Имя файла в канале для конкретного ника. */
    public String fileName(String nickname) {
        return mac(nickname) + ".bin";
    }

    /** Имя файла с публичным ключом игрока. */
    public String keyFileName(String nickname) {
        return mac(nickname) + ".pub";
    }

    private String mac(String nickname) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(macKey);
            byte[] digest = mac.doFinal(normalize(nickname).getBytes(StandardCharsets.UTF_8));
            return hex(Arrays.copyOf(digest, 16));
        } catch (Exception e) {
            throw new IllegalStateException("Не посчитать имя файла", e);
        }
    }

    public byte[] seal(byte[] plain) {
        try {
            byte[] nonce = new byte[NONCE_LENGTH];
            RANDOM.nextBytes(nonce);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] cipherText = cipher.doFinal(plain);

            byte[] out = new byte[MAGIC.length + 1 + NONCE_LENGTH + cipherText.length];
            System.arraycopy(MAGIC, 0, out, 0, MAGIC.length);
            out[MAGIC.length] = 1; // версия формата
            System.arraycopy(nonce, 0, out, MAGIC.length + 1, NONCE_LENGTH);
            System.arraycopy(cipherText, 0, out, MAGIC.length + 1 + NONCE_LENGTH, cipherText.length);
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("Не зашифровать", e);
        }
    }

    public byte[] open(byte[] sealed) throws Exception {
        int header = MAGIC.length + 1 + NONCE_LENGTH;
        if (sealed.length <= header)
            throw new IllegalArgumentException("Файл слишком короткий");
        for (int i = 0; i < MAGIC.length; i++) {
            if (sealed[i] != MAGIC[i])
                throw new IllegalArgumentException("Чужой формат файла");
        }
        if (sealed[MAGIC.length] != 1)
            throw new IllegalArgumentException("Неизвестная версия формата: " + sealed[MAGIC.length]);

        byte[] nonce = Arrays.copyOfRange(sealed, MAGIC.length + 1, header);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, nonce));
        return cipher.doFinal(sealed, header, sealed.length - header);
    }

    public static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String hash(byte[] data) {
        return hex(sha256(data));
    }

    public static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data)
            sb.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
        return sb.toString();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
