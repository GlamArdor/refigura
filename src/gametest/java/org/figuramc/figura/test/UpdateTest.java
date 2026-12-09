package org.figuramc.figura.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.figuramc.figura.backend2.ReFiguraUpdater;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * -Pfiguratest.only=update: the updater pretends to be 1.0.0 running from a dummy jar in build/updatetest, checks the
 * real releases and downloads the latest jar next to it under the pending name. The swap runs when this game exits:
 * afterwards build/updatetest holds only the release jar (tools: look at the folder after the run).
 */
final class UpdateTest {
	private UpdateTest() {
	}

	static void run(ClientGameTestContext ctx, TestLog log) {
		try {
			runChecked(ctx, log);
		} catch (Exception e) {
			log.fail("update test: " + e);
		}
	}

	private static void runChecked(ClientGameTestContext ctx, TestLog log) throws Exception {
		Path dir = Path.of(System.getProperty("figuratest.updatedir", "updatetest")).toAbsolutePath();
		Files.createDirectories(dir);
		try (var old = Files.list(dir)) {
			for (Path p : old.toList())
				Files.delete(p);
		}
		Path dummy = dir.resolve("refigura-0.1.6+26.3-refigura.1.0.0.jar");
		Files.writeString(dummy, "old jar");
		System.setProperty(ReFiguraUpdater.TEST_VERSION, "1.0.0");
		System.setProperty(ReFiguraUpdater.TEST_JAR, dummy.toString());
		ReFiguraUpdater.checkNow();
		log.info("    state " + ReFiguraUpdater.state() + ", folder: " + String.join(", ", Files.list(dir).map(p -> p.getFileName() + " " + size(p)).toList()));
		log.check("a newer release found and downloaded", ReFiguraUpdater.state() == ReFiguraUpdater.State.DOWNLOADED);
		boolean pending;
		try (var files = Files.list(dir)) {
			pending = files.anyMatch(p -> p.getFileName().toString().endsWith(".jar.refigura-update"));
		}
		log.check("pending jar next to the running one, not loadable as a mod", pending);
		// the window the title screen shows once the check is over, in Russian (the longest button text)
		ctx.runOnClient(mc -> {
			mc.getLanguageManager().setSelected("ru_ru");
			mc.reloadResourcePacks();
		});
		ctx.waitTicks(100);
		ctx.runOnClient(mc -> mc.gui.setScreen(new net.minecraft.client.gui.screens.TitleScreen()));
		ctx.waitTicks(20);
		String screen = ctx.computeOnClient(mc -> mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
		long buttons = ctx.computeOnClient(mc -> net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(mc.gui.screen()).stream()
				.filter(w -> w.isVisible() && w.getMessage().getString().equals(net.minecraft.network.chat.Component.translatable("figura.refigura.update.stop").getString())).count());
		log.check("update panel on the title screen (" + screen + ", turn off button shown " + buttons + ")", "TitleScreen".equals(screen) && buttons == 1);
		ctx.takeScreenshot("update-panel");
		ctx.runOnClient(mc -> ReFiguraUpdater.showProgressForTest(true));
		ctx.waitTicks(5);
		ctx.takeScreenshot("update-progress");
		ctx.runOnClient(mc -> ReFiguraUpdater.showProgressForTest(false));
		ctx.runOnClient(mc -> mc.gui.setScreen(null));
		ReFiguraUpdater.onJoin();
		ctx.waitTicks(110);
		ctx.takeScreenshot("update-chat");
	}

	private static long size(Path p) {
		try {
			return Files.size(p);
		} catch (Exception e) {
			return -1;
		}
	}
}
