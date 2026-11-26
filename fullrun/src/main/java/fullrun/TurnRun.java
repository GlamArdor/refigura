package fullrun;

import net.minecraft.client.Minecraft;
import org.figuramc.figura.avatar.CrowdControl;

import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * -Pturn: the guests stand in front; the player turns away for a second, then back at a random moment between two
 * ticks, like a quick mouse turn. Counts draws of guests whose avatar was still hidden as "behind the camera"
 * (shown as their vanilla skin), with CrowdControl's per-frame reveal and without it.
 */
final class TurnRun {
	static void run(Minecraft mc, List<String> lines, List<UUID> ids) throws Exception {
		float front = mc.player.getYRot();
		Random random = new Random(1);
		for (boolean reveal : new boolean[]{false, true}) {
			CrowdControl.revealOnTurn = reveal;
			long draws = 0;
			int turns = 0;
			for (int i = 0; i < 12; i++) {
				FiguraFullRun.on(mc, () -> mc.player.setYRot(front + 180));
				Thread.sleep(1000);
				Thread.sleep(random.nextInt(50));
				long before = CrowdControl.behindDraws;
				mc.execute(() -> mc.player.setYRot(front));
				Thread.sleep(300);
				long after = CrowdControl.behindDraws - before;
				draws += after;
				if (after > 0)
					turns++;
			}
			lines.add((reveal ? "with" : "without") + " the per-frame reveal: " + turns + " of 12 turns showed a vanilla skin, " + draws + " draws in all");
			FiguraFullRun.write();
		}
		CrowdControl.revealOnTurn = true;
	}
}
