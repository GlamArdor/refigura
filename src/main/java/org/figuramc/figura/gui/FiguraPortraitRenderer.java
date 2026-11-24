package org.figuramc.figura.gui;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.gui.widgets.permissions.PlayerPermPackElement;
import org.figuramc.figura.model.rendering.buffer.RecordingBufferSource;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Avatar heads in the GUI (tab list, wardrobe, permissions). Vanilla's picture-in-picture renderer owns a single
 * texture, but one frame can show dozens of portraits, so every avatar gets its own target here. Targets of
 * avatars that were not drawn for a while are released.
 */
public class FiguraPortraitRenderer extends PictureInPictureRenderer<FiguraPortraitRenderState> {

    private static final long RELEASE_AFTER_MS = 10_000;

    private final Projection projection = new Projection();
    private final ProjectionMatrixBuffer projectionMatrixBuffer = new ProjectionMatrixBuffer("Figura portrait");
    private final SubmitNodeStorage storage = new SubmitNodeStorage();
    private final RecordingBufferSource recorder = new RecordingBufferSource();
    private final Map<Avatar, Target> targets = new IdentityHashMap<>();
    private long lastSweep;

    @Override
    public Class<FiguraPortraitRenderState> getRenderStateClass() {
        return FiguraPortraitRenderState.class;
    }

    @Override
    public void prepare(FiguraPortraitRenderState state, GuiRenderState guiRenderState, FeatureRenderDispatcher dispatcher, int guiScale) {
        tickFrame();
        Avatar avatar = state.avatar();
        if (avatar == null) {
            blitFallback(state, guiRenderState);
            return;
        }

        int width = Math.max(1, (state.x1() - state.x0()) * guiScale);
        int height = Math.max(1, (state.y1() - state.y0()) * guiScale);
        Target target = targets.computeIfAbsent(avatar, a -> new Target());
        target.lastUsed = System.currentTimeMillis();
        target.ensure(width, height, avatar.name);

        GpuDevice device = RenderSystem.getDevice();
        device.createCommandEncoder().clearColorAndDepthTextures(target.texture, GuiRenderer.CLEAR_COLOR, target.depth, 0.0);
        projection.setupOrtho(-1000f, 1000f, width, height, true);
        RenderSystem.setProjectionMatrix(projectionMatrixBuffer.getBuffer(projection), ProjectionType.ORTHOGRAPHIC);

        Minecraft.getInstance().gameRenderer.lighting().setupFor(Lighting.Entry.ITEMS_FLAT);
        PoseStack poseStack = new PoseStack();
        poseStack.translate(width / 2f, height, 0f);
        float scale = guiScale * state.scale();
        poseStack.scale(scale, scale, -scale);

        recorder.reset();
        recorder.withCollector(storage);
        boolean drew = avatar.renderHeadForPortrait(recorder, poseStack, LightCoordsUtil.FULL_BRIGHT, state.modelScale(), state.upsideDown());
        if (!drew || recorder.isEmpty()) {
            blitFallback(state, guiRenderState);
            return;
        }
        recorder.submitTo(storage);

        try (FeatureRenderDispatcher.PreparedFrame prepared = dispatcher.prepareFrame(storage);
             RenderPass pass = device.createCommandEncoder().createRenderPass(() -> "Figura portrait", target.view, Optional.empty(), target.depthView, OptionalDouble.empty())) {
            RenderSystem.bindDefaultUniforms(pass);
            FeatureRenderDispatcher.renderAllFeatures(pass, prepared);
        }

        guiRenderState.addBlitToCurrentLayer(new BlitRenderState(
                RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA,
                TextureSetup.singleTexture(target.view, RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST)),
                state.pose(), state.x0(), state.y0(), state.x1(), state.y1(),
                0f, 1f, 1f, 0f, -1, state.scissorArea(), null));
    }

    @Override
    protected void renderToTexture(FiguraPortraitRenderState state, PoseStack poseStack, SubmitNodeCollector collector) {
        // everything happens in prepare, which manages one target per avatar
    }

    private void tickFrame() {
        long now = System.currentTimeMillis();
        if (now - lastSweep < 1000)
            return;
        lastSweep = now;
        Iterator<Map.Entry<Avatar, Target>> it = targets.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Avatar, Target> entry = it.next();
            if (now - entry.getValue().lastUsed > RELEASE_AFTER_MS) {
                entry.getValue().close();
                it.remove();
            }
        }
    }

    private void blitFallback(FiguraPortraitRenderState state, GuiRenderState guiRenderState) {
        Identifier skin = state.fallbackSkin();
        Identifier texture = skin != null ? skin : PlayerPermPackElement.UNKNOWN;
        var abstractTexture = Minecraft.getInstance().getTextureManager().getTexture(texture);
        GpuTextureView view = abstractTexture.getTextureView();
        GpuSampler sampler = abstractTexture.getSampler();
        if (skin != null) {
            // face, then the hat layer on top
            blit(guiRenderState, state, view, sampler, 8 / 64f, 16 / 64f, 8 / 64f, 16 / 64f);
            blit(guiRenderState, state, view, sampler, 40 / 64f, 48 / 64f, 8 / 64f, 16 / 64f);
        } else {
            blit(guiRenderState, state, view, sampler, 0, 1, 0, 1);
        }
    }

    private static void blit(GuiRenderState gui, FiguraPortraitRenderState state, GpuTextureView view, GpuSampler sampler, float u0, float u1, float v0, float v1) {
        gui.addBlitToCurrentLayer(new BlitRenderState(
                RenderPipelines.GUI_TEXTURED,
                TextureSetup.singleTexture(view, sampler),
                state.pose(), state.x0(), state.y0(), state.x1(), state.y1(),
                u0, u1, v0, v1, -1, state.scissorArea(), null));
    }

    @Override
    protected String getTextureLabel() {
        return "figura-portrait";
    }

    @Override
    public void close() {
        super.close();
        targets.values().forEach(Target::close);
        targets.clear();
        projectionMatrixBuffer.close();
    }

    private static final class Target {
        GpuTexture texture, depth;
        GpuTextureView view, depthView;
        long lastUsed;

        void ensure(int width, int height, String name) {
            if (texture != null && texture.getWidth(0) == width && texture.getHeight(0) == height)
                return;
            close();
            GpuDevice device = RenderSystem.getDevice();
            texture = device.createTexture(() -> "Figura portrait " + name, 13, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
            view = device.createTextureView(texture);
            depth = device.createTexture(() -> "Figura portrait depth " + name, 9, GpuFormat.D32_FLOAT, width, height, 1, 1);
            depthView = device.createTextureView(depth);
        }

        void close() {
            if (view != null) view.close();
            if (texture != null) texture.close();
            if (depthView != null) depthView.close();
            if (depth != null) depth.close();
            view = depthView = null;
            texture = depth = null;
        }
    }
}
