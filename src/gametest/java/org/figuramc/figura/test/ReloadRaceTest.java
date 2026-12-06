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

		crowdJoin(ctx, log);
		crossInit(ctx, log);
		recovery(ctx, log);
	}

	/**
	 * Joining a server: many avatars arrive at once and are built on the loader threads before any of them has run
	 * its init. Every one has to load (players after 1.5.28: "Script overran resource limits!" on all avatars).
	 */
	private static void crowdJoin(ClientGameTestContext ctx, TestLog log) {
		int count = 24;
		String script = "local t = {} for i = 1, 3000 do t[i] = i * 2 end "
				+ "events.TICK:register(function() local s = 0 for i = 1, 200 do s = s + i end end) "
				+ "events.RENDER:register(function(d) local s = 0 for i = 1, 100 do s = s + i end end) "
				+ "events.WORLD_TICK:register(function() local x = 1 end)";
		UUID[] ids = new UUID[count];
		for (int i = 0; i < count; i++)
			ids[i] = UUID.nameUUIDFromBytes(("figura-test-crowd-" + i).getBytes());
		ctx.runOnClient(mc -> {
			for (int i = 0; i < count; i++) {
				RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(ids[i], "Crowd" + i));
				player.setId(810200 + i);
				player.snapTo(-6 + (i % 8) * 1.5, -60, 6 + (i / 8) * 1.5, 180, 0);
				mc.level.addEntity(player);
				PermissionManager.setDefaultFor(ids[i], Permissions.Category.DEFAULT);
			}
			for (int i = 0; i < count; i++)
				AvatarManager.setAvatarNoFetch(ids[i], scriptNbt("crowd" + i, script.replace("3000", String.valueOf(2000 + i * 100))));
		});
		ctx.waitTicks(100);
		String broken = ctx.computeOnClient(mc -> {
			StringBuilder sb = new StringBuilder();
			int bad = 0;
			for (UUID id : ids) {
				Avatar a = AvatarManager.getLoadedAvatar(id);
				if (a == null || !a.loaded || a.scriptError) {
					if (bad++ == 0)
						sb.append(a == null ? "gone" : !a.loaded ? "not loaded" : (a.errorText == null ? "?" : a.errorText.getString().lines().findFirst().orElse("?"))
								+ ", init " + a.init.pre + "/" + a.init.max);
				}
			}
			return bad + (bad > 0 ? ", first: " + sb : "");
		});
		log.check("24 avatars arriving at once all load and run (broken: " + broken + ")", broken.startsWith("0"));
		ctx.runOnClient(mc -> {
			for (UUID id : ids) {
				AvatarManager.clearAvatars(id);
				net.minecraft.world.entity.Entity e = mc.level.getPlayerByUUID(id);
				if (e != null)
					e.discard();
			}
		});
		ctx.waitTicks(5);
	}

	/**
	 * An avatar that runs out in its tick is reloaded on its own, three times at most; one that runs out while
	 * loading is left alone.
	 */
	private static void recovery(ClientGameTestContext ctx, TestLog log) {
		UUID tickId = UUID.nameUUIDFromBytes("figura-test-overtick".getBytes()), initId = UUID.nameUUIDFromBytes("figura-test-overinit".getBytes());
		CompoundTag overTick = scriptNbt("overtick", "events.TICK:register(function() local i = 0 while true do i = i + 1 end end)");
		CompoundTag overInit = scriptNbt("overinit", "local i = 0 while true do i = i + 1 end");
		ctx.runOnClient(mc -> {
			int n = 0;
			for (UUID id : new UUID[]{tickId, initId}) {
				RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(id, "Over" + n));
				player.setId(810110 + n);
				player.snapTo(-1.5 + 4 * n++, -60, 5.5, 180, 0);
				mc.level.addEntity(player);
				PermissionManager.setDefaultFor(id, Permissions.Category.DEFAULT);
			}
			AvatarManager.setAvatarNoFetch(tickId, overTick);
			AvatarManager.setAvatarNoFetch(initId, overInit);
		});
		java.util.Set<Avatar> tickBroken = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		java.util.Set<Avatar> initSeen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		for (int t = 0; t < 900; t += 5) {
			ctx.waitTicks(5);
			ctx.runOnClient(mc -> {
				Avatar a = AvatarManager.getLoadedAvatar(tickId), b = AvatarManager.getLoadedAvatar(initId);
				if (a != null && a.scriptError)
					tickBroken.add(a);
				if (b != null)
					initSeen.add(b);
			});
		}
		String state = ctx.computeOnClient(mc -> {
			Avatar a = AvatarManager.getLoadedAvatar(tickId);
			return a == null ? "gone" : "error " + a.scriptError + " overranEvent " + a.overranEvent + " nbt " + (a.nbt != null) + " host " + a.isHost
					+ " text " + (a.errorText == null ? "-" : a.errorText.getString().lines().findFirst().orElse(""));
		});
		log.info("    overtick: " + state);
		int[] spent = ctx.computeOnClient(mc -> {
			Avatar a = AvatarManager.getLoadedAvatar(tickId), b = AvatarManager.getLoadedAvatar(initId);
			return new int[]{a == null ? -1 : a.tick.pre, a == null ? -1 : a.tick.max, b == null ? -1 : b.init.pre, b == null ? -1 : b.init.max};
		});
		log.check("after running out the permissions screen shows what was spent (tick " + spent[0] + "/" + spent[1] + ", init " + spent[2] + "/" + spent[3] + ")",
				spent[0] > spent[1] && spent[2] > spent[3]);
		// the first build and three reloads
		log.check("an avatar out of instructions in its tick is reloaded three times, then left (" + tickBroken.size() + " builds broke)", tickBroken.size() == 4);
		log.check("an avatar out of instructions while loading is not reloaded (" + initSeen.size() + " builds)", initSeen.size() == 1);
		ctx.runOnClient(mc -> {
			AvatarManager.clearAvatars(tickId);
			AvatarManager.clearAvatars(initId);
		});
	}

	private static final UUID BYSTANDER = UUID.nameUUIDFromBytes("figura-test-bystander".getBytes());
	private static final UUID RELOADED = UUID.nameUUIDFromBytes("figura-test-reloaded".getBytes());

	/**
	 * Reloading one avatar must not break another (players: "reload all, some get fixed, others break"). Init runs on
	 * the game thread from the queue, compiled Lua charges the globals set last on that thread: a heavy init (fine for
	 * its own 65536) was charged to the bystander's WORLD_TICK budget of 128 and broke both.
	 */
	private static void crossInit(ClientGameTestContext ctx, TestLog log) {
		CompoundTag bystander = scriptNbt("bystander", "events.WORLD_TICK:register(function() local x = 1 end) events.TICK:register(function() local x = 1 end)");
		CompoundTag reloaded = scriptNbt("reloaded", "local s = 0 for i = 1, 8000 do s = s + i end");
		ctx.runOnClient(mc -> {
			for (UUID id : new UUID[]{BYSTANDER, RELOADED}) {
				RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(id, id == BYSTANDER ? "Bystander" : "Reloaded"));
				player.setId(id == BYSTANDER ? 810101 : 810102);
				player.snapTo(id == BYSTANDER ? -1.5 : 2.5, -60, 3.5, 180, 0);
				mc.level.addEntity(player);
				PermissionManager.setDefaultFor(id, Permissions.Category.DEFAULT);
			}
			AvatarManager.setAvatarNoFetch(BYSTANDER, bystander);
		});
		ctx.waitTicks(40);
		int broken = 0, rounds = 10;
		String first = null;
		for (int i = 0; i < rounds; i++) {
			ctx.runOnClient(mc -> AvatarManager.setAvatarNoFetch(RELOADED, reloaded));
			ctx.waitTicks(20);
			String error = ctx.computeOnClient(mc -> {
				Avatar b = AvatarManager.getLoadedAvatar(BYSTANDER), r = AvatarManager.getLoadedAvatar(RELOADED);
				String e = "";
				if (b == null || b.scriptError)
					e += "bystander: " + (b == null ? "gone" : b.errorText == null ? "?" : b.errorText.getString().lines().findFirst().orElse("?")) + "; ";
				if (r == null || r.scriptError)
					e += "reloaded: " + (r == null ? "gone" : r.errorText == null ? "?" : r.errorText.getString().lines().findFirst().orElse("?"));
				return e.isEmpty() ? null : e;
			});
			if (error != null) {
				broken++;
				if (first == null)
					first = error;
				ctx.runOnClient(mc -> AvatarManager.setAvatarNoFetch(BYSTANDER, bystander));
				ctx.waitTicks(40);
			}
		}
		boolean compiled = ctx.computeOnClient(mc -> {
			Avatar b = AvatarManager.getLoadedAvatar(BYSTANDER);
			return b != null && b.luaRuntime != null && b.luaRuntime.compiled;
		});
		log.check("reloading one avatar keeps the other one's script (" + (rounds - broken) + " of " + rounds + " clean, compiled " + compiled
				+ (first != null ? ", first: " + first : "") + ")", broken == 0);
		ctx.runOnClient(mc -> {
			AvatarManager.clearAvatars(BYSTANDER);
			AvatarManager.clearAvatars(RELOADED);
		});
	}

	private static CompoundTag scriptNbt(String name, String script) {
		CompoundTag nbt = new CompoundTag();
		CompoundTag metadata = new CompoundTag();
		metadata.putString("name", name);
		nbt.put("metadata", metadata);
		CompoundTag scripts = new CompoundTag();
		scripts.putByteArray("script", script.getBytes(java.nio.charset.StandardCharsets.UTF_8));
		nbt.put("scripts", scripts);
		return nbt;
	}
}
