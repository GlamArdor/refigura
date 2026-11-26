package com.glamardor.figurashare.crypto;

import com.glamardor.figurashare.FiguraShare;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;

/**
 * Личность игрока в канале: пара ключей Ed25519.
 * Приватный ключ лежит в отдельном файле конфига и переживает обновления мода,
 * публичный один раз уезжает в канал и потом служит для проверки подписи.
 */
public final class Identity {

    private final KeyPair keyPair;
    private final Path file;

    private Identity(KeyPair keyPair, Path file) {
        this.keyPair = keyPair;
        this.file = file;
    }

    public static Identity load(Path file) {
        try {
            if (Files.exists(file)) {
                byte[] encoded = Files.readAllBytes(file);
                KeyFactory factory = KeyFactory.getInstance("Ed25519");
                PrivateKey priv = factory.generatePrivate(new PKCS8EncodedKeySpec(encoded));
                // публичный ключ восстанавливаем из приватного через повторную генерацию не выйдет,
                // поэтому храним оба: приватный, затем длина и публичный
                return new Identity(new KeyPair(readPublic(file), priv), file);
            }
        } catch (Exception e) {
            FiguraShare.LOGGER.warn("Не прочитать ключ подписи, будет создан новый", e);
        }
        return create(file);
    }

    private static PublicKey readPublic(Path file) throws Exception {
        Path pub = file.resolveSibling(file.getFileName() + ".pub");
        byte[] encoded = Files.readAllBytes(pub);
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(encoded));
    }

    private static Identity create(Path file) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
            KeyPair pair = generator.generateKeyPair();
            Files.createDirectories(file.getParent());
            Files.write(file, pair.getPrivate().getEncoded());
            Files.write(file.resolveSibling(file.getFileName() + ".pub"), pair.getPublic().getEncoded());
            FiguraShare.LOGGER.info("Создан новый ключ подписи");
            return new Identity(pair, file);
        } catch (Exception e) {
            throw new IllegalStateException("Не создать ключ подписи", e);
        }
    }

    /** Забыть свой ключ и сделать новый. Нужно после переустановки на другом компьютере. */
    public Identity regenerate() {
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".pub"));
        } catch (Exception ignored) {
        }
        return create(file);
    }

    public byte[] publicKey() {
        return keyPair.getPublic().getEncoded();
    }

    /** Короткий отпечаток для чата и логов. */
    public String fingerprint() {
        return fingerprintOf(publicKey());
    }

    public static String fingerprintOf(byte[] publicKey) {
        return Crypto.hex(Arrays.copyOf(Crypto.sha256(publicKey), 4));
    }

    public byte[] sign(byte[] data) {
        try {
            Signature signature = Signature.getInstance("Ed25519");
            signature.initSign(keyPair.getPrivate());
            signature.update(data);
            return signature.sign();
        } catch (Exception e) {
            throw new IllegalStateException("Не подписать данные", e);
        }
    }

    public static boolean verify(byte[] publicKey, byte[] data, byte[] sig) {
        try {
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(publicKey));
            Signature signature = Signature.getInstance("Ed25519");
            signature.initVerify(key);
            signature.update(data);
            return signature.verify(sig);
        } catch (Exception e) {
            return false;
        }
    }
}
