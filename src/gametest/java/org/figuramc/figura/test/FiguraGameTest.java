package org.figuramc.figura.test;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Loads avatars from the 1.21.8 profile into a flat world on 26.3: the player's own avatar folder through the
 * local loader (Blockbench models, scripts), and avatars of other players from the download cache, worn by fake
 * players standing in front of the camera. Checks that they load and run, takes screenshots, measures frame rate.
 */
public final class FiguraGameTest implements FabricClientGameTest {
	private static final Path SOURCE = Path.of(System.getProperty("figuratest.source", "."));
	private static final int COUNT = Integer.getInteger("figuratest.count", 24);

	@Override
	public void runTest(ClientGameTestContext ctx) {
		TestLog log = new TestLog("Figura 26.3");
		log.startup(ctx);
		// the tester hears nothing
		ctx.runOnClient(mc -> mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER).set(0.0));
		try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
			sp.getConnection().waitForChunksRender();
			sp.getServer().runCommand("time set noon");
			sp.getServer().runCommand("gamerule doDaylightCycle false");
			sp.getServer().runCommand("tp @a 0.5 -60 0.5 0 0");
			// -Pfiguratest.size=1920x1080: the window at a real resolution instead of the test's small one
			String size = System.getProperty("figuratest.size");
			if (size != null) {
				String[] wh = size.split("x");
				// opened at that size (--width/--height); resize only if the launcher did not
				if (ctx.computeOnClient(mc -> mc.getWindow().getWidth() != Integer.parseInt(wh[0]) || mc.getWindow().getHeight() != Integer.parseInt(wh[1]))) {
					ctx.runOnClient(mc -> mc.getWindow().setWindowed(Integer.parseInt(wh[0]), Integer.parseInt(wh[1])));
					ctx.waitTicks(20);
				}
				log.info("framebuffer " + ctx.computeOnClient(mc -> mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight()));
			}
			// measure real work: no frame cap, no vsync, no slowdown for an unfocused window
			ctx.runOnClient(mc -> {
				mc.options.framerateLimit().set(260);
				mc.options.enableVsync().set(false);
				mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
			});
			ctx.waitTicks(40);
			if ("backend".equals(System.getProperty("figuratest.only"))) {
				BackendTest.run(ctx, log);
				log.finish();
				return;
			}
			double baseFps = fps(ctx, 3000);
			log.info(String.format(Locale.ROOT, "fps without avatars: %.0f", baseFps));
			if ("blink".equals(System.getProperty("figuratest.only"))) {
				BlinkTest.run(ctx, log);
				log.finish();
				return;
			}
			if ("popup".equals(System.getProperty("figuratest.only"))) {
				PopupTest.run(ctx, log);
				log.finish();
				return;
			}
			if ("update".equals(System.getProperty("figuratest.only"))) {
				UpdateTest.run(ctx, log);
				log.finish();
				return;
			}
			if ("held".equals(System.getProperty("figuratest.only"))) {
				HeldItemTest.run(ctx, log);
				log.finish();
				return;
			}
			if ("reload".equals(System.getProperty("figuratest.only"))) {
				ReloadRaceTest.run(ctx, log);
				log.finish();
				return;
			}
			if ("natives".equals(System.getProperty("figuratest.only"))) {
				NativesTest.run(ctx, log, SOURCE);
				log.finish();
				return;
			}
			if ("wizard".equals(System.getProperty("figuratest.only"))) {
				WizardTest.run(ctx, log);
				log.finish();
				return;
			}
			if ("ping".equals(System.getProperty("figuratest.only"))) {
				PingToggleTest.run(ctx, log);
				log.finish();
				return;
			}
			if ("mine".equals(System.getProperty("figuratest.only"))) {
				MineTest.run(ctx, log);
				log.finish();
				return;
			}

			// the player's own avatar, compiled from its folder
			Path own = SOURCE.resolve("avatars").resolve(System.getProperty("figuratest.own", "Пупик в чёрном пальто"));
			if (Files.isDirectory(own)) {
				ctx.runOnClient(mc -> AvatarManager.loadLocalAvatar(own));
				ctx.waitFor(mc -> {
					Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
					return a != null && a.loaded;
				}, 1200);
				Avatar mine = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(mc.player.getUUID()));
				log.check("own avatar loads from folder: " + own.getFileName(), mine != null && mine.nbt != null && mine.renderer != null);
				if (mine != null)
					log.check("own avatar script runs without error" + (mine.errorText != null ? ": " + mine.errorText.getString() : ""), !mine.scriptError);
			} else {
				log.info("own avatar folder not found: " + own);
			}

			// -Pfiguratest.only=look: the own avatar from behind with the 1.4 bridge and without it, for comparing by eye
			if ("look".equals(System.getProperty("figuratest.only"))) {
				ctx.runOnClient(mc -> {

					mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				});
				{
					Avatar me = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(mc.player.getUUID()));
					long[] before = me.midRenderByMode.clone();
					long f0 = org.figuramc.figura.FiguraMod.frames;
					ctx.waitTicks(60);
					long frames = Math.max(1, org.figuramc.figura.FiguraMod.frames - f0);
					StringBuilder sb = new StringBuilder("midRender calls per frame by mode:");
					var modes = org.figuramc.figura.model.rendering.EntityRenderMode.values();
					for (int i = 0; i < modes.length; i++)
						if (me.midRenderByMode[i] != before[i])
							sb.append(' ').append(modes[i]).append('=').append(String.format(Locale.ROOT, "%.2f", (me.midRenderByMode[i] - before[i]) / (double) frames));
					log.info(sb.toString());
				}
				// where the parts with physics are in the world, relative to the player, seen from behind and the front:
				// world positions must not depend on the camera
				for (int round = 0; round < 3; round++) {
					boolean shortcuts = round != 1;
					CameraType cam = CameraType.THIRD_PERSON_BACK;
					ctx.runOnClient(mc -> {
						mc.options.setCameraType(cam);
						org.figuramc.figura.model.rendering.RenderShortcuts.on = shortcuts;
					});
					log.info("shortcuts " + shortcuts);
					ctx.waitTicks(40);
					String parts = ctx.computeOnClient(mc -> {
						Avatar me = AvatarManager.getLoadedAvatar(mc.player.getUUID());
						StringBuilder sb = new StringBuilder();
						java.util.ArrayDeque<org.figuramc.figura.model.FiguraModelPart> todo = new java.util.ArrayDeque<>();
						todo.add(me.renderer.root);
						var p = mc.player.position();
						var cp = mc.gameRenderer.mainCamera().position();
						sb.append(String.format(Locale.ROOT, "player %.2f %.2f %.2f yaw %.0f body %.0f, camera %.2f %.2f %.2f;", p.x, p.y, p.z, mc.player.getYRot(), mc.player.yBodyRot, cp.x, cp.y, cp.z));
						sb.append(" posMat ").append(me.renderer.posMat.toString().replace((char) 10, ' ')).append(" camToWorld ")
								.append(org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.CAMERA_POS_TO_WORLD_MATRIX.toString().replace((char) 10, ' ')).append(";");
						while (!todo.isEmpty()) {
							var part = todo.poll();
							todo.addAll(part.children);
							if (part.midRender == null)
								continue;
							var w = part.savedPartToWorldMat.apply(0d, 0d, 0d);
							sb.append(String.format(Locale.ROOT, " %s %.2f %.2f %.2f", part.name, w.x - p.x, w.y - p.y, w.z - p.z));
							if (part.name.equals("MidHair") || part.name.equals("MidHair2"))
								sb.append(" [pivot ").append(part.customization.getPivot()).append(" offsetPivot ").append(part.customization.getOffsetPivot())
										.append(" world ").append(part.savedPartToWorldMat.toString().replace((char) 10, ' ')).append(" model ").append(part.customization.positionMatrix.toString().replace((char) 10, ' ')).append("]");
						}
						return sb.toString();
					});
					log.info(cam + ": " + parts);
					ctx.takeScreenshot("figura-look-shortcuts-" + shortcuts);
				}
				for (boolean bridge : new boolean[]{true, false, true}) {
					ctx.runOnClient(mc -> org.figuramc.figura.lua.LuaTypeManager.fastBridge = bridge);
					ctx.waitTicks(80);
					ctx.takeScreenshot("figura-look-" + (bridge ? "bridge" : "reflection"));
				}
				ctx.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
				log.finish();
				return;
			}

			// compiled Lua against the shortcuts of the Lua-Java bridge (-Pfiguratest.only=bridge runs only this)
			LuaBridgeTest.run(ctx, log);
			if ("bridge".equals(System.getProperty("figuratest.only"))) {
				log.finish();
				return;
			}

			// avatars of other players from the download cache
			List<Path> cached = new ArrayList<>();
			try (Stream<Path> files = Files.list(SOURCE.resolve("cache").resolve("avatars"))) {
				files.filter(p -> p.toString().endsWith(".nbt")).sorted().limit(COUNT).forEach(cached::add);
			} catch (Exception e) {
				log.fail("cache not readable: " + e);
			}
			List<UUID> ids = new ArrayList<>();
			for (int i = 0; i < cached.size(); i++) {
				Path file = cached.get(i);
				UUID id = UUID.nameUUIDFromBytes(("figura-test-" + i).getBytes());
				ids.add(id);
				int index = i;
				ctx.runOnClient(mc -> {
					try {
						CompoundTag nbt = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
						RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(id, "Tester" + index));
						player.setId(800000 + index);
						int row = index / 8, col = index % 8;
						// -Pfiguratest.far=1: rows at 12, 32 and 52 blocks, for the script LOD (full, 1/2, 1/4)
						if (Boolean.getBoolean("figuratest.far"))
							player.snapTo(-10.5 + col * 3, -60, 12.5 + row * 20, 180, 0);
						else
							player.snapTo(-7 + col * 2 + 0.5, -60, 5.5 + row * 2.5, 180, 0);
						player.yBodyRot = player.yBodyRotO = 180;
						player.yHeadRot = player.yHeadRotO = 180;
						// held items and armor: the layers that read avatar pivots while the avatar is drawn on a worker
						player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND_SWORD));
						player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SHIELD));
						if (index % 2 == 0)
							player.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_HELMET));
						mc.level.addEntity(player);
						// the trust a friend on the server would get; the default level stops heavy scripts
						org.figuramc.figura.permissions.PermissionManager.setDefaultFor(id, org.figuramc.figura.permissions.Permissions.Category.MAX);
						AvatarManager.setAvatarNoFetch(id, nbt);
					} catch (Exception e) {
						throw new RuntimeException(file.getFileName().toString(), e);
					}
				});
			}
			if (Integer.getInteger("figuratest.loaders") != null)
				Avatar.setLoaderThreads(Integer.getInteger("figuratest.loaders"));
			long buildStart = System.nanoTime();
			ctx.waitFor(mc -> ids.stream().allMatch(id -> {
				Avatar a = AvatarManager.getLoadedAvatar(id);
				return a != null && a.loaded;
			}), 2400);
			log.info(String.format(Locale.ROOT, "crowd built in %d ms (%d avatar loader threads)", (System.nanoTime() - buildStart) / 1_000_000, Avatar.loaderThreads()));
			ctx.waitTicks(60); // init + a few ticks of every script

			int ok = 0;
			for (int i = 0; i < ids.size(); i++) {
				UUID id = ids.get(i);
				Avatar a = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(id));
				String name = cached.get(i).getFileName().toString().substring(0, 12);
				if (a == null || a.nbt == null || a.renderer == null) {
					log.fail("avatar " + name + " did not load");
				} else if (a.scriptError) {
					log.fail("avatar " + name + " (" + a.name + ") script error: " + (a.errorText == null ? "?" : a.errorText.getString()));
				} else {
					ok++;
					log.info("avatar " + name + " (" + a.name + ") ok, complexity " + a.complexity.pre);
				}
			}
			log.check(ok + " of " + ids.size() + " cached avatars load and run", ok == ids.size());

			if ("verify".equals(System.getProperty("figuratest.only"))) {
				VerifyTest.run(ctx, log, ids);
				log.finish();
				return;
			}

			if ("adaptive".equals(System.getProperty("figuratest.only"))) {
				AdaptiveCrowdTest.run(ctx, log, ids);
				log.finish();
				return;
			}

			if ("culling".equals(System.getProperty("figuratest.only"))) {
				// the crowd behind a wall: with Entity Culling (in the run's mods folder) nothing of it should be drawn
				boolean culling = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("entityculling");
				log.info("entity culling loaded: " + culling);
				ctx.waitTicks(100);
				for (String phase : new String[]{"no wall", "wall", "no wall again"}) {
					if (!phase.startsWith("no wall"))
						sp.getServer().runCommand("fill -12 -60 3 12 -50 3 minecraft:stone");
					else
						sp.getServer().runCommand("fill -12 -60 3 12 -50 3 minecraft:air");
					sp.getConnection().waitForChunksRender();
					ctx.waitTicks(60);
					long thread = ctx.computeOnClient(mc -> Thread.currentThread().threadId());
					var mx = java.lang.management.ManagementFactory.getThreadMXBean();
					long cpu0 = mx.getThreadCpuTime(thread), f0 = org.figuramc.figura.FiguraMod.frames, d0 = org.figuramc.figura.avatar.AvatarJobs.dispatched;
					log.info("  " + phase + " from " + java.time.LocalTime.now());
					double f = fps(ctx, 6000);
					log.info("  " + phase + " to " + java.time.LocalTime.now());
					long frames = Math.max(1, org.figuramc.figura.FiguraMod.frames - f0);
					log.info(String.format(Locale.ROOT, "  %-14s %4.0f fps, game thread CPU %.2f ms/frame, avatars drawn per frame %.1f",
							phase, f, (mx.getThreadCpuTime(thread) - cpu0) / 1e6 / frames, (org.figuramc.figura.avatar.AvatarJobs.dispatched - d0) / (double) frames));
					ctx.takeScreenshot("figura-culling-" + phase.replace(' ', '-'));
				}
				log.finish();
				return;
			}

			// the crowd from behind, capes drawn by the game thread and by the avatars' jobs (1.5.6): for looking at
			sp.getServer().runCommand("tp @a 0.5 -60 16 180 0");
			ctx.waitTicks(20);
			for (boolean onWorker : new boolean[]{false, true}) {
				ctx.runOnClient(mc -> org.figuramc.figura.avatar.Avatar.capeOnWorker = onWorker);
				ctx.waitTicks(5);
				ctx.takeScreenshot("figura-crowd-back-" + (onWorker ? "job" : "main"));
			}
			sp.getServer().runCommand("tp @a 0.5 -60 0.5 0 0");
			ctx.waitTicks(20);
			// 1.5.6 vertex batches against the lambda path: two pictures of the old path give the noise of the
			// animations, the new path must not differ from the old one by more than that
			{
				int[] diffs = new int[2];
				java.nio.file.Path[] shots = new java.nio.file.Path[3];
				String[] names = {"lambda-a", "lambda-b", "batches"};
				for (int i = 0; i < 3; i++) {
					boolean pooledBatches = i == 2;
					ctx.runOnClient(mc -> org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.pooledVertexBatches = pooledBatches);
					ctx.waitTicks(3);
					shots[i] = ctx.takeScreenshot("figura-vertices-" + names[i]);
				}
				ctx.runOnClient(mc -> org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.pooledVertexBatches = true);
				try {
					diffs[0] = differingPixels(shots[0], shots[1]);
					diffs[1] = differingPixels(shots[1], shots[2]);
					log.check("vertex batches draw like the lambda path (" + diffs[1] + " pixels differ, two lambda frames " + diffs[0] + ")", diffs[1] <= diffs[0] * 2 + 500);
				} catch (Exception e) {
					log.fail("vertex comparison: " + e);
				}
			}
			java.nio.file.Path pooled = ctx.takeScreenshot("figura-crowd");
			// the same crowd without reusing customization stack entries (as before 1.4.8): a reused entry read
			// late (1.4.8 - 1.5.2: deferred vertex writes) put parts in the sky, so the sky has to match
			ctx.runOnClient(mc -> org.figuramc.figura.model.PartCustomization.PartCustomizationStack.NO_POOL = true);
			ctx.waitTicks(5);
			java.nio.file.Path fresh = ctx.takeScreenshot("figura-crowd-nopool");
			ctx.runOnClient(mc -> org.figuramc.figura.model.PartCustomization.PartCustomizationStack.NO_POOL = false);
			try {
				java.awt.image.BufferedImage a = javax.imageio.ImageIO.read(pooled.toFile()), b = javax.imageio.ImageIO.read(fresh.toFile());
				int differ = 0, rows = (int) (a.getHeight() * 0.36);
				for (int y = 0; y < rows; y++)
					for (int x = 0; x < a.getWidth(); x++) {
						int p1 = a.getRGB(x, y), p2 = b.getRGB(x, y), d = 0;
						for (int sh = 0; sh <= 16; sh += 8)
							d += Math.abs(((p1 >> sh) & 255) - ((p2 >> sh) & 255));
						if (d > 40)
							differ++;
					}
				log.check("reused customization entries draw the same as fresh ones (" + differ + " pixels differ above the heads)", differ < 300);
			} catch (Exception e) {
				log.fail("screenshot comparison: " + e);
			}
			org.figuramc.figura.model.rendering.nodeRenderer.FiguraSubmitter.COST.clear();
			long framesBefore = org.figuramc.figura.FiguraMod.frames;
			double crowdFps = fps(ctx, 5000);
			long frames = org.figuramc.figura.FiguraMod.frames - framesBefore;
			java.util.List<java.util.Map.Entry<UUID, long[]>> costs = new ArrayList<>(org.figuramc.figura.model.rendering.nodeRenderer.FiguraSubmitter.COST.entrySet());
			costs.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
			for (var e : costs.subList(0, Math.min(10, costs.size()))) {
				int index = ids.indexOf(e.getKey());
				String who = index >= 0 ? cached.get(index).getFileName().toString().substring(0, 12) : "self";
				Avatar a = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(e.getKey()));
				log.info(String.format(Locale.ROOT, "  cost %.2f ms/frame  %s (%s)", e.getValue()[0] / 1e6 / Math.max(1, frames), who, a == null ? "?" : a.name));
			}
			log.info(String.format(Locale.ROOT, "fps with %d avatars in view: %.0f", ids.size(), crowdFps));
			{
				int tasks = 0, failed = 0;
				for (UUID id : ids) {
					Avatar a = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(id));
					if (a == null) continue;
					if (a.serialOnly) failed++;
					else if (a.renderTasks > 0) tasks++;
				}
				log.check("no avatar failed on a worker thread (" + (ids.size() - tasks - failed) + " on workers, " + tasks + " with render tasks on the game thread)", failed == 0);
			}
			if ("crowd".equals(System.getProperty("figuratest.only"))) {
				// a quiet stretch with the whole crowd in view, for the profiler
				log.info("profile window from " + java.time.LocalTime.now());
				long v0 = org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.BULK_VERTICES.sum() + org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.REPLAYED_VERTICES.sum();
				long fr0 = org.figuramc.figura.FiguraMod.frames;
				log.info(String.format(Locale.ROOT, "fps over the window: %.0f", fps(ctx, 15000)));
				long v1 = org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.BULK_VERTICES.sum() + org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.REPLAYED_VERTICES.sum();
				log.info("avatar vertices per frame: " + (v1 - v0) / Math.max(1, org.figuramc.figura.FiguraMod.frames - fr0)
						+ ", part batches copied from the frame before so far: " + org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.STATIC_HITS.sum());
				log.info("profile window to " + java.time.LocalTime.now());
				{
					// where the three heaviest avatars spend their worker time, per frame
					long[][] p0 = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatars().stream().map(a -> {
						long[] c = java.util.Arrays.copyOf(a.workerPhaseNanos, 7);
						c[5] = a.partFunctionNanos;
						c[6] = a.partFunctionCalls;
						return c;
					}).toArray(long[][]::new));
					java.util.List<Avatar> list = ctx.computeOnClient(mc -> new ArrayList<>(AvatarManager.getLoadedAvatars()));
					long pf0 = org.figuramc.figura.FiguraMod.frames;
					ctx.waitTicks(100);
					long pframes = Math.max(1, org.figuramc.figura.FiguraMod.frames - pf0);
					java.util.List<double[]> rows = new ArrayList<>();
					for (int i = 0; i < list.size() && i < p0.length; i++) {
						long[] now = list.get(i).workerPhaseNanos;
						double[] row = new double[6];
						for (int k = 0; k < 5; k++) {
							row[k] = (now[k] - p0[i][k]) / 1e6 / pframes;
							row[5] += row[k];
						}
						rows.add(row);
					}
					Integer[] order = new Integer[rows.size()];
					for (int i = 0; i < order.length; i++) order[i] = i;
					java.util.Arrays.sort(order, (a, b) -> Double.compare(rows.get(b)[5], rows.get(a)[5]));
					for (int i = 0; i < Math.min(4, order.length); i++) {
						double[] r = rows.get(order[i]);
						Avatar a = list.get(order[i]);
						log.info(String.format(Locale.ROOT, "  worker ms/frame %-24s total %.2f: matrices %.2f, RENDER %.2f, model %.2f (part functions %.2f in %.0f calls), POST_RENDER %.2f, encode %.2f",
								a.name, r[5], r[0], r[1], r[2], (a.partFunctionNanos - p0[order[i]][5]) / 1e6 / pframes, (a.partFunctionCalls - p0[order[i]][6]) / (double) pframes, r[3], r[4]));
					}
				}
				// the same crowd with and without worker threads, by turns, so both see the same machine load
				// each way of drawing by turns, several rounds, so all of them see the same machine load
				String[] modes = {"one thread (1.0.1)", "all cores (1.1.0)", "+ bulk geometry", "+ compiled Lua", "+ 1.3.x shortcuts", "+ 10 workers", "no avatars (panic)", "+ 1.4 Lua bridge", "+ lazy world matrices", "+ 1.5 heaviest first", "+ items before job", "+ 1.5.4 light push", "+ 1.5.5 interned strings", "+ 1.5.5 cape in job", "+ 1.5.6 vertex batches", "+ 1.5.15 script LOD", "+ 1.5.19 natives", "+ 1.5.19 static parts", "+ 1.5.21 game thread", "+ 1.5.21 encoded static", "+ 1.5.21 read paths"};
				int rounds = Integer.getInteger("figuratest.rounds", 3);
				if (System.getProperty("figuratest.heavyms") != null)
					org.figuramc.figura.avatar.AvatarJobs.heavyMillis = Double.parseDouble(System.getProperty("figuratest.heavyms"));
				log.info("  processors " + Runtime.getRuntime().availableProcessors() + ", auto worker threads " + org.figuramc.figura.avatar.AvatarJobs.threads()
						+ ", measured with " + Integer.getInteger("figuratest.threads", org.figuramc.figura.avatar.AvatarJobs.threads()));
				double[] fpsSum = new double[modes.length], passSum = new double[modes.length], cpuSum = new double[modes.length], waitSum = new double[modes.length], jobSum = new double[modes.length];
				// -Pfiguratest.modes=3,4,6 measures only those (quicker: modes from 3 on need no avatar reloads)
				java.util.List<Integer> chosen = new java.util.ArrayList<>();
				for (String m : System.getProperty("figuratest.modes", "0,1,2,3,4,7,8,9,10,11,12,13,14,15,16,17,18,19,20,5,6").split(","))
					chosen.add(Integer.parseInt(m.trim()));
				for (int round = 0; round < rounds; round++) {
					// in the order given, reversed every other round: a mode measured right after a light one (no
					// avatars) ran faster on this machine (boost clocks), so each mode gets each position equally
					java.util.List<Integer> order = new java.util.ArrayList<>(chosen);
					if (round % 2 == 1)
						java.util.Collections.reverse(order);
					for (int mode : order) {
						int m = mode;
						ctx.runOnClient(mc -> {
							org.figuramc.figura.config.Configs.PARALLEL_AVATARS.value = m >= 1;
							org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.bulkCopy = m >= 2;
							org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.legacyReplay = m < 2;
							CrowdModes.setCompiledLua(m >= 3);
							org.figuramc.figura.model.rendering.RenderShortcuts.on = m >= 4;
							// 1.4.0: direct method calls, typed results, vector components (mode 5 builds on it too)
							org.figuramc.figura.lua.LuaTypeManager.fastBridge = m == 5 || m >= 7;
							// 1.4.7: part world matrices only for scripts that read them
							org.figuramc.figura.model.rendering.FiguraRenderer.lazyWorldMatrices = m == 5 || m >= 8;
							// 1.5.0: the most expensive avatars' entities first in the entity pass
							org.figuramc.figura.avatar.AvatarJobs.heavyFirst = (m == 5 || m >= 9) && !Boolean.getBoolean("figuratest.noheavy");
							// 1.5.1: avatars with ITEM_RENDER start their job after the layers
							org.figuramc.figura.avatar.AvatarJobs.itemsBeforeJob = m == 5 || m >= 10;
							org.figuramc.figura.model.PartCustomization.PartCustomizationStack.LIGHT_PUSH = m == 5 || m >= 11;
							org.figuramc.figura.lua.LuaTypeManager.internJavaStrings = m == 5 || m >= 12;
							org.figuramc.figura.avatar.Avatar.capeOnWorker = m == 5 || m >= 13;
							org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.pooledVertexBatches = m == 5 || m >= 14;
							org.figuramc.figura.config.Configs.CROWD_SCRIPT_LOD.value = m == 5 || m >= 15;
							// 1.5.19: library functions in Java (the Java side answers false and the Lua one runs when off)
							org.figuramc.figura.lua.natives.NativeLibraries.active = m == 5 || m >= 16;
							org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.staticParts = m == 5 || m >= 17;
							// 1.5.21: vanilla's draw search by hash, pivot children, no idle worker matrix pass, light vanilla save
							boolean gameThread21 = m == 5 || m >= 18;
							org.figuramc.figura.model.rendering.RenderShortcuts.drawIndex = gameThread21;
							org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.pivotChildArrays = gameThread21;
							org.figuramc.figura.avatar.Avatar.skipIdleMatrixPass = gameThread21;
							org.figuramc.figura.model.FiguraModelPart.lightVanillaSave = gameThread21;
							org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.encodedStatic = m == 5 || m >= 19;
							org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.readPaths = m == 5 || m >= 20;
							// the same 24 players with their vanilla skins: what the game costs without Figura
							org.figuramc.figura.avatar.AvatarJobs.setThreads(m == 5 ? 10 : Integer.getInteger("figuratest.threads", org.figuramc.figura.avatar.AvatarJobs.threads()));
							AvatarManager.panic = m == 6;
						});
						ctx.waitTicks(5);
						ctx.waitFor(mc -> AvatarManager.getLoadedAvatars().stream().allMatch(a -> a.loaded), 2400);
						// compiled scripts are new classes after every reload: give the JIT time to compile them
						// switching compiled Lua reloads every avatar: give the JIT time after it
						boolean reloaded = m == 0 || (m == 3 && (round == 0 || chosen.contains(2)));
						ctx.waitTicks(reloaded ? 200 : 40);
						if (round == 0) {
							long compiledNow = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatars().stream().filter(a -> a.luaRuntime != null && a.luaRuntime.compiled).count());
							long errors = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatars().stream().filter(a -> a.scriptError).count());
							log.info("  " + modes[mode] + ": " + compiledNow + " avatars with compiled scripts, " + errors + " with script errors");
						}
						// the game thread's CPU time per frame: what limits the frame rate, and not skewed by other programs
						long thread = ctx.computeOnClient(mc -> Thread.currentThread().threadId());
						var mx = java.lang.management.ManagementFactory.getThreadMXBean();
						long cpu0 = mx.getThreadCpuTime(thread), f0 = org.figuramc.figura.FiguraMod.frames;
						long e0 = org.figuramc.figura.avatar.AvatarJobs.entityPassNanos, ep0 = org.figuramc.figura.avatar.AvatarJobs.entityPasses;
						long w0 = org.figuramc.figura.avatar.AvatarJobs.waitedNanos, l0 = org.figuramc.figura.avatar.AvatarJobs.longestJobNanos, p0 = org.figuramc.figura.avatar.AvatarJobs.passes;
						long[] t0 = org.figuramc.figura.avatar.AvatarJobs.TIMELINE.clone();
						// -Pfiguratest.jfrwindow: a flight recording of only the measuring window, figura-mode-<mode>-<round>.jfr
						jdk.jfr.Recording jfr = null;
						if (System.getProperty("figuratest.jfrwindow") != null) {
							try {
								jfr = new jdk.jfr.Recording(jdk.jfr.Configuration.getConfiguration("profile"));
								jfr.enable("jdk.ExecutionSample").withPeriod(java.time.Duration.ofMillis(1));
								jfr.setToDisk(true);
								jfr.setDestination(java.nio.file.Path.of("figura-mode-" + mode + "-" + round + ".jfr"));
								jfr.start();
							} catch (Exception e) {
								log.info("no flight recording: " + e);
							}
						}
						long hits0 = org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.STATIC_HITS.sum(), hf0 = org.figuramc.figura.FiguraMod.frames;
						double f = fps(ctx, 5000);
						if (round == 0)
							log.info(String.format(Locale.ROOT, "    static batches copied per frame %.0f, camera at %s",
									(org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.STATIC_HITS.sum() - hits0) / (double) Math.max(1, org.figuramc.figura.FiguraMod.frames - hf0),
									ctx.computeOnClient(mc -> mc.player == null ? "?" : mc.player.position().toString())));
						if (jfr != null) {
							jfr.stop();
							jfr.close();
						}
						{
							long[] t1 = org.figuramc.figura.avatar.AvatarJobs.TIMELINE;
							double n = Math.max(1, t1[5] - t0[5]);
							log.info(String.format(Locale.ROOT, "    timeline: game thread done at %.2f ms; last job dispatched %.2f, queued %.2f, ran %.2f, ended %.2f",
									(t1[0] - t0[0]) / 1e6 / n, (t1[1] - t0[1]) / 1e6 / n, (t1[2] - t0[2]) / 1e6 / n, (t1[3] - t0[3]) / 1e6 / n, (t1[4] - t0[4]) / 1e6 / n));
						}
						long abFrames = Math.max(1, org.figuramc.figura.FiguraMod.frames - f0);
						double cpuPerFrame = (mx.getThreadCpuTime(thread) - cpu0) / 1e6 / abFrames;
						long p = org.figuramc.figura.avatar.AvatarJobs.passes - p0;
						double wait = p == 0 ? 0 : (org.figuramc.figura.avatar.AvatarJobs.waitedNanos - w0) / 1e6 / p;
						double job = p == 0 ? 0 : (org.figuramc.figura.avatar.AvatarJobs.longestJobNanos - l0) / 1e6 / p;
						if (round == 0)
							ctx.takeScreenshot("figura-mode-" + mode);
						fpsSum[mode] += f;
						cpuSum[mode] += cpuPerFrame;
						waitSum[mode] += wait;
						jobSum[mode] += job;
						double pass = (org.figuramc.figura.avatar.AvatarJobs.entityPassNanos - e0) / 1e6 / Math.max(1, org.figuramc.figura.avatar.AvatarJobs.entityPasses - ep0);
						passSum[mode] += pass;
						log.info(String.format(Locale.ROOT, "  %-20s %4.0f fps (%.1f ms/frame), game thread CPU %.2f ms/frame, entity pass %.2f ms, waits %.2f ms, slowest job %.2f ms", modes[mode], f, 1000 / f, cpuPerFrame, pass, wait, job));
					}
				}
				log.info("vertices copied as bytes: " + org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.BULK_VERTICES.sum()
						+ ", written one by one: " + org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.REPLAYED_VERTICES.sum());
				ctx.runOnClient(mc -> {
					AvatarManager.panic = false;
					org.figuramc.figura.avatar.AvatarJobs.setThreads(org.figuramc.figura.avatar.AvatarJobs.threads());
					org.figuramc.figura.lua.LuaTypeManager.fastBridge = true;
					org.figuramc.figura.model.rendering.FiguraRenderer.lazyWorldMatrices = true;
					org.figuramc.figura.avatar.AvatarJobs.heavyFirst = true;
					org.figuramc.figura.avatar.AvatarJobs.itemsBeforeJob = true;
					org.figuramc.figura.model.PartCustomization.PartCustomizationStack.LIGHT_PUSH = true;
					org.figuramc.figura.lua.LuaTypeManager.internJavaStrings = true;
					org.figuramc.figura.avatar.Avatar.capeOnWorker = true;
					org.figuramc.figura.model.rendering.ImmediateFiguraRenderer.pooledVertexBatches = true;
				});
				// compiled scripts are new classes that the JVM compiles only after enough calls: once more after a minute
				// (-Pfiguratest.warmup=0 skips it)
				for (boolean compiledLua : Boolean.parseBoolean(System.getProperty("figuratest.warmup", "true")) ? new boolean[]{true, false} : new boolean[0]) {
					ctx.runOnClient(mc -> {
						org.figuramc.figura.config.Configs.PARALLEL_AVATARS.value = true;
						org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.bulkCopy = true;
						org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.legacyReplay = false;
						CrowdModes.setCompiledLua(compiledLua);
					});
					ctx.waitTicks(5);
					ctx.waitFor(mc -> AvatarManager.getLoadedAvatars().stream().allMatch(a -> a.loaded), 2400);
					ctx.waitTicks(compiledLua ? 1200 : 200);
					long e0 = org.figuramc.figura.avatar.AvatarJobs.entityPassNanos, ep0 = org.figuramc.figura.avatar.AvatarJobs.entityPasses;
					long l0 = org.figuramc.figura.avatar.AvatarJobs.longestJobNanos, p0 = org.figuramc.figura.avatar.AvatarJobs.passes;
					double f = fps(ctx, 8000);
					log.info(String.format(Locale.ROOT, "  after warm-up, %s: %.0f fps (%.1f ms/frame), entity pass %.2f ms, slowest job %.2f ms",
							compiledLua ? "compiled Lua   " : "interpreted Lua", f, 1000 / f,
							(org.figuramc.figura.avatar.AvatarJobs.entityPassNanos - e0) / 1e6 / Math.max(1, org.figuramc.figura.avatar.AvatarJobs.entityPasses - ep0),
							(org.figuramc.figura.avatar.AvatarJobs.longestJobNanos - l0) / 1e6 / Math.max(1, org.figuramc.figura.avatar.AvatarJobs.passes - p0)));
				}
				log.info("averages over " + rounds + " rounds:");
				for (int mode = 0; mode < modes.length; mode++)
					if (chosen.contains(mode))
					log.info(String.format(Locale.ROOT, "  %-20s %4.0f fps (%.1f ms/frame), game thread CPU %.2f ms/frame, entity pass %.2f ms, waits %.2f ms, slowest job %.2f ms",
							modes[mode], fpsSum[mode] / rounds, 1000 * rounds / fpsSum[mode], cpuSum[mode] / rounds, passSum[mode] / rounds, waitSum[mode] / rounds, jobSum[mode] / rounds));
				ctx.runOnClient(mc -> {
					org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.bulkCopy = true;
					org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.legacyReplay = false;
					CrowdModes.setCompiledLua(true);
				});
				ctx.runOnClient(mc -> org.figuramc.figura.config.Configs.PARALLEL_AVATARS.value = true);
				var carried = new ArrayList<>(org.figuramc.figura.avatar.AvatarJobs.CARRIED.entrySet());
				carried.sort((a, b) -> Long.compare(b.getValue().sum(), a.getValue().sum()));
				for (var e : carried.subList(0, Math.min(15, carried.size())))
					log.info("  carried to the game thread: " + e.getKey() + " x" + e.getValue().sum());
				log.finish();
				return;
			}

			ctx.runOnClient(mc -> org.figuramc.figura.config.Configs.CROWD_MAX_AVATARS.value = 12);
			ctx.waitTicks(40);
			int shown = org.figuramc.figura.avatar.CrowdControl.shownCount();
			double limitedFps = fps(ctx, 4000);
			log.check("crowd control shows 12 nearest (" + shown + " shown, " + org.figuramc.figura.avatar.CrowdControl.hiddenCount() + " hidden)", shown == 12);
			log.info(String.format(Locale.ROOT, "fps with crowd limit 12: %.0f", limitedFps));
			ctx.takeScreenshot("figura-crowd-limited");
			ctx.runOnClient(mc -> org.figuramc.figura.config.Configs.CROWD_MAX_AVATARS.value = 32);
			ctx.runOnClient(mc -> AvatarManager.panic = true);
			ctx.waitTicks(10);
			log.info(String.format(Locale.ROOT, "fps in panic mode (no avatars drawn): %.0f", fps(ctx, 3000)));
			ctx.runOnClient(mc -> AvatarManager.panic = false);
			ctx.waitTicks(20);

			// F3 numbers and the "block the player in sight" key
			java.util.List<org.figuramc.figura.avatar.CrowdControl.Cost> f3 = org.figuramc.figura.avatar.CrowdControl.costs();
			log.check("F3 shows avatar costs (" + f3.size() + " avatars, " + String.format(Locale.ROOT, "%.2f", org.figuramc.figura.avatar.CrowdControl.totalCost()) + " ms/frame)", !f3.isEmpty());
			UUID aimed = ids.get(3);
			ctx.runOnClient(mc -> {
				net.minecraft.world.entity.Entity e = mc.level.getEntity(800003);
				mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, e.position().add(0, 0.9, 0));
			});
			ctx.waitTicks(2);
			ctx.runOnClient(org.figuramc.figura.avatar.CrowdControl::toggleBlockTarget);
			boolean blocked = ctx.computeOnClient(mc -> org.figuramc.figura.permissions.PermissionManager.get(aimed).getCategory() == org.figuramc.figura.permissions.Permissions.Category.BLOCKED);
			ctx.runOnClient(org.figuramc.figura.avatar.CrowdControl::toggleBlockTarget);
			boolean unblocked = ctx.computeOnClient(mc -> org.figuramc.figura.permissions.PermissionManager.get(aimed).getCategory() != org.figuramc.figura.permissions.Permissions.Category.BLOCKED);
			log.check("block key blocks the player in sight and unblocks again", blocked && unblocked);
			ctx.runOnClient(mc -> org.figuramc.figura.permissions.PermissionManager.setDefaultFor(aimed, org.figuramc.figura.permissions.Permissions.Category.MAX));

			// the crowd steps back for a look at the player's own avatar from the front
			ctx.runOnClient(mc -> {
				for (int i = 0; i < ids.size(); i++) {
					net.minecraft.world.entity.Entity e = mc.level.getEntity(800000 + i);
					if (e != null) e.snapTo(e.getX(), -60, e.getZ() + 30, 180, 0);
				}
				mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
			});
			ctx.waitTicks(20);
			ctx.takeScreenshot("figura-self");
			ctx.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
			ctx.waitTicks(10);

			guiTour(ctx, log);

			BackendTest.run(ctx, log);
		}
		log.finish();
	}

	/** Opens Figura's screens one by one; a broken one crashes the client or leaves no screen open. */
	private static void guiTour(ClientGameTestContext ctx, TestLog log) {
		String[] names = {"wardrobe", "config", "permissions", "help", "browser", "profile"};
		java.util.List<java.util.function.Supplier<net.minecraft.client.gui.screens.Screen>> screens = java.util.List.of(
				() -> new org.figuramc.figura.gui.screens.WardrobeScreen(null),
				() -> new org.figuramc.figura.gui.screens.ConfigScreen(null),
				() -> new org.figuramc.figura.gui.screens.PermissionsScreen(null),
				() -> new org.figuramc.figura.gui.screens.HelpScreen(null),
				() -> new org.figuramc.figura.gui.screens.BrowserScreen(null),
				() -> new org.figuramc.figura.gui.screens.ProfileScreen(null));
		for (int i = 0; i < names.length; i++) {
			var make = screens.get(i);
			String name = names[i];
			try {
				ctx.runOnClient(mc -> mc.gui.setScreen(make.get()));
				ctx.waitTicks(10);
				boolean open = ctx.computeOnClient(mc -> mc.gui.screen() != null);
				ctx.takeScreenshot("figura-gui-" + name);
				log.check("screen " + name + " opens and draws", open);
			} catch (Throwable e) {
				log.fail("screen " + name + ": " + e);
			}
		}
		ctx.runOnClient(mc -> mc.gui.setScreen(null));
		ctx.waitTicks(5);
		// the action wheel and the tab list with avatar portraits
		try {
			ctx.runOnClient(mc -> org.figuramc.figura.gui.ActionWheel.setEnabled(true));
			ctx.waitTicks(5);
			ctx.takeScreenshot("figura-gui-actionwheel");
			ctx.runOnClient(mc -> org.figuramc.figura.gui.ActionWheel.setEnabled(false));
			log.check("action wheel draws", true);
			ctx.getInput().holdKey(com.mojang.blaze3d.platform.InputConstants.KEY_TAB);
			ctx.waitTicks(5);
			ctx.takeScreenshot("figura-gui-tablist");
			ctx.getInput().releaseKey(com.mojang.blaze3d.platform.InputConstants.KEY_TAB);
			log.check("tab list with portraits draws", true);
			ctx.runOnClient(mc -> {
				mc.debugEntries.setStatus(org.figuramc.figura.FiguraMod.FIGURA_DEBUG_KEY, net.minecraft.client.gui.components.debug.DebugScreenEntryStatus.IN_OVERLAY);
				mc.debugEntries.setOverlayVisible(true);
			});
			ctx.waitTicks(30);
			ctx.takeScreenshot("figura-gui-f3");
			ctx.runOnClient(mc -> mc.debugEntries.setOverlayVisible(false));
			log.check("F3 with Figura lines draws", true);
		} catch (Throwable e) {
			log.fail("action wheel / tab list: " + e);
		}
	}

	/** Average frame rate over a stretch of wall-clock time, from the frame counter in GameRenderer.render. */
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

	private static double fps(ClientGameTestContext ctx, long millis) {
		long until = System.currentTimeMillis() + millis;
		long startFrames = org.figuramc.figura.FiguraMod.frames;
		long start = System.nanoTime();
		// -Pfiguratest.sweep: the camera walks a small circle meanwhile (a step every tick, drawn in between), so
		// nothing is still relative to it; turning alone would not do (entities are placed relative to the camera's
		// position only, its rotation is in the view matrix)
		boolean sweep = Boolean.getBoolean("figuratest.sweep");
		ctx.waitFor(mc -> {
			if (sweep && mc.player != null) {
				double a = (System.nanoTime() - start) / 1e9 * 0.8;
				mc.player.setPos(0.5 + Math.sin(a), mc.player.getY(), 0.5 + 1 - Math.cos(a));
			}
			return System.currentTimeMillis() > until;
		}, 1_000_000);
		return (org.figuramc.figura.FiguraMod.frames - startFrames) / ((System.nanoTime() - start) / 1e9);
	}
}
