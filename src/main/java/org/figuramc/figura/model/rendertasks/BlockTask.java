package org.figuramc.figura.model.rendertasks;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.model.BlockDisplayContext;
import net.minecraft.client.renderer.block.BlockModelResolver;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.SubmitNodeCollector;
import java.util.List;
import java.util.ArrayList;
import java.util.function.Supplier;
import com.google.common.base.Suppliers;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import org.figuramc.figura.model.rendering.buffer.FiguraBufferSource;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.lua.LuaWhitelist;
import org.figuramc.figura.lua.api.world.BlockStateAPI;
import org.figuramc.figura.lua.docs.LuaMethodDoc;
import org.figuramc.figura.lua.docs.LuaMethodOverload;
import org.figuramc.figura.lua.docs.LuaTypeDoc;
import org.figuramc.figura.model.FiguraModelPart;
import org.figuramc.figura.utils.LuaUtils;

@LuaWhitelist
@LuaTypeDoc(
        name = "BlockTask",
        value = "block_task"
)
public class BlockTask extends RenderTask {

    // the resolver is cheap but needs the model manager, which exists only once the client is up
    private static final Supplier<BlockModelResolver> BLOCK_MODELS = Suppliers.memoize(() -> new BlockModelResolver(Minecraft.getInstance().getModelManager()));

    private BlockState block;
    private final BlockModelRenderState blockState = new BlockModelRenderState();
    private int cachedComplexity;

    public BlockTask(String name, Avatar owner, FiguraModelPart parent) {
        super(name, owner, parent);
    }

    @Override
    public void render(PoseStack poseStack, FiguraBufferSource buffer, int light, int overlay) {
        poseStack.scale(16, 16, 16);

        int newLight = this.customization.light != null ? this.customization.light : light;
        int newOverlay = this.customization.overlay != null ? this.customization.overlay : overlay;

        SubmitNodeCollector collector = buffer.collector();
        if (collector == null)
            return;
        BLOCK_MODELS.get().update(blockState, block, BlockDisplayContext.create());
        blockState.submit(poseStack, collector, newLight, newOverlay, 0);
    }

    @Override
    public int getComplexity() {
        return cachedComplexity;
    }

    @Override
    public boolean shouldRender() {
        return super.shouldRender() && block != null && !block.isAir();
    }

    // -- lua -- // 


    @LuaWhitelist
    @LuaMethodDoc(
            overloads = {
                    @LuaMethodOverload(
                            argumentTypes = String.class,
                            argumentNames = "block"
                    ),
                    @LuaMethodOverload(
                            argumentTypes = BlockStateAPI.class,
                            argumentNames = "block"
                    )
            },
            aliases = "block",
            value = "block_task.set_block"
    )
    public BlockTask setBlock(Object block) {
        this.block = LuaUtils.parseBlockState("block", block);
        Minecraft client = Minecraft.getInstance();
        RandomSource random = RandomSource.create(42L);

        BlockStateModel blockModel = client.getModelManager().getBlockStateModelSet().get(this.block);
        List<BlockStateModelPart> parts = new ArrayList<>();
        blockModel.collectParts(random, parts);
        cachedComplexity = parts.stream().mapToInt(p -> p.getQuads(null).size()).sum();
        for (Direction dir : Direction.values())
            cachedComplexity += parts.stream().mapToInt(p -> p.getQuads(dir).size()).sum();

        return this;
    }

    @LuaWhitelist
    public BlockTask block(Object block) {
        return setBlock(block);
    }

    @Override
    public String toString() {
        return name + " (Block Render Task)";
    }
}
