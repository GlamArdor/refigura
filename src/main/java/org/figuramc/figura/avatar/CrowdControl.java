package org.figuramc.figura.avatar;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.figuramc.figura.config.Configs;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides once per tick whose avatars are shown in a crowd (from the Figura Performance add-on).
 * <p>
 * The decision is blunt on purpose: an avatar is either shown exactly as it is, or not at all. Thinning
 * scripts or animations of a visible avatar was tried and made bodies jerky while saving little; most of an
 * avatar's cost is the work around it (vanilla model edits, layers, nameplate), which only hiding avoids.
 * Hidden avatars look like panic mode to the rest of Figura (see AvatarManager.getAvatar).
 */
public final class CrowdControl {
    private static final Set<UUID> HIDDEN = ConcurrentHashMap.newKeySet();
    private static int budget = Integer.MAX_VALUE;
    private static long secondStart = System.nanoTime();
    private static long framesAtSecondStart;
    private static int fps = 60;
    private static int shown, hidden;

    private CrowdControl() {
    }

    public static boolean isHidden(Avatar avatar) {
        return avatar != null && !HIDDEN.isEmpty() && HIDDEN.contains(avatar.owner);
    }

    public static int shownCount() {
        return shown;
    }

    public static int hiddenCount() {
        return hidden;
    }

    /** Adaptive mode: one more avatar while there is headroom over the target frame rate, one fewer under it. */
    public static void onFrame(long frames) {
        long now = System.nanoTime();
        if (now - secondStart < 1_000_000_000L)
            return;
        fps = (int) ((frames - framesAtSecondStart) * 1e9 / (now - secondStart));
        secondStart = now;
        framesAtSecondStart = frames;
        int ceiling = Configs.CROWD_MAX_AVATARS.value;
        if (!Configs.CROWD_ADAPTIVE.value) {
            budget = ceiling;
            return;
        }
        budget = Math.min(budget, ceiling);
        int target = Configs.CROWD_TARGET_FPS.value;
        if (fps < target * 0.95f)
            budget = Math.max(2, budget - 1);
        else if (fps > target * 1.15f)
            budget = Math.min(ceiling, budget + 1);
    }

    public static void onTick(Minecraft mc) {
        ClientLevel level = mc.level;
        if (!Configs.CROWD_CONTROL.value || level == null || mc.player == null) {
            HIDDEN.clear();
            shown = hidden = 0;
            return;
        }

        Camera camera = mc.gameRenderer.mainCamera();
        Vec3 cameraPos = camera.position();
        Vec3 look = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
        UUID self = mc.player.getUUID();
        double maxDistance = Configs.CROWD_DISTANCE.value;
        boolean skipBehind = Configs.CROWD_SKIP_BEHIND.value;

        Map<UUID, Player> players = new HashMap<>();
        for (Player player : level.players())
            players.put(player.getUUID(), player);

        record Row(UUID owner, double distance, boolean inFront) {
        }
        List<Row> rows = new ArrayList<>();
        for (Avatar avatar : AvatarManager.getLoadedAvatars()) {
            UUID owner = avatar.owner;
            if (owner == null || owner.equals(self))
                continue;
            Entity entity = players.get(owner);
            if (entity == null) {
                HIDDEN.remove(owner);
                continue;
            }
            Vec3 toEntity = entity.position().add(0, entity.getBbHeight() * 0.5, 0).subtract(cameraPos);
            double distance = toEntity.length();
            // a wide cone so avatars do not pop while turning; very close ones always count
            boolean inFront = distance < 6 || look.dot(toEntity.scale(1 / distance)) > 0.1;
            rows.add(new Row(owner, distance, inFront));
        }
        rows.sort(Comparator.comparingDouble(Row::distance));

        int allowance = Math.min(budget, Configs.CROWD_MAX_AVATARS.value);
        int rank = 0, hiddenNow = 0;
        for (Row row : rows) {
            boolean hide = row.distance > maxDistance || rank >= allowance || (skipBehind && !row.inFront);
            if (hide) {
                HIDDEN.add(row.owner);
                hiddenNow++;
            } else {
                HIDDEN.remove(row.owner);
                rank++;
            }
        }
        shown = rank;
        hidden = hiddenNow;
    }
}
