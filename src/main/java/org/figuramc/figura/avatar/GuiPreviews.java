package org.figuramc.figura.avatar;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.ClientMannequin;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Entity;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.ducks.FiguraEntityRenderStateExtension;

import java.util.UUID;

/**
 * Copies of the local player drawn in a screen: mannequins with the player's own profile that are not in the
 * world, like the previews of Emotecraft's emote wheel and emote list (one mannequin per slot, playing that
 * emote). They wear the player's avatar as it is right now. Only vanilla classes are used, so nothing here
 * needs Emotecraft; mannequins standing in the world are left alone.
 * <p>
 * Emotecraft gives every preview mannequin the same entity id, one that is never in the level, and Figura finds
 * the entity of a render state by its id: {@link #entityById} answers the local player for the id of a preview
 * drawn this frame. Only Figura's own lookups go through it, the level itself is not touched.
 * Idea and first version: the figura-emote-wheel mod by Olive3000 (CC0).
 */
public final class GuiPreviews {
    private GuiPreviews() {
    }

    /** Off: previews drawn as before (skin, unlit), for comparing in fullrun -Pemotes. */
    public static volatile boolean enabled = true;
    private static final java.util.Set<String> SEEN = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile int previewId;
    private static volatile long previewFrame = -10;
    /** The preview mannequin whose state is being drawn on this thread right now (ExtraBone reads its emote). */
    private static final ThreadLocal<Entity> DRAWING = new ThreadLocal<>();

    /** Whether the entity is a copy of the local player for a screen: a mannequin with the player's profile, not in the level. */
    public static boolean isOwnPreview(Entity entity) {
        Minecraft mc = Minecraft.getInstance();
        if (!enabled || !(entity instanceof ClientMannequin mannequin) || mc.player == null || mc.level == null)
            return false;
        if (entity.level() == mc.level && mc.level.getEntity(entity.getId()) == entity)
            return false;
        UUID id = mannequin.getProfile() == null || mannequin.getProfile().partialProfile() == null ? null : mannequin.getProfile().partialProfile().id();
        if (Boolean.getBoolean("figura.debugPreviews") && SEEN.add(String.valueOf(id) + entity.getClass().getName()))
            org.figuramc.figura.FiguraMod.LOGGER.info("GUI mannequin {} profile {} name {} player {}", entity.getClass().getName(), id,
                    mannequin.getProfile() == null ? null : mannequin.getProfile().partialProfile().name(), mc.player.getUUID());
        return mc.player.getUUID().equals(id);
    }

    /**
     * Marks the state just extracted from a preview mannequin. Also fully lit: the mannequin lives in Emotecraft's
     * own empty level, whose brightness is 0, so the preview came out nearly black (KosmX/emotes#934).
     */
    public static void mark(Entity mannequin, EntityRenderState state) {
        ((FiguraEntityRenderStateExtension) state).figura$setGuiPreview(mannequin);
        previewId = mannequin.getId();
        previewFrame = FiguraMod.frames;
        state.lightCoords = LightCoordsUtil.FULL_BRIGHT;
    }

    /** The preview mannequin a state was extracted from, or null. */
    public static Entity previewOf(EntityRenderState state) {
        return state == null ? null : (Entity) ((FiguraEntityRenderStateExtension) state).figura$getGuiPreview();
    }

    /** Level.getEntity for Figura's lookups by id: the local player for the id of a preview drawn this frame or the last. */
    public static Entity entityById(int id) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null)
            return null;
        Entity entity = mc.level.getEntity(id);
        if (entity == null && id == previewId && FiguraMod.frames - previewFrame <= 1)
            return mc.player;
        return entity;
    }

    /** Called around the drawing of a GUI entity state (GuiEntityRendererMixin). */
    public static void drawing(Entity mannequin) {
        if (mannequin == null)
            DRAWING.remove();
        else
            DRAWING.set(mannequin);
    }

    /** The preview mannequin being drawn on this thread, or null. */
    public static Entity drawing() {
        return DRAWING.get();
    }
}
