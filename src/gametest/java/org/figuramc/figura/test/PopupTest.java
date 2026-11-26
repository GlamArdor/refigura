package org.figuramc.figura.test;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.Entity;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.gui.PopupMenu;
import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.figura.math.vector.FiguraVec4;
import org.figuramc.figura.utils.MathUtils;

import java.util.Locale;
import java.util.UUID;

/**
 * -Pfiguratest.only=popup: the popup menu over a player looked at. The key is held through its key mapping, the
 * way the player holds it; the menu must pick that player and be drawn above them.
 */
final class PopupTest {
	private static final UUID OTHER = UUID.nameUUIDFromBytes("figura-test-popup".getBytes());

	private PopupTest() {
	}

	static void run(ClientGameTestContext ctx, TestLog log) {
		ctx.runOnClient(mc -> {
			RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(OTHER, "Popup"));
			player.setId(810300);
			player.snapTo(0.5, -60, 4.5, 180, 0);
			player.yBodyRot = player.yBodyRotO = player.yHeadRot = player.yHeadRotO = 180;
			mc.level.addEntity(player);
			mc.player.snapTo(0.5, -60, 0.5, 0, 10);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
		});
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> Configs.POPUP_BUTTON.keyBind.setDown(true));
		ctx.waitTicks(10);
		String info = ctx.computeOnClient(mc -> {
			Entity picked = FiguraMod.extendedPickEntity;
			Entity target = mc.level.getEntity(810300);
			FiguraVec3 above = FiguraVec3.fromVec3(target.position()).add(0, target.getBbHeight() + 0.1, 0);
			FiguraVec4 screen = MathUtils.worldToScreenSpace(above);
			FiguraVec4 behind = MathUtils.worldToScreenSpace(FiguraVec3.fromVec3(mc.player.position()).add(0, 1.5, -4));
			return String.format(Locale.ROOT, "behind z %.4f, picked %s, popup entity %s, enabled %s, key down %s, screen x %.2f y %.2f z %.4f dist %.1f", behind.z,
					picked == null ? "none" : picked.getName().getString(), PopupMenu.getEntityId(), PopupMenu.isEnabled(),
					Configs.POPUP_BUTTON.keyBind.isDown(), screen.x, screen.y, screen.z, screen.w);
		});
		log.info("  " + info);
		ctx.takeScreenshot("popup-held");
		ctx.runOnClient(mc -> Configs.POPUP_BUTTON.keyBind.setDown(false));
		ctx.waitTicks(5);
		log.check("popup menu picks the player looked at", info.contains("popup entity " + OTHER));
		// worldToScreenSpace keeps the old z: above 1 in front of the camera, below behind it (scripts test z > 1)
		double front = Double.parseDouble(info.replaceAll(".* z ([-0-9.]+) dist.*", "$1"));
		double back = Double.parseDouble(info.replaceAll("^behind z ([-0-9.]+),.*", "$1"));
		log.check("worldToScreenSpace z: " + front + " in front, " + back + " behind", front > 1 && back < 1);
	}
}
