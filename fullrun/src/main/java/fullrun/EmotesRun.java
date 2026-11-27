package fullrun;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.figuramc.figura.avatar.GuiPreviews;

import java.util.List;
import java.util.Locale;

/**
 * -Pemotes: Emotecraft's emote wheel opened from inside the game, with the player's own avatar on: frame rate
 * without the wheel, with the previews as Emotecraft draws them (skin) and with GuiPreviews (the avatar), first
 * with the slots as configured (icons where an emote has one), then with a live model in every slot (Emote
 * Tweaks' slot look "skin", Emotecraft's icons off). Shots figura-emotes-*.png in the run's screenshots folder.
 */
final class EmotesRun {
	static void run(Minecraft mc, List<String> lines) throws Exception {
		Class<?> screen = Class.forName("io.github.kosmx.emotes.arch.screen.ingame.FastMenuScreen");
		Thread.sleep(2000);
		long[] thread = new long[1];
		FiguraFullRun.on(mc, () -> thread[0] = Thread.currentThread().threadId());
		Thread.sleep(200);
		renderThread = thread[0];
		lines.add(measure("without the wheel", 5000));
		for (boolean allLive : new boolean[]{false, true}) {
			if (allLive && !everySlotLive(lines))
				break;
			String slots = allLive ? "every slot a model" : "slots as configured";
			for (boolean on : new boolean[]{false, true}) {
				GuiPreviews.enabled = on;
				FiguraFullRun.on(mc, () -> {
					try {
						mc.gui.setScreen((Screen) screen.getConstructor(Screen.class).newInstance((Screen) null));
					} catch (Exception e) {
						throw new RuntimeException(e);
					}
				});
				Thread.sleep(3000);
				String result = measure("wheel open, " + slots + ", " + (on ? "avatar" : "skin"), 6000);
				FiguraFullRun.shot(mc, "figura-emotes-" + (allLive ? "all-" : "") + (on ? "avatar" : "skin") + ".png");
				lines.add(result);
				FiguraFullRun.on(mc, () -> mc.gui.setScreen(null));
				Thread.sleep(1500);
				FiguraFullRun.write();
			}
		}
		GuiPreviews.enabled = true;
	}

	private static long renderThread;

	/** Frame rate and the game thread's CPU time per frame (the second does not depend on a frame cap). */
	private static String measure(String what, long millis) throws InterruptedException {
		java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
		long cpu0 = bean.getThreadCpuTime(renderThread), frames0 = org.figuramc.figura.FiguraMod.frames, t0 = System.nanoTime();
		Thread.sleep(millis);
		long frames = Math.max(1, org.figuramc.figura.FiguraMod.frames - frames0);
		double fps = frames / ((System.nanoTime() - t0) / 1e9);
		double cpu = (bean.getThreadCpuTime(renderThread) - cpu0) / 1e6 / frames;
		return String.format(Locale.ROOT, "%s: %.0f fps, game thread %.2f ms CPU per frame", what, fps, cpu);
	}

	/** Emote Tweaks' slot look "skin" and Emotecraft's "show icons if possible" off, for this run only (not saved). */
	private static boolean everySlotLive(List<String> lines) {
		try {
			Class<?> config = Class.forName("com.glamardor.emotetweaks.Config");
			Object tweaks = config.getMethod("get").invoke(null);
			Class<?> look = Class.forName("com.glamardor.emotetweaks.Config$SlotLook");
			config.getField("slotLook").set(tweaks, look.getField("SKIN").get(null));
		} catch (ClassNotFoundException e) {
			// no Emote Tweaks
		} catch (Exception e) {
			lines.add("Emote Tweaks slot look not set: " + e);
			return false;
		}
		try {
			Object emotes = Class.forName("io.github.kosmx.emotes.PlatformTools").getMethod("getConfig").invoke(null);
			Object entry = emotes.getClass().getField("showIconsIfPossible").get(emotes);
			entry.getClass().getMethod("set", Object.class).invoke(entry, Boolean.FALSE);
		} catch (Exception e) {
			lines.add("Emotecraft icons not turned off: " + e);
			return false;
		}
		return true;
	}
}
