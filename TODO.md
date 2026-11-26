# TODO

Work list for the fork, taken from the top. Done items move to the bottom with the version.

## Next
After 1.4.0 Даника's job is ~3.2 ms (physBone part functions ~2.3 ms in 6 calls) and the game thread waits
~0.85 ms for it at the end of submitFeatures. What is left in physBone: plain Lua table reads of the script's own
tables (face.normals, curPhysBone.*), method lookups in the type's index table, argument conversion in the wrapper
(isnil/narg/checkuserdata per argument), LuaDouble boxing of results.
Quick A/B: `-Pfiguratest.only=crowd -Pfiguratest.rounds=2 -Pfiguratest.warmup=0 -Pfiguratest.modes=4,7,6` (~2 min,
mode 7 = 1.4 bridge on, 4 = off; string pool, metatable cache and instruction counting are in both).
- 1.4.6 turned part world matrices back on for every avatar (needed for partToWorldMatrix and part light): measure
  the cost in the crowd A/B and make them lazy (compute only for parts whose script reads partToWorldMatrix, or
  that need world light), instead of a matrix copy and multiply per part per frame.
- Test data: the 24-avatar cache in ContikRP 1.21.8 was cleared by Figura 1.21.8 (26.11, 05:27). Keep a copy of
  the test avatars inside the repo (or build/), so the crowd test no longer depends on that cache.
- Adaptive crowd control (CrowdControl.update, off by default): today it moves a count of shown avatars (one up
  or down per second around the target fps) and always drops the farthest. Make it spend a time budget instead,
  using the per-avatar cost it already measures (costs(), ms/frame): the nearest ones (within ~8 blocks) and the
  one looked at are never touched; the rest are ranked by cost x distance, so a heavy avatar far away goes first
  and a cheap one nearby stays. Before hiding, a cheaper step for heavy avatars: scripts' RENDER/part functions
  every other frame (animation and physics on the last result) or no part functions at all. Hysteresis (a few
  seconds before an avatar comes back) so nobody flickers between skin and avatar.
- Worker count: now logical cores / 2, at least 2, at most 6 (AvatarJobs.threads), fixed at start. Add a setting in
  Performance (Auto / 1..N, applied live through setThreads) and make Auto account for the game's own load: the
  chunk builder threads (Sodium) and Voxy compete for the same cores. Check on a hybrid CPU (P/E cores) that the
  heaviest avatar does not land on an E-core every frame (e.g. dispatch it first, it already is) and on 4-thread
  machines that 2 workers do not starve chunk building. The crowd A/B "+ 10 workers" mode gave nothing on this
  machine, so more threads is not the goal; no thread per avatar (24 avatars would oversubscribe the CPU).
- Start the heaviest avatars' jobs before the entity pass (right after extraction), if that can be done safely.
- Typed fast paths for the hottest vector methods (dot, length, normalized, operators) without the Object[] and
  boxing: a LuaFunction per method that checks the userdata types and calls the Java method directly.
- ItemStackAPI.tag is converted to Lua for every new ItemStackAPI (2.4% of all worker time, one avatar reading
  item.tag every frame): cache per item stack and component patch, keeping avatars from seeing each other's table.
- EntityAPI.getNbt saves the entity to NBT on every call (1.2% of worker time): per-tick cache, copy for the caller.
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
- 1.4.0: Lua-Java bridge: whitelisted methods called through LambdaMetafactory invokers instead of Method.invoke
  (one per method for the game), results converted by declared type, vector components (v.x, v[1]) read without
  the reflective __index; type metatables keep __index in a field (TypeMetatable) and use LuaJ's own metamethod
  strings, so metamethod lookups end at the identity check; LuaJC string constants pooled (ConstantStrings), so a
  table key written in one compiled function and read in another is one string; instruction counting reads the
  worker thread's field instead of a ThreadLocal and divides only at the limit (luaj-core contik3, jse contik4).
  Game test: bridge semantics and the instruction limit of compiled Lua (-Pfiguratest.only=bridge).
  Даника physBone 3.5 -> 2.3 ms, slowest job 4.5 -> 3.2 ms; 24 avatars OpenGL 96 -> 125 fps, Vulkan 122 -> 162.
- 1.4.4: LuaJ and BCEL moved into org.figuramc.* (Axiom ships unrelocated copies; mixed classes broke avatar builds).
- 1.4.6: part world matrices and light updated again for avatars without world parts (physics hair stuck out).
