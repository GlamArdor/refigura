package org.figuramc.figura.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.CameraType;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.lua.api.ping.PingArg;
import org.figuramc.figura.model.FiguraModelPart;
import org.figuramc.figura.model.rendering.RenderShortcuts;
import org.figuramc.luaj.vm2.LuaValue;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * -Pfiguratest.only=ping -Pfiguratest.ping=<avatar folder> -Pfiguratest.pingname=<ping> [-Pfiguratest.pingpart=<part name>]:
 * the own avatar from the front, the ping run with true and then false, a screenshot each, with the fork's shortcuts and without.
 */
final class PingToggleTest {
	private PingToggleTest() {
	}

	private static String findTag(net.minecraft.nbt.CompoundTag tag, String name) {
		if (name.equals(tag.getStringOr("name", "")))
			return tag.toString();
		for (net.minecraft.nbt.Tag c : tag.getListOrEmpty("chld")) {
			String r = findTag((net.minecraft.nbt.CompoundTag) c, name);
			if (r != null)
				return r;
		}
		return null;
	}

	private static void markChildren(net.minecraft.nbt.CompoundTag tag, String name) {
		for (net.minecraft.nbt.Tag c : tag.getListOrEmpty("chld")) {
			net.minecraft.nbt.CompoundTag child = (net.minecraft.nbt.CompoundTag) c;
			if (name.equals(tag.getStringOr("name", "")))
				child.putBoolean("vsb", false);
			markChildren(child, name);
		}
	}

	static void run(ClientGameTestContext ctx, TestLog log) {
		Path dir = Path.of(System.getProperty("figuratest.ping"));
		String ping = System.getProperty("figuratest.pingname");
		String partName = System.getProperty("figuratest.pingpart", "");
		if (!Files.isDirectory(dir)) {
			log.fail("no avatar folder " + dir);
			return;
		}
		ctx.runOnClient(mc -> AvatarManager.loadLocalAvatar(dir));
		ctx.waitFor(mc -> {
			Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
			return a != null && a.loaded && a.luaRuntime != null;
		}, 1200);
		if (System.getProperty("figuratest.pingold") != null) {
			// the avatar as ReFigura before 1.5.22 built it: children of a hidden group hidden themselves too
			ctx.runOnClient(mc -> {
				net.minecraft.nbt.CompoundTag nbt = AvatarManager.getLoadedAvatar(mc.player.getUUID()).nbt.copy();
				markChildren(nbt.getCompoundOrEmpty("models"), partName);
				AvatarManager.setAvatarNoFetch(mc.player.getUUID(), nbt);
			});
			ctx.waitFor(mc -> {
				Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
				return a != null && a.loaded && a.luaRuntime != null;
			}, 1200);
			ctx.waitTicks(20);
		}
		log.info("nbt of " + partName + ": " + ctx.computeOnClient(mc -> findTag(AvatarManager.getLoadedAvatar(mc.player.getUUID()).nbt.getCompoundOrEmpty("models"), partName)));
		ctx.runOnClient(mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		ctx.waitTicks(40);
		for (boolean shortcuts : new boolean[]{true, false}) {
			ctx.runOnClient(mc -> RenderShortcuts.on = shortcuts);
			for (boolean state : new boolean[]{true, false, true}) {
				String res = ctx.computeOnClient(mc -> {
					Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
					int id = (ping.hashCode() + 1) * 31; // as PingAPI
					if (!ping.equals(a.luaRuntime.ping.getName(id)))
						return "no ping " + ping;
					a.runPing(id, new PingArg(LuaValue.valueOf(state)).toByteArray());
					return "ran";
				});
				ctx.waitTicks(30);
				String info = ctx.computeOnClient(mc -> {
					Avatar a = AvatarManager.getLoadedAvatar(mc.player.getUUID());
					StringBuilder sb = new StringBuilder(a.scriptError ? "ERROR " + (a.errorText == null ? "?" : a.errorText.getString()) : "ok");
					java.util.ArrayDeque<FiguraModelPart> todo = new java.util.ArrayDeque<>();
					todo.add(a.renderer.root);
					while (!todo.isEmpty()) {
						FiguraModelPart p = todo.poll();
						todo.addAll(p.children);
						if (p.name.equals(partName))
							sb.append(" | ").append(p.name).append(" visible=").append(p.getVisible()).append(" children=").append(p.children.size());
					}
					return sb.toString();
				});
				log.info("shortcuts " + shortcuts + " " + ping + "(" + state + "): " + res + "; " + info);
				ctx.takeScreenshot("ping-" + ping + "-" + state + (shortcuts ? "" : "-noshortcuts"));
			}
		}
		ctx.runOnClient(mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
	}
}
