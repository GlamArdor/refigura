package org.figuramc.figura.mixin.render.renderers;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AbstractSkullBlock;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.ducks.FiguraItemStackRenderStateExtension;
import org.figuramc.figura.ducks.SkullBlockRendererAccessor;
import org.figuramc.figura.lua.api.vanilla_model.VanillaModelPart;
import org.figuramc.figura.lua.api.world.ItemStackAPI;
import org.figuramc.figura.math.matrix.FiguraMat4;
import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.figura.model.rendering.EntityRenderMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// first person hands: render events, arm and item visibility from scripts, and the item render event
@Mixin(FirstPersonHandsAndItemsRenderer.class)
public abstract class ItemInHandRendererMixin {

    @Shadow
    protected abstract void submitPlayerArm(PoseStack poseStack, SubmitNodeCollector collector, int light, float inverseArmHeight, float attack, InteractionHand hand, HumanoidArm arm, PlayerRenderState playerState);

    @Unique Avatar avatar;

    @Inject(method = "submitHandsWithItems", at = @At("HEAD"))
    private void onRenderHandsWithItems(float tickDelta, PoseStack matrices, SubmitNodeCollector collector, PlayerRenderState playerState, FirstPersonHandsAndItemsRenderState state, CallbackInfo ci) {
        avatar = Minecraft.getInstance().player == null ? null : AvatarManager.getAvatarForPlayer(Minecraft.getInstance().player.getUUID());
        if (avatar == null)
            return;

        FiguraMod.pushProfiler(FiguraMod.MOD_ID);
        FiguraMod.pushProfiler(avatar);
        FiguraMod.pushProfiler("renderEvent");
        avatar.renderMode = EntityRenderMode.FIRST_PERSON;
        avatar.renderEvent(tickDelta, new FiguraMat4().set(matrices.last().pose()));
        FiguraMod.popProfiler(3);
    }

    @Inject(method = "submitHandsWithItems", at = @At("RETURN"))
    private void afterRenderHandsWithItems(float tickDelta, PoseStack matrices, SubmitNodeCollector collector, PlayerRenderState playerState, FirstPersonHandsAndItemsRenderState state, CallbackInfo ci) {
        if (avatar == null)
            return;

        FiguraMod.pushProfiler(FiguraMod.MOD_ID);
        FiguraMod.pushProfiler(avatar);
        FiguraMod.pushProfiler("postRenderEvent");
        avatar.postRenderEvent(tickDelta, new FiguraMat4().set(matrices.last().pose()));
        avatar = null;
        FiguraMod.popProfiler(3);
    }

    @Inject(method = "submitArmWithItem", at = @At("HEAD"), cancellable = true)
    private void submitArmWithItem(PlayerRenderState playerState, FirstPersonHandsAndItemsRenderState state, float partialTicks, float xRot, InteractionHand hand,
                                   float attack, ItemStack item, float inverseArmHeight, PoseStack matrices, SubmitNodeCollector collector, int light, CallbackInfo ci) {
        if (state.isScoping || avatar == null || avatar.luaRuntime == null || playerState.avatarRenderState == null)
            return;

        boolean main = hand == InteractionHand.MAIN_HAND;
        HumanoidArm mainArm = playerState.avatarRenderState.mainArm;
        HumanoidArm arm = main ? mainArm : mainArm.getOpposite();
        Boolean armVisible = arm == HumanoidArm.LEFT ? avatar.luaRuntime.renderer.renderLeftArm : avatar.luaRuntime.renderer.renderRightArm;

        boolean willRenderItem = !item.isEmpty();
        boolean isMap = item.has(net.minecraft.core.component.DataComponents.MAP_ID);
        boolean willRenderArm = (!willRenderItem && main) || isMap || (!willRenderItem && state.mainHandItem.has(net.minecraft.core.component.DataComponents.MAP_ID));

        // hide arm
        if (willRenderArm && !willRenderItem && armVisible != null && !armVisible) {
            ci.cancel();
            return;
        }
        // force arm
        if (!willRenderArm && !playerState.avatarRenderState.isInvisible && armVisible != null && armVisible) {
            matrices.pushPose();
            this.submitPlayerArm(matrices, collector, light, inverseArmHeight, attack, hand, arm, playerState);
            matrices.popPose();
        }

        // hide item
        VanillaModelPart part = arm == HumanoidArm.LEFT ? avatar.luaRuntime.vanilla_model.LEFT_ITEM : avatar.luaRuntime.vanilla_model.RIGHT_ITEM;
        if (willRenderItem && !part.checkVisible())
            ci.cancel();
    }

    @WrapOperation(method = "submitArmWithItem", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
    private void renderItemSubmit(ItemStackRenderState instance, PoseStack matrices, SubmitNodeCollector collector, int light, int overlay, int outlineColor,
                                  Operation<Void> original, @Local(argsOnly = true) ItemStack stack) {
        ItemDisplayContext context = ((FiguraItemStackRenderStateExtension) instance).figura$getDisplayContext();
        if (stack.getItem() instanceof BlockItem bl && bl.getBlock() instanceof AbstractSkullBlock) {
            SkullBlockRendererAccessor.setItem(stack);
            SkullBlockRendererAccessor.setEntity(Minecraft.getInstance().player);
        }

        Avatar av = this.avatar;
        ItemTransform transform = ((FiguraItemStackRenderStateExtension) instance).figura$getItemTransform();
        if (av == null || !av.hasItemRenderEvent() || !av.itemRenderEvent(
                ItemStackAPI.verify(stack),
                context.name(),
                FiguraVec3.fromVec3f(transform.translation()),
                FiguraVec3.of(transform.rotation().z(), transform.rotation().y(), transform.rotation().x()),
                FiguraVec3.fromVec3f(transform.scale()),
                context.leftHand(),
                matrices,
                collector,
                light,
                overlay
        )) {
            original.call(instance, matrices, collector, light, overlay, outlineColor);
        }
    }
}
