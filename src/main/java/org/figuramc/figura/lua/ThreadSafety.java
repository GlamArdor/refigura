package org.figuramc.figura.lua;

import java.lang.reflect.Method;
import java.util.Set;

/**
 * Which script calls may run on a worker thread while an avatar is drawn there (see avatar.AvatarJobs).
 * <p>
 * Allowed: math, the avatar's own model, animations, events and settings, and reading entities and the
 * world, which nothing changes while the frame is drawn. Everything else (sounds, particles, textures,
 * chat, files, network, GUI, render tasks...) is carried over to the game thread, so it behaves exactly as
 * before, only the worker waits for it.
 */
public final class ThreadSafety {
    /** Classes whose every method is fine on a worker. */
    private static final Set<String> SAFE_CLASSES = Set.of(
            "FiguraVec2", "FiguraVec3", "FiguraVec4", "FiguraMat2", "FiguraMat3", "FiguraMat4",
            "VectorsAPI", "MatricesAPI",
            "Animation", "AnimationAPI",
            "VanillaModelAPI", "VanillaPart", "VanillaGroupPart", "VanillaModelPart",
            "EventsAPI", "LuaEvent",
            "NameplateAPI", "NameplateCustomization", "EntityNameplateCustomization", "NameplateCustomizationGroup",
            "RendererAPI", "PingAPI",
            "JsonAPI", "FiguraJsonArray", "FiguraJsonBuilder", "FiguraJsonObject", "FiguraJsonSerializer",
            "BlockStateAPI", "ItemStackAPI", "BiomeAPI", "RaycastAPI", "ExtraBoneAPI", "Vertex", "AvatarAPI"
    );
    /** Classes where reading is fine on a worker; anything else they do goes to the game thread. */
    private static final Set<String> READ_CLASSES = Set.of(
            "EntityAPI", "LivingEntityAPI", "PlayerAPI", "ViewerAPI", "NullEntity", "WorldAPI", "ClientAPI", "HostAPI"
    );

    private ThreadSafety() {
    }

    /** True when the method has to run on the game thread. */
    public static boolean mainOnly(Method method) {
        String type = method.getDeclaringClass().getSimpleName();
        String name = method.getName();
        if (SAFE_CLASSES.contains(type))
            return false;
        // the avatar's own parts; creating render tasks goes through vanilla renderers
        if (type.equals("FiguraModelPart"))
            return name.startsWith("new");
        if (READ_CLASSES.contains(type)) {
            if (tolerant(method))
                return false;
            boolean reads = name.startsWith("get") || name.startsWith("is") || name.startsWith("has")
                    || name.startsWith("exists") || name.startsWith("can") || name.equals("riptideSpinning")
                    || name.startsWith("__") && !name.equals("__newindex");
            if (!reads)
                return true;
            // text measuring loads glyphs, the clipboard is a window call
            return name.contains("Text") || name.contains("Translat") || name.contains("Clipboard") || name.contains("Atlas");
        }
        return true;
    }

    /**
     * Reads of another avatar's stored variables: that avatar may be drawn on another worker right now, so a
     * read can collide with a write. Those calls give nil instead of an error when that happens.
     */
    public static boolean tolerant(Method method) {
        String name = method.getName();
        return name.equals("getVariable") || name.equals("avatarVars");
    }
}
