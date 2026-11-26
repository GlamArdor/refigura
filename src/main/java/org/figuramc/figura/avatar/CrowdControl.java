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
 * Fixed rules first: avatars farther than the distance, past the maximum count (nearest first) or behind the
 * camera are hidden (shown as their vanilla skin; to the rest of Figura they look like panic mode, see
 * AvatarManager.getAvatar). With the adaptive setting on, the avatars left are kept under a time budget that
 * follows the target frame rate: they are ranked by their measured cost times their distance, so a heavy avatar
 * far away goes first and a cheap one nearby stays, and the ones within {@link #NEAR} blocks and the one looked at
 * are never touched. The first step is "thin": its scripts' RENDER, POST_RENDER and part functions run every
 * other frame (the model keeps the last result in between); only then it is hidden. An avatar comes back one
 * step at a time and only after {@link #HOLD_NANOS} in its state, so nobody flickers between skin and avatar.
 * <p>
 * Apart from the budget, avatars far away run those scripts less often by themselves (the script LOD setting):
 * past {@link #LOD_NEAR} blocks every other frame, past {@link #LOD_FAR} every fourth, but never below
 * {@link #LOD_MIN_RATE} times a second; a thinned avatar skips twice as many frames on top of that.
 */
public final class CrowdControl {
    private static final Set<UUID> HIDDEN = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> THIN = ConcurrentHashMap.newKeySet();
    /** Hidden only for being behind the camera: shown again in the very frame the player turns to them. */
    private static final Set<UUID> BEHIND = ConcurrentHashMap.newKeySet();
    /** Every how many frames each avatar's scripts run (a power of two; absent: every frame). */
    private static final Map<UUID, Integer> STRIDE = new ConcurrentHashMap<>();
    static final double LOD_NEAR = 24, LOD_FAR = 48;
    static final int LOD_MIN_RATE = 30;
    /** Switch for the game test's A/B. */
    public static boolean revealOnTurn = true;
    /** Never thinned or hidden by the budget: this close, or looked at. */
    static final double NEAR = 8;
    /** How long an avatar stays thinned or hidden at least before it may come back a step. */
    static final long HOLD_NANOS = 3_000_000_000L;
    /** Script time a thinned avatar is expected to save, as a share of its cost. */
    private static final double THIN_SAVES = 0.4;

    private static double budgetMillis = Double.POSITIVE_INFINITY;
    private static long secondStart = System.nanoTime();
    private static long framesAtSecondStart;
    private static int fps = 60;
    private static int shown, hidden, thinned;
    // drawing time per avatar over the last second, for the F3 screen and the budget
    private static final Map<UUID, Long> costAtSecondStart = new HashMap<>();
    private static volatile List<Cost> costs = List.of();
    private static volatile double totalCost;
    /** Last cost of each avatar while it was drawn in full (thinned and hidden ones are not measured). */
    private static final Map<UUID, Double> fullCost = new HashMap<>();
    /** When each avatar entered its current budget state (full, thin, hidden). */
    private static final Map<UUID, Long> stateSince = new HashMap<>();

    public record Cost(UUID owner, double millisPerFrame) {
    }

    private CrowdControl() {
    }

    public static boolean isHidden(Avatar avatar) {
        return avatar != null && !HIDDEN.isEmpty() && HIDDEN.contains(avatar.owner);
    }

    /** Game test only: avatars thinned whatever the budget says (how scripts behave at half their frame rate). */
    public static volatile Set<UUID> forcedThin = Set.of();

    /** Entities drawn while their avatar was hidden for being behind the camera (vanilla skin in view), for tests. */
    public static volatile long behindDraws;

    /** isHidden for an entity being drawn now. */
    public static boolean hiddenOnDraw(Avatar avatar) {
        if (!isHidden(avatar))
            return false;
        if (BEHIND.contains(avatar.owner))
            behindDraws++;
        return true;
    }

    /** Whether this avatar's scripts skip this frame (far away or thinned by the budget, see {@link #STRIDE}). */
    public static boolean isThinFrame(Avatar avatar) {
        if (avatar == null || STRIDE.isEmpty() && forcedThin.isEmpty() || avatar.isHost || avatar.owner == null)
            return false;
        Integer stride = STRIDE.get(avatar.owner);
        int n = stride == null ? 1 : stride;
        if (n < 2 && forcedThin.contains(avatar.owner))
            n = 2;
        return n > 1 && ((org.figuramc.figura.FiguraMod.frames + avatar.owner.hashCode()) & (n - 1)) != 0;
    }

    /** Whether some frames of this avatar's scripts are skipped now. */
    public static boolean mayThin(Avatar avatar) {
        return avatar != null && avatar.owner != null && !avatar.isHost
                && (STRIDE.containsKey(avatar.owner) || forcedThin.contains(avatar.owner));
    }

    /** Every how many frames this avatar's scripts run now (1: every frame). */
    public static int scriptStride(Avatar avatar) {
        Integer stride = avatar == null || avatar.owner == null ? null : STRIDE.get(avatar.owner);
        return stride == null ? 1 : stride;
    }

    public static boolean isThin(Avatar avatar) {
        return avatar != null && avatar.owner != null && THIN.contains(avatar.owner);
    }

    public static int shownCount() {
        return shown;
    }

    public static int hiddenCount() {
        return hidden;
    }

    public static int thinCount() {
        return thinned;
    }

    /** How many avatars run their scripts every other frame and how many every fourth (or less often). */
    public static int[] strideCounts() {
        int half = 0, quarter = 0;
        for (int stride : STRIDE.values()) {
            if (stride == 2)
                half++;
            else if (stride > 2)
                quarter++;
        }
        return new int[]{half, quarter};
    }

    /** Adaptive mode: the avatars' time budget shrinks under the target frame rate and grows with headroom. */
    public static void onFrame(long frames) {
        if (revealOnTurn && !BEHIND.isEmpty())
            revealTurnedTo(Minecraft.getInstance());
        long now = System.nanoTime();
        if (now - secondStart < 1_000_000_000L)
            return;
        fps = (int) ((frames - framesAtSecondStart) * 1e9 / (now - secondStart));
        measureCosts(frames - framesAtSecondStart);
        secondStart = now;
        framesAtSecondStart = frames;
        if (!Configs.CROWD_ADAPTIVE.value) {
            budgetMillis = Double.POSITIVE_INFINITY;
            return;
        }
        int target = Configs.CROWD_TARGET_FPS.value;
        double used = totalCost;
        if (fps < target * 0.95f) {
            // over the frame time we may spend: take the missing time (and a bit) off what avatars use now
            double missing = 1000.0 / Math.max(fps, 1) - 1000.0 / target;
            budgetMillis = Math.max(0.2, Math.min(budgetMillis, used) - Math.max(missing * 0.5, used * 0.1));
        } else if (fps > target * 1.15f && budgetMillis != Double.POSITIVE_INFINITY) {
            budgetMillis = budgetMillis * 1.15 + 0.1;
            if (budgetMillis > fullTotal() * 1.5)
                budgetMillis = Double.POSITIVE_INFINITY;
        }
    }

    private static double fullTotal() {
        double sum = 0;
        for (double c : fullCost.values())
            sum += c;
        return sum;
    }

    public static void onTick(Minecraft mc) {
        ClientLevel level = mc.level;
        if (!Configs.CROWD_CONTROL.value || level == null || mc.player == null) {
            HIDDEN.clear();
            THIN.clear();
            BEHIND.clear();
            STRIDE.clear();
            shown = hidden = thinned = 0;
            return;
        }

        Camera camera = mc.gameRenderer.mainCamera();
        Vec3 cameraPos = camera.position();
        Vec3 look = Vec3.directionFromRotation(camera.xRot(), camera.yRot());
        UUID self = mc.player.getUUID();
        double maxDistance = Configs.CROWD_DISTANCE.value;
        boolean skipBehind = Configs.CROWD_SKIP_BEHIND.value;
        Player looked = lookedAt(mc);
        UUID lookedId = looked == null ? null : looked.getUUID();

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
                THIN.remove(owner);
                BEHIND.remove(owner);
                STRIDE.remove(owner);
                stateSince.remove(owner);
                continue;
            }
            Vec3 toEntity = entity.position().add(0, entity.getBbHeight() * 0.5, 0).subtract(cameraPos);
            double distance = toEntity.length();
            // a wide cone so avatars do not pop while turning; very close ones always count
            boolean inFront = distance < 6 || look.dot(toEntity.scale(1 / distance)) > 0.1;
            rows.add(new Row(owner, distance, inFront));
        }
        rows.sort(Comparator.comparingDouble(Row::distance));

        // fixed rules
        int allowance = Configs.CROWD_MAX_AVATARS.value;
        int rank = 0;
        List<Row> visible = new ArrayList<>();
        Set<UUID> fixedHidden = new java.util.HashSet<>();
        for (Row row : rows) {
            boolean far = row.distance > maxDistance || rank >= allowance;
            boolean hide = far || (skipBehind && !row.inFront);
            if (hide && !far)
                BEHIND.add(row.owner);
            else
                BEHIND.remove(row.owner);
            if (hide) {
                fixedHidden.add(row.owner);
            } else {
                visible.add(row);
                rank++;
            }
        }

        // the time budget: who is thinned or hidden on top of that (0 full, 1 thin, 2 hidden)
        Map<UUID, Integer> want = new HashMap<>();
        if (Configs.CROWD_ADAPTIVE.value && budgetMillis != Double.POSITIVE_INFINITY) {
            double average = fullCost.isEmpty() ? 0.5 : fullTotal() / fullCost.size();
            double total = 0;
            List<Row> candidates = new ArrayList<>();
            Map<UUID, Double> cost = new HashMap<>();
            for (Row row : visible) {
                double c = fullCost.getOrDefault(row.owner, average);
                cost.put(row.owner, c);
                total += c;
                if (row.distance >= NEAR && !row.owner.equals(lookedId))
                    candidates.add(row);
            }
            candidates.sort(Comparator.comparingDouble((Row row) -> cost.get(row.owner) * Math.max(row.distance, 1)).reversed());
            for (Row row : candidates) {
                if (total <= budgetMillis)
                    break;
                want.put(row.owner, 1);
                total -= cost.get(row.owner) * THIN_SAVES;
            }
            for (Row row : candidates) {
                if (total <= budgetMillis)
                    break;
                want.put(row.owner, 2);
                total -= cost.get(row.owner) * (1 - THIN_SAVES);
            }
        }

        // the most frames scripts may skip by distance and still run LOD_MIN_RATE times a second
        boolean lod = Configs.CROWD_SCRIPT_LOD.value;
        int maxStride = fps >= LOD_MIN_RATE * 4 ? 4 : fps >= LOD_MIN_RATE * 2 ? 2 : 1;

        long now = System.nanoTime();
        int hiddenNow = 0, thinNow = 0, shownNow = 0;
        for (Row row : rows) {
            UUID owner = row.owner;
            if (fixedHidden.contains(owner)) {
                HIDDEN.add(owner);
                THIN.remove(owner);
                STRIDE.remove(owner);
                stateSince.remove(owner);
                hiddenNow++;
                continue;
            }
            int current = HIDDEN.contains(owner) ? 2 : THIN.contains(owner) ? 1 : 0;
            int target = want.getOrDefault(owner, 0);
            int next = current;
            if (target > current) {
                next = target; // getting worse happens at once: the frame rate needs it
            } else if (target < current) {
                Long since = stateSince.get(owner);
                if (since == null || now - since >= HOLD_NANOS)
                    next = current - 1; // getting better one step at a time, after a hold
            }
            if (next != current || !stateSince.containsKey(owner))
                stateSince.put(owner, now);
            if (next == 2) {
                HIDDEN.add(owner);
                THIN.remove(owner);
                hiddenNow++;
            } else {
                HIDDEN.remove(owner);
                if (next == 1) {
                    THIN.add(owner);
                    thinNow++;
                } else {
                    THIN.remove(owner);
                }
                shownNow++;
            }
            int stride = 1;
            if (lod && row.distance >= LOD_NEAR && !owner.equals(lookedId))
                stride = Math.min(row.distance >= LOD_FAR ? 4 : 2, maxStride);
            if (next == 1)
                stride *= 2;
            if (next == 2 || stride == 1)
                STRIDE.remove(owner);
            else
                STRIDE.put(owner, stride);
        }
        shown = shownNow;
        hidden = hiddenNow;
        thinned = thinNow;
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
            // only a full drawing tells the avatar's real cost
            if (!THIN.contains(entry.getKey()) && !HIDDEN.contains(entry.getKey()))
                fullCost.put(entry.getKey(), ms);
        }
        list.sort(Comparator.comparingDouble(Cost::millisPerFrame).reversed());
        costs = List.copyOf(list);
        totalCost = total;
        if (fullCost.size() > 512)
            fullCost.clear();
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

    /** The adaptive time budget for other players' avatars in ms per frame, infinite when not limiting. */
    public static double budgetMillis() {
        return budgetMillis;
    }

    /** For tests: forget the budget and every avatar's state. */
    public static void reset() {
        budgetMillis = Double.POSITIVE_INFINITY;
        HIDDEN.clear();
        THIN.clear();
        BEHIND.clear();
        STRIDE.clear();
        stateSince.clear();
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
    /**
     * The behind rule is decided once a tick, but a quick turn brings an avatar from behind into view between two
     * ticks: until the next one it was drawn as its vanilla skin (players saw a head blink when turning to someone
     * whose avatar shrinks the vanilla head). At the start of every frame, with the player's view already turned by
     * the mouse, those now in front are shown at once.
     */
    private static void revealTurnedTo(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            BEHIND.clear();
            return;
        }
        Vec3 look = Vec3.directionFromRotation(mc.player.getXRot(), mc.player.getYRot());
        if (mc.options.getCameraType() == net.minecraft.client.CameraType.THIRD_PERSON_FRONT)
            look = look.scale(-1);
        Vec3 eyes = mc.player.getEyePosition();
        for (UUID owner : BEHIND) {
            Player player = mc.level.getPlayerByUUID(owner);
            if (player == null) {
                BEHIND.remove(owner);
                continue;
            }
            Vec3 to = player.position().add(0, player.getBbHeight() * 0.5, 0).subtract(eyes);
            double distance = to.length();
            // a little wider than the tick's cone: in third person the camera sits behind the eyes
            if (distance < 8 || look.dot(to.scale(1 / distance)) > -0.1) {
                BEHIND.remove(owner);
                HIDDEN.remove(owner);
            }
        }
    }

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
