package org.figuramc.figura.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.avatar.CrowdControl;
import org.figuramc.figura.config.Configs;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The adaptive crowd budget (1.5.2) on the test crowd: with a target the machine cannot reach, the budget shrinks
 * and far, expensive avatars are thinned first, then hidden; nobody within 8 blocks is touched; states do not
 * flicker; with a target easily reached everyone comes back, one step at a time after the hold.
 */
final class AdaptiveCrowdTest {
    private AdaptiveCrowdTest() {
    }

    private record Sample(double fps, int shown, int thin, int hidden, double budget) {
    }

    static void run(ClientGameTestContext ctx, TestLog log, List<UUID> ids) {
        ctx.runOnClient(mc -> {
            CrowdControl.reset();
            Configs.CROWD_CONTROL.value = true;
            Configs.CROWD_ADAPTIVE.value = false;
        });
        ctx.waitTicks(60);
        double free = fps(ctx, 4000);
        log.info(String.format(Locale.ROOT, "  adaptive off: %.0f fps", free));

        // a target out of reach: the budget has to shrink as far as the rules allow
        int unreachable = (int) Math.max(free * 3, 600);
        ctx.runOnClient(mc -> {
            Configs.CROWD_TARGET_FPS.value = unreachable;
            Configs.CROWD_ADAPTIVE.value = true;
        });
        Map<UUID, Integer> changes = new HashMap<>();
        Map<UUID, Integer> last = new HashMap<>();
        boolean nearTouched = false;
        int maxThin = 0, maxHidden = 0;
        Sample end = null;
        for (int second = 0; second < 16; second++) {
            double f = fps(ctx, 1000);
            Sample s = sample(ctx, f);
            end = s;
            maxThin = Math.max(maxThin, s.thin);
            maxHidden = Math.max(maxHidden, s.hidden);
            Map<UUID, double[]> states = states(ctx, ids);
            for (Map.Entry<UUID, double[]> e : states.entrySet()) {
                int state = (int) e.getValue()[1];
                Integer before = last.put(e.getKey(), state);
                if (before != null && before != state)
                    changes.merge(e.getKey(), 1, Integer::sum);
                if (e.getValue()[0] < 8 - 0.5 && state != 0)
                    nearTouched = true;
            }
            if (second % 4 == 3)
                log.info(String.format(Locale.ROOT, "    %2d s: %.0f fps, %d shown (%d thinned), %d hidden, budget %.2f ms", second + 1, s.fps, s.shown, s.thin, s.hidden, s.budget));
        }
        log.check("unreachable target: avatars thinned (" + maxThin + ") and hidden (" + maxHidden + ")", maxThin > 0 && maxHidden > 0);
        log.check("avatars within 8 blocks never thinned or hidden", !nearTouched);
        int worst = changes.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        // full -> thin -> hidden is two changes; more means flickering while nothing changed
        log.check("no flickering: at most 2 state changes per avatar in 16 s (worst " + worst + ")", worst <= 2);
        double limited = end == null ? 0 : end.fps;
        log.info(String.format(Locale.ROOT, "  adaptive, target %d: %.0f fps with %d avatars thinned, %d hidden (off: %.0f)", unreachable, limited, end.thin, end.hidden, free));

        // a target a quarter above what the full crowd gets: only some avatars should need to give way
        int moderate = (int) (free * 1.25);
        ctx.runOnClient(mc -> {
            CrowdControl.reset();
            Configs.CROWD_TARGET_FPS.value = moderate;
        });
        Sample m = null;
        for (int second = 0; second < 12; second++)
            m = sample(ctx, fps(ctx, 1000));
        log.info(String.format(Locale.ROOT, "  adaptive, target %d: %.0f fps with %d avatars thinned, %d hidden (off: %.0f)", moderate, m.fps, m.thin, m.hidden, free));

        // an easy target: everyone comes back (hidden -> thin -> full, each after the hold, budget growing meanwhile)
        ctx.runOnClient(mc -> Configs.CROWD_TARGET_FPS.value = 20);
        int seconds = 0;
        Sample back = null;
        for (; seconds < 40; seconds++) {
            back = sample(ctx, fps(ctx, 1000));
            if (back.thin == 0 && back.hidden == 0)
                break;
        }
        log.check("easy target: all avatars back in full (" + (seconds + 1) + " s)", back != null && back.thin == 0 && back.hidden == 0);

        ctx.runOnClient(mc -> {
            Configs.CROWD_ADAPTIVE.value = false;
            Configs.CROWD_TARGET_FPS.value = 60;
            CrowdControl.reset();
        });
    }

    private static Sample sample(ClientGameTestContext ctx, double fps) {
        return ctx.computeOnClient(mc -> new Sample(fps, CrowdControl.shownCount(), CrowdControl.thinCount(), CrowdControl.hiddenCount(), CrowdControl.budgetMillis()));
    }

    /** Per avatar: distance to the camera and state (0 full, 1 thin, 2 hidden). */
    private static Map<UUID, double[]> states(ClientGameTestContext ctx, List<UUID> ids) {
        return ctx.computeOnClient(mc -> {
            Map<UUID, double[]> map = new HashMap<>();
            Vec3 camera = mc.gameRenderer.mainCamera().position();
            for (UUID id : ids) {
                Avatar a = AvatarManager.getLoadedAvatar(id);
                Player p = mc.level.getPlayerByUUID(id);
                if (a == null || p == null)
                    continue;
                double distance = p.position().add(0, p.getBbHeight() * 0.5, 0).distanceTo(camera);
                int state = CrowdControl.isHidden(a) ? 2 : CrowdControl.isThin(a) ? 1 : 0;
                map.put(id, new double[]{distance, state});
            }
            return map;
        });
    }

    private static double fps(ClientGameTestContext ctx, long millis) {
        long until = System.currentTimeMillis() + millis;
        long startFrames = org.figuramc.figura.FiguraMod.frames;
        long start = System.nanoTime();
        ctx.waitFor(mc -> System.currentTimeMillis() > until, 1_000_000);
        return (org.figuramc.figura.FiguraMod.frames - startFrames) / ((System.nanoTime() - start) / 1e9);
    }
}
