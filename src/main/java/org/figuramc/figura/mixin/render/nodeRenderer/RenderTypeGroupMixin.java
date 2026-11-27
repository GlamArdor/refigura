package org.figuramc.figura.mixin.render.nodeRenderer;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.HashMap;
import java.util.List;

/**
 * Vanilla looks for an earlier draw of the same prepared render type with List.indexOf, comparing the new
 * PreparedRenderType record with every draw of the group so far: with a crowd of avatars (one custom geometry
 * submit per avatar and render type) that is a few hundred record comparisons per new draw, each going through
 * the name, the pipeline, the transforms and the texture list. A hash map from the records to their first index
 * answers the same (the first equal element, or -1) without the scan.
 */
@Mixin(targets = "net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer$Group")
public class RenderTypeGroupMixin {
    @Unique
    private final HashMap<Object, Integer> figura$firstIndex = new HashMap<>();
    @Unique
    private int figura$added;

    @WrapOperation(method = "getOrAddDraw", at = @At(value = "INVOKE", target = "Ljava/util/List;indexOf(Ljava/lang/Object;)I"))
    private int figura$indexOf(List<?> list, Object prepared, Operation<Integer> original) {
        // anything that changed the list behind the map's back (another mod) gets the plain search
        if (!org.figuramc.figura.model.rendering.RenderShortcuts.drawIndex || figura$added != list.size())
            return original.call(list, prepared);
        Integer index = figura$firstIndex.get(prepared);
        if (index != null)
            org.figuramc.figura.model.rendering.RenderShortcuts.DRAWS_FOUND.increment();
        return index == null ? -1 : index;
    }

    @WrapOperation(method = "getOrAddDraw", at = @At(value = "INVOKE", target = "Ljava/util/List;add(Ljava/lang/Object;)Z", ordinal = 1))
    private boolean figura$add(List<Object> list, Object prepared, Operation<Boolean> original) {
        boolean added = original.call(list, prepared);
        if (added && prepared instanceof PreparedRenderType) {
            if (figura$added == list.size() - 1)
                figura$firstIndex.putIfAbsent(prepared, list.size() - 1);
            figura$added++;
        }
        return added;
    }
}
