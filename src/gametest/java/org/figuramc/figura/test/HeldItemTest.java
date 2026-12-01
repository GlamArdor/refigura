package org.figuramc.figura.test;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.permissions.PermissionManager;
import org.figuramc.figura.permissions.Permissions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * -Pfiguratest.only=held -Pfiguratest.held=<avatar folder>: that avatar on another player and on the own one,
 * holding a few items in turn (ITEM_RENDER replaces some of them), a screenshot each; an avatar must not vanish
 * because of what it holds.
 */
final class HeldItemTest {
	private static final UUID WEARER = UUID.nameUUIDFromBytes("figura-test-held".getBytes());
	// "base|item_model|custom_model_data": custom weapons of a server are a vanilla item with another model
	private static final String[] ITEMS = {"minecraft:air", "minecraft:iron_sword", "minecraft:blade_pottery_sherd", "minecraft:stick", "minecraft:shield",
			"minecraft:blade_pottery_sherd|minecraft:diamond_sword|"};

	private HeldItemTest() {
	}

	static void run(ClientGameTestContext ctx, TestLog log) {
		Path dir = Path.of(System.getProperty("figuratest.held"));
		if (!Files.isDirectory(dir)) {
			log.fail("no avatar folder " + dir);
			return;
		}
		ctx.runOnClient(mc -> AvatarManager.loadLocalAvatar(dir));
		ctx.waitFor(mc -> {
			Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
			return a != null && a.loaded && a.nbt != null;
		}, 600);
		CompoundTag nbt = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(mc.player.getUUID()).nbt);
		ctx.runOnClient(mc -> {
			RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(WEARER, "Wearer"));
			player.setId(810200);
			player.snapTo(0.5, -60, 3.5, 180, 0);
			player.yBodyRot = player.yBodyRotO = player.yHeadRot = player.yHeadRotO = 180;
			mc.level.addEntity(player);
			PermissionManager.setDefaultFor(WEARER, Permissions.Category.MAX);
			AvatarManager.setAvatarNoFetch(WEARER, nbt);
			mc.player.snapTo(4.5, -60, 0.5, 45, 10); // aside, looking at the wearer
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		ctx.waitTicks(60);
		boolean vanished = false, extraItems = false;
		for (String id : ITEMS) {
			for (InteractionHand hand : InteractionHand.values()) {
				if (id.equals("minecraft:air") && hand == InteractionHand.OFF_HAND)
					continue;
				ctx.runOnClient(mc -> {
					String[] spec = (id + "||").split("\\|", -1);
					ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(spec[0])));
					if (!spec[1].isEmpty())
						stack.set(net.minecraft.core.component.DataComponents.ITEM_MODEL, Identifier.parse(spec[1]));
					if (!spec[2].isEmpty())
						stack.set(net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA,
								new net.minecraft.world.item.component.CustomModelData(java.util.List.of(Float.parseFloat(spec[2])), java.util.List.of(), java.util.List.of(), java.util.List.of()));
					for (var p : new net.minecraft.world.entity.player.Player[]{mc.player, mc.level.getPlayerByUUID(WEARER)}) {
						p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
						p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
						p.setItemInHand(hand, stack.copy());
					}
				});
				ctx.waitTicks(20);
				String state = ctx.computeOnClient(mc -> state(AvatarManager.getLoadedAvatar(mc.player.getUUID())) + " | other: " + state(AvatarManager.getLoadedAvatar(WEARER)));
				String name = id.replace("minecraft:", "").replace(":", "_").replace("/", "_").replaceAll("\\|+$", "").replace("|", "+") + "-" + hand.name().toLowerCase();
				log.info(String.format("    %-28s %s", name, state));
				if (hand == InteractionHand.MAIN_HAND && !id.equals("minecraft:air")) {
					// one item per visible right hand pivot: hidden ones (copies, outfit variants) gave extra items before 1.5.24
					int fixed = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(WEARER).lastRightItemPivots);
					ctx.runOnClient(mc -> org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.skipHiddenPivots = false);
					ctx.waitTicks(10);
					int before = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(WEARER).lastRightItemPivots);
					ctx.takeScreenshot("held-" + name + "-hidden-pivots");
					ctx.runOnClient(mc -> org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.skipHiddenPivots = true);
					ctx.waitTicks(10);
					log.info(String.format("      right hand items: %d (hidden pivots saved: %d)", fixed, before));
					if (fixed > 1)
						extraItems = true;
				}
				if (state.contains("error"))
					vanished = true;
				ctx.takeScreenshot("held-" + name);
				if (id.equals("minecraft:iron_sword") && hand == InteractionHand.MAIN_HAND) {
					ctx.runOnClient(mc -> org.figuramc.figura.avatar.AvatarJobs.itemsBeforeJob = false);
					ctx.waitTicks(10);
					ctx.takeScreenshot("held-" + name + "-job-not-deferred");
					ctx.runOnClient(mc -> org.figuramc.figura.avatar.AvatarJobs.itemsBeforeJob = true);
				}
			}
		}
		log.check("avatar keeps running whatever it holds", !vanished);
		log.check("one right hand item per visible pivot", !extraItems);
	}

	private static String state(Avatar a) {
		if (a == null)
			return "none";
		if (a.scriptError)
			return "error " + (a.errorText == null ? "?" : a.errorText.getString());
		return a.loaded ? "ok" : "loading";
	}
}
