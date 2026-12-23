# TODO

Work list for the fork, taken from the top. Done items move to the bottom with the version.

## Next
- Figura Share bridge from a licensed client (official avatars and pings handed to offline players): needs a licensed
  account in the test; the offline side (Paper 26.3 + FiguraShareBridge, two clients) passed in 1.5.10.
- Simple Voice Chat groups (StaticSound) are registered since 1.5.9 but were not tried with a real group.
- Plugin mode with a licensed client (1.5.18 + FiguraShareBridge 2.1.0), needs a licensed account: the bridge count
  on the wardrobe lamp, backend avatars of others really not applied (ServerPlugin.blocks / skipFetch), bridge pings
  of a player with plain Figura played once on the bridge itself and once on the others (runBackendPingHere and the
  client dedupe), EVENT from the backend re-bridging a changed avatar (onBackendChanged), a licensed player's Upload
  going to both the backend and the channel.
- Server switch behind a proxy (Velocity): JOIN fires again and the handshake starts over; not tried with a proxy.
- Bridging for players who have the mod but uploaded nothing (plugin 2.1 allows it until the owner uploads): any
  client with figurashare.bridge (default true) can put an avatar under such a name. Same trust as before for players
  without the mod; if it matters, make figurashare.bridge default false or require the target's hello to say
  "backend connected".
- Removed avatars: the plugin forgets a delete (clients keep it in memory), so a bridge that joins later can bring a
  removed official avatar back; a ban covers that.

Frame rate, after 1.5.21 (JFR of the measuring window only: -Pfiguratest.jfrwindow, tools/jfrcat.py, jfrlua.py,
jfrcallers.py). The frame rate is bound by the game thread (2.2 of 2.6 ms on the normal crowd); workers only add
the wait at the end of the entity pass (0.37 ms normal, 0.71 heavy), so worker savings show little.
- Game thread, what is left of Figura: the pivots-only pass (~10%; only pivots of layers that will draw could be
  walked, but which layers draw is not known before), the own avatar (first person RENDER interpreted, ~8%),
  getOrAddDraw's RenderType.prepare and hashing (~5%), applyAnimations (~2%). Held items (vanilla) ~10-15%.
- More libraries in Java: Gaze, SquAPI, GSAnimBlend (__index of the animations metatable) are object-heavy
  (metatables, children objects); a Java version would copy much of each library for ~3% of the workers each.
- Body turning breaks the static batch cache (the camera does not: vertices are relative to the entity pose):
  model space relative to the body rotation would keep turning players' static parts, not bit for bit.
- Two copies of the same avatar with stiff physBone springs part by themselves within some ticks (Lua on both,
  interpreted too, -Pfiguratest.nativesbothlua): something per entity differs between two RemotePlayers in the
  same place; harmless, but the reason is unknown.

Features:
- (none queued)

How to measure: `tools/testdata.sh` (and `tools/testdata.sh heavy`) fill the test crowds; `tools/bench.sh <commit>
<mode> [gl|vulkan] [testdata|testdata-heavy]` measures any version on them, alone and steady. Do not compare a mode
measured right after the no-avatar mode (6) with one that is not: it runs 10-15% faster (boost clocks); the crowd
A/B now alternates the order every round. OpenGL fps swing by +-10% between runs (same CPU times); Vulkan is
steadier. Small processors: `tools/affinity-test.ps1 -Mask 15` (4 logical cores).

## Done
- 1.5.35: "Bendable Limbs" in the avatar wizard (ExtraBone's "blend" model, left out when the add-on was built in);
  the cut faces are textured from the limb itself. Game test -Pfiguratest.only=wizard.
- 1.5.21: frame rate, the four TODO items. Normal crowd on Vulkan 320 -> 387 fps, heavy 249 -> 292 (crowd A/B modes
  16-20, each alone); version to version (tools/bench.sh, 4 rounds) 1.5.20 -> 1.5.21: normal 353 -> 408, heavy
  264 -> 302, game thread CPU 2.30 -> 2.10 ms, waits 0.53 -> 0.31 ms. Game thread: vanilla's search for an earlier draw
  (RenderTypeFeatureRenderer$Group.getOrAddDraw, List.indexOf over PreparedRenderType records) through a hash map,
  same answer (it never finds one in 26.3: ScissorState compares by identity); the pivots-only pass walks
  FiguraModelPart.pivotChildren; applyVanillaTransforms saves only the four offset vectors instead of a whole
  customization; profiler sections per part only while the profiler records. Matrix pass: only along the paths to
  parts whose world matrices scripts read outside a render walk that already worked them out
  (FiguraModelPart.worldRead, sticky; physBone reads its bones in midRender, after the render walk), no worker pass
  at all when nothing is read; the raw matrix getters keep the full pass. Workers: copied static batches go into
  RecordingBufferSource.encode as their bytes from last time (RawVertexSink.EncodedVertices); no Float per part for
  an alpha of 1, getTexture reuses its VertexData, children walked from a cached snapshot instead of List.copyOf.
  Natives by function text (lua.natives.TextNatives): extrabone_lib's RENDER and swinging_physics' render, the
  same instructions paid (measured), checked call by call; a Java exception in a native lets the Lua function run.
  Fixed: moveTo and removeChild did not invalidate the pivot paths. Game test -Pfiguratest.only=verify: the crowd
  moving and the camera circling, every shortcut against its slow way in the same frame (read paths, pivot
  children, static batches, encoded bytes; all 0 differ); -Pfiguratest.sweep moves the camera while measuring.
- 1.5.20: the Emotecraft wheel and emote list show the player's own avatar (avatar.GuiPreviews): a ClientMannequin with
  the player's profile that is not in the level is marked when its state is extracted (EntityRendererMixin), wears
  the host avatar, is fully lit (KosmX/emotes#934; Emote Tweaks 1.4.2 lights it too, no conflict) and ExtraBone
  reads its bends from the mannequin; Figura's lookups by id go through GuiPreviews.entityById, the level is not
  touched; no dependency on Emotecraft. Idea and first version: the figura-emote-wheel mod (CC0). fullrun -Pemotes
  -Pvulkan -Pwithout=dynamic-fps: no wheel 1.42 ms game thread CPU per frame; wheel with 2 live slots skin 4.74,
  avatar 4.32; all 8 slots live skin 8.74, avatar 10.02 (Emotecraft's own previews are most of it).
- 1.5.19: physBoneAPI's physBoneRender in Java (lua.natives, setting Built-in Libraries, on): 8 known file
  versions by SHA-256, rewritten in the runtime's copy only (same lines, the library's function kept as a local
  for anything unexpected), the same FiguraVec3/FiguraMat4 calls in the same order, Lua instructions still paid.
  Game test natives (heavy crowd): 288449 calls compared with the Lua function on the same inputs, 0 differ;
  part functions 2.76 -> 0.75 ms/frame over 38 avatars. Static parts: a batch that is the same as last frame
  (every number write() reads, the vertex list, a per-list edit counter in Vertex) is copied from the ints
  recorded then; 4011533 copies worked out again in the test, 0 differ. Game thread: pivot path as a stamp
  field instead of an identity set, pivots-only pass pushes only matrices and stack scale, vanilla model parts
  looked up once per model. Vulkan, 3 rounds: heavy crowd 225 -> 253 fps (slowest job 0.94 -> 0.73 ms),
  normal crowd 339 -> 337 (noise: 3 physBone avatars, the game thread changes do not show).
  Measured: in the recovered avatars physBone comes in 9 versions (67 avatars), GSAnimBlend ~15 (170),
  EZAnims ~10 (148), SquAPI ~15 (243 + 168 inlined), swinging_physics ~8 (246).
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
- 1.4.7: LuaJC fixes for two VerifyErrors that closed the game (found with the new test crowd, also in upstream
  LuaJ): an upvalue read by an instruction that also overwrites or invalidates it (CALL A 1 1), and the upvalue box
  of TESTSET made only in one branch; inner classes verified while compiling (a bad one falls back to the
  interpreter). Lazy part world matrices (only for scripts that read partToWorldMatrix; 1.4.6 also lit every part
  from the world). Own test crowd in testdata/ (tools/testdata.sh); texture copy race.
- 1.4.8: customization stack reuses its entries (a PartCustomization with matrices per part per frame).
- 1.4.9: typed vec3 paths (length, normalized, dot, cross, add/sub/mul, operators), item tags shared per item and
  components (read-only), entity NBT once per entity and tick.
- 1.5.0: Avatar Threads setting (0 = one per physical core, 2-6; 4 cores: 1 worker 91 fps, 2 120, 3 128; 8 cores:
  3 149, 4 168), applied live; heaviest avatars first in the entity pass (waits 0.33 -> 0.17 ms); world matrices of
  the worker's matrix pass lazy and in place (~40% of all allocations).
- 1.5.1: avatars with ITEM_RENDER start their job after the layers (the item layer waited for the whole job).
- 1.5.2: adaptive crowd control by time budget (cost x distance, thin then hide, 8 blocks and the looked-at one
  safe, 3 s hold). Test crowd, target 25% above: 178 -> 224 fps with 13 thinned and 2 hidden.
- 1.5.3: fix for 1.4.8 - 1.5.2: the deferred vertex writes kept the customization stack entry, which the next part
  reused (parts of avatars drawn in the wrong place, in the sky; the player saw it in the test window); copies of
  the matrices, alpha and colour now, and the crowd test compares the picture with and without reused entries.
- Measured 1.4.6 -> 1.5.3 on the same crowds (tools/bench.sh, steady): 24 avatars OpenGL 144 -> 194 fps (+34%),
  Vulkan 263 -> 296 (+13%); heavy crowd (physBone) OpenGL 98 -> 132 (+35%), Vulkan 160 -> 216 (+35%); entity pass
  1.92 -> 1.23 ms (heavy 2.70 -> 0.84). 1.4.8 - 1.5.2 drew some avatars wrong, their numbers are only indicative.
  Not done, measured as not worth it: the cape layer still waits ~0.2 ms per frame for its avatar's job (cape
  parts would have to be drawn inside the job); the pivots-only pass on the game thread (~0.5 ms for ~300 pivot
  path parts in the crowd) cannot leave the game thread while the layers read the pivots right after it.
- 1.5.4: lighter customization stack push (only what entries are read for, no identity multiplications): +1%.
- 1.5.5: capes of avatars on workers drawn by their own job (the cape waited for the job: 0.48 ms/frame of the
  game thread on Vulkan; entity pass 1.19 -> 0.64 ms, the wait moves to the end of the pass, +3%); short Java
  strings handed to Lua pooled (table lookups by part names compared bytes): +2% on physBone avatars.
- 1.5.6: avatars built on several loader threads (heavy crowd 6.3 -> 3.9 s); vertex batches instead of lambdas with
  matrix copies (same picture, no measurable fps change, less garbage).
- Vulkan, compare/ harness (only Fabric API and the jar, same crowd): NoFigura 0.1.6.13 111 fps, this fork 1.5.3
  319, 1.5.6 319; heavy crowd NoFigura 59, 1.5.3 228, 1.5.6 232. On Vulkan the game thread now waits for the
  workers (all 6 busy): what is left is the avatars' own work, mostly their Lua (physBone ~half of a heavy job).
  Measured and dropped: more worker threads (6 physical cores: 8 or 10 gave nothing), a smaller pivot pass (the
  game thread would only wait longer).
- 1.5.7: renamed to ReFigura (mod id stays figura, jar refigura-*), icon in the red and white of Reign, authors
  and CREDITS (in the jar as REFIGURA_CREDITS), page draft in branding/description.md. Avatars whose scripts read
  the Lua call stack (error(msg, level >= 2), debug.traceback/getinfo/getlocal) are interpreted: compiled functions
  keep no debug frames, and the Molang helper of keyframes (q.anim_time from error('', 4)) got nil. Game test
  -Pfiguratest.only=mine -Pfiguratest.mine=<avatars folder>: each avatar on another player with the fork's paths
  and with the original ones; the player's 20 avatars and 100 unique recovered ones: no break left.
- 1.5.8: back to the official Figura server by default (figura.moonlight-devs.org, TLS), spoken to exactly like
  the original (BackendAddress.official(): Mojang login only, v4 UUIDs, no names in requests or subscriptions); the
  own-server additions stay for any other address; a saved localhost:25500 is dropped. Figura Share built in
  (com.glamardor.figurashare, provides figurashare): offline-mode players get avatars and pings through the
  FiguraShareBridge plugin on the game server, licensed clients bridge the official ones to them. Not tested
  end to end yet (needs a Paper server with the plugin and two clients).
- 1.5.9 - 1.5.12, found with a local Paper 26.3 server (FiguraShareBridge, Simple Voice Chat) and two fullrun clients
  (fullrun -Pshare=<name>, a fake microphone in fullrun's mixin, avatar fullrun/avatars/svc-test), and from players:
  - MICROPHONE (another player's voice) never ran: voice chat dispatches by the exact class, the plugin listened to
    the base ClientReceiveSoundEvent; now EntitySound and StaticSound.
  - Voice events used the RENDER budget, refilled only when the avatar is drawn: a player talking behind the camera
    or before the first frame broke their avatar ("overran resource limits"). Every voice frame gets its own budget
    (compat/svc/VoiceEvents; game test -Pfiguratest.only=reload: 200 frames behind the camera on default trust).
  - Figura Share applied an avatar twice when its watchdog ran before the queued apply (the first build was thrown
    away): pending applies count as ours.
  - Two loader threads compiling at once broke BCEL's repository map (ConcurrentModificationException, the script
    fell back to the interpreter): the repository is made once before any loader runs.
  - Avatars with ITEM_RENDER on other players were invisible holding an item their script replaces (Рыцарь котик
    with a sword): since 1.5.1 their job starts after the layers, and the item layer had left the renderer set up
    for the item; the job restores the setup saved for the body (-Pfiguratest.only=held -Pfiguratest.held=<folder>).
  - The popup menu was never drawn (OpenGL and Vulkan): 26.x projects with reversed infinite depth, "z < 1" was
    always true. worldToScreenSpace (also the Lua one) gives z like the old OpenGL projection again
    (-Pfiguratest.only=popup).
  - Head blink when turning quickly onto an avatar: the behind-the-camera rule is decided per tick and the avatar
    was drawn as its vanilla skin until the next one (an avatar that shrinks the vanilla head blinked). Avatars
    hidden only for being behind are shown again at the start of the frame the player turns to them. fullrun -Pturn:
    12 of 12 turns showed the skin before, 0 after (the game test renders one frame per tick and cannot show it).
  - Checked, no change needed: shaders on Vulkan (Iris 1.12, MakeUp UltraFast and Complementary Reimagined, crowd
    and own avatar drawn whole); adaptive crowd control (thins then hides, never within 8 blocks, at most 2 state
    changes per avatar, all back within 6 s on an easy target).
- 1.5.13: compiled Lua for avatars with GSAnimBlend, EZAnims, JimmyAnims, KattArmor, SquAPI: the 1.5.7 rule took any
  error(msg, 2) for reading the call stack (7159 such calls in the player's avatars, argument checks) and interpreted
  two thirds of the test crowd; only debug.traceback/getinfo/getlocal and error('', level) (Molang) count now.
  Test crowd: 8 -> 24 of 24 compiled; heavy crowd on Vulkan 191 -> 208 fps (slowest job 1.31 -> 0.99 ms); MineTest
  over 519 recovered avatars: nothing fails only with the fork.
- 1.5.15: script LOD by distance (Performance setting, on by default): past 24 blocks RENDER, POST_RENDER and part
  functions run every other frame, past 48 every fourth, never below 30 times a second, never for the avatar looked
  at; a thinned avatar skips twice as many on top. F3 shows how many avatars run at 1/2 and 1/4. Skipped frames
  now keep what POST_RENDER undid of RENDER (PostRenderJournal): scripts that set a part in RENDER and put it back
  in POST_RENDER blinked every other frame when thinned (11 of 29 such avatars, a head gone every other frame);
  MineTest -Pfiguratest.minethin=1 compares frame-to-frame changes in full, thinned and thinned without the journal.
  AdaptiveCrowdTest's thin check read 0 because the crowd stood still and physBone writes matrices: the crowd now
  turns side to side and script-set matrices count (physBone at half rate 0.97 of full motion). Far crowd layout
  for the A/B: -Pfiguratest.far=1 (rows at 12, 32, 52 blocks), mode 15; heavy far crowd on Vulkan 219 -> 237 fps.
- 1.5.16 - 1.5.18 with FiguraShareBridge 2.1.0, plugin mode. Handshake (HELLO 40 / WELCOME 41 / BRIDGES 42, protocol
  1) on join and on every JOIN after a proxy switch, four tries, no answer = old plugin as before. In plugin mode
  (org.figuramc.figura.backend2.ServerPlugin) every avatar and ping of others comes from the channel: servedByFigura
  is false, AvatarManager.fetchBackend skips others, late backend answers are dropped (ServerPlugin.blocks in
  getUser/getAvatar), backend EVENTs for others only re-bridge, backend pings of mod users are skipped (they come
  through the plugin) and of plain Figura users run once with the dedupe. Own avatar only on Upload (wardrobe button
  active with the channel too; backend and channel both when reachable; Delete removes from both); checkOwnAvatar and
  the unequip removal are gone. Without the backend the own avatar comes back from the channel (setAvatarNoFetch),
  with the old plugin too. Plugin: owner flag in the file (FGS3, FGS2 still read), list tail with owner names, a bridge
  never overwrites an owner file (checked again before writing); avatar downloads through Outbox, 512 KB/s per player
  and 4 MB/s total; messages-per-second 40 (old configs with 20 migrated, config-version 2); /figurashare status shows
  clients in plugin mode, bridges by name, owner files, the queue. Bridge: skips owner files and removed hashes, uses
  only what the backend gave it in plugin mode, backs off 5 min after a refused upload. Wardrobe lamp green in plugin
  mode with plugin version, bridges, official backend state; F3 "Network:" line. Tested on a local Paper 26.3
  (start.sh, rcon.py) with two fullrun -Pshare clients, plugin 2.1.0 and 2.0.0: handshake,
  try-on not leaking, Upload, the other's avatar, pings 1:1, owner file refused to another client, own avatar back
  from the channel after a reset.
- 1.5.28, from players ("avatars break on the resource limit, reloading all fixes some and breaks others"):
  - Init ran on the game thread from the queue while its limit was set on the loader thread; compiled Lua charges
    the globals set last on the thread, so a loading avatar was charged to whoever ran there last (often a WORLD_TICK
    budget of 128) and both broke. init() sets its own globals (-Pfiguratest.only=reload: 0 of 10 clean before, 10 of 10).
  - Compiled Lua counts within 1-4% of the interpreter (mine-100 on DEFAULT trust, -Pfiguratest.minetrust=DEFAULT,
    costs per avatar in the log); no avatar fails only on the fork. A few run near 8192 per tick/frame on DEFAULT.
  - Another player's avatar stopped on the limit of a tick or frame (not loading) reloads from its nbt 5 s later,
    3 times in 5 minutes at most (Performance setting recover_overrun, on).
- 1.5.29: instruction limits of the Default trust are the original High (High doubled, up to the slider max). On the
  original Default 3 of mine-100 stopped (Stick Figures 12.5k per tick, Blebovski in a keyframe on ANIMATION_INST,
  Белый in its first tick); now mine-100 on DEFAULT has no limit errors left (82 run, 18 broken by themselves).
- 1.5.30: an avatar that runs out keeps what it spent on that budget (the permissions screen showed 0 everywhere after
  "Script overran resource limits!", so players could not tell which limit to raise). Checked after the players' report
  "every avatar broke after the update": not reproduced on 1.5.28 (fullrun -Ptrust=DEFAULT -Pguests=38: 35 of 38, the 3 are
  physBone avatars over the old Default render budget, Arachne Housemaid 7974 of 8192); 1.5.30 38 of 38. The update
  only installs when the game closes, the report was likely still on 1.5.27. Game test reload: 24 avatars at once.
- 1.5.34 (players' report): the wardrobe opened the context menu on a left click and its scroll bar could not be
  dragged. 26.x numbers mouse buttons the SDL way (left 1, middle 2, right 3) and the GUI still compared GLFW ones
  (left 0, right 1): a left click was a "right click", and dragging waited for button 0 that never comes. Every
  button check in the GUI goes through GlfwCompat.mouseButton (the preview's rotate/move/reset, permissions lists,
  help easter egg, sound piano were off the same way).
- 1.5.34 (players' report): with shaders other players' avatars blinked. Iris captures the entity, block entity and
  item ids and the block entity flag when geometry is submitted; worker jobs are submitted at the end of the pass,
  after block entities and particles, so shaders saw each avatar as whatever was drawn last. The state is captured
  at dispatch (inside the entity) and put back around the submit. fullrun -Pshaders=Complementary -Pburst=4: 7291 of
  7291 worker submits would have been mislabeled (AvatarJobs.irisMislabeled). fullrun -Pburst=<n> takes n shots 100 ms
  apart; game test and fullrun clients run muted.
