package org.figuramc.figura.test;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.nbt.CompoundTag;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.permissions.PermissionManager;
import org.figuramc.figura.permissions.Permissions;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * -Pfiguratest.only=blink -Pfiguratest.blink=<avatar folder>: that avatar on another player, close up, many
 * screenshots in a row; a part that vanishes or jumps for a frame shows as a shot far off its neighbours.
 */
final class BlinkTest {
	private static final UUID WEARER = UUID.nameUUIDFromBytes("figura-test-blink".getBytes());

	private BlinkTest() {
	}

	static void run(ClientGameTestContext ctx, TestLog log) {
		Path dir = Path.of(System.getProperty("figuratest.blink"));
		ctx.runOnClient(mc -> AvatarManager.loadLocalAvatar(dir));
		ctx.waitFor(mc -> {
			Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
			return a != null && a.loaded && a.nbt != null;
		}, 600);
		CompoundTag nbt = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(mc.player.getUUID()).nbt);
		ctx.runOnClient(mc -> {
			AvatarManager.clearAvatars(mc.player.getUUID());
			RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(WEARER, "Wearer"));
			player.setId(810400);
			player.snapTo(0.5, -60, 2.5, 180, 0);
			player.yBodyRot = player.yBodyRotO = player.yHeadRot = player.yHeadRotO = 180;
			mc.level.addEntity(player);
			PermissionManager.setDefaultFor(WEARER, Permissions.Category.valueOf(System.getProperty("figuratest.blinktrust", "MAX")));
			AvatarManager.setAvatarNoFetch(WEARER, nbt);
			mc.player.snapTo(0.5, -60.3, 0.5, 0, 0);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
		});
		ctx.waitTicks(80);
		Path shots = Path.of("screenshots");
		List<Path> files = new ArrayList<>();
		for (int i = 0; i < 120; i++) {
			int frame = i;
			ctx.runOnClient(mc -> {
				// the head turns a little, like a player looking around
				var p = mc.level.getPlayerByUUID(WEARER);
				float yaw = 180 + (float) Math.sin(frame * 0.15) * 30;
				p.yHeadRotO = p.yHeadRot;
				p.yHeadRot = yaw;
				p.setXRot((float) Math.sin(frame * 0.1) * 15);
				// every 2 s the resync pings the avatar sends to everyone (Script.lua fillResyncQueue)
				if (frame % 40 == 20) {
					Avatar a = AvatarManager.getLoadedAvatar(WEARER);
					ping(a, "setSwordVisible", org.figuramc.luaj.vm2.LuaValue.TRUE);
					ping(a, "setOutfit", org.figuramc.luaj.vm2.LuaValue.valueOf("dress"));
					ping(a, "hat", org.figuramc.luaj.vm2.LuaValue.FALSE);
					ping(a, "showHat", org.figuramc.luaj.vm2.LuaValue.FALSE);
					for (String emotion : new String[]{"angry", "fear", "smile", "sad"})
						ping(a, emotion, org.figuramc.luaj.vm2.LuaValue.FALSE);
				}
			});
			files.add(ctx.takeScreenshot("blink-" + i));
			ctx.waitTicks(1);
		}
		// turning round onto an avatar farther than the always-shown radius: the "behind the camera" rule hid it
		// until the next tick, the first frames showed the vanilla skin
		ctx.runOnClient(mc -> mc.level.getPlayerByUUID(WEARER).snapTo(0.5, -60, 12.5, 180, 0));
		ctx.waitTicks(20);
		int turnJumps = 0, oldJumps = 0;
		for (int round = 0; round < 10; round++) {
			boolean reveal = round % 2 == 0;
			ctx.runOnClient(mc -> org.figuramc.figura.avatar.CrowdControl.revealOnTurn = reveal);
			ctx.runOnClient(mc -> mc.player.setYRot(180));
			ctx.waitTicks(20);
			boolean hiddenBehind = ctx.computeOnClient(mc -> org.figuramc.figura.avatar.CrowdControl.isHidden(AvatarManager.getLoadedAvatar(WEARER)));
			long before = org.figuramc.figura.avatar.CrowdControl.behindDraws;
			// the mouse turns the player between ticks: from another thread, 20 ms into a tick, run before a frame
			Thread turner = new Thread(() -> {
				try {
					Thread.sleep(20);
				} catch (InterruptedException ignored) {
				}
				net.minecraft.client.Minecraft.getInstance().execute(() -> net.minecraft.client.Minecraft.getInstance().player.setYRot(0));
			});
			ctx.runOnClient(mc -> turner.start());
			ctx.waitTicks(3);
			boolean hiddenAfter = org.figuramc.figura.avatar.CrowdControl.behindDraws != before; // drawn as vanilla skin while in view
			log.info("    " + (reveal ? "with" : "without") + " the per-frame reveal: turned away hidden " + hiddenBehind + ", drawn as vanilla skin after turning back " + hiddenAfter);
			if (hiddenAfter && reveal)
				turnJumps++;
			if (hiddenAfter && !reveal)
				oldJumps++;
		}
		ctx.runOnClient(mc -> org.figuramc.figura.avatar.CrowdControl.revealOnTurn = true);
		log.check("turning onto an avatar shows it in the first frame (" + turnJumps + " of 5 hidden; without the reveal " + oldJumps + " of 5)", turnJumps == 0);
		try {
			List<BufferedImage> images = new ArrayList<>();
			for (Path f : files)
				images.add(ImageIO.read(f.toFile()));
			StringBuilder series = new StringBuilder();
			int jumps = 0;
			for (int i = 1; i < images.size(); i++) {
				int d = diff(images.get(i - 1), images.get(i));
				series.append(d).append(' ');
				// a part gone for one frame: far off the previous shot and the next one back near it
				if (i + 1 < images.size() && d > 1500 && diff(images.get(i - 1), images.get(i + 1)) < d / 4) {
					jumps++;
					log.info("    shot " + i + " stands out: " + d + " pixels off its neighbours");
				}
			}
			log.info("    pixels changed shot to shot: " + series);
			log.check("no part blinks on another player (" + jumps + " single-frame jumps)", jumps == 0);
		} catch (Exception e) {
			log.fail("shots unreadable: " + e);
		}
	}

	private static void ping(Avatar a, String name, org.figuramc.luaj.vm2.LuaValue arg) {
		if (a == null)
			return;
		int id = (name.hashCode() + 1) * 31;
		a.runPing(id, new org.figuramc.figura.lua.api.ping.PingArg(org.figuramc.luaj.vm2.LuaValue.varargsOf(new org.figuramc.luaj.vm2.LuaValue[]{arg})).toByteArray());
	}

	/** Only around the head of the wearer (the middle top of the screen): the own hand swings after turning. */
	private static int headDiff(BufferedImage a, BufferedImage b) {
		int n = 0, w = a.getWidth(), h = a.getHeight();
		for (int y = (int) (h * 0.30); y < h * 0.65; y++)
			for (int x = (int) (w * 0.38); x < w * 0.62; x++) {
				int p = a.getRGB(x, y), q = b.getRGB(x, y);
				if (Math.abs((p >> 16 & 255) - (q >> 16 & 255)) + Math.abs((p >> 8 & 255) - (q >> 8 & 255)) + Math.abs((p & 255) - (q & 255)) > 60)
					n++;
			}
		return n;
	}

	private static int diff(BufferedImage a, BufferedImage b) {
		int n = 0;
		for (int y = 0; y < a.getHeight(); y += 2)
			for (int x = 0; x < a.getWidth(); x += 2) {
				int p = a.getRGB(x, y), q = b.getRGB(x, y);
				int dr = Math.abs((p >> 16 & 255) - (q >> 16 & 255)), dg = Math.abs((p >> 8 & 255) - (q >> 8 & 255)), db = Math.abs((p & 255) - (q & 255));
				if (dr + dg + db > 60)
					n++;
			}
		return n;
	}
}
