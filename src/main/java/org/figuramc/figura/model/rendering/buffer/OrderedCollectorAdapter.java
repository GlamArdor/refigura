package org.figuramc.figura.model.rendering.buffer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.MovingBlockRenderState;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import java.util.List;

/** Lets an already ordered collection stand in where vanilla asks for the full collector (every order maps to it). */
public final class OrderedCollectorAdapter implements SubmitNodeCollector {
    private final OrderedSubmitNodeCollector d;

    private OrderedCollectorAdapter(OrderedSubmitNodeCollector delegate) {
        this.d = delegate;
    }

    public static SubmitNodeCollector of(OrderedSubmitNodeCollector collector) {
        return collector instanceof SubmitNodeCollector full ? full : new OrderedCollectorAdapter(collector);
    }

    @Override public OrderedSubmitNodeCollector order(int order) { return d; }
    @Override public void submitShadow(PoseStack poseStack, float radius, List<EntityRenderState.ShadowPiece> pieces) { d.submitShadow(poseStack, radius, pieces); }
    @Override public void submitNameTag(PoseStack poseStack, @Nullable Vec3 attachment, int offset, Component name, boolean seeThrough, int light, CameraRenderState camera) { d.submitNameTag(poseStack, attachment, offset, name, seeThrough, light, camera); }
    @Override public void submitText(PoseStack poseStack, float x, float y, FormattedCharSequence string, boolean dropShadow, Font.DisplayMode displayMode, int light, int color, int backgroundColor, int outlineColor) { d.submitText(poseStack, x, y, string, dropShadow, displayMode, light, color, backgroundColor, outlineColor); }
    @Override public void submitTextBackground(PoseStack poseStack, float x0, float y0, float x1, float y1, int color, Font.DisplayMode displayMode, int light) { d.submitTextBackground(poseStack, x0, y0, x1, y1, color, displayMode, light); }
    @Override public void submitFlame(PoseStack poseStack, EntityRenderState renderState, Quaternionf rotation) { d.submitFlame(poseStack, renderState, rotation); }
    @Override public void submitLeash(PoseStack poseStack, EntityRenderState.LeashState leashState) { d.submitLeash(poseStack, leashState); }
    @Override public <S> void submitModel(Model<? super S> model, S state, PoseStack poseStack, RenderType renderType, int light, int overlay, int tint, @Nullable UvMapping uvMapping, int outlineColor) { d.submitModel(model, state, poseStack, renderType, light, overlay, tint, uvMapping, outlineColor); }
    @Override public <S> void submitCrumblingOverlay(Model<? super S> model, S state, PoseStack poseStack, RenderType renderType, int light, int overlay, int tint, ModelFeatureRenderer.CrumblingOverlay overlayInfo) { d.submitCrumblingOverlay(model, state, poseStack, renderType, light, overlay, tint, overlayInfo); }
    @Override public void submitMovingBlock(PoseStack poseStack, MovingBlockRenderState state, int outlineColor) { d.submitMovingBlock(poseStack, state, outlineColor); }
    @Override public void submitBlockModel(PoseStack poseStack, RenderType renderType, List<BlockStateModelPart> parts, int[] tintLayers, int light, int overlay, int outlineColor) { d.submitBlockModel(poseStack, renderType, parts, tintLayers, light, overlay, outlineColor); }
    @Override public void submitBreakingBlockModel(PoseStack poseStack, List<BlockStateModelPart> parts, int progress, boolean translucent) { d.submitBreakingBlockModel(poseStack, parts, progress, translucent); }
    @Override public void submitShapeOutline(PoseStack poseStack, VoxelShape shape, RenderType renderType, int color, float width, boolean afterTerrain) { d.submitShapeOutline(poseStack, shape, renderType, color, width, afterTerrain); }
    @Override public void submitItem(PoseStack poseStack, ItemDisplayContext context, int light, int overlay, int outlineColor, int[] tintLayers, ItemQuads quads, ItemStackRenderState.FoilType foilType) { d.submitItem(poseStack, context, light, overlay, outlineColor, tintLayers, quads, foilType); }
    @Override public void submitCustomGeometry(PoseStack poseStack, RenderType renderType, SubmitNodeCollector.CustomGeometryRenderer renderer) { d.submitCustomGeometry(poseStack, renderType, renderer); }
    @Override public void submitQuadParticleGroup(QuadParticleRenderState particles) { d.submitQuadParticleGroup(particles); }
    @Override public void submitGizmoPrimitives(DrawableGizmoPrimitives.Group group, CameraRenderState camera, boolean onTop) { d.submitGizmoPrimitives(group, camera, onTop); }
}
