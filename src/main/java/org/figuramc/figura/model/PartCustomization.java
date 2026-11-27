package org.figuramc.figura.model;

import com.mojang.blaze3d.vertex.PoseStack;
import org.figuramc.figura.math.matrix.FiguraMat3;
import org.figuramc.figura.math.matrix.FiguraMat4;
import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.figura.model.rendering.texture.FiguraRenderTypes;


public class PartCustomization {

    // -- Matrix thingies --// 
    /**
     * Boolean exists because blockbench sucks and uses a different rotation
     * formula for meshes than other types of items. Meshes rotate in XYZ order,
     * while literally everything else is in ZYX order.
     */
    public PartType partType = PartType.GROUP;

    public final FiguraMat4 positionMatrix = FiguraMat4.of();
    public final FiguraMat3 uvMatrix = FiguraMat3.of();
    public final FiguraMat3 normalMatrix = FiguraMat3.of();

    public boolean needsMatrixRecalculation = false;
    /** A script set this part's matrix (setMatrix): physBone and the like move parts this way, for tests. */
    public boolean scriptMatrix;
    public boolean visible = true;
    public Boolean vanillaVisible = null;

    private final FiguraVec3 position = FiguraVec3.of();
    private final FiguraVec3 rotation = FiguraVec3.of();
    private final FiguraVec3 scale = FiguraVec3.of(1, 1, 1);
    private final FiguraVec3 pivot = FiguraVec3.of();

    // The "offset" values are for vanilla part scaling. The offset pivot and rot can be get and set from script.
    private final FiguraVec3 offsetPivot = FiguraVec3.of();
    private final FiguraVec3 offsetPos = FiguraVec3.of();
    private final FiguraVec3 offsetRot = FiguraVec3.of();
    private final FiguraVec3 offsetScale = FiguraVec3.of(1, 1, 1);

    // These values are set by animation players. They can be queried, though not set, by script.
    private final FiguraVec3 animPos = FiguraVec3.of();
    private final FiguraVec3 animRot = FiguraVec3.of();
    private final FiguraVec3 animScale = FiguraVec3.of(1, 1, 1);

    public final FiguraVec3 stackScale = FiguraVec3.of(1, 1, 1);
    public final FiguraVec3 color = FiguraVec3.of(1, 1, 1);
    public final FiguraVec3 color2 = FiguraVec3.of(1, 1, 1);
    public Float alpha = null;
    public Integer light = null;
    public Integer overlay = null;

    private FiguraRenderTypes primaryRenderType, secondaryRenderType;
    public TextureCustomization primaryTexture, secondaryTexture;

    public void applyToStack(PoseStack stack) {
        stack.mulPose(positionMatrix.toMatrix4f());
        stack.last().normal().mul(normalMatrix.toMatrix3f());
    }

    /**
     * Recalculates the matrix if necessary.
     */
    public void recalculate() {
        if (!needsMatrixRecalculation)
            return;

        positionMatrix.reset();

        // Position the pivot point at 0, 0, 0, and translate the part
        positionMatrix.translate(
                offsetPos.x - pivot.x - offsetPivot.x,
                offsetPos.y - pivot.y - offsetPivot.y,
                offsetPos.z - pivot.z - offsetPivot.z
        );

        // Scale the model part around the pivot
        stackScale.set(
                offsetScale.x * scale.x * animScale.x,
                offsetScale.y * scale.y * animScale.y,
                offsetScale.z * scale.z * animScale.z
        );
        positionMatrix.scale(stackScale);

        // Rotate the model part around the pivot
        if (partType == PartType.MESH) {
            positionMatrix.rotateZ(rotation.z + offsetRot.z + animRot.z);
            positionMatrix.rotateY(rotation.y + offsetRot.y + animRot.y);
            positionMatrix.rotateX(rotation.x + offsetRot.x + animRot.x);
        } else {
            positionMatrix.rotateZYX(
                    rotation.x + offsetRot.x + animRot.x,
                    rotation.y + offsetRot.y + animRot.y,
                    rotation.z + offsetRot.z + animRot.z
            );
        }

        // Undo the effects of the pivot translation
        positionMatrix.translate(
                position.x + animPos.x + pivot.x + offsetPivot.x,
                position.y + animPos.y + pivot.y + offsetPivot.y,
                position.z + animPos.z + pivot.z + offsetPivot.z
        );

        // Set up the normal matrix as well
        normalMatrix.reset();
        double x = scale.x * animScale.x;
        double y = scale.y * animScale.y;
        double z = scale.z * animScale.z;
        double c = Math.cbrt(x * y * z);
        normalMatrix.scale(
                c == 0 && x == 0 ? 1 : c / x,
                c == 0 && y == 0 ? 1 : c / y,
                c == 0 && z == 0 ? 1 : c / z
        );

        // Perform rotation of normals
        if (partType == PartType.MESH) {
            normalMatrix.rotateZ(rotation.z + offsetRot.z + animRot.z);
            normalMatrix.rotateY(rotation.y + offsetRot.y + animRot.y);
            normalMatrix.rotateX(rotation.x + offsetRot.x + animRot.x);
        } else {
            normalMatrix.rotateZYX(
                    rotation.x + offsetRot.x + animRot.x,
                    rotation.y + offsetRot.y + animRot.y,
                    rotation.z + offsetRot.z + animRot.z
            );
        }

        needsMatrixRecalculation = false;
    }

    public void setPos(FiguraVec3 pos) {
        setPos(pos.x, pos.y, pos.z);
    }
    public void setPos(double x, double y, double z) {
        position.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getPos() {
        return position.copy();
    }

    public void setRot(FiguraVec3 rot) {
        setRot(rot.x, rot.y, rot.z);
    }
    public void setRot(double x, double y, double z) {
        rotation.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getRot() {
        return rotation.copy();
    }

    public void setScale(FiguraVec3 scale) {
        setScale(scale.x, scale.y, scale.z);
    }
    public void setScale(double x, double y, double z) {
        scale.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getScale() {
        return scale.copy();
    }

    public void setPivot(FiguraVec3 pivot) {
        setPivot(pivot.x, pivot.y, pivot.z);
    }
    public void setPivot(double x, double y, double z) {
        pivot.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getPivot() {
        return pivot.copy();
    }

    public void offsetPivot(FiguraVec3 pivot) {
        offsetPivot(pivot.x, pivot.y, pivot.z);
    }
    public void offsetPivot(double x, double y, double z) {
        offsetPivot.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public void addOffsetPivot(FiguraVec3 pivot) {
        addOffsetPivot(pivot.x, pivot.y, pivot.z);
    }
    public void addOffsetPivot(double x, double y, double z) {
        offsetPivot.add(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getOffsetPivot() {
        return offsetPivot.copy();
    }

    public void offsetPos(FiguraVec3 pos) {
        offsetPos(pos.x, pos.y, pos.z);
    }
    public void offsetPos(double x, double y, double z) {
        offsetPos.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public void addOffsetPos(FiguraVec3 pos) {
        addOffsetPos(pos.x, pos.y, pos.z);
    }
    public void addOffsetPos(double x, double y, double z) {
        offsetPos.add(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getOffsetPos() {
        return offsetPos.copy();
    }

    public void offsetRot(FiguraVec3 rot) {
        offsetRot(rot.x, rot.y, rot.z);
    }
    public void offsetRot(double x, double y, double z) {
        offsetRot.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public void addOffsetRot(FiguraVec3 rot) {
        addOffsetRot(rot.x, rot.y, rot.z);
    }
    public void addOffsetRot(double x, double y, double z) {
        offsetRot.add(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getOffsetRot() {
        return offsetRot.copy();
    }

    public void offsetScale(FiguraVec3 scale) {
        offsetScale(scale.x, scale.y, scale.z);
    }
    public void offsetScale(double x, double y, double z) {
        offsetScale.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public void addOffsetScale(FiguraVec3 scale) {
        addOffsetScale(scale.x, scale.y, scale.z);
    }
    public void addOffsetScale(double x, double y, double z) {
        offsetScale.add(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getOffsetScale() {
        return offsetScale.copy();
    }

    public void setAnimPos(double x, double y, double z) {
        animPos.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getAnimPos() {
        return animPos.copy();
    }
    public void setAnimRot(double x, double y, double z) {
        animRot.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getAnimRot() {
        return animRot.copy();
    }
    public void setAnimScale(double x, double y, double z) {
        animScale.set(x, y, z);
        needsMatrixRecalculation = true;
    }
    public FiguraVec3 getAnimScale() {
        return animScale.copy();
    }

    public void setMatrix(FiguraMat4 matrix) {
        positionMatrix.set(matrix);
        FiguraMat3 temp = matrix.deaugmented();
        temp.invert();
        temp.transpose();
        normalMatrix.set(temp);
        needsMatrixRecalculation = false;
    }

    public void setPositionMatrix(FiguraMat4 matrix) {
        positionMatrix.set(matrix);
    }

    public void setNormalMatrix(FiguraMat3 matrix) {
        normalMatrix.set(matrix);
    }

    public FiguraMat4 getPositionMatrix() {
        FiguraMat4 result = FiguraMat4.of();
        result.set(positionMatrix);
        return result;
    }
    public FiguraMat3 getNormalMatrix() {
        FiguraMat3 result = new FiguraMat3();
        result.set(normalMatrix);
        return result;
    }

    // -- Render type thingies --// 

    public void setPrimaryRenderType(FiguraRenderTypes type) {
        primaryRenderType = type;
    }
    public FiguraRenderTypes getPrimaryRenderType() {
        return primaryRenderType;
    }
    public void setSecondaryRenderType(FiguraRenderTypes type) {
        secondaryRenderType = type;
    }
    public FiguraRenderTypes getSecondaryRenderType() {
        return secondaryRenderType;
    }

    /** Offset pivot, pos, rot and scale into the four vectors. */
    public void saveOffsets(FiguraVec3[] into) {
        into[0].set(offsetPivot);
        into[1].set(offsetPos);
        into[2].set(offsetRot);
        into[3].set(offsetScale);
    }

    public void copyTo(PartCustomization target) {
        target.partType = partType;
        target.positionMatrix.set(positionMatrix);
        target.uvMatrix.set(uvMatrix);
        target.normalMatrix.set(normalMatrix);
        target.setPos(position);
        target.setRot(rotation);
        target.setScale(scale);
        target.setPivot(pivot);
        target.offsetPivot(offsetPivot);
        target.offsetPos(offsetPos);
        target.offsetRot(offsetRot);
        target.offsetScale(offsetScale);
        target.stackScale.set(stackScale);
        target.color.set(color);
        target.color2.set(color2);
        target.alpha = alpha;
        target.light = light;
        target.overlay = overlay;
        target.needsMatrixRecalculation = needsMatrixRecalculation;
        target.visible = visible;
        target.vanillaVisible = vanillaVisible;
        target.setPrimaryRenderType(primaryRenderType);
        target.setSecondaryRenderType(secondaryRenderType);
        target.primaryTexture = primaryTexture;
        target.secondaryTexture = secondaryTexture;
    }

    /**
     * What a customization stack entry is read for (matrices, scale, colours, light, render types, textures):
     * copyTo without the part's own position, rotation, scale and pivots, which no stack entry is asked for.
     */
    void copyStackStateTo(PartCustomization target) {
        target.partType = partType;
        target.positionMatrix.set(positionMatrix);
        target.uvMatrix.set(uvMatrix);
        target.normalMatrix.set(normalMatrix);
        target.stackScale.set(stackScale);
        target.color.set(color);
        target.color2.set(color2);
        target.alpha = alpha;
        target.light = light;
        target.overlay = overlay;
        target.needsMatrixRecalculation = false;
        target.visible = visible;
        target.vanillaVisible = vanillaVisible;
        target.primaryRenderType = primaryRenderType;
        target.secondaryRenderType = secondaryRenderType;
        target.primaryTexture = primaryTexture;
        target.secondaryTexture = secondaryTexture;
    }

    /**
     * What a script sets on a part (position, rotation, scale, pivots and offsets, visibility, colours, light,
     * render types, textures), without what animations and matrices hold: for the POST_RENDER journal.
     */
    public void copyScriptStateTo(PartCustomization target) {
        if (!sameTransform(target)) {
            target.position.set(position);
            target.rotation.set(rotation);
            target.scale.set(scale);
            target.pivot.set(pivot);
            target.offsetPivot.set(offsetPivot);
            target.offsetPos.set(offsetPos);
            target.offsetRot.set(offsetRot);
            target.offsetScale.set(offsetScale);
            target.needsMatrixRecalculation = true;
        }
        target.visible = visible;
        target.vanillaVisible = vanillaVisible;
        target.color.set(color);
        target.color2.set(color2);
        target.alpha = alpha;
        target.light = light;
        target.overlay = overlay;
        target.primaryRenderType = primaryRenderType;
        target.secondaryRenderType = secondaryRenderType;
        target.primaryTexture = primaryTexture;
        target.secondaryTexture = secondaryTexture;
    }

    public boolean sameScriptState(PartCustomization other) {
        return sameTransform(other) && visible == other.visible && java.util.Objects.equals(vanillaVisible, other.vanillaVisible)
                && sameVec(color, other.color) && sameVec(color2, other.color2) && java.util.Objects.equals(alpha, other.alpha)
                && java.util.Objects.equals(light, other.light) && java.util.Objects.equals(overlay, other.overlay)
                && primaryRenderType == other.primaryRenderType && secondaryRenderType == other.secondaryRenderType
                && primaryTexture == other.primaryTexture && secondaryTexture == other.secondaryTexture;
    }

    private boolean sameTransform(PartCustomization other) {
        return sameVec(position, other.position) && sameVec(rotation, other.rotation) && sameVec(scale, other.scale)
                && sameVec(pivot, other.pivot) && sameVec(offsetPivot, other.offsetPivot) && sameVec(offsetPos, other.offsetPos)
                && sameVec(offsetRot, other.offsetRot) && sameVec(offsetScale, other.offsetScale);
    }

    private static boolean sameVec(FiguraVec3 a, FiguraVec3 b) {
        return a.x == b.x && a.y == b.y && a.z == b.z;
    }

    /** modify for stack entries: the multiplications by identity matrices and white are left out. */
    void modifyStack(PartCustomization other) {
        positionMatrix.rightMultiply(other.positionMatrix);
        if (!other.uvMatrix.isIdentity())
            uvMatrix.rightMultiply(other.uvMatrix);
        if (!other.normalMatrix.isIdentity())
            normalMatrix.rightMultiply(other.normalMatrix);

        if (other.primaryRenderType != null)
            primaryRenderType = other.primaryRenderType;
        if (other.secondaryRenderType != null)
            secondaryRenderType = other.secondaryRenderType;
        visible = other.visible;
        if (other.vanillaVisible != null)
            vanillaVisible = other.vanillaVisible;
        if (other.light != null)
            light = other.light;
        if (other.overlay != null)
            overlay = other.overlay;
        // x * 1 is x: no new Float for the parts that keep the alpha (most of them carry 1)
        if (other.alpha != null && (alpha == null || other.alpha != 1f))
            alpha = alpha != null ? alpha * other.alpha : other.alpha;

        FiguraVec3 s = other.stackScale;
        if (s.x != 1 || s.y != 1 || s.z != 1)
            stackScale.multiply(s);
        FiguraVec3 c = other.color;
        if (c.x != 1 || c.y != 1 || c.z != 1)
            color.multiply(c);
        c = other.color2;
        if (c.x != 1 || c.y != 1 || c.z != 1)
            color2.multiply(c);

        if (other.primaryTexture != null)
            primaryTexture = other.primaryTexture;
        if (other.secondaryTexture != null)
            secondaryTexture = other.secondaryTexture;
        needsMatrixRecalculation = false;
    }

    // Modify this object using the information contained in the other object
    public void modify(PartCustomization other) {
        positionMatrix.rightMultiply(other.positionMatrix);
        uvMatrix.rightMultiply(other.uvMatrix);
        normalMatrix.rightMultiply(other.normalMatrix);

        if (other.primaryRenderType != null)
            setPrimaryRenderType(other.primaryRenderType);
        if (other.secondaryRenderType != null)
            setSecondaryRenderType(other.secondaryRenderType);

        // if (other.visible != null)
            visible = other.visible;

        if (other.vanillaVisible != null)
            vanillaVisible = other.vanillaVisible;

        if (other.light != null)
            light = other.light;

        if (other.overlay != null)
            overlay = other.overlay;

        if (other.alpha != null) {
            if (alpha != null)
                alpha *= other.alpha;
            else
                alpha = other.alpha;
        }

        stackScale.multiply(other.stackScale);
        color.multiply(other.color);
        color2.multiply(other.color2);

        if (other.primaryTexture != null)
            primaryTexture = other.primaryTexture;
        if (other.secondaryTexture != null)
            secondaryTexture = other.secondaryTexture;

        needsMatrixRecalculation = false;
    }

    public static final PoseStack GLOBAL_CUSTOMIZATION_POSE_STACK = new PoseStack();

    // one per thread: avatars are drawn on worker threads too
    private static final ThreadLocal<PoseStack> THREAD_POSE_STACK = ThreadLocal.withInitial(PoseStack::new);

    public PoseStack copyIntoGlobalPoseStack() {
        recalculate();
        PoseStack stack = org.figuramc.figura.avatar.AvatarJobs.isMain() ? GLOBAL_CUSTOMIZATION_POSE_STACK : THREAD_POSE_STACK.get();
        positionMatrix.copyDataTo(stack.last().pose());
        normalMatrix.copyDataTo(stack.last().normal());
        return stack;
    }

    public enum PartType {
        MESH,
        CUBE,
        GROUP
    }

    public static class PartCustomizationStack {

        // a plain array instead of java.util.Stack: that one locks on every push and pop. Popped entries stay
        // allocated and are reused by the next push (a customization and its matrices per part per frame were
        // most of the garbage of drawing), so an entry from peek() is only valid until it is popped
        private PartCustomization[] stack = {new PartCustomization()};
        private int size = 1;
        /** Off: a new entry per push as before 1.4.8 (the game test compares both pictures). */
        public static boolean NO_POOL = false;
        /** 1.5.4: copy only what entries are read for, skip identity multiplications (switch for the crowd A/B). */
        public static boolean LIGHT_PUSH = true;

        public void push(PartCustomization customization) {
            if (size == stack.length)
                stack = java.util.Arrays.copyOf(stack, size * 2);
            PartCustomization newCustomization = stack[size];
            if (newCustomization == null || NO_POOL)
                newCustomization = stack[size] = new PartCustomization();

            // copy stack
            if (NO_POOL || !LIGHT_PUSH) {
                peek().copyTo(newCustomization);
                newCustomization.modify(customization);
            } else {
                peek().copyStackStateTo(newCustomization);
                newCustomization.modifyStack(customization);
            }

            size++;
        }

        /** 1.5.19: the pivots-only pass pushes only what it reads (switch for the crowd A/B). */
        public static boolean PIVOT_PUSH = true;

        /**
         * A push for the pivots-only matrix pass on the game thread (Avatar.prepareWorkerDraw): that pass reads
         * only the position and normal matrices (pivots for the layers) and the stack scale (camera parts), so
         * the colours, uv matrix, textures and render types are not carried. The worker's full pass after it
         * pushes every entry again in full.
         */
        public void pushPivot(PartCustomization customization) {
            if (NO_POOL || !LIGHT_PUSH || !PIVOT_PUSH) {
                push(customization);
                return;
            }
            if (size == stack.length)
                stack = java.util.Arrays.copyOf(stack, size * 2);
            PartCustomization entry = stack[size];
            if (entry == null)
                entry = stack[size] = new PartCustomization();
            PartCustomization top = stack[size - 1];
            entry.partType = top.partType;
            entry.positionMatrix.set(top.positionMatrix);
            entry.positionMatrix.rightMultiply(customization.positionMatrix);
            entry.normalMatrix.set(top.normalMatrix);
            if (!customization.normalMatrix.isIdentity())
                entry.normalMatrix.rightMultiply(customization.normalMatrix);
            entry.stackScale.set(top.stackScale);
            FiguraVec3 s = customization.stackScale;
            if (s.x != 1 || s.y != 1 || s.z != 1)
                entry.stackScale.multiply(s);
            entry.needsMatrixRecalculation = false;
            size++;
        }

        public void pop() {
            if (size <= 0)
                throw new IndexOutOfBoundsException("pop of an empty customization stack");
            size--;
        }

        public PartCustomization peek() {
            if (size <= 0)
                throw new IndexOutOfBoundsException("peek of an empty customization stack");
            return stack[size - 1];
        }

        public boolean isEmpty() {
            return size == 1;
        }
    }
}
