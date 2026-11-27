package org.figuramc.figura.model.rendering;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.datafixers.util.Pair;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.math.matrix.FiguraMat3;
import org.figuramc.figura.math.matrix.FiguraMat4;
import org.figuramc.figura.model.FiguraModelPart;
import org.figuramc.figura.model.ParentType;
import org.figuramc.figura.model.VanillaModelData;
import org.figuramc.figura.model.rendering.texture.FiguraTexture;
import org.figuramc.figura.model.rendering.texture.FiguraTextureSet;
import org.joml.Matrix3f;
import org.joml.Matrix4d;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Mainly exists as an abstract superclass for VAO-based and
 * immediate mode avatar renderers. (VAO-based don't exist yet)
 */
public abstract class FiguraRenderer {

    protected final Avatar avatar;
    public FiguraModelPart root;

    protected final Map<ParentType, List<FiguraModelPart>> separatedParts = new ConcurrentHashMap<>();

    protected boolean isRendering, dirty;

    /** Whether a walk of this renderer (matrix pass or render walk) is going on. */
    public boolean isRendering() {
        return isRendering;
    }

    // -- rendering data -- // 

    // entity
    public Entity entity;
    public float yaw, tickDelta;
    public int light;
    public int overlay;
    public float alpha;
    public boolean translucent, glowing;
    public FiguraMat4 posMat = FiguraMat4.of();
    public FiguraMat3 normalMat = FiguraMat3.of();

    // matrices
    public FiguraBufferSource bufferSource;
    public VanillaModelData vanillaModelData = new VanillaModelData();

    public PartFilterScheme currentFilterScheme;
    public final HashMap<ParentType, ConcurrentLinkedQueue<Pair<FiguraMat4, FiguraMat3>>> pivotCustomizations = new HashMap<>(ParentType.values().length);
    protected final List<FiguraTextureSet> textureSets = new ArrayList<>();
    public final HashMap<String, FiguraTexture> textures = new HashMap<>();
    public final HashMap<String, FiguraTexture> customTextures = new HashMap<>();
    protected int shouldRenderPivots;
    public boolean allowMatrixUpdate = false;
    /**
     * Part world matrices in the entity pass only for avatars whose scripts read them (Avatar.readsWorldMatrices),
     * and no per-part light there; off: 1.4.6, every part of every avatar (switch for the crowd A/B).
     */
    public static boolean lazyWorldMatrices = true;
    public boolean allowHiddenTransforms = true;
    public boolean interceptRendersIntoFigura = true;
    public boolean allowPivotParts = true;
    public boolean updateLight = false;
    public boolean doIrisEmissiveFix = false;
    public boolean offsetRenderLayers = false;
    public boolean ignoreVanillaVisibility = false;
    public FiguraModelPart itemToRender;

    public FiguraRenderer(Avatar avatar) {
        this.avatar = avatar;

        // textures

        CompoundTag nbt = avatar.nbt.getCompoundOrEmpty("textures");
        CompoundTag src = nbt.getCompoundOrEmpty("src");

        // src files
        for (String key : src.keySet()) {
            byte[] bytes = src.getByteArray(key).get();
            if (bytes.length > 0) {
                textures.put(key, new FiguraTexture(avatar, key, bytes));
            } else {
                ListTag size = src.getListOrEmpty(key);
                textures.put(key, new FiguraTexture(avatar, key, size.getIntOr(0, 0), size.getIntOr(1, 0)));
            }
        }

        // data files
        ListTag texturesList = nbt.getListOrEmpty("data");
        for (Tag t : texturesList) {
            CompoundTag tag = (CompoundTag) t;
            textureSets.add(new FiguraTextureSet(
                    getTextureName(tag),
                    textures.get(tag.getStringOr("d", "")),
                    textures.get(tag.getStringOr("e", "")),
                    textures.get(tag.getStringOr("s", "")),
                    textures.get(tag.getStringOr("n", ""))
            ));
        }

        avatar.hasTexture = !texturesList.isEmpty();
    }

    private String getTextureName(CompoundTag tag) {
        String s = tag.getStringOr("d", "");
        if (!s.isEmpty()) return s;
        s = tag.getStringOr("e", "");
        if (!s.isEmpty()) return s.substring(0, s.length() - 2);
        s = tag.getStringOr("s", "");
        if (!s.isEmpty()) return s.substring(0, s.length() - 2);
        s = tag.getStringOr("n", "");
        if (!s.isEmpty()) return s.substring(0, s.length() - 2);
        return "";
    }

    public FiguraTexture getTexture(String name) {
        FiguraTexture texture = customTextures.get(name);
        if (texture != null)
            return texture;

        for (Map.Entry<String, FiguraTexture> entry : textures.entrySet()) {
            if (entry.getKey().equals(name))
                return entry.getValue();
        }

        return null;
    }

    public abstract int render();
    public abstract int getComplexity();
    public abstract int renderSpecialParts();

    /** Whether any part has this separate parent type (HUD, skull, item...), so a whole draw can be skipped. */
    public boolean hasSeparateParts(ParentType parentType) {
        List<FiguraModelPart> parts = separatedParts.get(parentType);
        return parts != null && !parts.isEmpty();
    }
    public abstract void updateMatrices();

    protected void clean() {
        for (FiguraTextureSet set : textureSets)
            set.clean();
        for (FiguraTexture texture : customTextures.values())
            texture.close();
    }

    public void invalidate() {
        this.dirty = true;
        if (!this.isRendering)
            clean();
    }

    public void sortParts() {
        separatedParts.clear();
        _sortParts(root);
        hasPivots = null;
        hasReads = null;
    }

    private volatile Boolean hasPivots;
    /**
     * Parts that are pivots or have one below them (what a pivots-only matrix pass has to walk) carry this stamp
     * in FiguraModelPart.pivotPathStamp: a field read per child instead of an identity hash lookup (1.5.19).
     */
    private volatile int pivotStamp;
    private static final java.util.concurrent.atomic.AtomicInteger PIVOT_STAMPS = new java.util.concurrent.atomic.AtomicInteger();

    /** Whether any part is a pivot (items, armor, parrots... are placed by it), cached until the parts change. */
    public boolean hasPivotParts() {
        Boolean known = hasPivots;
        if (known == null) {
            int stamp = PIVOT_STAMPS.incrementAndGet();
            boolean any = root != null && collectPivotPath(root, stamp);
            pivotStamp = stamp;
            hasPivots = known = any;
        }
        return known;
    }

    public boolean onPivotPath(FiguraModelPart part) {
        int stamp = pivotStamp;
        return stamp != 0 && part.pivotPathStamp == stamp;
    }

    public void invalidatePivots() {
        hasPivots = null;
        hasReads = null;
    }

    private volatile Boolean hasReads;
    private volatile int readStamp;
    /**
     * A render walk counter: renderPart stamps FiguraModelPart.worldStamp with it when it works out a part's world
     * matrix, so partToWorldMatrix knows whether the matrix it hands out came from this walk (see worldRead).
     */
    public int walkStamp;

    /**
     * Whether a script read the world matrix of a part where only the matrix pass before the RENDER event gives it
     * (FiguraModelPart.worldRead), cached until such a part is read the first time or the parts change. Only the
     * paths to those parts (and to pivots where they are saved) are walked by that pass since 1.5.21.
     */
    public boolean hasReadParts() {
        Boolean known = hasReads;
        if (known == null) {
            int stamp = PIVOT_STAMPS.incrementAndGet();
            boolean any = root != null && collectReadPath(root, stamp);
            readStamp = stamp;
            hasReads = known = any;
        }
        return known;
    }

    public boolean onReadPath(FiguraModelPart part) {
        int stamp = readStamp;
        return stamp != 0 && part.readPathStamp == stamp;
    }

    public void invalidateReadPaths() {
        hasReads = null;
    }

    private static boolean collectReadPath(FiguraModelPart part, int stamp) {
        boolean any = part.worldRead;
        FiguraModelPart[] onPath = null;
        int n = 0;
        for (FiguraModelPart child : part.children) {
            if (collectReadPath(child, stamp)) {
                if (onPath == null)
                    onPath = new FiguraModelPart[Math.min(part.children.size(), 4)];
                else if (n == onPath.length)
                    onPath = java.util.Arrays.copyOf(onPath, Math.min(part.children.size(), n * 2));
                onPath[n++] = child;
            }
        }
        part.readChildren = n == 0 ? FiguraModelPart.NO_PARTS : n == onPath.length ? onPath : java.util.Arrays.copyOf(onPath, n);
        any |= n > 0;
        if (any)
            part.readPathStamp = stamp;
        return any;
    }

    private static boolean collectPivotPath(FiguraModelPart part, int stamp) {
        boolean any = part.parentType.isPivot;
        FiguraModelPart[] onPath = null;
        int n = 0;
        for (FiguraModelPart child : part.children) {
            if (collectPivotPath(child, stamp)) {
                if (onPath == null)
                    onPath = new FiguraModelPart[Math.min(part.children.size(), 4)];
                else if (n == onPath.length)
                    onPath = java.util.Arrays.copyOf(onPath, Math.min(part.children.size(), n * 2));
                onPath[n++] = child;
            }
        }
        // the children a pivots-only pass walks, in their order (1.5.21: not every child's stamp read again each frame)
        part.pivotChildren = n == 0 ? FiguraModelPart.NO_PARTS : n == onPath.length ? onPath : java.util.Arrays.copyOf(onPath, n);
        any |= n > 0;
        if (any)
            part.pivotPathStamp = stamp;
        return any;
    }

    private void _sortParts(FiguraModelPart part) {
        if (part.parentType.isSeparate) {
            List<FiguraModelPart> list = separatedParts.computeIfAbsent(part.parentType, parentType -> new ArrayList<>());
            list.add(part);
        }

        for (FiguraModelPart child : part.children)
            _sortParts(child);
    }

    /**
     * Returns the matrix for an entity, used to transform from entity space to world space.
     * @param e The entity to get the matrix for.
     * @return A matrix which represents the transformation from entity space to part space.
     */
    public static FiguraMat4 entityToWorldMatrix(Entity e, float delta) {
        double yaw = e instanceof LivingEntity le ? Mth.lerp(delta, le.yBodyRotO, le.yBodyRot) : e.getViewYRot(Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true));
        FiguraMat4 result = FiguraMat4.of();
        result.rotateX(180 - yaw);
        result.translate(e.getPosition(delta));
        return result;
    }

    public static double getYawOffsetRot(Entity e, float delta) {
        double yaw = e instanceof LivingEntity le ? Mth.lerp(delta, le.yBodyRotO, le.yBodyRot) : e.getViewYRot(Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true));
        return 180 - yaw;
    }

    /**
     * Gets a matrix to transform from world space to view space, based on the
     * player's camera position and orientation.
     * This is legacy and should not be used to go from world to view as of 1.20.5 it does not depend on the rotation anymore
     * @return That matrix.
     */
    public static FiguraMat4 worldToViewMatrix() {
        Minecraft client = Minecraft.getInstance();
        Camera camera = client.gameRenderer.mainCamera();
        Quaternionf rot = new Quaternionf(camera.rotation());
        rot.x *= -1;
        rot.z *= -1;
        Matrix3f cameraMat3f = new Matrix3f().rotate(rot);
        FiguraMat4 result = FiguraMat4.of();
        FiguraMat3 cameraMat = FiguraMat3.of().set(cameraMat3f);
        result.multiply(cameraMat.augmented());
        result.scale(-1, 1, -1);
        return result;
    }

    /**
     * Gets a matrix to transform from world space to camera space, based on the
     * player's camera position
     * @return That matrix.
     */
    public static FiguraMat4 worldToCameraPosMatrix() {
        Minecraft client = Minecraft.getInstance();
        Camera camera = client.gameRenderer.mainCamera();
        FiguraMat4 result = FiguraMat4.of();
        Vec3 cameraPos = camera.position().scale(-1);
        result.translate(cameraPos.x, cameraPos.y, cameraPos.z);
        return result;
    }

    public void setupRenderer(PartFilterScheme currentFilterScheme, FiguraBufferSource bufferSource, PoseStack matrices, float tickDelta, int light, float alpha, int overlay, boolean translucent, boolean glowing) {
        this.setupRenderer(currentFilterScheme, bufferSource, tickDelta, light, alpha, overlay, translucent, glowing);
        this.setMatrices(matrices);
    }

    public void setupRenderer(PartFilterScheme currentFilterScheme, FiguraBufferSource bufferSource, PoseStack matrices, float tickDelta, int light, float alpha, int overlay, boolean translucent, boolean glowing, double camX, double camY, double camZ) {
        this.setupRenderer(currentFilterScheme, bufferSource, tickDelta, light, alpha, overlay, translucent, glowing);
        this.setMatrices(camX, camY, camZ, matrices);
    }

    private void setupRenderer(PartFilterScheme currentFilterScheme, FiguraBufferSource bufferSource, float tickDelta, int light, float alpha, int overlay, boolean translucent, boolean glowing) {
        this.currentFilterScheme = currentFilterScheme;
        this.bufferSource = bufferSource;
        this.tickDelta = tickDelta;
        this.light = light;
        this.alpha = alpha;
        this.overlay = overlay;
        this.translucent = translucent;
        this.glowing = glowing;
    }

    /** What setupRenderer set, kept for a draw that runs later (a worker job started after the layers). */
    public record Setup(PartFilterScheme scheme, float tickDelta, int light, float alpha, int overlay, boolean translucent,
                        boolean glowing, FiguraMat4 posMat, FiguraMat3 normalMat) {
    }

    public Setup saveSetup() {
        return new Setup(currentFilterScheme, tickDelta, light, alpha, overlay, translucent, glowing, posMat.copy(), normalMat.copy());
    }

    public void restoreSetup(Setup setup) {
        currentFilterScheme = setup.scheme;
        tickDelta = setup.tickDelta;
        light = setup.light;
        alpha = setup.alpha;
        overlay = setup.overlay;
        translucent = setup.translucent;
        glowing = setup.glowing;
        posMat.set(setup.posMat);
        normalMat.set(setup.normalMat);
    }

    public void setMatrices(PoseStack matrices) {
        PoseStack.Pose pose = matrices.last();
        this.posMat.set(pose.pose());
        this.normalMat.set(pose.normal());
    }

    public void setMatrices(double camX, double camY, double camZ, PoseStack matrices) {
        PoseStack.Pose pose = matrices.last();

        // pos
        Matrix4d posMat = new Matrix4d(pose.pose());
        posMat.translate(-camX, -camY, -camZ);
        posMat.scale(-1, -1, 1);
        this.posMat.set(posMat);

        // normal
        Matrix3f normalMat = new Matrix3f(pose.normal());
        normalMat.scale(-1, -1, 1);
        this.normalMat.set(normalMat);
    }
}
