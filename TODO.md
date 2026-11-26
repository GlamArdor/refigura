# TODO

Work list for the fork, taken from the top. Done items move to the bottom with the version.

## Next
After 1.3.1 the frame with 24 avatars is bound by the single heaviest avatar: Даника's job (~5 ms on one worker)
is dispatched first in the pass and the game thread waits ~2 ms for it at the end of submitFeatures. Its time is
6 part midRender calls of physBoneAPI (~0.7 ms each: vector math over collider faces through the Lua-Java bridge).
Quick A/B: `-Pfiguratest.only=crowd -Pfiguratest.rounds=2 -Pfiguratest.warmup=0 -Pfiguratest.modes=3,4,6` (~2 min).
- Lua-Java bridge: Method.invoke per call; generated invokers (or MethodHandles held as constants) for
  FiguraVec3/FiguraMat4 methods and operators; fewer FiguraVec3 allocations for operator results.
- Start the heaviest avatars' jobs before the entity pass (right after extraction), if that can be done safely.
- Live checks the dev client cannot do: shaders (cutout instead of translucent for opaque textures goes to a
  different Iris program), real Simple Voice Chat, Emotecraft on ExtraBone avatars.

## Done
- 1.0.1: LuaJ without a lock per instruction (scripts ~1.7x faster under the instruction limit), fewer
  per-part lookups when drawing; keys to block / reload the player in sight and reload all avatars, button
  in Performance; F3 shows crowd numbers and the heaviest avatars; Russian strings for the fork's settings.
- server 1.1.0: console commands (users, user, online, free, stop), only failed requests logged by default.
- 1.1.0: avatars of other players drawn and ticked on worker threads (AvatarJobs); script calls not known to be
  thread safe are carried over to the game thread (lua/ThreadSafety). Game thread CPU per frame with 24 avatars
  ~20 ms -> ~6 ms. Pivots-only matrix pass on the game thread, nameplate text cache, no exception per frame in
  colour parsing, one-call vertex replay. Fixed: armor on players crashed (invoker named like its target).
- 1.2.0: worker threads write avatar vertices in the buffers' own format, the game thread copies memory
  (BufferBuilderMixin); compiled Lua (LuaJC) for other players' scripts with instruction counting, compiled on
  the loader thread and shared per script, fallback to the interpreter; LuaJC fixes: mod class loader,
  quadratic phi pass (EZAnims 10 s -> 0.5 s); lazy item tags, nameplate layout and badge caches.
- 1.3.0: game thread work per entity cut down (RenderShortcuts, switchable for the crowd A/B): the player model
  posed and saved once per entity instead of three times (vanilla's second setupAnim skipped, edits replayed
  without saving at model draw, only parts the avatar touched restored); nameplates built once per tick and
  drawn from the layout cache also without a custom nameplate; no item event arguments without ITEM_RENDER,
  no pivot lock without pivot parts, no cape submit without cape parts; avatar per render state looked up once
  per frame; own textures without half-transparent pixels drawn as cutout (no sorting); one custom geometry
  submit per render type, grouped while recording. Crowd A/B, 24 avatars: 67 -> 81 fps, entity pass 9.1 -> 7.6 ms
  (of it 1.5 ms waiting for the slowest worker).
- 1.3.1: Blockbench animations cleared only for the animations played that frame (the clear walked every
  animation of every avatar each frame, ~2.3 ms of game thread); worker jobs collected at the end of
  LevelRenderer.submitFeatures instead of right after the entities; a finished job wakes the game thread (timed
  waits overslept by up to a millisecond on Windows, also inside awaitJob during the pass). Crowd A/B, 24 avatars:
  OpenGL 65 -> 96 fps (no avatars 683), Vulkan 80 -> 122 fps (no avatars 1186). Entity Culling (checked in the
  game test with -Pfiguratest.culling, -Pfiguratest.only=culling) leaves avatars behind a wall undrawn: 0 of 24.
