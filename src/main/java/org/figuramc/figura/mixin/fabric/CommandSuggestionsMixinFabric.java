package org.figuramc.figura.mixin.fabric;

import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import com.mojang.brigadier.StringReader;
import net.minecraft.client.gui.components.CommandSuggestions;
import org.figuramc.figura.config.Configs;
import org.figuramc.figura.ducks.SuggestionsListAccessor;
import org.figuramc.figura.font.Emojis;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.util.Collection;

@Mixin(CommandSuggestions.class)
public abstract class CommandSuggestionsMixinFabric {

    @Shadow private CommandSuggestions.SuggestionsList suggestions;

    @Shadow public abstract void showSuggestions(boolean narrateFirstSuggestion);

    @Unique private boolean emojiSuggestions;

    // chat (not commands): offer emojis for the word under the cursor next to the server's own suggestions
    @WrapOperation(method = "updateCommandInfo", at = @At(value = "INVOKE", target = "Lnet/minecraft/commands/suggestions/SuggestionContext;suggest(Ljava/lang/Iterable;Lcom/mojang/brigadier/suggestion/SuggestionsBuilder;)Ljava/util/concurrent/CompletableFuture;"))
    private java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> addFiguraSuggestions(Iterable<String> values, com.mojang.brigadier.suggestion.SuggestionsBuilder builder,
                                                                                                            com.llamalad7.mixinextras.injector.wrapoperation.Operation<java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions>> original) {
        emojiSuggestions = false;
        if (Configs.EMOJIS.value == 0)
            return original.call(values, builder);

        Collection<String> emojis = Emojis.getMatchingEmojis(builder.getRemaining());
        emojiSuggestions = !emojis.isEmpty();
        if (!emojiSuggestions)
            return original.call(values, builder);
        java.util.List<String> all = new java.util.ArrayList<>();
        values.forEach(all::add);
        all.addAll(emojis);
        return original.call(all, builder);
    }

    @Inject(method = "updateCommandInfo", at = @At(value = "INVOKE_ASSIGN", target = "Lnet/minecraft/commands/suggestions/SuggestionContext;suggest(Ljava/lang/Iterable;Lcom/mojang/brigadier/suggestion/SuggestionsBuilder;)Ljava/util/concurrent/CompletableFuture;", shift = At.Shift.AFTER))
    private void afterSuggesting(CallbackInfo ci) {
        if (emojiSuggestions && Configs.EMOJIS.value >= 2)
            this.showSuggestions(false);
    }

    @Inject(method = "showSuggestions", at = @At("RETURN"))
    private void showSuggestions(CallbackInfo ci) {
        if (emojiSuggestions && this.suggestions != null) {
            ((SuggestionsListAccessor) this.suggestions).figura$setFiguraList(true);
            emojiSuggestions = false;
        }
    }
}
