package org.figuramc.figura.avatar;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.gui.FiguraToast;
import org.figuramc.figura.model.rendering.nodeRenderer.FiguraSubmitter;
import org.figuramc.figura.permissions.PermissionManager;
import org.figuramc.figura.permissions.PermissionPack;
import org.figuramc.figura.permissions.Permissions;
import org.figuramc.figura.utils.FiguraText;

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
    // drawing time per avatar over the last second, for the F3 screen
    private static final Map<UUID, Long> costAtSecondStart = new HashMap<>();
    private static volatile List<Cost> costs = List.of();
    private static volatile double totalCost;

    public record Cost(UUID owner, double millisPerFrame) {
    }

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
        measureCosts(frames - framesAtSecondStart);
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

    private static void measureCosts(long frames) {
        if (frames <= 0)
            return;
        List<Cost> list = new ArrayList<>();
        double total = 0;
        for (Map.Entry<UUID, long[]> entry : FiguraSubmitter.COST.entrySet()) {
            long now = entry.getValue()[0];
            Long before = costAtSecondStart.put(entry.getKey(), now);
            long spent = before == null || before > now ? 0 : now - before;
            if (spent == 0)
                continue;
            double ms = spent / 1e6 / frames;
            total += ms;
            list.add(new Cost(entry.getKey(), ms));
        }
        list.sort(Comparator.comparingDouble(Cost::millisPerFrame).reversed());
        costs = List.copyOf(list);
        totalCost = total;
    }

    /** Avatars that were drawn during the last second, the most expensive first. */
    public static List<Cost> costs() {
        return costs;
    }

    public static double totalCost() {
        return totalCost;
    }

    public static int fps() {
        return fps;
    }

    public static int budget() {
        return Math.min(budget, Configs.CROWD_MAX_AVATARS.value);
    }

    // -- keys and buttons --

    /** Downloads every avatar again, the same as "reload" in the popup menu for each player. */
    public static void reloadAll() {
        List<UUID> ids = new ArrayList<>();
        for (Avatar avatar : AvatarManager.getLoadedAvatars())
            if (avatar.owner != null)
                ids.add(avatar.owner);
        for (UUID id : ids)
            AvatarManager.reloadAvatar(id);
        FiguraToast.sendToast(FiguraText.of("toast.reload_all", ids.size()));
    }

    public static void reloadTarget(Minecraft mc) {
        Player target = lookedAt(mc);
        if (target == null) {
            FiguraToast.sendToast(FiguraText.of("toast.nobody_targeted"), FiguraToast.ToastType.WARNING);
            return;
        }
        AvatarManager.reloadAvatar(target.getUUID());
        FiguraToast.sendToast(FiguraText.of("toast.reload_target", target.getName()));
    }

    /**
     * Puts the player in the crosshair into the Blocked permission category, or back into the default one.
     * Figura's own block: it shows in the permissions screen and is remembered.
     */
    public static void toggleBlockTarget(Minecraft mc) {
        Player target = lookedAt(mc);
        if (target == null) {
            FiguraToast.sendToast(FiguraText.of("toast.nobody_targeted"), FiguraToast.ToastType.WARNING);
            return;
        }
        UUID id = target.getUUID();
        PermissionPack.PlayerPermissionPack pack = PermissionManager.get(id);
        boolean block = pack.getCategory() != Permissions.Category.BLOCKED;
        Permissions.Category category = block ? Permissions.Category.BLOCKED : PermissionManager.getDefaultCategory();
        pack.setCategory(PermissionManager.CATEGORIES.get(category));
        PermissionManager.saveToDisk();
        // the script already ran (or failed) under the old permissions
        AvatarManager.reloadAvatar(id);
        Component name = target.getName();
        FiguraToast.sendToast(FiguraText.of(block ? "toast.blocked" : "toast.unblocked", name));
    }

    /**
     * Whoever is closest to the centre of the screen, not just the crosshair target: that one only reaches a
     * few blocks, and the avatar worth turning off is usually across the square.
     */
    private static Player lookedAt(Minecraft mc) {
        if (mc.level == null || mc.player == null)
            return null;
        Vec3 eyes = mc.player.getEyePosition();
        Vec3 look = mc.player.getViewVector(1f);
        Player best = null;
        double bestScore = 0.985; // about ten degrees off centre
        for (Player player : mc.level.players()) {
            if (player == mc.player)
                continue;
            Vec3 to = player.position().add(0, player.getBbHeight() * 0.5, 0).subtract(eyes);
            double distance = to.length();
            if (distance < 0.01 || distance > 96)
                continue;
            double score = look.dot(to.scale(1 / distance));
            if (score > bestScore) {
                bestScore = score;
                best = player;
            }
        }
        return best;
    }
}
