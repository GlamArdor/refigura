# TODO

Work list for the fork, taken from the top. Done items move to the bottom with the version.

## Next
With 24 avatars in view the frame is bound by the game thread (entity pass ~9 ms of ~17 ms), not by scripts.
Measured with `-Pfiguratest.only=crowd -Pfiguratest.jfr=1` and build/hooks.py, build/drill.py:
- Nameplates ~1.8 ms: cache the whole nameplate per player and tick, not only the text.
- drawAvatar ~2.9 ms: vanilla model save/preTransform/restore runs several times per player; pivots-only
  matrix pass ~1 ms (allocates a PartCustomization per part).
- Held items ~1 ms, cape ~0.6 ms: early out when the avatar has no item / cape parts or events.
- Translucent avatar geometry is sorted every frame (StagedVertexBuffer, ~1 ms): opaque textures could use
  a cutout type.
- Live checks the dev client cannot do: shaders, real Simple Voice Chat, Emotecraft on ExtraBone avatars.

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
