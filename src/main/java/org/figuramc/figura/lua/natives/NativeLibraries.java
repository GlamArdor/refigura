package org.figuramc.figura.lua.natives;

import org.figuramc.figura.lua.FiguraLuaRuntime;
import org.figuramc.luaj.vm2.LuaValue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Java versions of the hot functions of libraries most avatars bring. A script file is taken only when it is byte
 * for byte a known version (SHA-256 of the whole file); the avatar's files, the nbt and what is uploaded stay as
 * they are, the swap lives in this runtime's copy of the source:
 * <ul>
 * <li>the library's own function is renamed to a local (same line), and a short Lua wrapper with the old name is
 * written on the line of its last "end", so error lines stay where they were;</li>
 * <li>the wrapper calls the Java function with the library's locals it needs; the Java function checks
 * everything it reads first and answers false when anything is not what the library itself would have made
 * (another type, a replaced helper, a division by zero), and the wrapper then runs the library's own function,
 * which behaves and fails exactly as before;</li>
 * <li>the Java code makes the same calls on the same Java objects in the same order as the Lua code, so the
 * numbers come out bit for bit the same (checked by the game test, -Pfiguratest.only=natives).</li>
 * </ul>
 * The Java functions reach the chunk as extra arguments after the usual (folder, file) of a script.
 */
public final class NativeLibraries {
    private NativeLibraries() {
    }

    /** Off for measuring and for the game test's Lua side; new runtimes only. */
    public static volatile boolean enabled = true;
    /** Avatars of these players keep the Lua versions (the game test compares the two on the same avatar). */
    public static volatile Set<UUID> disabledFor = Set.of();
    /**
     * Game test: every Java call computes without writing, then the library's Lua function runs on the same inputs
     * and the results are compared (mismatches counted, the first ones logged).
     */
    public static volatile boolean verify;
    public static volatile long verified, mismatches;

    /** Rewritten source of one script file and the values handed to its chunk after (folder, file). */
    public record Rewrite(String source, LuaValue[] chunkArgs, String library) {
    }

    private static final Map<String, PhysBoneNative.Variant> PHYSBONE = Map.of(
            // 2.x with angle limits
            "499fd48f16618aaff21144c4a3388a4387aa9ca42c98170aa1fa6cb9e356bc21", PhysBoneNative.Variant.LIMITS,
            "ce58ff65f3f510c1490fd6782dc99cc07eccfce8870b50c620e59ed2f40ce2e1", PhysBoneNative.Variant.LIMITS,
            // with collider blacklists and once per frame per bone
            "1ee9dcb01ad7af3e9fc9982541f8c5e6816c3c7f0471f9d1c8282606b9dab475", PhysBoneNative.Variant.BLACKLIST,
            "3473a9c1af7b3fa0efe4438cd020a4359f7af5c47781b0f188bb47ab053129d9", PhysBoneNative.Variant.BLACKLIST,
            "60a078ce92b667e779a235c836e01acc6c88dd61970c7dd5f0e21868b4b12a17", PhysBoneNative.Variant.BLACKLIST,
            "4926c8f07282cc1a184845553d83297841f84e5d8cfc447c0ec990cbe3c93ecd", PhysBoneNative.Variant.BLACKLIST,
            // plain
            "a298b111b8acf1bfb91ac02a58e9a830fb8d26d4c47ac2b1677d93a1cfaf9cb7", PhysBoneNative.Variant.PLAIN,
            "ee5a22a023c203665d9c91da65d08b032e98e7768ab04c044d1796bd660016c7", PhysBoneNative.Variant.PLAIN
    );

    /** The rewrite for a known library file, or null to load it as it is. */
    public static Rewrite rewrite(FiguraLuaRuntime runtime, String source) {
        if (!enabled || !org.figuramc.figura.config.Configs.NATIVE_LIBRARIES.value || source == null || source.length() < 20000 || source.length() > 40000)
            return null;
        if (disabledFor.contains(runtime.owner.owner))
            return null;
        // only files that look like physBone are hashed
        if (!source.contains("physBone.physBoneRender"))
            return null;
        PhysBoneNative.Variant variant = PHYSBONE.get(sha256(source));
        if (variant == null)
            return null;
        String rewritten = PhysBoneNative.rewrite(source, variant);
        if (rewritten == null)
            return null;
        PhysBoneNative impl = new PhysBoneNative(runtime, variant);
        return new Rewrite(rewritten, new LuaValue[]{impl.render, impl.init}, "physBone");
    }

    /** The library a script file is a known version of, or null. */
    public static String knownLibrary(String source) {
        return source != null && source.contains("physBone.physBoneRender") && PHYSBONE.containsKey(sha256(source)) ? "physBone" : null;
    }

    static String sha256(String source) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(source.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "";
        }
    }
}
