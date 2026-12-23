package org.figuramc.figura.test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.zigythebird.playeranim.animation.PlayerAnimationController;
import com.zigythebird.playeranim.api.PlayerAnimationAccess;
import com.zigythebird.playeranimcore.animation.Animation;
import com.zigythebird.playeranimcore.enums.PlayState;
import com.zigythebird.playeranimcore.loading.UniversalAnimLoader;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.nbt.CompoundTag;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.gui.screens.AvatarWizardScreen;
import org.figuramc.figura.model.FiguraModelPart;
import org.figuramc.figura.permissions.PermissionManager;
import org.figuramc.figura.permissions.Permissions;
import org.figuramc.figura.wizards.AvatarWizard;
import org.figuramc.figura.wizards.WizardEntry;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;

/**
 * -Pfiguratest.only=wizard: avatars made by the avatar wizard, with and without bendable limbs, worn by another
 * player who plays an emote bending the elbows, knees and waist.
 */
final class WizardTest {
	private static final UUID WEARER = UUID.nameUUIDFromBytes("figura-test-wizard".getBytes());
	private static final String EMOTE = """
			{"name":"bend","emote":{"beginTick":0,"endTick":10,"stopTick":20,"isLoop":true,"returnTick":0,"degrees":true,"moves":[
			{"tick":0,"easing":"LINEAR","leftArm":{"bend":1.5708}},{"tick":0,"easing":"LINEAR","rightArm":{"bend":1.5708}},
			{"tick":0,"easing":"LINEAR","leftLeg":{"bend":1.0472}},{"tick":0,"easing":"LINEAR","rightLeg":{"bend":1.0472}},
			{"tick":0,"easing":"LINEAR","torso":{"bend":0.5236}}]}}""";

	private WizardTest() {
	}

	static void run(ClientGameTestContext ctx, TestLog log) {
		ctx.runOnClient(mc -> {
			RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(WEARER, "Wearer"));
			player.setId(810400);
			player.snapTo(0.5, -60, 3.5, 180, 0);
			player.yBodyRot = player.yBodyRotO = player.yHeadRot = player.yHeadRotO = 180;
			mc.level.addEntity(player);
			PermissionManager.setDefaultFor(WEARER, Permissions.Category.MAX);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
		});
		make(ctx, log, "plain", false, false);
		make(ctx, log, "bendable", true, false);
		make(ctx, log, "bendable slim", true, true);

		// the toggle on the screen
		ctx.runOnClient(mc -> {
			AvatarWizardScreen screen = new AvatarWizardScreen(new org.figuramc.figura.gui.screens.WardrobeScreen(null));
			try {
				var field = AvatarWizardScreen.class.getDeclaredField("wizard");
				field.setAccessible(true);
				fill((AvatarWizard) field.get(screen), "screen", true, false);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
			mc.gui.setScreen(screen);
		});
		ctx.waitTicks(10);
		ctx.takeScreenshot("wizard-screen");
		ctx.runOnClient(mc -> mc.gui.setScreen(null));
	}

	private static void fill(AvatarWizard wizard, String name, boolean bendable, boolean slim) {
		wizard.changeEntry(WizardEntry.NAME, name);
		for (WizardEntry e : new WizardEntry[]{WizardEntry.DUMMY_MODEL, WizardEntry.PLAYER_MODEL, WizardEntry.ITEMS_PIVOT, WizardEntry.ARMOR_PIVOTS,
				WizardEntry.PARROTS_PIVOT, WizardEntry.DUMMY_SCRIPT, WizardEntry.HIDE_PLAYER})
			wizard.changeEntry(e, true);
		wizard.changeEntry(WizardEntry.BLEND_MODEL, bendable);
		wizard.changeEntry(WizardEntry.SLIM, slim);
	}

	private static void make(ClientGameTestContext ctx, TestLog log, String name, boolean bendable, boolean slim) {
		String shot = "wizard-" + name.replace(' ', '-');
		Path dir = ctx.computeOnClient(mc -> {
			AvatarWizard wizard = new AvatarWizard();
			fill(wizard, "wizard " + name, bendable, slim);
			try {
				return wizard.write();
			} catch (java.io.IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		});
		Path model = dir.resolve(bendable ? "model_blend.bbmodel" : "model.bbmodel");
		JsonObject json;
		try {
			json = JsonParser.parseString(Files.readString(model)).getAsJsonObject();
		} catch (Exception e) {
			log.fail(name + ": " + e);
			return;
		}
		int cubes = json.getAsJsonArray("elements").size();
		log.check(name + ": " + cubes + " cubes", cubes == (bendable ? 22 : 12));
		log.check(name + ": library only with bendable limbs", Files.exists(dir.resolve("extrabone_lib.lua")) == bendable);

		ctx.runOnClient(mc -> AvatarManager.loadLocalAvatar(dir));
		ctx.waitFor(mc -> {
			Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
			return a != null && a.loaded && a.nbt != null && a.nbt.toString().contains("wizard " + name);
		}, 600);
		CompoundTag nbt = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(mc.player.getUUID()).nbt);
		ctx.runOnClient(mc -> {
			AvatarManager.setAvatarNoFetch(WEARER, nbt);
			mc.player.snapTo(2.6, -60, 1.6, 48, 12);
		});
		ctx.waitTicks(40);
		ctx.takeScreenshot(shot + "-still");
		// without PlayerAnimationLib (not out for this version) the limbs stay straight and nothing may fail
		boolean emotes = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("player_animation_library");
		if (emotes)
			ctx.runOnClient(mc -> Emote.play((net.minecraft.world.entity.Avatar) mc.level.getPlayerByUUID(WEARER)));
		ctx.waitTicks(20);
		ctx.takeScreenshot(shot + "-front");
		ctx.runOnClient(mc -> mc.player.snapTo(2.9, -60, 4.6, 115, 15));
		ctx.waitTicks(10);
		ctx.takeScreenshot(shot + "-back");
		String state = ctx.computeOnClient(mc -> {
			Avatar a = AvatarManager.getLoadedAvatar(WEARER);
			if (a == null || !a.loaded || a.renderer == null)
				return "not loaded";
			if (a.scriptError)
				return "error " + (a.errorText == null ? "?" : a.errorText.getString());
			StringBuilder sb = new StringBuilder("bends");
			bends(a.renderer.root, sb);
			return sb.toString();
		});
		log.info("  " + name + ": " + state);
		boolean allBent = true;
		for (String part : new String[]{"LArmLower", "RArmLower", "LLegLower", "RLegLower", "chest"})
			allBent &= state.contains(" " + part + "=") && !state.contains(" " + part + "=0.0");
		log.check(name + ": " + (bendable && emotes ? "limbs bend with the emote" : "runs without error"), bendable && emotes ? allBent : state.startsWith("bends"));
		if (emotes)
			ctx.runOnClient(mc -> Emote.stop((net.minecraft.world.entity.Avatar) mc.level.getPlayerByUUID(WEARER)));
	}

	private static void bends(FiguraModelPart part, StringBuilder sb) {
		if (!part.children.isEmpty() && (part.name.endsWith("Lower") || part.name.equals("chest") || part.name.equals("Neck") || part.name.endsWith("Shoulder")))
			sb.append(' ').append(part.name).append('=').append(String.format(Locale.ROOT, "%.1f", part.customization.getRot().x));
		for (FiguraModelPart child : part.children)
			bends(child, sb);
	}

	/** Loaded only with PlayerAnimationLib. */
	private static final class Emote {
		private static PlayerAnimationController controller;

		static void play(net.minecraft.world.entity.Avatar player) {
			Animation emote = UniversalAnimLoader.loadAnimations(JsonParser.parseString(EMOTE).getAsJsonObject()).values().iterator().next();
			controller = new PlayerAnimationController(player, (a, b, d) -> PlayState.STOP);
			PlayerAnimationAccess.getPlayerAnimManager(player).addAnimLayer(1000, controller);
			controller.triggerAnimation(emote);
		}

		static void stop(net.minecraft.world.entity.Avatar player) {
			PlayerAnimationAccess.getPlayerAnimManager(player).removeLayer(controller);
		}
	}
}
