package org.figuramc.figura.test;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.nbt.CompoundTag;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.avatar.CrowdControl;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * -Pfiguratest.only=mine: every avatar folder under figuratest.mine (an avatars folder, searched for avatar.json)
 * built through the local loader, then worn by another player in front of the camera, once with everything this
 * fork adds (workers, compiled Lua, the fast bridge, render shortcuts, pools) and once with all of it off, which
 * is the code path of the original Figura. A script error in only one of the two is a break caused by the fork;
 * with figuratest.mineshots the avatar is also photographed front and back in both, and the pictures compared.
 */
final class MineTest {
	private MineTest() {
	}

	private static final UUID WEARER = UUID.nameUUIDFromBytes("figura-test-mine".getBytes());

	/**
	 * -Pfiguratest.minethin: the avatar drawn in full, with every other frame of its scripts skipped (as far away
	 * or thinned), and skipped without the POST_RENDER journal. Four frames in a row each; a part that blinks
	 * between frames shows as many more pixels differing from frame to frame than in full.
	 */
	private static void thinLook(ClientGameTestContext ctx, TestLog log, String name, CompoundTag nbt) {
		String[] labels = {"full", "thin", "thin-nojournal"};
		int[] change = new int[3];
		for (int m = 0; m < 3; m++) {
			int mode = m;
			ctx.runOnClient(mc -> {
				CrowdControl.forcedThin = mode == 0 ? java.util.Set.of() : java.util.Set.of(WEARER);
				org.figuramc.figura.avatar.PostRenderJournal.enabled = mode != 2;
			});
			ctx.runOnClient(mc -> AvatarManager.setAvatarNoFetch(WEARER, nbt));
			if (waitBuilt(ctx, WEARER) == null) {
				log.info("thin " + name + ": did not load");
				return;
			}
			ctx.waitTicks(40);
			java.nio.file.Path[] p = new java.nio.file.Path[4];
			for (int k = 0; k < 4; k++) {
				p[k] = ctx.takeScreenshot("thin-" + safe(name) + "-" + labels[m] + "-" + k);
				ctx.waitTicks(1);
			}
			try {
				for (int k = 1; k < 4; k++)
					change[m] = Math.max(change[m], differingPixels(p[k - 1], p[k]));
			} catch (Exception e) {
				log.info("thin " + name + ": pictures not compared: " + e);
				return;
			}
			ctx.runOnClient(mc -> AvatarManager.clearAvatars(WEARER));
		}
		ctx.runOnClient(mc -> {
			CrowdControl.forcedThin = java.util.Set.of();
			org.figuramc.figura.avatar.PostRenderJournal.enabled = true;
		});
		boolean blinks = change[1] > change[0] * 2 + 800;
		log.info(String.format(java.util.Locale.ROOT, "thin %s: frame to frame pixels full %d, thin %d, thin without journal %d%s",
				name, change[0], change[1], change[2], blinks ? "  BLINKS" : ""));
		if (blinks)
			log.fail(name + ": blinks with its scripts on every other frame");
	}

	static void run(ClientGameTestContext ctx, TestLog log) {
		Path root = Path.of(System.getProperty("figuratest.mine"));
		boolean shots = System.getProperty("figuratest.mineshots") != null;
		List<Path> dirs;
		try (Stream<Path> walk = Files.walk(root)) {
			dirs = walk.filter(p -> p.getFileName().toString().equals("avatar.json")).map(Path::getParent).sorted().toList();
		} catch (Exception e) {
			log.fail("avatar folders not readable: " + e);
			return;
		}
		log.info(dirs.size() + " avatar folders under " + root);
		// -Pfiguratest.mineverify: Java library functions compared call by call with the libraries' Lua (lua.natives)
		boolean verify = System.getProperty("figuratest.mineverify") != null;
		org.figuramc.figura.lua.natives.NativeLibraries.verify = verify;
		org.figuramc.figura.lua.FiguraLuaRuntime.testRandomSeed = verify ? 1L : null;
		org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.staticVerify = verify;

		// no chat in the pictures: chat lines of the previous avatar's script would count as a difference
		ctx.runOnClient(mc -> mc.options.chatVisibility().set(net.minecraft.world.entity.player.ChatVisiblity.HIDDEN));
		ctx.runOnClient(mc -> {
			RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(WEARER, "Wearer"));
			player.setId(810000);
			player.snapTo(0.5, -60, 3.5, 180, 0);
			player.yBodyRot = player.yBodyRotO = 180;
			player.yHeadRot = player.yHeadRotO = 180;
			mc.level.addEntity(player);
			// -Pfiguratest.minetrust=DEFAULT: the trust players leave others on, where the instruction limits bite
			org.figuramc.figura.permissions.PermissionManager.setDefaultFor(WEARER, org.figuramc.figura.permissions.Permissions.Category.valueOf(System.getProperty("figuratest.minetrust", "MAX")));
		});

		int same = 0, onlyFork = 0, onlyPlain = 0, both = 0, notBuilt = 0, looksDifferent = 0;
		for (Path dir : dirs) {
			String name = root.relativize(dir).toString().replace('\\', '/');
			// build it the way the player's own avatar is built, then take its nbt
			ctx.runOnClient(mc -> AvatarManager.loadLocalAvatar(dir));
			CompoundTag nbt = waitBuilt(ctx, null);
			ctx.runOnClient(mc -> AvatarManager.clearAvatars(mc.player.getUUID()));
			if (nbt == null) {
				notBuilt++;
				log.fail(name + ": not built from its folder");
				continue;
			}

			if (System.getProperty("figuratest.minethin") != null) {
				thinLook(ctx, log, name, nbt);
				continue;
			}

			String[] errors = new String[2], costs = new String[2];
			java.nio.file.Path[][] pics = new java.nio.file.Path[2][];
			// -Pfiguratest.minesoak=<ticks>: the fork's paths only, worn that long (scripts that get heavy later)
			int soak = Integer.getInteger("figuratest.minesoak", 0);
			for (int m = 0; m < (soak > 0 ? 1 : 2); m++) {
				boolean fork = m == 0;
				setFork(ctx, fork);
				ctx.runOnClient(mc -> AvatarManager.setAvatarNoFetch(WEARER, nbt));
				if (waitBuilt(ctx, WEARER) == null) {
					errors[m] = "did not load";
					continue;
				}
				ctx.waitTicks(40); // init and a couple of seconds of ticks and renders
				for (int t = 0; t < soak; t += 20) {
					turn(ctx, 180 + (t / 20 % 4) * 30);
					ctx.waitTicks(20);
				}
				Avatar a = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(WEARER));
				errors[m] = a == null ? "gone" : a.scriptError ? (a.errorText == null ? "script error" : a.errorText.getString()) : null;
				if (a != null)
					costs[m] = "init " + a.init.pre + "/" + a.init.max + " tick " + a.tick.pre + "/" + a.tick.max + " render " + a.render.pre + "/" + a.render.max;
				if (shots && errors[m] == null) {
					String tag = safe(name) + (fork ? "-fork" : "-plain");
					// -Pfiguratest.mineseries: a picture every 12 ticks over a whole period of the vanilla arm sway
					if (System.getProperty("figuratest.mineseries") != null)
						for (int s = 0; s < 6; s++) {
							ctx.takeScreenshot("series-" + tag + "-" + s);
							ctx.waitTicks(12);
						}
					pics[m] = new java.nio.file.Path[4];
					pics[m][0] = ctx.takeScreenshot("mine-" + tag + "-front");
					ctx.waitTicks(2);
					pics[m][1] = ctx.takeScreenshot("mine-" + tag + "-front2");
					// physics parts swing after the turn: let them settle
					turn(ctx, 0);
					ctx.waitTicks(60);
					pics[m][2] = ctx.takeScreenshot("mine-" + tag + "-back");
					ctx.waitTicks(2);
					pics[m][3] = ctx.takeScreenshot("mine-" + tag + "-back2");
					turn(ctx, 180);
					ctx.waitTicks(60);
				}
			}
			setFork(ctx, true);
			ctx.runOnClient(mc -> AvatarManager.clearAvatars(WEARER));

			String picture = "";
			if (pics[0] != null && pics[1] != null) {
				try {
					int noise = differingPixels(pics[0][0], pics[0][1]), backNoise = differingPixels(pics[0][2], pics[0][3]);
					int front = differingPixels(pics[0][0], pics[1][0]);
					int back = differingPixels(pics[0][2], pics[1][2]);
					boolean differs = front > noise * 2 + 800 || back > backNoise * 2 + 800;
					if (differs)
						looksDifferent++;
					picture = String.format(", pixels differ front %d back %d (animation noise %d / %d)%s", front, back, noise, backNoise, differs ? " LOOKS DIFFERENT" : "");
				} catch (Exception e) {
					picture = ", pictures not compared: " + e;
				}
			}
			if (errors[0] == null && errors[1] == null) {
				same++;
				log.info("ok   " + name + picture + " | fork " + costs[0] + " | plain " + costs[1]);
			} else if (errors[0] != null && errors[1] != null) {
				both++;
				log.info("both " + name + ": fork: " + errors[0] + " | plain: " + errors[1]);
			} else if (errors[0] != null) {
				onlyFork++;
				log.fail(name + ": error only with the fork's paths: " + errors[0] + " | fork " + costs[0] + " | plain " + costs[1]);
			} else {
				onlyPlain++;
				log.info("plain-only " + name + ": error only on the original path: " + errors[1]);
			}
		}
		if (verify) {
			org.figuramc.figura.lua.natives.NativeLibraries.verify = false;
			org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.staticVerify = false;
			long hits = org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.STATIC_HITS.sum(), bad = org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.STATIC_MISMATCHES.sum();
			log.check("static parts: " + hits + " copied batches worked out again, " + bad + " differ", bad == 0 && hits > 0);
			log.check("verify: " + org.figuramc.figura.lua.natives.NativeLibraries.verified + " library calls compared with their Lua, "
					+ org.figuramc.figura.lua.natives.NativeLibraries.mismatches + " differ", org.figuramc.figura.lua.natives.NativeLibraries.mismatches == 0);
		}
		log.check(String.format("%d avatars: %d run in both, %d fail in both (the avatar itself), %d only with the fork, %d only on the original path, %d not built%s",
				dirs.size(), same, both, onlyFork, onlyPlain, notBuilt, shots ? ", " + looksDifferent + " look different" : ""), onlyFork == 0);
	}

	/** Everything the fork switches at runtime, all on or all off. */
	private static void setFork(ClientGameTestContext ctx, boolean on) {
		// -Pfiguratest.mineplain=compiled,bridge,...: only these are off on the original path (finding the one that breaks)
		String only = System.getProperty("figuratest.mineplain", "workers,shortcuts,bridge,strings,batches,pool,cape,compiled,natives,static");
		java.util.function.Predicate<String> sw = k -> on || !only.contains(k);
		ctx.runOnClient(mc -> {
			org.figuramc.figura.config.Configs.PARALLEL_AVATARS.value = sw.test("workers");
			org.figuramc.figura.model.rendering.RenderShortcuts.on = sw.test("shortcuts");
			org.figuramc.figura.lua.LuaTypeManager.fastBridge = sw.test("bridge");
			org.figuramc.figura.lua.LuaTypeManager.internJavaStrings = sw.test("strings");
			org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.pooledVertexBatches = sw.test("batches");
			org.figuramc.figura.model.PartCustomization.PartCustomizationStack.NO_POOL = !sw.test("pool");
			Avatar.capeOnWorker = sw.test("cape");
			org.figuramc.figura.lua.FiguraLuaRuntime.compileScripts = sw.test("compiled");
			org.figuramc.figura.lua.natives.NativeLibraries.enabled = sw.test("natives");
			org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.staticParts = sw.test("static");
		});
	}

	private static void turn(ClientGameTestContext ctx, float yaw) {
		ctx.runOnClient(mc -> {
			var e = mc.level.getEntity(810000);
			if (e instanceof RemotePlayer p) {
				p.snapTo(p.getX(), p.getY(), p.getZ(), yaw, 0);
				p.yBodyRot = p.yBodyRotO = yaw;
				p.yHeadRot = p.yHeadRotO = yaw;
			}
		});
	}

	/** The nbt of the avatar once loaded (null owner: the host), null if it is not there within 30 seconds. */
	private static CompoundTag waitBuilt(ClientGameTestContext ctx, UUID owner) {
		try {
			ctx.waitFor(mc -> {
				Avatar a = AvatarManager.getLoadedAvatar(owner == null ? mc.player.getUUID() : owner);
				return a != null && a.loaded && a.nbt != null;
			}, 600);
		} catch (Throwable e) {
			return null;
		}
		return ctx.computeOnClient(mc -> {
			Avatar a = AvatarManager.getLoadedAvatar(owner == null ? mc.player.getUUID() : owner);
			return a == null ? null : a.nbt;
		});
	}

	private static String safe(String name) {
		return name.replaceAll("[^\\p{L}\\p{N}._-]+", "_");
	}

	private static int differingPixels(java.nio.file.Path a, java.nio.file.Path b) throws java.io.IOException {
		java.awt.image.BufferedImage x = javax.imageio.ImageIO.read(a.toFile()), y = javax.imageio.ImageIO.read(b.toFile());
		int differ = 0;
		for (int j = 0; j < x.getHeight(); j++)
			for (int i = 0; i < x.getWidth(); i++) {
				int p1 = x.getRGB(i, j), p2 = y.getRGB(i, j), d = 0;
				for (int sh = 0; sh <= 16; sh += 8)
					d += Math.abs(((p1 >> sh) & 255) - ((p2 >> sh) & 255));
				if (d > 40)
					differ++;
			}
		return differ;
	}
}
