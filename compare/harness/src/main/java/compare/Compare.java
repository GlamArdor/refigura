package compare;

import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * One measurement for any Figura build, through reflection only (the builds differ in their API): the gametest's
 * crowd of 24 avatars in the same places, holding a sword and a shield, every other one in a helmet, with the
 * highest trust; the frame rate of the crowd and without avatars, from Minecraft's own counter.
 */
public final class Compare implements ClientModInitializer {
	private static final List<String> lines = new ArrayList<>();

	@Override
	public void onInitializeClient() {
		Thread thread = new Thread(Compare::drive, "figura-compare");
		thread.setDaemon(true);
		thread.start();
	}

	private static void drive() {
		try {
			lines.add("figura " + FabricLoader.getInstance().getModContainer("figura").map(m -> m.getMetadata().getName() + " " + m.getMetadata().getVersion().getFriendlyString()).orElse("MISSING"));
			Minecraft mc = waitForWorld();
			if (mc == null)
				return;
			Thread.sleep(6000);
			on(mc, () -> {
				mc.options.pauseOnLostFocus = false;
				mc.options.framerateLimit().set(260);
				mc.options.enableVsync().set(false);
				mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
				mc.player.connection.sendCommand("time set noon");
				mc.player.connection.sendCommand("gamerule advance_time false");
				mc.player.connection.sendCommand("tp @s 0.5 -60 0.5 0 0");
			});
			Thread.sleep(4000);
			lines.add(String.format(Locale.ROOT, "fps without avatars: %.0f", fps(mc, 6)));
			write();

			Class<?> manager = Class.forName("org.figuramc.figura.avatar.AvatarManager");
			Method set = find(manager, "setAvatarNoFetch", "setAvatar");
			Method loaded = manager.getMethod("getLoadedAvatar", UUID.class);
			Class<?> permissions = Class.forName("org.figuramc.figura.permissions.PermissionManager");
			Class<?> category = Class.forName("org.figuramc.figura.permissions.Permissions$Category");
			Method setDefault = permissions.getMethod("setDefaultFor", UUID.class, category);
			Object max = category.getField("MAX").get(null);
			lines.add("avatars set with " + set.getName());

			Path source = Path.of(System.getProperty("compare.source"));
			List<Path> files;
			try (Stream<Path> s = Files.list(source.resolve("cache").resolve("avatars"))) {
				files = s.filter(p -> p.toString().endsWith(".nbt")).sorted().limit(24).toList();
			}
			List<UUID> ids = new ArrayList<>();
			for (int i = 0; i < files.size(); i++) {
				UUID id = UUID.nameUUIDFromBytes(("figura-test-" + i).getBytes());
				ids.add(id);
				int index = i;
				CompoundTag nbt = NbtIo.readCompressed(files.get(i), NbtAccounter.unlimitedHeap());
				on(mc, () -> {
					RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(id, "Tester" + index));
					player.setId(800000 + index);
					int row = index / 8, col = index % 8;
					player.snapTo(-7 + col * 2 + 0.5, -60, 5.5 + row * 2.5, 180, 0);
					player.yBodyRot = player.yBodyRotO = 180;
					player.yHeadRot = player.yHeadRotO = 180;
					player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
					player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
					if (index % 2 == 0)
						player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
					mc.level.addEntity(player);
					try {
						setDefault.invoke(null, id, max);
						set.invoke(null, id, nbt);
					} catch (ReflectiveOperationException e) {
						throw new RuntimeException(e);
					}
				});
			}
			// loaded and running
			long until = System.currentTimeMillis() + 120_000;
			int ok = 0, errors = 0;
			while (System.currentTimeMillis() < until) {
				ok = 0;
				errors = 0;
				for (UUID id : ids) {
					Object a = loaded.invoke(null, id);
					if (a != null && a.getClass().getField("loaded").getBoolean(a)) {
						ok++;
						if (a.getClass().getField("scriptError").getBoolean(a))
							errors++;
					}
				}
				if (ok == ids.size())
					break;
				Thread.sleep(500);
			}
			lines.add(ok + " of " + ids.size() + " avatars loaded, " + errors + " with script errors");
			Thread.sleep(10000); // scripts' first ticks, JIT
			int rounds = Integer.getInteger("compare.rounds", 3);
			double sum = 0;
			for (int r = 0; r < rounds; r++) {
				double f = fps(mc, 8);
				sum += f;
				lines.add(String.format(Locale.ROOT, "  round %d: %.0f fps", r + 1, f));
				write();
			}
			lines.add(String.format(Locale.ROOT, "fps with 24 avatars: %.0f", sum / rounds));
			mc.execute(() -> Screenshot.grab(mc.gameDirectory, "compare-crowd.png", mc.gameRenderer.mainRenderTarget(), 1, message -> { }));
			Thread.sleep(2000);
			lines.add("done");
			write();
			on(mc, mc::stop);
		} catch (Throwable e) {
			lines.add("driver failed: " + e);
			write();
		}
	}

	private static Method find(Class<?> c, String... names) throws NoSuchMethodException {
		for (String name : names)
			try {
				return c.getMethod(name, UUID.class, CompoundTag.class);
			} catch (NoSuchMethodException ignored) {
			}
		throw new NoSuchMethodException(String.join("/", names));
	}

	/** Average of Minecraft's per-second frame counter over this many seconds (after one to settle). */
	private static double fps(Minecraft mc, int seconds) throws InterruptedException {
		Thread.sleep(1000);
		double sum = 0;
		for (int i = 0; i < seconds; i++) {
			Thread.sleep(1000);
			sum += mc.getFps();
		}
		return sum / seconds;
	}

	private static Minecraft waitForWorld() throws InterruptedException {
		Minecraft mc;
		int waited = 0;
		while ((mc = Minecraft.getInstance()) == null || mc.level == null || mc.player == null) {
			Thread.sleep(1000);
			if (++waited > 240) {
				lines.add("never got into the world");
				write();
				return null;
			}
		}
		return mc;
	}

	private static void on(Minecraft mc, Runnable r) throws InterruptedException {
		mc.execute(r);
		Thread.sleep(50);
	}

	private static void write() {
		try {
			Files.write(Path.of("compare.log"), lines);
		} catch (Exception ignored) {
		}
	}
}
