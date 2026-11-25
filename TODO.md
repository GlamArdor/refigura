# TODO

Work list for the fork, taken from the top. Done items move to the bottom with the version.

## Next
- The slowest single avatar is now the floor of the frame time (a 7 ms Lua physics avatar on one worker):
  LuaJC for scripts, or splitting nothing else is left. Measure with `-Pfiguratest.only=crowd` (A/B and
  game thread CPU per frame).
- Replay of recorded geometry into the real buffers is still on the game thread (~1/5 of its time).
- Lua: LuaJC (Lua compiled to JVM bytecode) is ~2x faster than the interpreter in a benchmark, but loses the
  per-instruction limit and error lines. Only worth it with counting injected into the generated code; behind
  an option, off by default. Check old avatars first.
- Texture uploads spread over frames (Figura Performance had it), only if a live test shows stutter.
- Server: avatar size and count limits shown in the wardrobe.
- Live checks the dev client cannot do: shaders (Iris crashes in dev without Figura too), real Simple Voice
  Chat, Emotecraft emotes on ExtraBone avatars, a real server with several players.

## Done
- 1.0.1: LuaJ without a lock per instruction (scripts ~1.7x faster under the instruction limit), fewer
  per-part lookups when drawing; keys to block / reload the player in sight and reload all avatars, button
  in Performance; F3 shows crowd numbers and the heaviest avatars; Russian strings for the fork's settings.
- server 1.1.0: console commands (users, user, online, free, stop), only failed requests logged by default.
- 1.1.0: avatars of other players drawn and ticked on worker threads (AvatarJobs); script calls not known to be
  thread safe are carried over to the game thread (lua/ThreadSafety). Game thread CPU per frame with 24 avatars
  ~20 ms -> ~6 ms. Pivots-only matrix pass on the game thread, nameplate text cache, no exception per frame in
  colour parsing, one-call vertex replay. Fixed: armor on players crashed (invoker named like its target).
