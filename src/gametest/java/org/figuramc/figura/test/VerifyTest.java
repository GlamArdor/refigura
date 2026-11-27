package org.figuramc.figura.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.player.RemotePlayer;
import org.figuramc.figura.model.rendering.ImmediateFiguraRenderer;
import org.figuramc.figura.model.rendering.RenderShortcuts;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * -Pfiguratest.only=verify: the crowd walks to and fro, turns, looks around and jumps while the camera circles it,
 * and every shortcut that has a slow way next to it does both in the same frame and compares them: the pivots-only
 * pass through the pivot children against the one through all children, copied static batches against worked
 * out ones (bit for bit). Counts of checks and of differences are the result.
 */
final class VerifyTest {
    private VerifyTest() {
    }

    static void run(ClientGameTestContext ctx, TestLog log, List<UUID> ids) {
        int ticks = Integer.getInteger("figuratest.verifyticks", 400);
        ctx.runOnClient(mc -> {
            ImmediateFiguraRenderer.pivotVerify = true;
            ImmediateFiguraRenderer.readVerify = true;
            ImmediateFiguraRenderer.READ_CHECKS.reset();
            ImmediateFiguraRenderer.READ_MISMATCHES.reset();
            org.figuramc.figura.model.FiguraModelPart.FIRST_READS.reset();
            ImmediateFiguraRenderer.staticVerify = true;
            ImmediateFiguraRenderer.PIVOT_CHECKS.reset();
            ImmediateFiguraRenderer.PIVOT_MISMATCHES.reset();
            ImmediateFiguraRenderer.STATIC_HITS.reset();
            ImmediateFiguraRenderer.STATIC_MISMATCHES.reset();
            ImmediateFiguraRenderer.STATIC_BATCHES.reset();
            RenderShortcuts.DRAWS_FOUND.reset();
        });
        long frames0 = org.figuramc.figura.FiguraMod.frames;
        long[] hits = new long[2];
        for (int t = 0; t < ticks; t++) {
            int tick = t;
            ctx.runOnClient(mc -> {
                for (int i = 0; i < ids.size(); i++) {
                    if (!(mc.level.getEntity(800000 + i) instanceof RemotePlayer p))
                        continue;
                    int row = i / 8, col = i % 8;
                    // half the crowd stands (static parts hit), the other half walks, turns and jumps
                    boolean moving = i % 2 == 1 && tick > ticks / 4;
                    double x = -7 + col * 2 + 0.5 + (moving ? Math.sin(tick * 0.12 + i) * 0.6 : 0);
                    double y = -60 + (moving && (tick + i * 7) % 50 < 6 ? Math.sin(((tick + i * 7) % 50) / 6.0 * Math.PI) * 0.7 : 0);
                    float yaw = 180 + (moving ? (float) Math.sin(tick * 0.05 + i) * 90 : 0);
                    p.setOldPosAndRot();
                    p.setPos(x, y, 5.5 + row * 2.5);
                    p.setYRot(yaw);
                    p.yBodyRot = yaw;
                    p.yHeadRot = yaw + (moving ? (float) Math.sin(tick * 0.2 + i) * 40 : 0);
                    p.setXRot(moving ? (float) Math.sin(tick * 0.1) * 30 : 0);
                }
                // the camera: still for the first quarter, then circling the crowd
                if (mc.player != null && tick > ticks / 4) {
                    double a = tick * 0.02;
                    mc.player.snapTo(0.5 + Math.sin(a) * 4, -60, 3 - Math.cos(a) * 2, (float) (180 - Math.toDegrees(a) * 0.5), 10);
                }
            });
            ctx.waitTick();
            if (tick == ticks / 4 - 1 || tick == ticks - 1) {
                // how many batches the static cache copied: the still first quarter, and the moving rest
                long[] c = ctx.computeOnClient(mc -> new long[]{ImmediateFiguraRenderer.STATIC_HITS.sum(), ImmediateFiguraRenderer.STATIC_BATCHES.sum()});
                log.info(String.format(Locale.ROOT, "  %s: %d of %d batches copied (%.1f%%)", tick < ticks / 2 ? "crowd and camera still" : "half the crowd and the camera moving",
                        c[0] - hits[0], c[1] - hits[1], 100.0 * (c[0] - hits[0]) / Math.max(1, c[1] - hits[1])));
                hits[0] = c[0];
                hits[1] = c[1];
            }
        }
        long frames = org.figuramc.figura.FiguraMod.frames - frames0;
        long[] r = ctx.computeOnClient(mc -> {
            ImmediateFiguraRenderer.pivotVerify = false;
            ImmediateFiguraRenderer.staticVerify = false;
            ImmediateFiguraRenderer.readVerify = false;
            return new long[]{ImmediateFiguraRenderer.READ_CHECKS.sum(), ImmediateFiguraRenderer.READ_MISMATCHES.sum(), org.figuramc.figura.model.FiguraModelPart.FIRST_READS.sum(),
                    ImmediateFiguraRenderer.PIVOT_CHECKS.sum(), ImmediateFiguraRenderer.PIVOT_MISMATCHES.sum(),
                    ImmediateFiguraRenderer.STATIC_HITS.sum(), ImmediateFiguraRenderer.STATIC_MISMATCHES.sum(), RenderShortcuts.DRAWS_FOUND.sum()};
        });
        log.info(String.format(Locale.ROOT, "verify: %d ticks, %d frames; earlier draws found by vanilla's search %d; parts read the first time %d", ticks, frames, r[7], r[2]));
        log.check("matrix passes along read paths: " + r[0] + " followed by a full one, " + r[1] + " differ for the read parts and pivots", r[0] > 0 && r[1] == 0);
        r = java.util.Arrays.copyOfRange(r, 3, r.length);
        log.check("pivots-only passes: " + r[0] + " made both ways, " + r[1] + " differ", r[0] > 0 && r[1] == 0);
        // copied batches go in as their bytes from last time: the same segments encoded from the ints, compared
        ctx.runOnClient(mc -> {
            org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.ENCODE_CHECKS.reset();
            org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.ENCODE_MISMATCHES.reset();
            org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.encodeVerify = true;
        });
        for (int t = 0; t < ticks / 2; t++) {
            int tick = t;
            ctx.runOnClient(mc -> {
                for (int i = 1; i < ids.size(); i += 2)
                    if (mc.level.getEntity(800000 + i) instanceof RemotePlayer p) {
                        p.setOldPosAndRot();
                        float yaw = 180 + (float) Math.sin(tick * 0.07 + i) * 60;
                        p.setYRot(yaw);
                        p.yBodyRot = yaw;
                    }
            });
            ctx.waitTick();
        }
        long[] enc = ctx.computeOnClient(mc -> {
            org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.encodeVerify = false;
            return new long[]{org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.ENCODE_CHECKS.sum(),
                    org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.ENCODE_MISMATCHES.sum()};
        });
        if (org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.firstMismatch != null)
            log.info("  first: " + org.figuramc.figura.model.rendering.buffer.RecordingBufferSource.firstMismatch);
        log.check("encoded static batches: " + enc[0] + " segments encoded both ways, " + enc[1] + " differ", enc[0] > 0 && enc[1] == 0);
        log.check("static parts: " + r[2] + " copied batches worked out again, " + r[3] + " differ", r[2] > 0 && r[3] == 0);
    }
}
