# TODO

Work list for the fork, taken from the top. Done items move to the bottom with the version.

## Next
After 1.3.0 the game thread waits ~1.5 ms per frame for the slowest worker job: the heaviest avatar (Даника,
~4.4 ms on one thread) now sets the frame time with 24 avatars in view, not the game thread.
- Split one heavy avatar's work across threads (e.g. matrices and vertex encoding of separate model files),
  or start the heaviest jobs first in the pass.
- Pivots-only matrix pass on the game thread (~0.3 ms): allocates a PartCustomization per part.
- VanillaModelData.update and texture upload checks in prepareWorkerDraw (~0.2 ms).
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
