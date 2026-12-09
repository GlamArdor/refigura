package org.figuramc.figura.gui;

import net.minecraft.client.gui.GuiPipeline;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.figuramc.figura.model.rendering.buffer.RecordingBufferSource;
import org.joml.Matrix4f;

import java.util.Optional;
import java.util.OptionalDouble;

/** Draws the avatar's HUD parts into a screen-sized texture, then lays it over the GUI. */
public class FiguraHudRenderer extends PictureInPictureRenderer<FiguraHudRenderState> {
    private final Projection projection = new Projection();
    private final ProjectionMatrixBuffer projectionBuffer = new ProjectionMatrixBuffer("Figura HUD");
    private final SubmitNodeStorage storage = new SubmitNodeStorage();
    private final RecordingBufferSource recorder = new RecordingBufferSource();
    private GpuTexture texture, depth;
    private GpuTextureView view, depthView;

    @Override
    public Class<FiguraHudRenderState> getRenderStateClass() {
        return FiguraHudRenderState.class;
    }

    @Override
    public void prepare(FiguraHudRenderState state, GuiRenderState guiRenderState, FeatureRenderDispatcher dispatcher, int guiScale) {
        int width = Math.max(1, (state.x1() - state.x0()) * guiScale);
        int height = Math.max(1, (state.y1() - state.y0()) * guiScale);
        ensure(width, height);

        GpuDevice device = RenderSystem.getDevice();
        device.createCommandEncoder().clearColorAndDepthTextures(texture, GuiRenderer.CLEAR_COLOR, depth, 0.0);
        projection.setupOrtho(-10000f, 10000f, width, height, true);
        RenderSystem.setProjectionMatrix(projectionBuffer.getBuffer(projection), ProjectionType.ORTHOGRAPHIC);
        Minecraft.getInstance().gameRenderer.lighting().setupFor(Lighting.Entry.ITEMS_FLAT);

        PoseStack stack = new PoseStack();
        var g = state.guiPose();
        stack.last().pose().scale(guiScale, guiScale, 1f).mul(new Matrix4f(g.m00(), g.m01(), 0, 0, g.m10(), g.m11(), 0, 0, 0, 0, 1, 0, g.m20(), g.m21(), 0, 1));

        recorder.reset();
        recorder.withCollector(storage);
        state.avatar().hudRender(stack, recorder, state.entity(), state.tickDelta());
        if (recorder.isEmpty())
            return;
        recorder.submitTo(storage);

        try (FeatureRenderDispatcher.PreparedFrame frame = dispatcher.prepareFrame(storage);
             RenderPass pass = device.createCommandEncoder().createRenderPass(() -> "Figura HUD", net.minecraft.client.renderer.RenderPassLayouts.COLOR_DEPTH, view, depthView)) {
            RenderSystem.bindDefaultUniforms(pass);
            FeatureRenderDispatcher.renderAllFeatures(pass, frame);
        }

        guiRenderState.addBlitToCurrentLayer(new BlitRenderState(
                GuiPipeline.TEXTURED_PREMULTIPLIED_ALPHA,
                TextureSetup.singleTexture(view, RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST)),
                state.pose(), state.x0(), state.y0(), state.x1(), state.y1(),
                0f, 1f, 1f, 0f, -1, null, null));
    }

    private void ensure(int width, int height) {
        if (texture != null && texture.getWidth(0) == width && texture.getHeight(0) == height)
            return;
        release();
        GpuDevice device = RenderSystem.getDevice();
        texture = device.createTexture(() -> "Figura HUD", 13, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
        view = device.createTextureView(texture);
        depth = device.createTexture(() -> "Figura HUD depth", 9, GpuFormat.D32_FLOAT, width, height, 1, 1);
        depthView = device.createTextureView(depth);
    }

    private void release() {
        if (view != null) view.close();
        if (texture != null) texture.close();
        if (depthView != null) depthView.close();
        if (depth != null) depth.close();
        view = depthView = null;
        texture = depth = null;
    }

    @Override
    protected void renderToTexture(FiguraHudRenderState state, PoseStack poseStack, SubmitNodeCollector collector) {
    }

    @Override
    protected String getTextureLabel() {
        return "figura-hud";
    }

    @Override
    public void close() {
        super.close();
        release();
        projectionBuffer.close();
    }
}
