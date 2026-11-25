package org.figuramc.figura.utils;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Nameplate lines split, measured and ordered once per text instead of every frame. The texts come from
 * NameCache, so a nameplate that did not change is the same object frame after frame.
 */
public record NameplateLayout(String[] strings, FormattedCharSequence[] lines, float[] widths) {
    private static final Map<Component, NameplateLayout> CACHE = new IdentityHashMap<>();
    private static final Map<Component, NameplateLayout> WHOLE = new IdentityHashMap<>();

    public static NameplateLayout of(Component name, boolean split, Font font) {
        Map<Component, NameplateLayout> cache = split ? CACHE : WHOLE;
        NameplateLayout layout = cache.get(name);
        if (layout != null)
            return layout;
        List<Component> parts = split ? TextUtils.splitText(name, "\r?\n") : List.of(name);
        String[] strings = new String[parts.size()];
        FormattedCharSequence[] lines = new FormattedCharSequence[parts.size()];
        float[] widths = new float[parts.size()];
        for (int i = 0; i < parts.size(); i++) {
            Component part = parts.get(i);
            strings[i] = part.getString();
            lines[i] = part.getVisualOrderText();
            widths[i] = font.width(part);
        }
        layout = new NameplateLayout(strings, lines, widths);
        if (cache.size() > 1024)
            cache.clear();
        cache.put(name, layout);
        return layout;
    }
}
