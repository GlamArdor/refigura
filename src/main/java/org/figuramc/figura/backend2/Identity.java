package org.figuramc.figura.backend2;

import org.figuramc.figura.FiguraMod;

import java.nio.charset.StandardCharsets;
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
import java.util.Base64;
import java.util.List;

/**
 * This client's Ed25519 key. The avatar server binds a player name to the first key that logs in with it,
 * which is how pirated accounts keep their name without Mojang. The key lives in figura/identity.key;
 * copy that file to another computer to keep the name there.
 */
public final class Identity {
    private static KeyPair keys;

    private Identity() {
    }

    private static Path file() {
        return FiguraMod.getFiguraDirectory().resolve("identity.key");
    }

    private static synchronized KeyPair keys() throws Exception {
        if (keys != null)
            return keys;
        Path file = file();
        KeyFactory factory = KeyFactory.getInstance("Ed25519");
        if (Files.exists(file)) {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            PrivateKey priv = factory.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(lines.get(0).trim())));
            PublicKey pub = factory.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(lines.get(1).trim())));
            return keys = new KeyPair(pub, priv);
        }
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Files.createDirectories(file.getParent());
        Files.writeString(file, Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()) + "\n"
                + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()) + "\n", StandardCharsets.UTF_8);
        FiguraMod.LOGGER.info("Created a new Figura identity key at {}", file);
        return keys = pair;
    }

    public static String publicKey() throws Exception {
        return Base64.getEncoder().encodeToString(keys().getPublic().getEncoded());
    }

    /** Signature of the login challenge, in the form the server checks (see the backend's Auth). */
    public static String sign(String challengeId, String username) throws Exception {
        Signature signature = Signature.getInstance("Ed25519");
        signature.initSign(keys().getPrivate());
        signature.update(("figura-auth:" + challengeId + ":" + username).getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(signature.sign());
    }
}
