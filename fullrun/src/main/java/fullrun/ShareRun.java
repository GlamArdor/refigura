package fullrun;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.backend2.ServerPlugin;
import org.figuramc.figura.permissions.PermissionManager;
import org.figuramc.figura.permissions.Permissions;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * -Pshare=<name>: two of these clients on a Paper server with FiguraShareBridge and Simple Voice Chat, both offline
 * players (no official Figura backend), both wearing avatars/svc-test and speaking through a fake microphone.
 * Reports whether the other's avatar came through Figura Share, whether its pings arrive and which voice events ran.
 */
final class ShareRun {
	private static final String[] OWN = {"svc_loaded", "svc_api", "host_mic", "host_level", "legacy_mic", "svc_amplify", "ping_count"};
	private static final String[] OTHER = {"mic_heard", "mic_name", "mic_level", "ping_count", "ping_level", "host_mic"};

	static void run(Minecraft mc, List<String> lines) throws Exception {
		String me = System.getProperty("fullrun.share");
		Path avatars = Path.of(System.getProperty("fullrun.avatars"));
		lines.add("share mode as " + me);
		FiguraFullRun.on(mc, () -> {
			mc.options.pauseOnLostFocus = false;
			mc.options.framerateLimit().set(120);
			mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
		});
		Thread.sleep(3000);
		// a client that joins before its chunks are there may fall out of the world: respawn, creative, flying,
		// and both onto fixed spots three blocks apart (both are operators on the test server)
		boolean first = me.compareTo("Bob_Share") < 0;
		for (int i = 0; i < 3; i++) {
			FiguraFullRun.on(mc, () -> {
				if (!mc.player.isAlive())
					mc.player.respawn();
			});
			Thread.sleep(2000);
			FiguraFullRun.on(mc, () -> {
				mc.player.connection.sendCommand("gamemode creative");
				mc.player.connection.sendCommand(first ? "tp @s 0.5 -60 0.5 -90 10" : "tp @s 3.5 -60 0.5 90 10");
				mc.player.connection.sendCommand("time set noon");
			});
			Thread.sleep(2000);
			FiguraFullRun.on(mc, () -> {
				mc.player.getAbilities().flying = true;
				mc.player.onUpdateAbilities();
			});
		}
		FiguraFullRun.on(mc, () -> AvatarManager.loadLocalAvatar(avatars.resolve("svc-test")));
		long start = System.currentTimeMillis();
		Avatar mine = null;
		while (System.currentTimeMillis() - start < 60_000 && ((mine = AvatarManager.getLoadedAvatar(mc.player.getUUID())) == null || !mine.loaded))
			Thread.sleep(500);
		lines.add("own avatar: " + (mine == null ? "none" : mine.name + " loaded=" + mine.loaded + " error=" + mine.scriptError));
		FiguraFullRun.write();

		// the other client
		Player other = null;
		start = System.currentTimeMillis();
		for (int wait = 0; System.currentTimeMillis() - start < 300_000 && (other = otherPlayer(mc)) == null; wait++) {
			Thread.sleep(1000);
			if (wait % 15 == 0) {
				String[] seen = new String[1];
				FiguraFullRun.on(mc, () -> {
					StringBuilder sb = new StringBuilder();
					sb.append(String.format(Locale.ROOT, "me at %.1f %.1f %.1f, players %d, entities %d, tab list %d:",
							mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.level.players().size(), mc.level.getEntityCount(), mc.getConnection().getOnlinePlayers().size()));
					for (var e : mc.level.entitiesForRendering())
						sb.append(' ').append(e.getType().toShortString()).append(e == mc.player ? "(me)" : "");
					seen[0] = sb.toString();
				});
				Thread.sleep(200);
				lines.add("  waiting: " + seen[0]);
				FiguraFullRun.write();
			}
		}
		if (other == null) {
			lines.add("the other client never came");
			return;
		}
		Player peer = other;
		lines.add("other player: " + peer.getName().getString() + " " + peer.getUUID() + " after " + (System.currentTimeMillis() - start) + " ms");
		FiguraFullRun.on(mc, () -> PermissionManager.setDefaultFor(peer.getUUID(), Permissions.Category.MAX));
		lines.add("plugin mode: " + ServerPlugin.active() + ", plugin " + ServerPlugin.version() + ", bridges " + ServerPlugin.bridges()
				+ ", can upload " + ServerPlugin.canUpload() + " | " + ServerPlugin.describe());

		// trying on stays local: nothing of the other's should come before they press Upload
		Thread.sleep(10_000);
		Avatar early = AvatarManager.getLoadedAvatar(peer.getUUID());
		lines.add("other's avatar before any upload: " + (early == null ? "none (ok)" : early.name));
		// the Upload button of the wardrobe
		boolean[] uploaded = {false, false};
		FiguraFullRun.on(mc, () -> {
			Avatar own = AvatarManager.getLoadedAvatar(mc.player.getUUID());
			byte[] bytes = com.glamardor.figurashare.channel.AvatarBridge.toBytes(own.nbt);
			ServerPlugin.channel.upload(bytes, ok -> {
				uploaded[0] = true;
				uploaded[1] = ok;
				if (ok)
					AvatarManager.localUploaded = true;
			});
		});
		start = System.currentTimeMillis();
		while (!uploaded[0] && System.currentTimeMillis() - start < 60_000)
			Thread.sleep(250);
		lines.add("upload: " + (uploaded[0] ? (uploaded[1] ? "ok" : "failed") : "no answer") + " after " + (System.currentTimeMillis() - start) + " ms");
		FiguraFullRun.write();
		Avatar theirs = null;
		start = System.currentTimeMillis();
		while (System.currentTimeMillis() - start < 120_000 && ((theirs = AvatarManager.getLoadedAvatar(peer.getUUID())) == null || !theirs.loaded))
			Thread.sleep(500);
		lines.add("other's avatar: " + (theirs == null ? "none" : theirs.name + " loaded=" + theirs.loaded + " error=" + theirs.scriptError)
				+ " after " + (System.currentTimeMillis() - start) + " ms");
		FiguraFullRun.write();

		for (int round = 0; round < 8; round++) {
			Thread.sleep(5000);
			Avatar own = AvatarManager.getLoadedAvatar(mc.player.getUUID());
			Avatar their = AvatarManager.getLoadedAvatar(peer.getUUID());
			lines.add(String.format(Locale.ROOT, "t+%2ds own: %s | other's: %s", (round + 1) * 5, stored(own, OWN), stored(their, OTHER)));
			FiguraFullRun.write();
		}
		// a bridge must not overwrite a file its owner uploaded: try it on the other's
		if (first) {
			byte[] own = com.glamardor.figurashare.channel.AvatarBridge.ownAvatar();
			String peerName = peer.getName().getString();
			try {
				com.glamardor.figurashare.FiguraShareClient.service().server().putFor(peerName, own);
				lines.add("overwrite of " + peerName + "'s own file: ACCEPTED (wrong)");
			} catch (Exception e) {
				lines.add("overwrite of " + peerName + "'s own file: refused (" + e.getMessage() + ")");
			}
			FiguraFullRun.write();
		}

		// the own avatar comes back from the channel, the way a licensed player gets theirs from the backend
		Avatar before = AvatarManager.getLoadedAvatar(mc.player.getUUID());
		FiguraFullRun.on(mc, () -> {
			AvatarManager.clearAvatars(mc.player.getUUID());
			AvatarManager.localUploaded = true;
			AvatarManager.getAvatarForPlayer(mc.player.getUUID());
		});
		Avatar back = null;
		start = System.currentTimeMillis();
		while (System.currentTimeMillis() - start < 60_000 && ((back = AvatarManager.getLoadedAvatar(mc.player.getUUID())) == null || back == before || !back.loaded))
			Thread.sleep(500);
		lines.add("own avatar from the channel: " + (back == null ? "none" : back == before ? "still the old object (not cleared?)" : back.name + " loaded=" + back.loaded)
				+ " after " + (System.currentTimeMillis() - start) + " ms");
		lines.add("status:\n" + com.glamardor.figurashare.FiguraShareClient.service().debugReport());
		FiguraFullRun.write();

		FiguraFullRun.on(mc, () -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		Thread.sleep(1000);
		FiguraFullRun.shot(mc, "share-" + me + ".png");
		// both clients stay a little longer, so the one finishing first does not cut the other's last rounds
		Thread.sleep(15000);
	}

	private static Player otherPlayer(Minecraft mc) throws InterruptedException {
		Player[] found = new Player[1];
		FiguraFullRun.on(mc, () -> {
			if (mc.level != null)
				for (Player p : mc.level.players())
					if (p != mc.player)
						found[0] = p;
		});
		Thread.sleep(100);
		return found[0];
	}

	// avatar:store values, by reflection (LuaJ is not on this project's compile path)
	private static String stored(Avatar a, String[] keys) {
		if (a == null || a.luaRuntime == null)
			return "no avatar";
		StringBuilder sb = new StringBuilder();
		try {
			Object meta = a.luaRuntime.getClass().getField("avatar_meta").get(a.luaRuntime);
			Object table = meta.getClass().getField("storedStuff").get(meta);
			for (String key : keys) {
				Object value = table.getClass().getMethod("get", String.class).invoke(table, key);
				sb.append(key).append('=').append(value).append(' ');
			}
		} catch (ReflectiveOperationException e) {
			return "store unreadable: " + e;
		}
		return sb.toString().trim();
	}
}
