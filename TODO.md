# TODO

Work list for the fork, taken from the top. Done items move to the bottom with the version.

## Next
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
