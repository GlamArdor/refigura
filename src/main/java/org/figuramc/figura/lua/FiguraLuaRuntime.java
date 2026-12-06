package org.figuramc.figura.lua;

import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.Entity;
import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.lua.api.AvatarAPI;
import org.figuramc.figura.lua.api.HostAPI;
import org.figuramc.figura.lua.api.RendererAPI;
import org.figuramc.figura.lua.api.TextureAPI;
import org.figuramc.figura.lua.api.action_wheel.ActionWheelAPI;
import org.figuramc.figura.lua.api.entity.EntityAPI;
import org.figuramc.figura.lua.api.entity.NullEntity;
import org.figuramc.figura.lua.api.event.EventsAPI;
import org.figuramc.figura.lua.api.event.LuaEvent;
import org.figuramc.figura.lua.api.keybind.KeybindAPI;
import org.figuramc.figura.lua.api.nameplate.NameplateAPI;
import org.figuramc.figura.lua.api.ping.PingAPI;
import org.figuramc.figura.lua.api.vanilla_model.VanillaModelAPI;
import org.figuramc.figura.permissions.Permissions;
import org.figuramc.figura.utils.PathUtils;
import org.figuramc.luaj.vm2.*;
import org.figuramc.luaj.vm2.compiler.LuaC;
import org.figuramc.luaj.vm2.lib.*;
import org.figuramc.luaj.vm2.lib.jse.JseBaseLib;
import org.figuramc.luaj.vm2.lib.jse.JseMathLib;
import org.figuramc.luaj.vm2.lib.jse.JseStringLib;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Stack;
import java.util.function.Function;

/**
 * One runtime per avatar
 */
public class FiguraLuaRuntime {

    // Global API instances
    //---------------------------------
    public EntityAPI<?> entityAPI;
    public EventsAPI events;
    public VanillaModelAPI vanilla_model;
    public KeybindAPI keybinds;
    public HostAPI host;
    public NameplateAPI nameplate;
    public RendererAPI renderer;
    public ActionWheelAPI action_wheel;
    public AvatarAPI avatar_meta;
    public PingAPI ping;
    public TextureAPI texture;

    //---------------------------------

    public final Avatar owner;
    private final Globals userGlobals = new Globals();
    private final LuaFunction setHookFunction;
    private final LuaFunction getInfoFunction;
    protected final Map<String, String> scripts = new HashMap<>();
    private final Map<String, Varargs> loadedScripts = new HashMap<>();
    private final Stack<String> loadingScripts = new Stack<>();
    public final LuaTypeManager typeManager = new LuaTypeManager();
    /** Extra chunk arguments of script files swapped for Java versions of known libraries (lua.natives). */
    private final Map<String, LuaValue[]> nativeChunkArgs = new HashMap<>();
    /** How many script files of this avatar run with Java versions of library functions. */
    public int nativeLibraries;
    /** vec and math.clamp as the sandbox made them, for the Java library functions to see they were not replaced. */
    public LuaValue sandboxVec, sandboxClamp, sandboxLerp;

    /** For game tests comparing two copies of one avatar: math.random of every new runtime starts from this seed. */
    public static volatile Long testRandomSeed;

    /** A global of this avatar's scripts, read like a script reads it. */
    public LuaValue global(LuaValue name) {
        return userGlobals.get(name);
    }

    public FiguraLuaRuntime(Avatar avatar, Map<String, String> scripts) {
        this.owner = avatar;
        this.compiled = compileScripts && org.figuramc.figura.config.Configs.COMPILE_LUA.value && !avatar.isHost && !readsCallStack(scripts);
        this.scripts.putAll(scripts);
        for (Map.Entry<String, String> script : scripts.entrySet()) {
            org.figuramc.figura.lua.natives.NativeLibraries.Rewrite rewrite = org.figuramc.figura.lua.natives.NativeLibraries.rewrite(this, script.getValue());
            if (rewrite != null) {
                this.scripts.put(script.getKey(), rewrite.source());
                nativeChunkArgs.put(script.getKey(), rewrite.chunkArgs());
                nativeLibraries++;
            }
        }

        // Each user gets their own set of globals as well.
        userGlobals.load(new JseBaseLib());
        userGlobals.load(new Bit32Lib());
        userGlobals.load(new TableLib());
        userGlobals.load(new JseStringLib());
        userGlobals.load(new JseMathLib());

        LuaC.install(userGlobals);

        userGlobals.load(new DebugLib());
        LuaTable debugLib = userGlobals.get("debug").checktable();
        setHookFunction = debugLib.get("sethook").checkfunction();
        getInfoFunction = debugLib.get("getinfo").checkfunction();

        setupFiguraSandbox();

        FiguraAPIManager.setupTypesAndAPIs(this);
        setUser(null);

        loadExtraLibraries();
        if (testRandomSeed != null)
            userGlobals.get("math").get("randomseed").call(LuaValue.valueOf(testRandomSeed));
        sandboxVec = userGlobals.get("vec");
        sandboxClamp = userGlobals.get("math").get("clamp");
        sandboxLerp = userGlobals.get("math").get("lerp");

        LuaTable figuraMetatables = new LuaTable();
        typeManager.dumpMetatables(figuraMetatables);
        setGlobal("figuraMetatables", figuraMetatables);

        if (compiled)
            precompile();
    }

    public void registerClass(Class<?> clazz) {
        typeManager.generateMetatableFor(clazz);
    }

    public void setGlobal(String name, Object obj) {
        userGlobals.rawset(name, typeManager.javaToLua(obj).arg1());
    }

    public void setUser(Entity user) {
        Object val;
        if (user == null) {
            entityAPI = null;
            val = NullEntity.INSTANCE;
        } else {
            val = entityAPI = EntityAPI.wrap(user);
        }

        userGlobals.rawset("user", typeManager.javaToLua(val).arg1());
        userGlobals.rawset("player", userGlobals.rawget("user"));
    }

    public Entity getUser() {
        return entityAPI != null && entityAPI.isLoaded() ? entityAPI.getEntity() : null;
    }

    // init runtime //

    private void setupFiguraSandbox() {
        // actual sandbox file
        try (InputStream inputStream = FiguraMod.class.getResourceAsStream("/assets/" + FiguraMod.MOD_ID + "/scripts/sandbox.lua")) {
            if (inputStream == null) throw new IOException("Unable to get resource");
            userGlobals.load(new String(inputStream.readAllBytes()), "sandbox").call();
        } catch (Exception e) {
            error(new LuaError("Failed to load builtin sandbox script:\n" + e.getMessage()));
        }

        // read only string metatable
        LuaString.s_metatable = new ReadOnlyLuaTable(LuaString.s_metatable);
    }

    private void loadExtraLibraries() {
        // require
        this.setGlobal("require", require);

        // listFiles
        this.setGlobal("listFiles", listFiles);

        // custom loadstring
        LuaValue loadstring = loadstringConstructor.apply(this);
        this.setGlobal("load", loadstring);
        this.setGlobal("loadstring", loadstring);

        // load print functions
        FiguraLuaPrinter.loadPrintFunctions(this);

        // load JSON functions
        FiguraLuaJson.loadFunctions(this);

        // load math library
        try (InputStream inputStream = FiguraMod.class.getResourceAsStream("/assets/" + FiguraMod.MOD_ID + "/scripts/math.lua")) {
            if (inputStream == null) throw new IOException("Unable to get resource");
            userGlobals.load(new String(inputStream.readAllBytes()), "math").call();
        } catch (Exception e) {
            error(new LuaError("Failed to load builtin math script:\n" + e.getMessage()));
        }

        // Change the type() function
        setGlobal("type", new OneArgFunction() {
            @Override
            public LuaValue call(LuaValue arg) {
                if (arg.type() == LuaValue.TUSERDATA)
                    return LuaString.valueOf(typeManager.getTypeName(arg.checkuserdata().getClass()));
                if (arg.type() == LuaValue.TTABLE && arg.getmetatable() != null) {
                    LuaValue __type = arg.getmetatable().rawget("__type");
                    if (!__type.isnil())
                        return __type;
                }
                return LuaString.valueOf(arg.typename());
            }

            @Override
            public String tojstring() {
                return typename() + ": type";
            }
        });

        // Change the pairs() function
        LuaFunction globalPairs = userGlobals.get("pairs").checkfunction();
        setGlobal("pairs", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs varargs) {
                LuaValue arg1 = varargs.arg1();
                int type = arg1.type();
                if ((type == LuaValue.TTABLE || type == LuaValue.TUSERDATA) && arg1.getmetatable() != null) {
                    LuaValue __pairs = arg1.getmetatable().rawget("__pairs");
                    if (__pairs.isfunction())
                        return __pairs.invoke(varargs);
                }
                return globalPairs.invoke(varargs);
            }

            @Override
            public String tojstring() {
                return typename() + ": pairs";
            }
        });

        // Change the ipairs() function
        LuaFunction globalIPairs = userGlobals.get("ipairs").checkfunction();
        setGlobal("ipairs", new VarArgFunction() {
            @Override
            public Varargs invoke(Varargs varargs) {
                LuaValue arg1 = varargs.arg1();
                int type = arg1.type();
                if ((type == LuaValue.TTABLE || type == LuaValue.TUSERDATA) && arg1.getmetatable() != null) {
                    LuaValue __ipairs = arg1.getmetatable().rawget("__ipairs");
                    if (__ipairs.isfunction())
                        return __ipairs.invoke(varargs);
                }
                return globalIPairs.invoke(varargs);
            }

            @Override
            public String tojstring() {
                return typename() + ": ipairs";
            }
        });
    }

    private final VarArgFunction require = new VarArgFunction() {
        @Override
        public Varargs invoke(Varargs arg) {
            Path path = PathUtils.getPath(arg.checkstring(1));
            Path dir = PathUtils.getWorkingDirectory(getInfoFunction, callingCompiledScript());
            String scriptName = PathUtils.computeSafeString(
                PathUtils.isAbsolute(path) ? path : dir.resolve(path)
            );

            if (loadingScripts.contains(scriptName))
                throw new LuaError("Detected circular dependency in script " + loadingScripts.peek());

            return initializeScript(scriptName);
        }

        @Override
        public String tojstring() {
            return "function: require";
        }
    };

    private final TwoArgFunction listFiles = new TwoArgFunction() {
        @Override
        public LuaValue call(LuaValue folderPath, LuaValue includeSubfolders) {
            Path path = PathUtils.getPath(folderPath);
            Path dir = PathUtils.getWorkingDirectory(getInfoFunction, callingCompiledScript());

            Path targetPath = (PathUtils.isAbsolute(path) ? path : dir.resolve(path)).normalize();

            boolean subFolders = !includeSubfolders.isnil() && includeSubfolders.checkboolean();

            // iterate over all script names and add them if their name starts with the path query
            int i = 1;
            LuaTable table = new LuaTable();
            for (String s : scripts.keySet()) {
                Path scriptPath = PathUtils.getPath(s);

                // Add to table only if the beginning of the path matches
                if (!(scriptPath.startsWith(targetPath)))
                    continue;
                // remove the common parent
                Path result = targetPath.relativize(scriptPath);
                // Paths always have at least one name.
                // If we do not allow subfolders, only allow paths that directly point to a file
                if (!subFolders && result.getNameCount()!=1)
                    continue;
                table.set(i++, LuaValue.valueOf(s.replace('/', '.')));
            }

            return table;
        }
    };
    
    private static final Function<FiguraLuaRuntime, LuaValue> loadstringConstructor = runtime -> new VarArgFunction() {
        @Override
        public Varargs invoke(Varargs args) {
            try {
                // Get source provider function or get string value and create input stream out of that
                LuaValue val = args.arg(1);
                InputStream ld;
                if (val.isfunction()) {
                    ld = new FuncStream(val.checkfunction());
                } else if (val.isstring()) {
                    ld = new ByteArrayInputStream(val.checkstring().m_bytes);
                } else {
                    throw new LuaError("chunk source is neither a string nor function");
                }

                // Get chunk name (this is what it will display as in the source name, like script)
                val = args.arg(2);
                String chunkName = val.isstring() ? val.tojstring() : "loadstring";

                // get environment in which will be used to get global values from, does not make extra lookups outside this table
                val = args.arg(3);
                LuaTable environment = val.istable() ? val.checktable() : null;

                // create the function from arguments
                LuaValue chunk = runtime.userGlobals.load(ld, chunkName, "t", runtime.userGlobals);
                // adjust the globals so that the debug hooks function correctly *and* the environment also works
                if (environment != null && chunk instanceof LuaClosure) {
                    UpValue[] upvalues = ((LuaClosure) chunk).upValues;
                    if (upvalues.length > 0 && upvalues[0].getValue() == runtime.userGlobals) {
                        upvalues[0].setValue(environment);
                    }
                }

                return chunk;
            } catch (LuaError e) {
                return varargsOf(NIL, e.getMessageObject());
            }
        }

        @Override
        public String tojstring() {
            return "function: loadstring";
        }

        // Class that creates input stream from 
        private static class FuncStream extends InputStream {
            private final LuaFunction function;
            // start at the end of empty string so next index will get first result
            private String string = "";
            private int index = 0;

            public FuncStream(LuaFunction function) {
                this.function = function;
            }

            @Override
            public int read() {
                // if next index is out of bounds
                if (++index >= string.length()) {
                    // reset index
                    index = 0;
                    // fetch next functon value
                    Varargs result = function.invoke();
                    // check if we hit the end, that is nil, no value or empty string
                    if (!result.isstring(1) || result.arg1().length() < 1)
                        return -1;
                    // get string from result of calling function
                    string = new String(result.checkstring(1).m_bytes, StandardCharsets.UTF_8);
                }
                // return next index
                return string.charAt(index);
            }
        }
    };

    // init event //

    private Varargs initializeScript(String str){
        Path path = PathUtils.getPath(str);
        String name = PathUtils.computeSafeString(path);

        // already loaded
        Varargs val = loadedScripts.get(name);
        if (val != null)
            return val;

        // not found
        String src = scripts.get(name);
        if (src == null)
            throw new LuaError("Tried to require nonexistent script \"" + name + "\"!");

        this.loadingScripts.push(name);

        // load
        String directory = PathUtils.computeSafeString(path.getParent());
        String fileName = PathUtils.computeSafeString(path.getFileName());
        LuaValue[] nativeArgs = nativeChunkArgs.get(name);
        Varargs chunkArgs;
        if (nativeArgs == null) {
            chunkArgs = LuaValue.varargsOf(LuaValue.valueOf(directory), LuaValue.valueOf(fileName));
        } else {
            LuaValue[] all = new LuaValue[2 + nativeArgs.length];
            all[0] = LuaValue.valueOf(directory);
            all[1] = LuaValue.valueOf(fileName);
            System.arraycopy(nativeArgs, 0, all, 2, nativeArgs.length);
            chunkArgs = LuaValue.varargsOf(all);
        }
        Varargs value = loadChunk(src, name).invoke(chunkArgs);
        if (value == LuaValue.NIL)
            value = LuaValue.TRUE;

        // cache and return
        loadedScripts.put(name, value);
        loadingScripts.pop();
        return value;
    };

    /**
     * Held while this avatar's Lua runs. LuaJ is not thread safe, and the voice chat thread runs the
     * HOST_MICROPHONE event; everything else runs on the main thread and only ever waits on that.
     */
    public final java.util.concurrent.locks.ReentrantLock lock = new java.util.concurrent.locks.ReentrantLock();

    public boolean init(ListTag autoScripts) {
        if (scripts.isEmpty())
            return false;

        owner.luaRuntime = this;

        lock.lock();
        try {
            // the limit was set on the loading thread, init runs on the game thread: without this compiled code
            // charged whichever avatar ran there last, and reloading one avatar broke another one
            org.figuramc.luaj.vm2.lib.DebugLib.setCompiledGlobals(userGlobals);
            runningLimit = owner.init;
            if (autoScripts == null) {
                for (String name : scripts.keySet())
                    initializeScript(name);
            } else {
                for (Tag name : autoScripts)
                    initializeScript(name.asString().get());
            }
        } catch (Exception | StackOverflowError e) {
            error(e);
            return false;
        } finally {
            lock.unlock();
        }

        return true;
    }

    // error ^-^ //

    public void error(Throwable e) {
        if (!org.figuramc.figura.avatar.AvatarJobs.isMain()) {
            // chat, sounds and buffers belong to the game thread
            org.figuramc.figura.avatar.AvatarJobs.runOnMain(() -> error(e));
            return;
        }
        FiguraLuaPrinter.sendLuaError(parseError(e), owner);
        owner.scriptError = true;
        owner.luaRuntime = null;
        owner.clearParticles();
        owner.clearSounds();
        owner.closeBuffers();
        owner.closeStreams();
    }

    public static LuaError parseError(Throwable e) {
        LuaError error = e instanceof LuaError lua ? lua : e instanceof StackOverflowError ? new LuaError("Stack Overflow") : new LuaError(e);
        return withCompiledLocation(error, e);
    }

    /**
     * Compiled scripts do not put "script:line" in front of their errors like the interpreter does; the line
     * is in the Java stack instead (the compiler writes the script name and lines into the class), so it is
     * taken from there.
     */
    private static LuaError withCompiledLocation(LuaError error, Throwable source) {
        String message = error.getMessage();
        for (StackTraceElement frame : source.getStackTrace()) {
            String file = frame.getFileName();
            if (file == null || !file.endsWith(".lua") || frame.getLineNumber() < 0)
                continue;
            String location = file.substring(0, file.length() - 4) + ":" + frame.getLineNumber();
            if (message != null && message.startsWith(location))
                return error;
            LuaError located = new LuaError(location + " " + message);
            located.setStackTrace(source.getStackTrace());
            return located;
        }
        return error;
    }

    // avatar limiting //

    private final ZeroArgFunction onReachedLimit = new ZeroArgFunction() {
        @Override
        public LuaValue call() {
            FiguraMod.LOGGER.warn("Avatar {} bypassed resource limits with {} instructions", owner.owner, getInstructions());
            LuaError error = new LuaError("Script overran resource limits!");
            // a frame or tick that ran over can go fine the next time (more on screen, an animation started);
            // loading ran over on every try
            owner.overranEvent = runningLimit != owner.init;
            // what it ran out on stays readable in the permissions screen (it showed 0 everywhere after the error)
            if (runningLimit != null)
                runningLimit.use(getInstructions());
            owner.noPermissions.add(Permissions.INIT_INST);
            setInstructionLimit(1);
            throw error;
        }
    };

    /** The budget the running Lua pays from, to tell loading apart from events when it runs out. */
    private Avatar.Instructions runningLimit;

    public void setInstructionLimit(int limit) {
        // compiled code charges whichever globals this thread runs now
        org.figuramc.luaj.vm2.lib.DebugLib.setCompiledGlobals(userGlobals);
        userGlobals.running.state.bytecodes = 0;
        setHookFunction.invoke(LuaValue.varargsOf(onReachedLimit, LuaValue.EMPTYSTRING, LuaValue.valueOf(Math.max(limit, 1))));
    }

    public int getInstructions() {
        return userGlobals.running.state.bytecodes;
    }

    /** Instructions this runtime's running script has paid so far (game test: what a Lua function costs). */
    public long instructionsNow() {
        return userGlobals.running.state.bytecodes;
    }

    public void takeInstructions(int amount) {
        userGlobals.running.state.bytecodes += amount;
    }

    // script execution //

    public LuaValue load(String name, String src) {
        return loadChunk(src, name);
    }

    // -- compiled Lua (LuaJC) -- //

    /**
     * Compiled functions keep no frames in LuaJ's debug call stack, so anything that looks at it sees other
     * frames than in the interpreter: error(msg, level) with a level above 1 names the wrong caller, debug.traceback
     * and getinfo walk it. Avatars that read it are interpreted: debug.traceback/getinfo/getlocal, and error with an
     * empty message and a level, whose only content is the caller's place (the Molang helper for keyframes catches
     * error('', 4) and reads the animation name from it). error("text", 2) as libraries use it to blame the caller
     * of a bad argument only changes the place in the message: until 1.5.12 it made every avatar with GSAnimBlend,
     * EZAnims, JimmyAnims, KattArmor or SquAPI interpreted (two thirds of the test crowd).
     */
    private static final java.util.regex.Pattern CALL_STACK_USE = java.util.regex.Pattern.compile(
            "\\berror\\s*\\(\\s*(?:''|\"\")\\s*,\\s*[2-9]\\s*\\)|\\bdebug\\s*\\.\\s*(?:traceback|getinfo|getlocal)\\b");

    static boolean readsCallStack(Map<String, String> scripts) {
        for (String source : scripts.values())
            if (source != null && CALL_STACK_USE.matcher(source).find())
                return true;
        return false;
    }

    /** Whether this runtime's script files are compiled to Java bytecode; see {@link #loadChunk}. */
    public final boolean compiled;
    /** Switched off for measuring; new runtimes only. */
    public static volatile boolean compileScripts = true;

    /**
     * Loads one script file. For other players' avatars it is compiled to Java bytecode, about twice as fast as
     * the interpreter; the compiled code still pays for its instructions (DebugLib.useInstructions), so the
     * permission limits hold. Anything the compiler cannot take is interpreted as before, and so is the
     * player's own avatar, where readable errors matter more. load() called by scripts stays interpreted:
     * its environment argument needs an interpreted closure.
     */
    /** Script names by the source file name LuaJC gives their classes ("a/b.lua"), see callingCompiledScript. */
    private final Map<String, String> compiledSources = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The compiled script that called into Java right now, from the Java stack (LuaJC writes the script into
     * the classes as their source file), or null when the caller is interpreted. require and listFiles
     * resolve relative paths against it, which debug.getinfo can only do for interpreted code.
     */
    private String callingCompiledScript() {
        if (!compiled)
            return null;
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            String file = frame.getFileName();
            if (file != null && file.endsWith(".lua")) {
                String name = compiledSources.get(file);
                if (name != null)
                    return name;
            }
        }
        return null;
    }

    private static String luaJCSourceName(String name) {
        String stub = name.endsWith(".lua") ? name.substring(0, name.length() - 4) : name;
        String file = stub.replace('.', '/') + ".lua";
        return file.startsWith("@") ? file.substring(1) : file;
    }

    /** Generated classes by script file name and source, shared by every avatar that brings the same script. */
    private static final Map<String, org.figuramc.luaj.vm2.luajc.JavaGen> GENERATED = new java.util.concurrent.ConcurrentHashMap<>();

    static {
        // BCEL keeps its class repositories in a plain HashMap that every generated class looks up: the first two
        // avatars compiled at once on two loader threads both inserted into it (ConcurrentModificationException,
        // the script fell back to the interpreter). Made here, before any loader runs, later lookups only read.
        org.figuramc.bcel.util.SyntheticRepository.getInstance();
    }

    /** Script files compiled ahead (see precompile), by name; only these run compiled. */
    private static final java.util.Set<String> COMPILE_FAILURES = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<String, LuaFunction> precompiled = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Compiles every script file of the avatar to Java classes. Runs where the runtime is made, on the avatar
     * loading thread, so a crowd of avatars joining does not freeze the game while the compiler works. A
     * script the compiler cannot take (or with a syntax error) is left out and interpreted.
     */
    private void precompile() {
        long start = System.nanoTime();
        for (Map.Entry<String, String> script : scripts.entrySet()) {
            String name = script.getKey();
            try {
                long t0 = System.nanoTime();
                org.figuramc.luaj.vm2.Prototype prototype = userGlobals.compilePrototype(new java.io.StringReader(script.getValue()), name);
                String file = luaJCSourceName(name);
                String classname = javaClassName(file);
                long t1 = System.nanoTime();
                // the same library (animation helpers...) comes with many avatars: generated once per session
                String key = file + "\n" + script.getValue();
                org.figuramc.luaj.vm2.luajc.JavaGen gen = GENERATED.get(key);
                if (gen == null) {
                    gen = new org.figuramc.luaj.vm2.luajc.JavaGen(prototype, classname, file, false);
                    if (GENERATED.size() > 256)
                        GENERATED.clear();
                    GENERATED.put(key, gen);
                }
                long t2 = System.nanoTime();
                if (hasHugeMethod(gen)) {
                    // the JVM never compiles methods this big, they would run slower than the interpreter
                    FiguraMod.LOGGER.debug("Script {} of {} has a function too big to compile, interpreting it", name, owner.entityName);
                    continue;
                }
                org.figuramc.luaj.vm2.luajc.JavaLoader loader = new org.figuramc.luaj.vm2.luajc.JavaLoader();
                loader.include(gen);
                // made (and so verified) here; the environment is set when the script is required
                LuaFunction function = (LuaFunction) loader.loadClass(gen.classname).getDeclaredConstructor().newInstance();
                // the classes of inner functions are verified when the script first makes them: a generator bug
                // there threw VerifyError into the render thread and closed the game. Verified here, the script is
                // interpreted instead
                linkInners(gen, loader);
                long t3 = System.nanoTime();
                if (t3 - t0 > 200_000_000L)
                    FiguraMod.LOGGER.debug("slow compile {} ({} chars, {} functions): parse {} ms, codegen {} ms, define {} ms", name, script.getValue().length(), countPrototypes(prototype),
                            (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, (t3 - t2) / 1_000_000);
                precompiled.put(name, function);
                compiledSources.put(file, name);
            } catch (LuaError e) {
                // a syntax error: loading it later reports it the usual way
            } catch (Throwable t) {
                FiguraMod.LOGGER.warn("Could not compile script {} of {}, interpreting it: {}", name, owner.entityName, t.toString());
                // the whole trace once per kind of failure: a missing class says which loader could not see it
                if (COMPILE_FAILURES.add(t.getClass().getName()))
                    FiguraMod.LOGGER.warn("First compile failure of this kind", t);
            }
        }
        FiguraMod.LOGGER.debug("Compiled {} of {} scripts of {} in {} ms", precompiled.size(), scripts.size(), owner.entityName, (System.nanoTime() - start) / 1_000_000);
    }

    private static void linkInners(org.figuramc.luaj.vm2.luajc.JavaGen gen, ClassLoader loader) throws ClassNotFoundException {
        if (gen.inners == null)
            return;
        for (org.figuramc.luaj.vm2.luajc.JavaGen inner : gen.inners) {
            Class.forName(inner.classname, true, loader);
            linkInners(inner, loader);
        }
    }

    /** HotSpot leaves methods over 8000 bytes of bytecode to its interpreter (DontCompileHugeMethods). */
    private static final int HUGE_METHOD = 8000;

    private static boolean hasHugeMethod(org.figuramc.luaj.vm2.luajc.JavaGen gen) {
        try {
            org.figuramc.bcel.classfile.JavaClass parsed = new org.figuramc.bcel.classfile.ClassParser(new java.io.ByteArrayInputStream(gen.bytecode), gen.classname).parse();
            for (org.figuramc.bcel.classfile.Method method : parsed.getMethods()) {
                org.figuramc.bcel.classfile.Code code = method.getCode();
                if (code != null && code.getCode().length > HUGE_METHOD)
                    return true;
            }
        } catch (java.io.IOException e) {
            return true;
        }
        if (gen.inners != null)
            for (org.figuramc.luaj.vm2.luajc.JavaGen inner : gen.inners)
                if (hasHugeMethod(inner))
                    return true;
        return false;
    }

    private static int countPrototypes(org.figuramc.luaj.vm2.Prototype p) {
        int n = 1;
        if (p.p != null)
            for (org.figuramc.luaj.vm2.Prototype child : p.p)
                n += countPrototypes(child);
        return n;
    }

    private static String javaClassName(String file) {
        String stub = file.endsWith(".lua") ? file.substring(0, file.length() - 4) : file;
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < stub.length(); i++) {
            char c = stub.charAt(i);
            name.append(i == 0 && Character.isJavaIdentifierStart(c) || i > 0 && Character.isJavaIdentifierPart(c) ? c : '_');
        }
        return name.toString();
    }

    private LuaValue loadChunk(String src, String name) {
        LuaFunction function = precompiled.remove(name);
        if (function != null && src.equals(scripts.get(name))) {
            function.initupvalue1(userGlobals);
            return function;
        }
        return userGlobals.load(src, name, userGlobals);
    }

    public Varargs run(Object toRun, Avatar.Instructions limit, Object... args) {
        lock.lock();
        try {
            return runLocked(toRun, limit, args);
        } finally {
            lock.unlock();
        }
    }

    private Varargs runLocked(Object toRun, Avatar.Instructions limit, Object... args) {
        // parse args
        LuaValue[] values = new LuaValue[args.length];
        for (int i = 0; i < values.length; i++)
            values[i] = typeManager.javaToLua(args[i]).arg1();

        Varargs val = LuaValue.varargsOf(values);

        // set instructions limit
        runningLimit = limit;
        setInstructionLimit(limit.remaining);

        // get and call event
        try {
            Varargs ret;
            if (toRun instanceof LuaEvent event)
                ret = event.call(val);
            else if (toRun instanceof String event)
                ret = events.__index(event).call(val);
            else if (toRun instanceof LuaValue func)
                ret = func.invoke(val);
            else
                throw new IllegalArgumentException("Internal event error - Invalid type to run! (" + toRun.getClass().getSimpleName() + ")");

            // use instructions
            limit.use(getInstructions());
            // and return the value
            return ret;
        } catch (Exception | StackOverflowError e) {
            error(e);
        }

        // failsafe return
        return null;
    }
}
