package org.figuramc.figura.avatar;

import org.figuramc.figura.model.FiguraModelPart;
import org.figuramc.figura.model.PartCustomization;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * What POST_RENDER undid of RENDER, for the frames whose scripts are skipped (see CrowdControl.isThinFrame).
 * <p>
 * Many scripts set something in RENDER and put it back in POST_RENDER (a head scaled for the world and not for
 * the portrait, say). A skipped frame runs neither, so the model would be drawn as POST_RENDER left it and that
 * part would blink every other frame. On a full frame of an avatar that may skip, the parts' script state is
 * copied before POST_RENDER and compared after it; the parts it changed keep their state from before. On a
 * skipped frame those parts get that state while the model is drawn and their own back where POST_RENDER would
 * run. Animations and script-set matrices are not touched (they belong to the frame being drawn).
 */
public final class PostRenderJournal {
    /** Switch for the game test (MineTest with figuratest.minethin). */
    public static boolean enabled = true;

    private final List<FiguraModelPart> parts = new ArrayList<>();
    private final List<PartCustomization> before = new ArrayList<>();
    /** The parts POST_RENDER changed, with their state from before it and a spare for their own. */
    private final List<FiguraModelPart> changed = new ArrayList<>();
    private final List<PartCustomization> renderState = new ArrayList<>();
    private final List<PartCustomization> postState = new ArrayList<>();
    private final ArrayDeque<FiguraModelPart> todo = new ArrayDeque<>();
    private boolean applied;

    /** Full frame, right before POST_RENDER. */
    void record(FiguraModelPart root) {
        parts.clear();
        if (root == null)
            return;
        todo.add(root);
        while (!todo.isEmpty()) {
            FiguraModelPart part = todo.poll();
            todo.addAll(part.children);
            int i = parts.size();
            parts.add(part);
            if (before.size() <= i)
                before.add(new PartCustomization());
            part.customization.copyScriptStateTo(before.get(i));
        }
    }

    /** Full frame, right after POST_RENDER. */
    void compare() {
        int n = 0;
        for (int i = 0; i < parts.size(); i++) {
            FiguraModelPart part = parts.get(i);
            if (part.customization.sameScriptState(before.get(i)))
                continue;
            if (changed.size() <= n) {
                changed.add(part);
                renderState.add(new PartCustomization());
                postState.add(new PartCustomization());
            } else {
                changed.set(n, part);
            }
            before.get(i).copyScriptStateTo(renderState.get(n));
            n++;
        }
        while (changed.size() > n) {
            int last = changed.size() - 1;
            changed.remove(last);
            renderState.remove(last);
            postState.remove(last);
        }
        parts.clear();
        applied = false;
    }

    void clear() {
        changed.clear();
        renderState.clear();
        postState.clear();
        applied = false;
    }

    /** Skipped frame, in place of RENDER. */
    void applyRenderState() {
        if (applied || changed.isEmpty())
            return;
        for (int i = 0; i < changed.size(); i++) {
            PartCustomization own = changed.get(i).customization;
            own.copyScriptStateTo(postState.get(i));
            renderState.get(i).copyScriptStateTo(own);
        }
        applied = true;
    }

    /** Skipped frame, in place of POST_RENDER. */
    void restorePostState() {
        if (!applied)
            return;
        for (int i = 0; i < changed.size(); i++)
            postState.get(i).copyScriptStateTo(changed.get(i).customization);
        applied = false;
    }
}
