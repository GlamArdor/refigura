import os
from pathlib import Path
REPO = Path(__file__).resolve().parents[1].as_posix()
B = REPO + "/src/main/java/org/figuramc/figura/"

def edit(p, pairs):
    s = open(B + p, encoding="utf-8").read()
    for a, b in pairs:
        if a not in s:
            print("MISSING", p, a[:90])
        s = s.replace(a, b)
    open(B + p, "w", encoding="utf-8").write(s)

edit("mixin/font/BakedSheetGlyphMixin.java", [
    ('@Inject(method = "render(ZFFFLorg/joml/Matrix4f;Lcom/mojang/blaze3d/vertex/VertexConsumer;IZI)V", at = @At("HEAD"), cancellable = true)\n    public void render(boolean italic, float x, float y, float z, Matrix4f matrix,',
     '@Inject(method = "render(ZFFFLorg/joml/Matrix4fc;Lcom/mojang/blaze3d/vertex/VertexConsumer;IZI)V", at = @At("HEAD"), cancellable = true)\n    public void render(boolean italic, float x, float y, float z, org.joml.Matrix4fc matrix,')])

edit("mixin/gui/PlayerTabOverlayMixin.java", [
    ('method = "render")\n    private UUID getPlayerByUUID', 'method = "extractRenderState")\n    private UUID getPlayerByUUID'),
    ('@ModifyArg(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/PlayerFaceExtractor;draw(',
     '@ModifyArg(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/PlayerFaceExtractor;extractRenderState(')])

edit("mixin/gui/SplashRendererMixin.java", [
    ('@Inject(at = @At("HEAD"), method = "render")', '@Inject(at = @At("HEAD"), method = "extractRenderState")'),
    ('@ModifyArg(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Font;width', '@ModifyArg(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Font;width'),
    ('@ModifyArg(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/ActiveTextCollector;accept', '@ModifyArg(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/ActiveTextCollector;accept')])

edit("mixin/gui/SuggestionsListMixin.java", [
    ('@Inject(at = @At("HEAD"), method = "render")', '@Inject(at = @At("HEAD"), method = "extractRenderState")'),
    ('@ModifyArg(method = "render",', '@ModifyArg(method = "extractRenderState",')])

edit("mixin/render/renderers/ScreenEffectRendererMixin.java", [
    ('''    @Inject(method = "renderFire", at = @At("HEAD"), cancellable = true)
    private static void submitFire(PoseStack poseStack, FiguraBufferSource multiBufferSource, TextureAtlasSprite textureAtlasSprite, CallbackInfo ci) {''',
     '''    @Inject(method = "submitFire", at = @At("HEAD"), cancellable = true)
    private static void submitFire(PoseStack poseStack, net.minecraft.client.renderer.SubmitNodeCollector collector, TextureAtlasSprite textureAtlasSprite, CallbackInfo ci) {'''),
    ('@ModifyVariable(method = "renderFire", at = @At("HEAD"), ordinal = 0, argsOnly = true)', '@ModifyVariable(method = "submitFire", at = @At("HEAD"), ordinal = 0, argsOnly = true)')])

edit("mixin/gui/InventoryScreenMixin.java", [
    ('@Inject(method = "renderEntityInInventoryFollowsMouse", at = @At("HEAD"), cancellable = true)', '@Inject(method = "extractEntityInInventoryFollowsMouse", at = @At("HEAD"), cancellable = true)')])

edit("mixin/gui/LineInfoMixin.java", [
    ('@WrapOperation(method = "renderContents",', '@WrapOperation(method = "extractContents",')])

edit("mixin/gui/DebugScreenEntryListMixin.java", [
    ('''    @Inject(method = "loadDefaultProfile", at = @At(value = "FIELD", shift = At.Shift.AFTER, target = "Lnet/minecraft/client/gui/components/debug/DebugScreenEntryList;allStatuses:Ljava/util/Map;"))
    private void injectLoadDefaultProfile(CallbackInfo ci) {
        this.setFullDebugStatuses();
    }

    @Inject(method = "loadProfile", at = @At(value = "FIELD", shift = At.Shift.AFTER, target = "Lnet/minecraft/client/gui/components/debug/DebugScreenEntryList;allStatuses:Ljava/util/Map;"))''',
     '''    @Inject(method = "load", at = @At("RETURN"))
    private void injectLoad(CallbackInfo ci) {
        this.setFullDebugStatuses();
    }

    @Inject(method = "loadProfile", at = @At("RETURN"))'''),
    ('''    private void setFullDebugStatuses() {''', '''    @org.spongepowered.asm.mixin.Unique
    private void setFullDebugStatuses() {''')])

# unused accessor
p = B + "mixin/gui/GuiRendererAccessor.java"
os.remove(p)
p2 = REPO + "/src/main/resources/figura-common.mixins.json"
s = open(p2, encoding="utf-8").read().replace('    "gui.GuiRendererAccessor",\n', '')
open(p2, "w", encoding="utf-8").write(s)
edit("utils/ui/UIHelper.java", [("import org.figuramc.figura.mixin.gui.GuiRendererAccessor;\n", "")])
print("ok")
