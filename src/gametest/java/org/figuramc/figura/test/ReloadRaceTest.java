package org.figuramc.figura.test;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.nbt.CompoundTag;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.permissions.PermissionManager;
import org.figuramc.figura.permissions.Permissions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * -Pfiguratest.only=reload [-Pfiguratest.reload=<avatar folder>]: another player's avatar set twice in a row, the
 * second time while the first is still being built (Figura Share does this when it finds the avatar "lost" right
 * after showing it). The thrown away build must not break the one that stays; on default permissions a small
 * script has to load every time.
 */
final class ReloadRaceTest {
	private static final UUID WEARER = UUID.nameUUIDFromBytes("figura-test-reload".getBytes());

	private ReloadRaceTest() {
	}

	static void run(ClientGameTestContext ctx, TestLog log) {
		Path dir = Path.of(System.getProperty("figuratest.reload", "C:/claude/FiguraFork/fullrun/avatars/svc-test"));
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
		ctx.runOnClient(mc -> AvatarManager.clearAvatars(mc.player.getUUID()));
		ctx.runOnClient(mc -> {
			RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(WEARER, "Wearer"));
			player.setId(810100);
			player.snapTo(0.5, -60, 3.5, 180, 0);
			mc.level.addEntity(player);
			PermissionManager.setDefaultFor(WEARER, Permissions.Category.DEFAULT);
		});

		int[] gaps = {0, 0, 1, 1, 2, 3, 5, 8, 20, 60};
		int rounds = 0, broken = 0;
		for (int repeat = 0; repeat < 3; repeat++) {
			for (int gap : gaps) {
				rounds++;
				ctx.runOnClient(mc -> AvatarManager.setAvatarNoFetch(WEARER, nbt));
				if (gap > 0)
					ctx.waitTicks(gap);
				ctx.runOnClient(mc -> AvatarManager.setAvatarNoFetch(WEARER, nbt));
				try {
					ctx.waitFor(mc -> {
						Avatar a = AvatarManager.getLoadedAvatar(WEARER);
						return a != null && (a.loaded || a.scriptError);
					}, 600);
				} catch (Throwable e) {
					broken++;
					log.info("    gap " + gap + " ticks: never loaded");
					continue;
				}
				ctx.waitTicks(10);
				String error = ctx.computeOnClient(mc -> {
					Avatar a = AvatarManager.getLoadedAvatar(WEARER);
					if (a == null)
						return "gone";
					if (a.scriptError)
						return "script error: " + (a.errorText == null ? "?" : a.errorText.getString()) + ", init used " + a.init.pre + " of " + a.init.max
								+ ", missing permissions " + a.noPermissions;
					return null;
				});
				if (error != null) {
					broken++;
					log.info("    gap " + gap + " ticks: " + error);
				}
			}
		}
		log.check("avatar set twice while building: loads every time (" + (rounds - broken) + " of " + rounds + ")", broken == 0);

		// another player's voice, 4 s of 20 ms frames, while that player stands behind the camera (not drawn, so the
		// render budget is never refilled): the avatar must hear every frame and keep its script
		ctx.runOnClient(mc -> {
			mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
			mc.player.snapTo(0.5, -60, 0.5, 0, 0); // looking south (+z); the wearer stands behind, to the north
			mc.player.setYRot(0);
			var wearer = mc.level.getPlayerByUUID(WEARER);
			wearer.snapTo(0.5, -60, -3.5, 0, 0);
		});
		ctx.waitTicks(40);
		short[] pcm = new short[960];
		for (int i = 0; i < pcm.length; i++)
			pcm[i] = (short) (8000 * Math.sin(i * 2 * Math.PI * 220 / 48000));
		for (int frame = 0; frame < 200; frame++) {
			ctx.runOnClient(mc -> org.figuramc.figura.compat.svc.VoiceEvents.otherSpoke(WEARER, pcm));
			if (frame % 3 == 2)
				ctx.waitTick();
		}
		ctx.waitTicks(5);
		String heard = ctx.computeOnClient(mc -> {
			Avatar a = AvatarManager.getLoadedAvatar(WEARER);
			if (a == null)
				return "gone";
			if (a.scriptError || a.luaRuntime == null)
				return "script error: " + (a.errorText == null ? "?" : a.errorText.getString());
			return String.valueOf(a.luaRuntime.avatar_meta.storedStuff.get("mic_heard"));
		});
		log.check("200 voice frames of a player behind the camera, default permissions: heard " + heard, "200".equals(heard));
	}
}
