package org.figuramc.figura.gui.widgets;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.avatar.CrowdControl;
import org.figuramc.figura.backend2.NetworkStuff;
import org.figuramc.figura.config.Configs;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public class DebugEntryFigura implements DebugScreenEntry {
    private static final net.minecraft.client.gui.components.debug.DebugGroup FIGURA_GROUP =
            net.minecraft.client.gui.components.debug.DebugGroup.Builder.titled("Figura").build();
    @Override
    public void display(DebugScreenDisplayer debugScreenDisplayer, @Nullable Level level, @Nullable LevelChunk levelChunk, @Nullable LevelChunk levelChunk2) {
        if (AvatarManager.panic || !Configs.RENDER_STATS.value) return;
        List<String> lines = new ArrayList<>();
        int i = 0;

        lines.add(ChatFormatting.AQUA + "[" + FiguraMod.MOD_NAME + "]" + ChatFormatting.RESET);
        lines.add("Version: " + FiguraMod.VERSION);

        Avatar avatar = AvatarManager.getAvatarForPlayer(FiguraMod.getLocalPlayerUUID());
        if (avatar != null && avatar.nbt != null) {
            lines.add(String.format("Model Complexity: %d", avatar.complexity.pre));
            lines.add(String.format("Animations Complexity: %d", avatar.animationComplexity));

            // has script
            if (avatar.luaRuntime != null || avatar.scriptError) {
                String color = (avatar.scriptError ? ChatFormatting.RED : "").toString();
                lines.add(color + String.format("Animations instructions: %d", avatar.animation.pre));
                lines.add(color + String.format("Init instructions: %d (W: %d E: %d)", avatar.init.getTotal(), avatar.init.pre, avatar.init.post) + ChatFormatting.RESET);
                lines.add(color + String.format("Tick instructions: %d (W: %d E: %d)", avatar.tick.getTotal() + avatar.worldTick.getTotal(), avatar.worldTick.pre, avatar.tick.pre)  + ChatFormatting.RESET);
                lines.add(color + String.format("Render instructions: %d (E: %d PE: %d)", avatar.render.getTotal(), avatar.render.pre, avatar.render.post) + ChatFormatting.RESET);
                lines.add(color + String.format("World Render instructions: %d (W: %d PW: %d)", avatar.worldRender.getTotal(), avatar.worldRender.pre, avatar.worldRender.post) + ChatFormatting.RESET);
            }
        }
        lines.add(String.format("Pings per second: ↑%d, ↓%d", NetworkStuff.pingsSent, NetworkStuff.pingsReceived));
        lines.add("Network: " + org.figuramc.figura.backend2.ServerPlugin.describe());

        // crowd control and what the avatars cost
        if (Configs.CROWD_CONTROL.value) {
            double budget = CrowdControl.budgetMillis();
            lines.add(String.format("Crowd: %d shown (%d thinned), %d hidden, budget %s", CrowdControl.shownCount(), CrowdControl.thinCount(), CrowdControl.hiddenCount(),
                    budget == Double.POSITIVE_INFINITY ? "-" : String.format("%.1f ms", budget)));
            int[] strides = CrowdControl.strideCounts();
            if (strides[0] + strides[1] > 0)
                lines.add(String.format("Scripts far away: %d at 1/2 of the frames, %d at 1/4", strides[0], strides[1]));
        }
        List<CrowdControl.Cost> costs = CrowdControl.costs();
        if (!costs.isEmpty()) {
            lines.add(String.format(java.util.Locale.ROOT, "Avatars: %.2f ms/frame", CrowdControl.totalCost()));
            for (int k = 0; k < Math.min(3, costs.size()); k++) {
                CrowdControl.Cost cost = costs.get(k);
                lines.add(String.format(java.util.Locale.ROOT, "  %.2f ms %s", cost.millisPerFrame(), nameOf(level, cost.owner())));
            }
        }

        lines.add("");

        // 26.4 has no free lines on the debug screen any more, only groups
        debugScreenDisplayer.addToGroup(FIGURA_GROUP, lines);
    }

    private static String nameOf(@Nullable Level level, java.util.UUID id) {
        if (level != null) {
            for (net.minecraft.world.entity.player.Player player : level.players())
                if (player.getUUID().equals(id))
                    return player.getName().getString();
        }
        return id.toString().substring(0, 8);
    }

    @Override
    public boolean isAllowed(boolean bl) {
        return true;
    }
}
