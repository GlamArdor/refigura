package fullrun;

import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.permissions.PermissionManager;
import org.figuramc.figura.permissions.Permissions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/** In the full profile: the player's own avatar, a dozen other avatars, screenshots, frame rate, then quit. */
public final class FiguraFullRun implements ClientModInitializer {
	private static final List<String> lines = new ArrayList<>();

	@Override
	public void onInitializeClient() {
		Thread thread = new Thread(FiguraFullRun::drive, "figura-fullrun");
		thread.setDaemon(true);
		thread.start();
	}

	private static void drive() {
		try {
			lines.add("mods loaded: " + FabricLoader.getInstance().getAllMods().size());
			lines.add("figura " + FabricLoader.getInstance().getModContainer("figura").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("MISSING"));
			write();
			Minecraft mc = waitForWorld();
			if (mc == null)
				return;
			lines.add("in the world");
			Thread.sleep(8000);
			Path source = Path.of(System.getProperty("figuratest.source"));

			on(mc, () -> {
				mc.options.framerateLimit().set(260);
				mc.options.enableVsync().set(false);
				mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
				mc.player.connection.sendCommand("time set noon");
			});
			Thread.sleep(3000);
			lines.add(String.format(Locale.ROOT, "fps without avatars: %.0f", fps(5000)));

			Path own = source.resolve("avatars").resolve("Пупик в чёрном пальто");
			on(mc, () -> AvatarManager.loadLocalAvatar(own));
			long loadStart = System.currentTimeMillis();
			Thread.sleep(6000);
			Avatar mine = AvatarManager.getLoadedAvatar(mc.player.getUUID());
			while ((mine == null || !mine.loaded) && System.currentTimeMillis() - loadStart < 120_000) {
				Thread.sleep(500);
				mine = AvatarManager.getLoadedAvatar(mc.player.getUUID());
			}
			lines.add("own avatar ready after " + (System.currentTimeMillis() - loadStart) + " ms");
			lines.add("own avatar: " + (mine == null ? "none" : mine.name + " loaded=" + mine.loaded + " error=" + mine.scriptError));
			if (mine != null && !mine.loaded) {
				// stuck: every thread's stack, to see what the avatar loader waits for
				for (var e : Thread.getAllStackTraces().entrySet()) {
					lines.add("THREAD " + e.getKey().getName() + " " + e.getKey().getState());
					for (StackTraceElement el : e.getValue())
						lines.add("    at " + el);
				}
				write();
			}

			List<Path> cached;
			try (Stream<Path> files = Files.list(source.resolve("cache").resolve("avatars"))) {
				cached = files.filter(p -> p.toString().endsWith(".nbt")).sorted().skip(24).limit(12).toList();
			}
			List<UUID> ids = new ArrayList<>();
			for (int i = 0; i < cached.size(); i++) {
				Path file = cached.get(i);
				UUID id = UUID.nameUUIDFromBytes(("fullrun-" + i).getBytes());
				ids.add(id);
				int index = i;
				CompoundTag nbt = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
				on(mc, () -> {
					RemotePlayer p = new RemotePlayer(mc.level, new GameProfile(id, "Guest" + index));
					p.setId(810000 + index);
					double angle = mc.player.getYRot() * Math.PI / 180;
					double fx = -Math.sin(angle), fz = Math.cos(angle);
					double side = (index % 6 - 2.5) * 1.6, ahead = 4 + (index / 6) * 2.5;
					p.snapTo(mc.player.getX() + fx * ahead - fz * side, mc.player.getY(), mc.player.getZ() + fz * ahead + fx * side, mc.player.getYRot() + 180, 0);
					p.yBodyRot = p.yBodyRotO = p.yHeadRot = p.yHeadRotO = mc.player.getYRot() + 180;
					mc.level.addEntity(p);
					PermissionManager.setDefaultFor(id, Permissions.Category.MAX);
					AvatarManager.setAvatarNoFetch(id, nbt);
				});
			}
			Thread.sleep(10000);
			int ok = 0;
			for (int i = 0; i < ids.size(); i++) {
				Avatar a = AvatarManager.getLoadedAvatar(ids.get(i));
				boolean good = a != null && a.loaded && a.renderer != null && !a.scriptError;
				if (good) ok++;
				else lines.add("  avatar " + cached.get(i).getFileName() + ": " + (a == null ? "none" : "error " + (a.errorText == null ? "" : a.errorText.getString())));
			}
			lines.add(ok + " of " + ids.size() + " guest avatars run");
			lines.add(String.format(Locale.ROOT, "fps with avatars: %.0f", fps(6000)));
			shot(mc, "figura-fullrun-crowd.png");
			on(mc, () -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
			Thread.sleep(2000);
			shot(mc, "figura-fullrun-back.png");
			on(mc, () -> mc.options.setCameraType(CameraType.FIRST_PERSON));
			Thread.sleep(1500);
			shot(mc, "figura-fullrun-firstperson.png");
			lines.add("still running");
			write();
			on(mc, mc::stop);
		} catch (Throwable e) {
			lines.add("driver failed: " + e);
			write();
		}
	}

	private static Minecraft waitForWorld() throws InterruptedException {
		Minecraft mc;
		int waited = 0;
		while ((mc = Minecraft.getInstance()) == null || mc.level == null || mc.player == null) {
			Thread.sleep(1000);
			waited++;
			if (waited == 25 && mc != null && mc.level == null) {
				Minecraft c = mc;
				c.execute(() -> {
					c.gui.setScreen(new net.minecraft.client.gui.screens.TitleScreen());
					c.createWorldOpenFlows().openWorld("New World", () -> { });
				});
			}
			if (waited > 240) {
				lines.add("never got into the world");
				write();
				return null;
			}
		}
		return mc;
	}

	private static double fps(long millis) throws InterruptedException {
		long frames = FiguraMod.frames;
		long start = System.nanoTime();
		Thread.sleep(millis);
		return (FiguraMod.frames - frames) / ((System.nanoTime() - start) / 1e9);
	}

	private static void on(Minecraft mc, Runnable r) throws InterruptedException {
		mc.execute(r);
		Thread.sleep(50);
	}

	private static void shot(Minecraft mc, String name) throws InterruptedException {
		mc.execute(() -> Screenshot.grab(mc.gameDirectory, name, mc.gameRenderer.mainRenderTarget(), 1, message -> { }));
		Thread.sleep(1500);
	}

	private static void write() {
		try {
			Files.write(Path.of("fullrun.log"), lines);
		} catch (Exception ignored) {
		}
	}
}
