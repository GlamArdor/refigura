package org.figuramc.figura.model.rendering;

import net.minecraft.util.LightCoordsUtil;

import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.datafixers.util.Pair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.lua.api.ClientAPI;
import org.figuramc.figura.math.matrix.FiguraMat3;
import org.figuramc.figura.math.matrix.FiguraMat4;
import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.figura.math.vector.FiguraVec4;
import org.figuramc.figura.model.*;
import org.figuramc.figura.model.rendering.texture.FiguraRenderTypes;
import org.figuramc.figura.model.rendering.texture.FiguraTexture;
import org.figuramc.figura.model.rendering.texture.FiguraTextureSet;
import org.figuramc.figura.model.rendertasks.RenderTask;
import org.figuramc.figura.utils.ColorUtils;
import org.figuramc.figura.utils.ui.UIHelper;

import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

public class ImmediateFiguraRenderer extends FiguraRenderer {

    protected final PartCustomization.PartCustomizationStack customizationStack = new PartCustomization.PartCustomizationStack();

    // the split matrix pass of a worker draw (Avatar.updateMatrices / drawOnWorker): the game thread walks only
    // what leads to pivots, which layers need right away, the worker walks everything without saving pivots again
    public boolean pivotsOnly, skipPivotSaving;
    /**
     * 1.5.21: the full matrix pass walks only the paths to parts whose world matrices scripts read before the render
     * walk (FiguraModelPart.worldRead) and, where pivots are saved, to pivots; set by the caller with the paths ready.
     */
    public boolean readPathsOnly;
    /** Part functions skipped this frame: the avatar is thinned by the crowd budget (CrowdControl.isThinFrame). */
    protected boolean thinFrame;
    /** Whether the walks push profiler sections per part (FiguraMod.profiling, set when a walk starts). */
    protected boolean profiling = true;

    public static final FiguraMat4 CAMERA_POS_TO_WORLD_MATRIX = FiguraMat4.of();

    // per renderer, not static: avatars are drawn on several threads at once (AvatarJobs)
    private final PartCustomization pivotOffsetter = new PartCustomization();
    protected final VertexBuffer VERTEX_BUFFER = new VertexBuffer();

    public ImmediateFiguraRenderer(Avatar avatar) {
        super(avatar);

        // Vertex data, read model parts
        root = FiguraModelPartReader.read(avatar, avatar.nbt.getCompoundOrEmpty("models"), textureSets, false);

        sortParts();
    }

    public void checkEmpty() {
        if (!customizationStack.isEmpty())
            throw new IllegalStateException("Customization stack not empty!");
    }

    @Override
    public int render() {
        thinFrame = org.figuramc.figura.avatar.CrowdControl.isThinFrame(avatar);
        try {
            return commonRender(1.5d);
        } finally {
            thinFrame = false;
        }
    }

    @Override
    public int renderSpecialParts() {
        return commonRender(0);
    }

    @Override
    public void updateMatrices() {
        // flag rendering state
        this.isRendering = true;

        // setup root customizations
        PartCustomization customization = setupRootCustomization(1.5d);

        // Push transform
        customizationStack.push(customization);

        // world matrices (shared, so only the game thread sets it)
        if (org.figuramc.figura.avatar.AvatarJobs.isMain())
            CAMERA_POS_TO_WORLD_MATRIX.set(FiguraRenderer.worldToCameraPosMatrix().invert());

        // calculate each part matrices (the profiler sections per part only while it records)
        boolean wasProfiling = profiling;
        profiling = FiguraMod.profiling();
        try {
            calculatePartMatrices(root);
        } finally {
            profiling = wasProfiling;
        }

        // finish rendering
        customizationStack.pop();
        checkEmpty();

        this.isRendering = false;
    }

    public int getComplexity() {
        // complexity
        int prev = avatar.complexity.remaining;
        int[] remainingComplexity = new int[] {prev};

        // explore all model parts
        if (root.customization.visible) {
            if (currentFilterScheme.parentType.isSeparate) {
                List<FiguraModelPart> parts = separatedParts.get(currentFilterScheme.parentType);
                if (parts != null) {
                    for (FiguraModelPart part : parts) {
                        if (currentFilterScheme.parentType == ParentType.Item && part != itemToRender)
                            continue;

                        getPartComplexity(part, remainingComplexity, currentFilterScheme.initialValue);
                    }
                }
            } else {
                getPartComplexity(root, remainingComplexity, currentFilterScheme.initialValue);
            }
        }
        return prev - Math.max(remainingComplexity[0], 0);
    }

    protected int commonRender(double vertOffset) {
        boolean wasProfiling = profiling;
        profiling = FiguraMod.profiling();
        try {
            return commonRenderWalk(vertOffset);
        } finally {
            profiling = wasProfiling;
        }
    }

    private int commonRenderWalk(double vertOffset) {
        // flag rendering state
        this.isRendering = true;
        walkStamp++;

        // iris fix
        int irisConfig = UIHelper.paperdoll || !ClientAPI.hasShaderPackMod() ? 0 : Configs.IRIS_COMPATIBILITY_FIX.value;
        doIrisEmissiveFix = (irisConfig >= 2 && ClientAPI.hasShaderPack()) || (avatar.renderMode != EntityRenderMode.RENDER && avatar.renderMode != EntityRenderMode.WORLD);
        offsetRenderLayers = irisConfig >= 1;

        // custom textures (a worker draw had them uploaded before it started)
        if (org.figuramc.figura.avatar.AvatarJobs.isMain())
            uploadTextures();

        // Set shouldRenderPivots
        int config = Configs.RENDER_DEBUG_PARTS_PIVOT.value;
        if (!Minecraft.getInstance().debugEntries.isCurrentlyEnabled(DebugScreenEntries.ENTITY_HITBOXES) || (!avatar.isHost && config < 2))
            shouldRenderPivots = 0;
        else
            shouldRenderPivots = config;

        // world matrices (shared by all avatars, so only the game thread sets it)
        if (allowMatrixUpdate && org.figuramc.figura.avatar.AvatarJobs.isMain()) {
            CAMERA_POS_TO_WORLD_MATRIX.set(FiguraRenderer.worldToCameraPosMatrix().invert());
        }

        // complexity
        int prev = avatar.complexity.remaining;
        int[] remainingComplexity = new int[] {prev};

        // render all model parts
        if (root.customization.visible) {
            if (currentFilterScheme.parentType.isSeparate) {
                List<FiguraModelPart> parts = separatedParts.get(currentFilterScheme.parentType);
                if (parts != null) {
                    boolean renderLayer = !currentFilterScheme.parentType.isRenderLayer;
                    if (renderLayer) {
                        PartCustomization customization = setupRootCustomization(vertOffset);
                        customizationStack.push(customization); // push root
                        customizationStack.push(root.customization); // push "models"
                    }

                    for (FiguraModelPart part : parts) {
                        if (currentFilterScheme.parentType == ParentType.Item && part != itemToRender)
                            continue;

                        boolean saved = part.savedCustomization != null;
                        if (saved) {
                            customizationStack.push(part.savedCustomization);
                            part.savedCustomization = null;
                        }

                        renderPart(part, remainingComplexity, currentFilterScheme.initialValue);

                        if (saved) customizationStack.pop();
                    }

                    if (renderLayer) {
                        customizationStack.pop(); // pop "models"
                        customizationStack.pop(); // pop root
                    }
                }
            } else {
                PartCustomization customization = setupRootCustomization(vertOffset);
                customizationStack.push(customization);
                renderPart(root, remainingComplexity, currentFilterScheme.initialValue);
                customizationStack.pop();
            }

            // push vertices to vertex consumer
            FiguraMod.pushProfiler("draw");
            FiguraMod.pushProfiler("primary");
            VERTEX_BUFFER.consume(true, bufferSource);
            FiguraMod.popPushProfiler("secondary");
            VERTEX_BUFFER.consume(false, bufferSource);
            FiguraMod.popProfiler(2);

            // finish rendering
            checkEmpty();
        }

        this.isRendering = false;
        if (this.dirty)
            org.figuramc.figura.avatar.AvatarJobs.runOnMain(this::clean);

        return prev - Math.max(remainingComplexity[0], 0);
    }

    /** Puts changed avatar textures on the GPU; game thread only. */
    public void uploadTextures() {
        for (FiguraTextureSet set : textureSets)
            set.uploadIfNeeded();
        for (FiguraTexture texture : customTextures.values())
            texture.uploadIfDirty(false, false);
    }

    protected PartCustomization setupRootCustomization(double vertOffset) {
        PartCustomization customization = new PartCustomization();

        customization.setPrimaryRenderType(FiguraRenderTypes.TRANSLUCENT);
        customization.setSecondaryRenderType(FiguraRenderTypes.EMISSIVE);

        double s = 1.0 / 16;
        customization.positionMatrix.scale(s, s, s);
        customization.positionMatrix.rotateZ(180);
        customization.positionMatrix.translate(0, vertOffset, 0);
        customization.normalMatrix.rotateZ(180);

        customization.positionMatrix.multiply(posMat);
        customization.normalMatrix.multiply(normalMat);

        customization.light = light;
        customization.alpha = alpha;
        customization.overlay = overlay;

        customization.primaryTexture = new TextureCustomization(FiguraTextureSet.OverrideType.PRIMARY, null);
        customization.secondaryTexture = new TextureCustomization(FiguraTextureSet.OverrideType.SECONDARY, null);

        return customization;
    }

    protected boolean renderPart(FiguraModelPart part, int[] remainingComplexity, boolean prevPredicate) {
        if (profiling) FiguraMod.pushProfiler(part.name);

        PartCustomization custom = part.customization;

        // test the current filter scheme
        if (profiling) FiguraMod.pushProfiler("predicate");
        Boolean thisPassedPredicate = currentFilterScheme.test(part.parentType, prevPredicate);
        if (thisPassedPredicate == null || (!custom.visible)) {
            if (part.parentType.isRenderLayer) {
                // a copy: stack entries are reused after they are popped
                PartCustomization saved = new PartCustomization();
                customizationStack.peek().copyTo(saved);
                part.savedCustomization = saved;
            }
            if (profiling) FiguraMod.popProfiler(2);
            return true;
        }

        // calculate part transforms

        // calculate vanilla parent
        if (profiling) FiguraMod.popPushProfiler("copyVanillaPart");
        part.applyVanillaTransforms(vanillaModelData);
        part.applyExtraTransforms(customizationStack.peek());

        // visibility
        if (profiling) FiguraMod.popPushProfiler("checkVanillaVisible");
        if (!ignoreVanillaVisibility && custom.vanillaVisible != null && !custom.vanillaVisible) {
            if (profiling) FiguraMod.popPushProfiler("removeVanillaTransforms");
            part.resetVanillaTransforms();
            if (profiling) FiguraMod.popProfiler(2);
            return true;
        }

        // pre render function
        if (part.preRender != null && !thinFrame) {
            if (profiling) FiguraMod.popPushProfiler("preRenderFunction");
            long callStart = System.nanoTime();
            avatar.run(part.preRender, avatar.render, tickDelta, avatar.renderMode.name(), part);
            avatar.partFunctionNanos += System.nanoTime() - callStart;
            avatar.partFunctionCalls++;
        }

        // recalculate stuff
        if (profiling) FiguraMod.popPushProfiler("calculatePartMatrices");
        custom.recalculate();

        // void blocked matrices
        // that's right, check only for previous predicate
        FiguraMat4 positionCopy = null;
        FiguraMat3 normalCopy = null;
        boolean voidMatrices = !allowHiddenTransforms && !prevPredicate;
        if (voidMatrices) {
            if (profiling) FiguraMod.popPushProfiler("clearMatrices");
            positionCopy = custom.positionMatrix.copy();
            normalCopy = custom.normalMatrix.copy();
            custom.positionMatrix.reset();
            custom.normalMatrix.reset();
        }

        // push stack
        if (profiling) FiguraMod.popPushProfiler("pushCustomizationStack");
        customizationStack.push(custom);

        // restore variables
        if (voidMatrices) {
            if (profiling) FiguraMod.popPushProfiler("restoreMatrices");
            custom.positionMatrix.set(positionCopy);
            custom.normalMatrix.set(normalCopy);
        }

        if (thisPassedPredicate) {
            // recalculate world matrices
            if (profiling) FiguraMod.popPushProfiler("worldMatrices");
            if (allowMatrixUpdate || shouldRenderPivots > 0) {
                partToWorldMatrices(custom, part.savedPartToWorldMat);
                part.worldStamp = walkStamp;
            }

            // recalculate light
            if (profiling) FiguraMod.popPushProfiler("calculateLight");
            Level l;
            if (custom.light != null) {
                updateLight = false;
                pivotOffsetter.light = custom.light;
            }
            else if (updateLight && (l = Minecraft.getInstance().level) != null) {
                FiguraVec3 pos = part.savedPartToWorldMat.apply(0d, 0d, 0d);
                int block = l.getBrightness(LightLayer.BLOCK, pos.asBlockPos());
                int sky = l.getBrightness(LightLayer.SKY, pos.asBlockPos());
                customizationStack.peek().light = LightCoordsUtil.pack(block, sky);
            }

            if (custom.alpha != null)
                pivotOffsetter.alpha = custom.alpha;
            if (custom.overlay != null)
                pivotOffsetter.overlay = custom.overlay;
        }

        // mid render function
        if (part.midRender != null && !thinFrame) {
            if (profiling) FiguraMod.popPushProfiler("midRenderFunction");
            long callStart = System.nanoTime();
            avatar.run(part.midRender, avatar.render, tickDelta, avatar.renderMode.name(), part);
            avatar.partFunctionNanos += System.nanoTime() - callStart;
            avatar.partFunctionCalls++;
            avatar.midRenderByMode[avatar.renderMode.ordinal()]++;
        }

        // render this
        if (profiling) FiguraMod.popPushProfiler("pushVertices");
        boolean breakRender = thisPassedPredicate && !part.pushVerticesImmediate(this, remainingComplexity);

        // render extras
        if (profiling) FiguraMod.popPushProfiler("extras");
        if (!breakRender && thisPassedPredicate) {
            boolean renderPivot = shouldRenderPivots > 0;
            boolean renderTasks = !part.renderTasks.isEmpty();
            boolean renderPivotParts = part.parentType.isPivot && allowPivotParts;

            if (renderPivot || renderTasks || renderPivotParts) {
                // fix light and overlay
                PartCustomization parent = customizationStack.peek();
                int light = parent.light != null ? parent.light : LightCoordsUtil.FULL_BRIGHT;
                int overlay = parent.overlay != null ? parent.overlay : OverlayTexture.NO_OVERLAY;

                // fix pivots
                if (profiling) FiguraMod.pushProfiler("fixMatricesPivot");

                FiguraVec3 pivot = custom.getPivot().copy().add(custom.getOffsetPivot());
                pivotOffsetter.setPos(pivot);
                pivotOffsetter.recalculate();
                customizationStack.push(pivotOffsetter);

                PartCustomization peek = customizationStack.peek();

                // render pivot indicators
                if (renderPivot) {
                    if (profiling) FiguraMod.popPushProfiler("renderPivotCube");
                    renderPivot(part, peek);
                }

                // render tasks
                if (renderTasks) {
                    if (profiling) FiguraMod.popPushProfiler("renderTasks");
                    interceptRendersIntoFigura = false;
                    for (RenderTask task : part.renderTasks.values()) {
                        if (!task.shouldRender())
                            continue;
                        int neededComplexity = task.getComplexity();
                        if (neededComplexity > remainingComplexity[0])
                            break;
                        if (profiling) FiguraMod.pushProfiler(task.getName());
                        task.render(customizationStack, bufferSource, light, overlay);
                        remainingComplexity[0] -= neededComplexity;
                        if (profiling) FiguraMod.popProfiler();
                    }
                    interceptRendersIntoFigura = true;
                }

                customizationStack.pop();
                if (profiling) FiguraMod.popProfiler();
            }
        }

        // render children
        if (profiling) FiguraMod.popPushProfiler("children");
        for (FiguraModelPart child : part.childrenSnapshot()) {
            if (!renderPart(child, remainingComplexity, thisPassedPredicate)) {
                breakRender = true;
                break;
            }
        }

        // reset the parent
        if (profiling) FiguraMod.popPushProfiler("removeVanillaTransforms");
        part.resetVanillaTransforms();

        // post render function
        if (part.postRender != null && !thinFrame) {
            if (profiling) FiguraMod.popPushProfiler("postRenderFunction");
            long callStart = System.nanoTime();
            avatar.run(part.postRender, avatar.render, tickDelta, avatar.renderMode.name(), part);
            avatar.partFunctionNanos += System.nanoTime() - callStart;
            avatar.partFunctionCalls++;
        }

        // pop
        customizationStack.pop();
        if (profiling) FiguraMod.popProfiler(2);

        return !breakRender;
    }


    protected boolean getPartComplexity(FiguraModelPart part, int[] remainingComplexity, boolean prevPredicate) {
        PartCustomization custom = part.customization;

        // test the current filter scheme
        Boolean thisPassedPredicate = currentFilterScheme.test(part.parentType, prevPredicate);
        if (thisPassedPredicate == null || (!custom.visible)) {
            return true;
        }

        // visibility
        if (!ignoreVanillaVisibility && custom.vanillaVisible != null && !custom.vanillaVisible) {
            return true;
        }

        // calculate this part's complexity
        FiguraMod.popPushProfiler("pushVertices");
        boolean breakRender = thisPassedPredicate && !part.calculateComplexity(remainingComplexity);

        // calculate extras
        if (!breakRender && thisPassedPredicate) {
            boolean renderTasks = !part.renderTasks.isEmpty();
            // add tasks
            if (renderTasks) {

                for (RenderTask task : part.renderTasks.values()) {
                    if (!task.shouldRender())
                        continue;
                    int neededComplexity = task.getComplexity();
                    if (neededComplexity > remainingComplexity[0])
                        break;
                    FiguraMod.pushProfiler(task.getName());
                    remainingComplexity[0] -= neededComplexity;
                    FiguraMod.popProfiler();
                }
            }
        }

        // calculate children
        for (FiguraModelPart child : part.childrenSnapshot()) {
            if (!getPartComplexity(child, remainingComplexity, thisPassedPredicate)) {
                breakRender = true;
                break;
            }
        }
        return !breakRender;
    }

    protected void renderPivot(FiguraModelPart part, PartCustomization customization) {
        boolean group = part.customization.partType == PartCustomization.PartType.GROUP;
        FiguraVec3 color = group ? ColorUtils.Colors.FIGURA_BLUE.vec : ColorUtils.Colors.AWESOME_BLUE.vec;
        double boxSize = group ? 1 / 16d : 1 / 32d;
        boxSize /= Math.max(Math.cbrt(part.savedPartToWorldMat.det()), 0.02);

        PoseStack stack = customization.copyIntoGlobalPoseStack();

        renderLineBox(stack.last(), bufferSource.getBuffer(RenderTypes.lines()),
                -boxSize, -boxSize, -boxSize,
                boxSize, boxSize, boxSize,
                (float) color.x, (float) color.y, (float) color.z, 1f);
    }

    public static void renderLineBox(PoseStack.Pose pose, VertexConsumer vertices, double x1, double y1, double z1, double x2, double y2, double z2, float r, float g, float b, float a) {
        renderLineBox(pose, vertices, x1, y1, z1, x2, y2, z2, r, g, b, a, 1.0F);
    }

    public static void renderLineBox(PoseStack.Pose pose, VertexConsumer vertices, double x1, double y1, double z1, double x2, double y2, double z2, float r, float g, float b, float a, float lineWidth) {
        float f = (float)x1;
        float h = (float)y1;
        float i = (float)z1;
        float j = (float)x2;
        float k = (float)y2;
        float l = (float)z2;
        vertices.addVertex(pose, f, h, i).setColor(r, g, b, a).setNormal(pose, 1.0F, 0.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, h, i).setColor(r, g, b, a).setNormal(pose, 1.0F, 0.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, h, i).setColor(r, g, b, a).setNormal(pose, 0.0F, 1.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, k, i).setColor(r, g, b, a).setNormal(pose, 0.0F, 1.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, h, i).setColor(r, g, b, a).setNormal(pose, 0.0F, 0.0F, 1.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, h, l).setColor(r, g, b, a).setNormal(pose, 0.0F, 0.0F, 1.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, h, i).setColor(r, g, b, a).setNormal(pose, 0.0F, 1.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, k, i).setColor(r, g, b, a).setNormal(pose, 0.0F, 1.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, k, i).setColor(r, g, b, a).setNormal(pose, -1.0F, 0.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, k, i).setColor(r, g, b, a).setNormal(pose, -1.0F, 0.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, k, i).setColor(r, g, b, a).setNormal(pose, 0.0F, 0.0F, 1.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, k, l).setColor(r, g, b, a).setNormal(pose, 0.0F, 0.0F, 1.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, k, l).setColor(r, g, b, a).setNormal(pose, 0.0F, -1.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, h, l).setColor(r, g, b, a).setNormal(pose, 0.0F, -1.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, h, l).setColor(r, g, b, a).setNormal(pose, 1.0F, 0.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, h, l).setColor(r, g, b, a).setNormal(pose, 1.0F, 0.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, h, l).setColor(r, g, b, a).setNormal(pose, 0.0F, 0.0F, -1.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, h, i).setColor(r, g, b, a).setNormal(pose, 0.0F, 0.0F, -1.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, f, k, l).setColor(r, g, b, a).setNormal(pose, 1.0F, 0.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, k, l).setColor(r, g, b, a).setNormal(pose, 1.0F, 0.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, h, l).setColor(r, g, b, a).setNormal(pose, 0.0F, 1.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, k, l).setColor(r, g, b, a).setNormal(pose, 0.0F, 1.0F, 0.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, k, i).setColor(r, g, b, a).setNormal(pose, 0.0F, 0.0F, 1.0F).setLineWidth(lineWidth);
        vertices.addVertex(pose, j, k, l).setColor(r, g, b, a).setNormal(pose, 0.0F, 0.0F, 1.0F).setLineWidth(lineWidth);
    }

    protected void savePivotTransform(ParentType parentType, PartCustomization customization) {
        FiguraMat4 currentPosMat = customization.getPositionMatrix();
        FiguraMat3 currentNormalMat = customization.getNormalMatrix();
        ConcurrentLinkedQueue<Pair<FiguraMat4, FiguraMat3>> queue = pivotCustomizations.computeIfAbsent(parentType, p -> new ConcurrentLinkedQueue<>());
        queue.add(new Pair<>(currentPosMat, currentNormalMat)); // These are COPIES, so ok to add
    }

    protected FiguraMat4 partToWorldMatrices(PartCustomization cust) {
        FiguraMat4 result = FiguraMat4.of();
        partToWorldMatrices(cust, result);
        return result;
    }

    // the same, written into the part's own matrix: two new matrices per part per frame were most of the garbage
    private final FiguraMat4 pivotTranslation = FiguraMat4.of();

    protected void partToWorldMatrices(PartCustomization cust, FiguraMat4 out) {
        out.set(customizationStack.peek().positionMatrix);
        // Translate by the inverse matrix of the camera position, as of 1.20.5 it is no longer dependent on camera rot.
        out.multiply(CAMERA_POS_TO_WORLD_MATRIX);
        FiguraMat4 translation = pivotTranslation;
        translation.resetIdentity();
        translation.translate(cust.getPivot());
        out.rightMultiply(translation);
    }

    protected void calculatePartMatrices(FiguraModelPart part) {
        if (profiling) FiguraMod.pushProfiler(part.name);

        PartCustomization custom = part.customization;

        // Store old visibility, but overwrite it in case we only want to render certain parts
        if (profiling) FiguraMod.pushProfiler("predicate");
        Boolean thisPassedPredicate = currentFilterScheme.test(part.parentType, true);
        if (thisPassedPredicate == null) {
            if (profiling) FiguraMod.popProfiler(2);
            return;
        }

        // calculate part transforms

        // calculate vanilla parent
        if (profiling) FiguraMod.popPushProfiler("copyVanillaPart");
        part.applyVanillaTransforms(vanillaModelData);
        part.applyExtraTransforms(customizationStack.peek());

        // push customization stack
        if (profiling) FiguraMod.popPushProfiler("calculatePartMatrices");
        custom.recalculate();
        if (profiling) FiguraMod.popPushProfiler("applyOnStack");
        if (pivotsOnly)
            customizationStack.pushPivot(custom);
        else
            customizationStack.push(custom);

        // render extras
        if (thisPassedPredicate) {
            // part to world matrices (left to the worker's full pass in a pivots-only pass; with lazy world
            // matrices only for avatars whose scripts read them, see Avatar.readsWorldMatrices)
            if (profiling) FiguraMod.popPushProfiler("worldMatrices");
            if (!pivotsOnly && (allowMatrixUpdate || !lazyWorldMatrices))
                partToWorldMatrices(custom, part.savedPartToWorldMat);

            // pivot parts
            if (allowPivotParts && part.parentType.isPivot && !skipPivotSaving) {
                if (profiling) FiguraMod.popPushProfiler("savePivotParts");
                FiguraVec3 pivot = custom.getPivot().copy().add(custom.getOffsetPivot());
                pivotOffsetter.setPos(pivot);
                pivotOffsetter.recalculate();
                if (pivotsOnly)
                    customizationStack.pushPivot(pivotOffsetter);
                else
                    customizationStack.push(pivotOffsetter);

                savePivotTransform(part.parentType, customizationStack.peek());

                customizationStack.pop();
            }
        }

        // render children
        if (profiling) FiguraMod.popPushProfiler("children");
        if (pivotsOnly && pivotChildArrays && onPivotPath(part)) {
            for (FiguraModelPart child : part.pivotChildren)
                calculatePartMatrices(child);
        } else if (readPathsOnly && !pivotsOnly) {
            if (skipPivotSaving || !allowPivotParts) {
                if (onReadPath(part))
                    for (FiguraModelPart child : part.readChildren)
                        calculatePartMatrices(child);
            } else {
                for (FiguraModelPart child : part.children)
                    if (onReadPath(child) || onPivotPath(child))
                        calculatePartMatrices(child);
            }
        } else {
            for (FiguraModelPart child : part.children)
                if (!pivotsOnly || onPivotPath(child))
                    calculatePartMatrices(child);
        }

        // reset the parent
        part.resetVanillaTransforms();

        // pop
        customizationStack.pop();
        if (profiling) FiguraMod.popProfiler(2);
    }

    public void pushFaces(int faceCount, int[] remainingComplexity, FiguraTextureSet textureSet, List<Vertex> vertices) {
        // Handle cases that we can quickly
        if (faceCount == 0 || vertices.isEmpty())
            return;

        PartCustomization customization = customizationStack.peek();

        VertexData primary = getTexture(customization, textureSet, true, primaryData);
        VertexData secondary = getTexture(customization, textureSet, false, secondaryData);

        if (primary.renderType == null && secondary.renderType == null) {
            remainingComplexity[0] += faceCount;
            return;
        }

        if (primary.renderType != null)
            pushToBuffer(faceCount, primary, customization, textureSet, vertices);
        if (secondary.renderType != null)
            pushToBuffer(faceCount, secondary, customization, textureSet, vertices);
    }

    // what getTexture fills, reused part after part (pushToBuffer copies what it needs)
    private final VertexData primaryData = new VertexData(), secondaryData = new VertexData();

    private VertexData getTexture(PartCustomization customization, FiguraTextureSet textureSet, boolean primary, VertexData ret) {
        FiguraRenderTypes types = primary ? customization.getPrimaryRenderType() : customization.getSecondaryRenderType();
        TextureCustomization texture = primary ? customization.primaryTexture : customization.secondaryTexture;
        if (!pooledVertexBatches)
            ret = new VertexData(); // the lambda path of the crowd A/B keeps it
        ret.renderType = null;
        ret.fullBright = false;
        ret.vertexOffset = 0;
        ret.color = null;
        ret.primary = false;

        if (types == FiguraRenderTypes.NONE)
            return ret;

        // get texture
        Identifier id = textureSet.getOverrideTexture(avatar.owner, texture);

        // color
        ret.color = primary ? customization.color : customization.color2; // copied into the batch (pushToBuffer)

        // primary
        ret.primary = primary;

        // get render type
        if (id != null) {
            if (translucent) {
                ret.renderType = RenderTypes.entityTranslucentCull(id);
                return ret;
            }
            if (glowing) {
                ret.renderType = RenderTypes.outline(id);
                return ret;
            }
        }

        if (types == null)
            return ret;

        if (offsetRenderLayers && !primary && types.isOffset())
            ret.vertexOffset = FiguraMod.VERTEX_OFFSET;

        // Switch to cutout with fullbright if the iris emissive fix is enabled
        if (doIrisEmissiveFix && types == FiguraRenderTypes.EMISSIVE) {
            ret.fullBright = true;
            ret.renderType = FiguraRenderTypes.TRANSLUCENT_CULL.get(id);
        } else if (types == FiguraRenderTypes.TRANSLUCENT && cutoutInstead(customization, textureSet, texture)) {
            // looks the same, but translucent geometry is sorted by distance every frame and cutout is not
            ret.renderType = FiguraRenderTypes.CUTOUT.get(id);
        } else {
            ret.renderType = types.get(id);
        }

        return ret;
    }

    /** Translucent drawing of an own texture whose pixels are all opaque or cut out, at full opacity. */
    private boolean cutoutInstead(PartCustomization customization, FiguraTextureSet textureSet, TextureCustomization texture) {
        if (!RenderShortcuts.on || (customization.alpha != null && customization.alpha < 1f))
            return false;
        FiguraTexture own = textureSet.getOverrideFiguraTexture(texture);
        return own != null && own.hasOnlyCutoutAlpha();
    }

    private final FiguraVec4 pos = FiguraVec4.of();
    private final FiguraVec3 normal = FiguraVec3.of();
    private final FiguraVec3 uv = FiguraVec3.of(0, 0, 1);
    private void pushToBuffer(int faceCount, VertexData vertexData, PartCustomization customization, FiguraTextureSet textureSet, List<Vertex> vertices) {
        if (!pooledVertexBatches) {
            pushToBufferLambda(faceCount, vertexData, customization, textureSet, vertices);
            return;
        }
        // the vertices are written later, grouped by render type: a batch keeps what they need (the matrices are
        // copied, the customization is a stack entry that the next part reuses); batches are reused every frame
        VertexBuffer.Batch batch = VERTEX_BUFFER.batch(vertexData.renderType, vertexData.primary);
        batch.vertices = vertices;
        batch.count = faceCount * 4;
        FiguraMat4 m = customization.positionMatrix;
        double[] p = batch.position;
        p[0] = m.v11; p[1] = m.v12; p[2] = m.v13; p[3] = m.v14;
        p[4] = m.v21; p[5] = m.v22; p[6] = m.v23; p[7] = m.v24;
        p[8] = m.v31; p[9] = m.v32; p[10] = m.v33; p[11] = m.v34;
        p[12] = m.v41; p[13] = m.v42; p[14] = m.v43; p[15] = m.v44;
        FiguraMat3 n = customization.normalMatrix;
        double[] q = batch.normal;
        q[0] = n.v11; q[1] = n.v12; q[2] = n.v13; q[3] = n.v21; q[4] = n.v22; q[5] = n.v23; q[6] = n.v31; q[7] = n.v32; q[8] = n.v33;
        FiguraMat3 t = customization.uvMatrix;
        double[] u = batch.uv;
        u[0] = t.v11; u[1] = t.v12; u[2] = t.v13; u[3] = t.v21; u[4] = t.v22; u[5] = t.v23; u[6] = t.v31; u[7] = t.v32; u[8] = t.v33;
        batch.width = textureSet.getWidth();
        batch.height = textureSet.getHeight();
        batch.overlay = customization.overlay;
        batch.light = vertexData.fullBright ? LightCoordsUtil.FULL_BRIGHT : customization.light;
        batch.r = (float) vertexData.color.x;
        batch.g = (float) vertexData.color.y;
        batch.b = (float) vertexData.color.z;
        batch.a = customization.alpha;
        batch.vertexOffset = vertexData.vertexOffset;
    }

    /** Switch for the crowd A/B (1.5.21): the matrix pass only along the paths to parts scripts read (readPathsOnly). */
    public static volatile boolean readPaths = true;
    /** Game test: every pass along read paths is followed by a full one, and the matrices of the read parts compared. */
    public static volatile boolean readVerify;
    public static final java.util.concurrent.atomic.LongAdder READ_CHECKS = new java.util.concurrent.atomic.LongAdder(), READ_MISMATCHES = new java.util.concurrent.atomic.LongAdder();

    /**
     * The full matrix pass (updateMatrices without pivotsOnly), along the read paths when that is the same for the
     * parts anything reads afterwards: their world matrices (only when they are worked out at all) and the pivots.
     * A script that reads the raw part matrices (Avatar.readsRawMatrices) gets the whole pass as before.
     */
    public void updateMatricesForReads() {
        if (!readPaths || avatar.readsRawMatrices || !lazyWorldMatrices) {
            updateMatrices();
            return;
        }
        boolean pivots = allowPivotParts && !skipPivotSaving && hasPivotParts();
        boolean reads = allowMatrixUpdate && hasReadParts();
        if (!pivots && !reads) {
            // nothing anyone reads would come out of it
            return;
        }
        readPathsOnly = true;
        try {
            if (!reads && pivots) {
                // only pivots: the lighter pivots-only walk gives the same pivot matrices
                pivotsOnly = true;
                try {
                    updateMatrices();
                } finally {
                    pivotsOnly = false;
                }
            } else {
                updateMatrices();
            }
        } finally {
            readPathsOnly = false;
        }
        if (readVerify)
            verifyReadPass();
    }

    /** Game test: the read parts' world matrices from the read paths, then the full pass, compared bit for bit. */
    private void verifyReadPass() {
        java.util.List<FiguraModelPart> read = new java.util.ArrayList<>();
        java.util.List<FiguraMat4> got = new java.util.ArrayList<>();
        collectRead(root, read, got);
        java.util.Map<ParentType, java.util.List<Pair<FiguraMat4, FiguraMat3>>> pivots = new java.util.HashMap<>();
        // the pivots are the game thread's: a worker's pass (skipPivotSaving) leaves them alone, the layers read them
        if (!skipPivotSaving) {
            for (var entry : pivotCustomizations.entrySet())
                pivots.put(entry.getKey(), new java.util.ArrayList<>(entry.getValue()));
            pivotCustomizations.values().forEach(java.util.Queue::clear);
        }
        updateMatrices();
        READ_CHECKS.increment();
        boolean same = true;
        for (int i = 0; i < read.size(); i++)
            same &= read.get(i).savedPartToWorldMat.equals(got.get(i));
        if (!skipPivotSaving)
            for (var entry : pivotCustomizations.entrySet()) {
                java.util.List<Pair<FiguraMat4, FiguraMat3>> before = pivots.getOrDefault(entry.getKey(), java.util.List.of());
                java.util.List<Pair<FiguraMat4, FiguraMat3>> now = new java.util.ArrayList<>(entry.getValue());
                same &= before.size() == now.size();
                for (int i = 0; same && i < now.size(); i++)
                    same = before.get(i).getFirst().equals(now.get(i).getFirst()) && before.get(i).getSecond().equals(now.get(i).getSecond());
            }
        if (!same)
            READ_MISMATCHES.increment();
    }

    private static void collectRead(FiguraModelPart part, java.util.List<FiguraModelPart> read, java.util.List<FiguraMat4> got) {
        if (part.worldRead) {
            read.add(part);
            got.add(part.savedPartToWorldMat.copy());
        }
        for (FiguraModelPart child : part.children)
            collectRead(child, read, got);
    }

    /** Switch for the crowd A/B (1.5.21): the pivots-only pass walks FiguraModelPart.pivotChildren. */
    public static volatile boolean pivotChildArrays = true;
    /** Game test: every pivots-only pass is made both ways and the saved pivots compared (Avatar.prepareWorkerDraw). */
    public static volatile boolean pivotVerify;
    public static final java.util.concurrent.atomic.LongAdder PIVOT_CHECKS = new java.util.concurrent.atomic.LongAdder(), PIVOT_MISMATCHES = new java.util.concurrent.atomic.LongAdder();

    /** Switch for the crowd A/B (1.5.6): pooled vertex batches instead of a lambda with matrix copies per part. */
    public static boolean pooledVertexBatches = true;
    /** Switch for the crowd A/B (1.5.19): parts that come out the same as last frame copied from then (VertexBuffer.StaticBatch). */
    public static volatile boolean staticParts = true;
    /** For tests: batches copied from the frame before. */
    public static final java.util.concurrent.atomic.LongAdder STATIC_HITS = new java.util.concurrent.atomic.LongAdder();
    /** For tests (counted while staticVerify is on): batches that went through the static cache. */
    public static final java.util.concurrent.atomic.LongAdder STATIC_BATCHES = new java.util.concurrent.atomic.LongAdder();
    /** Game test: copied batches are also worked out and compared (STATIC_MISMATCHES counts the ones that differ). */
    public static volatile boolean staticVerify;
    public static final java.util.concurrent.atomic.LongAdder STATIC_MISMATCHES = new java.util.concurrent.atomic.LongAdder();

    private void pushToBufferLambda(int faceCount, VertexData vertexData, PartCustomization customization, FiguraTextureSet textureSet, List<Vertex> vertices) {
        int vertCount = faceCount * 4;
        FiguraVec3 uvFixer = FiguraVec3.of();
        uvFixer.set(textureSet.getWidth(), textureSet.getHeight(), 1); // Dividing by this makes uv 0 to 1
        int overlay = customization.overlay;
        int light = vertexData.fullBright ? LightCoordsUtil.FULL_BRIGHT : customization.light;
        FiguraMat4 positionMatrix = customization.positionMatrix.copy();
        FiguraMat3 normalMatrix = customization.normalMatrix.copy();
        FiguraMat3 uvMatrix = customization.uvMatrix.copy();
        Float alpha = customization.alpha;
        FiguraVec3 color = vertexData.color.copy();
        float vertexOffset = vertexData.vertexOffset;
        VERTEX_BUFFER.getBufferFor(vertexData.renderType, vertexData.primary, vertexConsumer -> {
            for (int i = 0; i < vertCount; i++) {
                Vertex vertex = vertices.get(i);

                pos.set(vertex.x, vertex.y, vertex.z, 1);
                pos.transform(positionMatrix);
                if (vertexOffset != 0) // the offset is 0 for nearly every face; skip the allocating normalize
                    pos.add(pos.normalized().scale(vertexOffset));
                normal.set(vertex.nx, vertex.ny, vertex.nz);
                normal.transform(normalMatrix);
                uv.set(vertex.u, vertex.v, 1);
                uv.divide(uvFixer);
                uv.transform(uvMatrix);

                vertexConsumer
                        .addVertex((float) pos.x, (float) pos.y, (float) pos.z)
                        .setColor((float) color.x, (float) color.y, (float) color.z, alpha)
                        .setUv((float) uv.x, (float) uv.y)
                        .setOverlay(overlay)
                        .setLight(light)
                        .setNormal((float) normal.x, (float) normal.y, (float) normal.z)
                        .setLineWidth(1.0F);
            }
        });
    }

    private static class VertexData {
        public RenderType renderType;
        public boolean fullBright;
        public float vertexOffset;
        public FiguraVec3 color;
        public boolean primary;
    }

    private static class VertexBuffer {
        private final HashMap<RenderType, List<Consumer<VertexConsumer>>> primaryBuffers = new LinkedHashMap<>();
        private final HashMap<RenderType, List<Consumer<VertexConsumer>>> secondaryBuffers = new LinkedHashMap<>();

        public void getBufferFor(RenderType renderType, boolean primary, Consumer<VertexConsumer> consumer) {
            HashMap<RenderType, List<Consumer<VertexConsumer>>> buffer = primary ? primaryBuffers : secondaryBuffers;
            List<Consumer<VertexConsumer>> list = buffer.computeIfAbsent(renderType, renderType1 -> new ArrayList<>());
            list.add(consumer);
        }

        /** What one part's faces of one texture need to be written; reused from frame to frame. */
        static final class Batch {
            List<Vertex> vertices;
            int count;
            final double[] position = new double[16], normal = new double[9], uv = new double[9];
            double width, height;
            int overlay, light;
            float r, g, b;
            Float a;
            float vertexOffset;
        }

        private final ArrayList<Batch> pool = new ArrayList<>();
        private int used;
        // per render type, the batches in the order they came, primary textures and secondary ones apart
        private final LinkedHashMap<RenderType, ArrayList<Batch>> primaryBatches = new LinkedHashMap<>();
        private final LinkedHashMap<RenderType, ArrayList<Batch>> secondaryBatches = new LinkedHashMap<>();

        Batch batch(RenderType renderType, boolean primary) {
            Batch batch;
            if (used < pool.size()) {
                batch = pool.get(used);
            } else {
                batch = new Batch();
                pool.add(batch);
            }
            used++;
            (primary ? primaryBatches : secondaryBatches).computeIfAbsent(renderType, t -> new ArrayList<>()).add(batch);
            return batch;
        }

        public void consume(boolean primary, FiguraBufferSource bufferSource) {
            HashMap<RenderType, List<Consumer<VertexConsumer>>> map = primary ? primaryBuffers : secondaryBuffers;
            for (Map.Entry<RenderType, List<Consumer<VertexConsumer>>> entry : map.entrySet()) {
                RenderType renderType = entry.getKey();
                VertexConsumer vertexConsumer = bufferSource.getBuffer(renderType);
                List<Consumer<VertexConsumer>> consumers = entry.getValue();
                for (Consumer<VertexConsumer> consumer : consumers)
                    consumer.accept(vertexConsumer);
            }
            map.clear();

            LinkedHashMap<RenderType, ArrayList<Batch>> batches = primary ? primaryBatches : secondaryBatches;
            for (Map.Entry<RenderType, ArrayList<Batch>> entry : batches.entrySet()) {
                ArrayList<Batch> list = entry.getValue();
                if (list.isEmpty())
                    continue;
                VertexConsumer consumer = bufferSource.getBuffer(entry.getKey());
                if (staticParts && consumer instanceof org.figuramc.figura.model.rendering.buffer.RawVertexSink sink) {
                    java.util.IdentityHashMap<List<Vertex>, StaticBatch> cache = primary ? primaryStatic : secondaryStatic;
                    for (int i = 0, n = list.size(); i < n; i++)
                        writeCached(list.get(i), consumer, sink, cache);
                } else {
                    for (int i = 0, n = list.size(); i < n; i++)
                        write(list.get(i), consumer);
                }
                list.clear(); // the lists stay for the next frame
            }
            if (!primary) {
                for (int i = 0; i < used; i++)
                    pool.get(i).vertices = null;
                used = 0;
                if (primaryBatches.size() > 64)
                    primaryBatches.clear();
                if (secondaryBatches.size() > 64)
                    secondaryBatches.clear();
            }
        }

        /**
         * What a part's vertices of one texture were written from last time, and the ints they came out as. Once a
         * batch is the same two frames in a row (every number write() reads, the vertex list and its edit count)
         * its recorded ints are kept, and from the next same frame on they are copied in instead of worked out:
         * the same inputs give the same ints, so the picture is the same to the bit. Parts that move every
         * frame only pay for comparing and copying the numbers.
         */
        static final class StaticBatch {
            final double[] key = new double[16 + 9 + 9 + 2];
            int count, overlay, light, rBits, gBits, bBits, aBits, offsetBits, edits;
            boolean hasAlpha;
            int[] box;
            int[] data;
            boolean dataValid;
            /** What data comes out as in the render type's vertex format (RecordingBufferSource.encode). */
            final org.figuramc.figura.model.rendering.buffer.RawVertexSink.EncodedVertices bytes = new org.figuramc.figura.model.rendering.buffer.RawVertexSink.EncodedVertices();

            boolean matches(Batch batch) {
                if (batch.count != count || batch.overlay != overlay || batch.light != light
                        || Float.floatToRawIntBits(batch.r) != rBits || Float.floatToRawIntBits(batch.g) != gBits || Float.floatToRawIntBits(batch.b) != bBits
                        || (batch.a != null) != hasAlpha || batch.a != null && Float.floatToRawIntBits(batch.a) != aBits
                        || Float.floatToRawIntBits(batch.vertexOffset) != offsetBits || box[0] != edits)
                    return false;
                double[] k = key, p = batch.position, n = batch.normal, t = batch.uv;
                for (int i = 0; i < 16; i++)
                    if (Double.doubleToRawLongBits(k[i]) != Double.doubleToRawLongBits(p[i]))
                        return false;
                for (int i = 0; i < 9; i++)
                    if (Double.doubleToRawLongBits(k[16 + i]) != Double.doubleToRawLongBits(n[i]) || Double.doubleToRawLongBits(k[25 + i]) != Double.doubleToRawLongBits(t[i]))
                        return false;
                return Double.doubleToRawLongBits(k[34]) == Double.doubleToRawLongBits(batch.width) && Double.doubleToRawLongBits(k[35]) == Double.doubleToRawLongBits(batch.height);
            }

            void remember(Batch batch) {
                System.arraycopy(batch.position, 0, key, 0, 16);
                System.arraycopy(batch.normal, 0, key, 16, 9);
                System.arraycopy(batch.uv, 0, key, 25, 9);
                key[34] = batch.width;
                key[35] = batch.height;
                count = batch.count;
                overlay = batch.overlay;
                light = batch.light;
                rBits = Float.floatToRawIntBits(batch.r);
                gBits = Float.floatToRawIntBits(batch.g);
                bBits = Float.floatToRawIntBits(batch.b);
                hasAlpha = batch.a != null;
                aBits = hasAlpha ? Float.floatToRawIntBits(batch.a) : 0;
                offsetBits = Float.floatToRawIntBits(batch.vertexOffset);
                edits = box[0];
                dataValid = false;
                bytes.clear();
            }
        }

        private final java.util.IdentityHashMap<List<Vertex>, StaticBatch> primaryStatic = new java.util.IdentityHashMap<>(), secondaryStatic = new java.util.IdentityHashMap<>();

        private static void writeCached(Batch batch, VertexConsumer consumer, org.figuramc.figura.model.rendering.buffer.RawVertexSink sink, java.util.IdentityHashMap<List<Vertex>, StaticBatch> cache) {
            if (staticVerify)
                STATIC_BATCHES.increment();
            StaticBatch cached = cache.get(batch.vertices);
            if (cached == null) {
                int[] box = editBoxOf(batch.vertices, batch.count);
                if (box == null) {
                    // vertices shared with another list: edits there would not show here, never cached
                    write(batch, consumer);
                    return;
                }
                cached = new StaticBatch();
                cached.box = box;
                cache.put(batch.vertices, cached);
                cached.remember(batch);
                write(batch, consumer);
                return;
            }
            if (!cached.matches(batch)) {
                cached.remember(batch);
                write(batch, consumer);
                return;
            }
            if (cached.dataValid) {
                STATIC_HITS.increment();
                if (staticVerify) {
                    // game test: worked out anyway and compared int for int with the copy
                    int from = sink.vertexMark();
                    write(batch, consumer);
                    int[] now = new int[cached.data.length];
                    sink.copyOut(from, sink.vertexMark(), now);
                    if (!java.util.Arrays.equals(now, cached.data))
                        STATIC_MISMATCHES.increment();
                    return;
                }
                sink.appendRaw(cached.data, batch.count, cached.bytes);
                return;
            }
            // the same as last frame: keep what it comes out as this time
            int from = sink.vertexMark();
            write(batch, consumer);
            int to = sink.vertexMark();
            if (to - from == batch.count) {
                int need = batch.count * org.figuramc.figura.model.rendering.buffer.RawVertexSink.stride();
                if (cached.data == null || cached.data.length != need)
                    cached.data = new int[need];
                sink.copyOut(from, to, cached.data);
                cached.dataValid = true;
                cached.bytes.clear();
            }
        }

        /** The edit counter all vertices of the list share, given to them now if they have none; null if they are mixed. */
        private static int[] editBoxOf(List<Vertex> vertices, int count) {
            int n = Math.min(count, vertices.size());
            int[] box = n > 0 ? vertices.get(0).editBox : null;
            if (box == null)
                box = new int[1];
            for (int i = 0; i < n; i++) {
                Vertex v = vertices.get(i);
                if (v.editBox == null)
                    v.editBox = box;
                else if (v.editBox != box)
                    return null;
            }
            return box;
        }

        // the same arithmetic as FiguraVec4/FiguraVec3.transform in the lambda path, in doubles
        private static void write(Batch batch, VertexConsumer consumer) {
            double[] p = batch.position, n = batch.normal, t = batch.uv;
            float r = batch.r, g = batch.g, b = batch.b;
            Float a = batch.a;
            int overlay = batch.overlay, light = batch.light;
            List<Vertex> vertices = batch.vertices;
            float offset = batch.vertexOffset;
            double width = batch.width, height = batch.height;
            for (int i = 0; i < batch.count; i++) {
                Vertex v = vertices.get(i);
                double x = v.x, y = v.y, z = v.z;
                double px = p[0] * x + p[1] * y + p[2] * z + p[3];
                double py = p[4] * x + p[5] * y + p[6] * z + p[7];
                double pz = p[8] * x + p[9] * y + p[10] * z + p[11];
                if (offset != 0) {
                    double pw = p[12] * x + p[13] * y + p[14] * z + p[15];
                    double length = Math.sqrt(px * px + py * py + pz * pz + pw * pw);
                    if (length != 0) {
                        double s = offset / length;
                        px += px * s;
                        py += py * s;
                        pz += pz * s;
                    }
                }
                double nx = v.nx, ny = v.ny, nz = v.nz;
                double u0 = v.u / width, v0 = v.v / height;
                consumer
                        .addVertex((float) px, (float) py, (float) pz)
                        .setColor(r, g, b, a)
                        .setUv((float) (t[0] * u0 + t[1] * v0 + t[2]), (float) (t[3] * u0 + t[4] * v0 + t[5]))
                        .setOverlay(overlay)
                        .setLight(light)
                        .setNormal((float) (n[0] * nx + n[1] * ny + n[2] * nz), (float) (n[3] * nx + n[4] * ny + n[5] * nz), (float) (n[6] * nx + n[7] * ny + n[8] * nz))
                        .setLineWidth(1.0F);
            }
        }
    }
}
