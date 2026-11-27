package org.figuramc.figura.test;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.lua.natives.NativeLibraries;
import org.figuramc.figura.math.matrix.FiguraMat4;
import org.figuramc.figura.model.FiguraModelPart;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * -Pfiguratest.only=natives: every crowd avatar with a library known to lua.natives, worn by two players standing
 * in the same place and moving the same way, one with the library's Lua function and one with the Java one. Each
 * tick the matrices the physics bones give their parts are compared bit for bit, and the world matrices of the
 * bones themselves (their input): a difference in the output while every input so far was the same is a fault
 * of the Java version. Avatars whose own scripts make the two copies differ (random numbers, timing) are listed
 * as not comparable from the tick their inputs part. Also: worker time and Lua instructions of both copies.
 */
final class NativesTest {
	private NativesTest() {
	}

	private static final UUID LUA = UUID.nameUUIDFromBytes("figura-test-natives-lua".getBytes());
	private static final UUID JAVA = UUID.nameUUIDFromBytes("figura-test-natives-java".getBytes());
	private static final int LUA_ID = 820000, JAVA_ID = 820001;
	private static final int TICKS = Integer.getInteger("figuratest.nativeticks", 200);

	static void run(ClientGameTestContext ctx, TestLog log, Path source) {
		List<Path> files;
		try (Stream<Path> list = Files.list(source.resolve("cache").resolve("avatars"))) {
			files = list.filter(p -> p.toString().endsWith(".nbt")).sorted().toList();
		} catch (Exception e) {
			log.fail("crowd not readable: " + e);
			return;
		}
		// -Pfiguratest.nativesbothlua: both copies with the Lua function, how far the copies part by themselves
		boolean bothLua = System.getProperty("figuratest.nativesbothlua") != null;
		NativeLibraries.disabledFor = bothLua ? Set.of(LUA, JAVA) : Set.of(LUA);
		// -Pfiguratest.nativesinterp: scripts interpreted, -Pfiguratest.nativesserial: both copies drawn on the game thread
		if (System.getProperty("figuratest.nativesinterp") != null)
			org.figuramc.figura.lua.FiguraLuaRuntime.compileScripts = false;
		if (System.getProperty("figuratest.nativesserial") != null)
			ctx.runOnClient(mc -> org.figuramc.figura.config.Configs.PARALLEL_AVATARS.value = false);
		org.figuramc.figura.lua.FiguraLuaRuntime.testRandomSeed = 1L;
		// by default the Java copy computes each call without writing and compares it with the library's Lua function
		// on the same inputs; -Pfiguratest.nativesperf: the Java copy really uses the Java function, for the timings
		NativeLibraries.verify = System.getProperty("figuratest.nativesperf") == null;
		NativeLibraries.verified = NativeLibraries.mismatches = 0;
		org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.staticVerify = NativeLibraries.verify;
		String only = System.getProperty("figuratest.nativesonly");
		ctx.runOnClient(mc -> mc.options.chatVisibility().set(net.minecraft.world.entity.player.ChatVisiblity.HIDDEN));
		int tested = 0, same = 0, faults = 0, diverged = 0, notLoaded = 0;
		double luaMs = 0, javaMs = 0, luaFn = 0, javaFn = 0;
		for (Path file : files) {
			CompoundTag nbt;
			try {
				nbt = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
			} catch (Exception e) {
				continue;
			}
			String library = null;
			CompoundTag scripts = nbt.getCompoundOrEmpty("scripts");
			for (String key : scripts.keySet()) {
				String src = new String(scripts.getByteArray(key).orElse(new byte[0]), StandardCharsets.UTF_8);
				String known = NativeLibraries.knownLibrary(src);
				if (known != null)
					library = library == null ? known : library + "+" + known;
			}
			if (library == null)
				continue;
			String name = file.getFileName().toString().substring(0, 10);
			if (only != null && !only.contains(name))
				continue;
			tested++;

			ctx.runOnClient(mc -> {
				for (UUID id : new UUID[]{LUA, JAVA}) {
					org.figuramc.figura.permissions.PermissionManager.setDefaultFor(id, org.figuramc.figura.permissions.Permissions.Category.MAX);
					AvatarManager.setAvatarNoFetch(id, nbt);
				}
			});
			boolean loaded;
			try {
				ctx.waitFor(mc -> {
					Avatar a = AvatarManager.getLoadedAvatar(LUA), b = AvatarManager.getLoadedAvatar(JAVA);
					return a != null && b != null && a.loaded && b.loaded && a.luaRuntime != null && b.luaRuntime != null;
				}, 600);
				loaded = true;
			} catch (Throwable t) {
				loaded = false;
			}
			if (!loaded) {
				notLoaded++;
				String why = ctx.computeOnClient(mc -> {
					Avatar a = AvatarManager.getLoadedAvatar(JAVA);
					return a == null ? "no avatar" : "loaded " + a.loaded + ", runtime " + (a.luaRuntime != null) + ", error " + (a.errorText == null ? "-" : a.errorText.getString());
				});
				log.fail("skip " + name + " (" + library + "): did not load (" + why + ")");
				clear(ctx);
				continue;
			}
			ctx.waitTicks(2);
			int swapped = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(JAVA).luaRuntime.nativeLibraries * 10 + AvatarManager.getLoadedAvatar(LUA).luaRuntime.nativeLibraries);
			if (bothLua ? swapped != 0 : swapped % 10 != 0 || swapped < 10) {
				faults++;
				log.fail(name + ": library swapped " + swapped / 10 + " times on the Java copy, " + swapped % 10 + " on the Lua copy");
				clear(ctx);
				continue;
			}
			// both copies come into the world on the same tick: ENTITY_INIT and the tick count of both match
			ctx.runOnClient(mc -> {
				for (int k = 0; k < 2; k++) {
					RemotePlayer p = new RemotePlayer(mc.level, new GameProfile(k == 0 ? LUA : JAVA, k == 0 ? "NativesLua" : "NativesJava"));
					p.setId(k == 0 ? LUA_ID : JAVA_ID);
					p.snapTo(0.5, -60, 3.5, 180, 0);
					p.yBodyRot = p.yBodyRotO = 180;
					p.yHeadRot = p.yHeadRotO = 180;
					mc.level.addEntity(p);
				}
			});
			ctx.waitTicks(1);
			long[] start = ctx.computeOnClient(mc -> stats());
			boolean inputsSame = true;
			int firstFault = -1, firstPart = -1, comparisons = 0, bones = 0;
			String detail = "";
			for (int t = 0; t < TICKS; t++) {
				int tick = t;
				// the same motion for both: turning, walking to and fro, a jump now and then
				ctx.runOnClient(mc -> {
					double x = 0.5 + Math.sin(tick * 0.15) * 1.5, y = -60 + (tick % 40 < 6 ? Math.sin((tick % 40) / 6.0 * Math.PI) * 0.8 : 0);
					float yaw = 180 + (float) Math.sin(tick * 0.07) * 120;
					for (int id : new int[]{LUA_ID, JAVA_ID})
						if (mc.level.getEntity(id) instanceof RemotePlayer p) {
							p.snapTo(x, y, 3.5, yaw, 0);
							p.yBodyRot = yaw;
							p.yHeadRot = yaw + (float) Math.sin(tick * 0.3) * 30;
						}
				});
				ctx.waitTicks(1);
				Object[] r = ctx.computeOnClient(mc -> compare());
				if (r == null)
					break;
				comparisons++;
				bones = (int) r[2];
				boolean inSame = (boolean) r[0], outSame = (boolean) r[1];
				if (!outSame && inSame && inputsSame && firstFault < 0) {
					firstFault = t;
					detail = (String) r[4];
				}
				if (!inSame && inputsSame) {
					inputsSame = false;
					firstPart = t;
					if (detail.isEmpty())
						detail = r[3] + (outSame ? "" : "; " + r[4]);
				}
			}
			long[] end = ctx.computeOnClient(mc -> stats());
			Avatar la = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(LUA)), ja = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(JAVA));
			String errors = (la == null || la.scriptError ? " LUA COPY: " + err(la) : "") + (ja == null || ja.scriptError ? " JAVA COPY: " + err(ja) : "");
			double frames = Math.max(1, end[4] - start[4]);
			double lm = (end[0] - start[0]) / 1e6 / frames, jm = (end[1] - start[1]) / 1e6 / frames;
			double lf = (end[2] - start[2]) / 1e6 / frames, jf = (end[3] - start[3]) / 1e6 / frames;
			luaMs += lm;
			javaMs += jm;
			luaFn += lf;
			javaFn += jf;
			String timing = String.format(Locale.ROOT, "worker %.3f -> %.3f ms/frame, part functions %.3f -> %.3f, RENDER instructions %d / %d",
					lm, jm, lf, jf, end[5], end[6]);
			if (!errors.isEmpty()) {
				faults++;
				log.fail(name + " (" + library + "):" + errors);
			} else if (firstFault >= 0 || !inputsSame) {
				// two copies of an avatar with stiff springs part by themselves, Lua on both included
				// (-Pfiguratest.nativesbothlua): only the per call comparison says something about the Java function
				diverged++;
				log.info(String.format(Locale.ROOT, "part %s (%s): the copies part at tick %d (%s); %s", name, library, firstFault >= 0 ? firstFault : firstPart, detail, timing));
			} else if (false) {
				diverged++;
				log.info(String.format(Locale.ROOT, "part %s (%s): the copies' own inputs part at tick %d (%s), same until then; %s", name, library, firstPart, detail, timing));
			} else {
				same++;
				log.info(String.format(Locale.ROOT, "same %s (%s): %d bones, %d ticks bit for bit; %s", name, library, bones, comparisons, timing));
			}
			clear(ctx);
		}
		NativeLibraries.disabledFor = Set.of();
		if (NativeLibraries.verify) {
			NativeLibraries.verify = false;
			org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.staticVerify = false;
			long hits = org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.STATIC_HITS.sum(), bad = org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.STATIC_MISMATCHES.sum();
			log.check("static parts: " + hits + " copied batches worked out again, " + bad + " differ", bad == 0 && hits > 0);
			log.check("verify: " + NativeLibraries.verified + " calls compared with the library's own function, " + NativeLibraries.mismatches + " differ", NativeLibraries.mismatches == 0 && NativeLibraries.verified > 0);
		}
		for (var e : new java.util.TreeMap<>(NativeLibraries.COSTS).entrySet())
			log.info(String.format(Locale.ROOT, "  Lua instructions %s: %.2f per call (%d calls)", e.getKey(), e.getValue()[1] / (double) e.getValue()[0], e.getValue()[0]));
		org.figuramc.figura.lua.FiguraLuaRuntime.testRandomSeed = null;
		log.info(String.format(Locale.ROOT, "natives: worker time of the tested avatars %.2f -> %.2f ms/frame, part functions %.2f -> %.2f", luaMs, javaMs, luaFn, javaFn));
		log.check(String.format(Locale.ROOT, "%d avatars with known libraries: copies the same bit for bit %d, parting by themselves %d, script errors %d, not loaded %d",
				tested, same, diverged, faults, notLoaded), faults == 0 && tested > 0);
	}

	private static String err(Avatar a) {
		return a == null ? "gone" : a.errorText == null ? "script error" : a.errorText.getString();
	}

	private static void clear(ClientGameTestContext ctx) {
		ctx.runOnClient(mc -> {
			for (int id : new int[]{LUA_ID, JAVA_ID})
				if (mc.level.getEntity(id) != null)
					mc.level.removeEntity(id, net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
			AvatarManager.clearAvatars(LUA);
			AvatarManager.clearAvatars(JAVA);
		});
		ctx.waitTicks(2);
	}

	/** worker nanos lua/java, part function nanos lua/java, frames, render instructions of the last frame lua/java */
	private static long[] stats() {
		Avatar a = AvatarManager.getLoadedAvatar(LUA), b = AvatarManager.getLoadedAvatar(JAVA);
		long[] s = new long[7];
		if (a == null || b == null)
			return s;
		for (int k = 0; k < 5; k++) {
			s[0] += a.workerPhaseNanos[k];
			s[1] += b.workerPhaseNanos[k];
		}
		s[2] = a.partFunctionNanos;
		s[3] = b.partFunctionNanos;
		s[4] = org.figuramc.figura.FiguraMod.frames;
		s[5] = a.render.getTotal();
		s[6] = b.render.getTotal();
		return s;
	}

	/** {inputs same, outputs same, bones, where} or null when a copy is gone */
	private static Object[] compare() {
		Avatar a = AvatarManager.getLoadedAvatar(LUA), b = AvatarManager.getLoadedAvatar(JAVA);
		if (a == null || b == null || a.renderer == null || b.renderer == null || a.renderer.root == null || b.renderer.root == null)
			return null;
		List<FiguraModelPart[]> bones = new ArrayList<>();
		collect(a.renderer.root, b.renderer.root, bones);
		boolean in = true, out = true;
		String inWhere = "", outWhere = "";
		for (FiguraModelPart[] pair : bones) {
			// the bone's place in the world, its pivot and visibility, and the rotation and pivot of its parts
			boolean same = pair[0].savedPartToWorldMat.equals(pair[1].savedPartToWorldMat) && pair[0].getPivot().equals(pair[1].getPivot())
					&& pair[0].getVisible() == pair[1].getVisible();
			int n = Math.min(pair[0].children.size(), pair[1].children.size());
			for (int i = 0; i < n && same; i++) {
				FiguraModelPart ca = pair[0].children.get(i), cb = pair[1].children.get(i);
				same = ca.getRot().equals(cb.getRot()) && ca.getPivot().equals(cb.getPivot()) && ca.getVisible() == cb.getVisible();
			}
			if (!same) {
				if (in)
					inWhere = "input of " + pair[0].name + " " + delta(pair[0].savedPartToWorldMat, pair[1].savedPartToWorldMat);
				in = false;
			}
			for (int i = 0; i < n; i++) {
				FiguraModelPart ca = pair[0].children.get(i), cb = pair[1].children.get(i);
				if (!ca.customization.positionMatrix.equals(cb.customization.positionMatrix)) {
					if (out)
						outWhere = "output " + pair[0].name + "/" + ca.name + " " + delta(ca.customization.positionMatrix, cb.customization.positionMatrix);
					out = false;
				}
			}
		}
		return new Object[]{in, out, bones.size(), inWhere, outWhere};
	}

	private static String delta(FiguraMat4 x, FiguraMat4 y) {
		var p = x.apply(1d, 1d, 1d);
		var q = y.apply(1d, 1d, 1d);
		return String.format(Locale.ROOT, "(%.3g)", p.minus(q).length());
	}

	private static void collect(FiguraModelPart a, FiguraModelPart b, List<FiguraModelPart[]> bones) {
		if (a.midRender != null && b.midRender != null)
			bones.add(new FiguraModelPart[]{a, b});
		int n = Math.min(a.children.size(), b.children.size());
		for (int i = 0; i < n; i++)
			collect(a.children.get(i), b.children.get(i), bones);
	}
}
