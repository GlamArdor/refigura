package org.figuramc.figura.lua;

import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import org.figuramc.figura.lua.docs.FiguraDocsManager;
import org.figuramc.figura.lua.docs.LuaTypeDoc;
import org.figuramc.figura.utils.TextUtils;
import org.figuramc.luaj.vm2.*;
import org.figuramc.luaj.vm2.lib.OneArgFunction;
import org.figuramc.luaj.vm2.lib.TwoArgFunction;
import org.figuramc.luaj.vm2.lib.VarArgFunction;

import java.lang.reflect.*;
import java.util.*;

import static java.util.Map.entry;
import static org.figuramc.luaj.vm2.LuaValue.*;

/**
 * One LuaTypeManager per LuaRuntime, so that people can be allowed to edit the metatables within.
 */
public class LuaTypeManager {

    /** Direct calls, typed results and vector components without reflection; off only for the crowd A/B. */
    public static boolean fastBridge = true;

    private final Map<Class<?>, LuaTable> metatables = new HashMap<>();

    public void generateMetatableFor(Class<?> clazz) {
        if (metatables.containsKey(clazz))
            return;
        if (!clazz.isAnnotationPresent(LuaWhitelist.class))
            throw new IllegalArgumentException("Tried to generate metatable for un-whitelisted class " + clazz.getName() + "!");

        // Ensure that all whitelisted superclasses are loaded before this one
        try {
            generateMetatableFor(clazz.getSuperclass());
        } catch (IllegalArgumentException ignored) {}

        LuaTable metatable = new TypeMetatable();

        LuaTable indexTable = new LuaTable();
        Class<?> currentClass = clazz;
        while (currentClass.isAnnotationPresent(LuaWhitelist.class)) {
            for (Method method : currentClass.getDeclaredMethods()) {
                if (!method.isAnnotationPresent(LuaWhitelist.class)) {
                    continue;
                }
                String name = method.getName();
                if (name.startsWith("__")) { // metamethods
                    if (metatable.rawget(name) == LuaValue.NIL) { // Only add the most recently declared metamethod, in the most specific subclass.
                        if (name.equals("__index")) {
                            // Custom __index implementation. First checks the regular __index table, and if it gets NIL, then calls the custom-defined __index function.
                            // vectors: one-letter components (v.x) straight from the fields, before the method table
                            // (no whitelisted method has a one-letter name, checked below)
                            boolean vector = org.figuramc.figura.math.vector.FiguraVector.class.isAssignableFrom(clazz) && !hasShortMethodName(clazz);
                            metatable.set(INDEX, new TwoArgFunction() {
                                final LuaFunction wrappedIndexer = getWrapper(method);
                                @Override
                                public LuaValue call(LuaValue arg1, LuaValue arg2) {
                                    if (vector && fastBridge && arg1.touserdata() instanceof org.figuramc.figura.math.vector.FiguraVector<?, ?> v) {
                                        LuaValue fast = v.fastIndex(arg2);
                                        if (fast != null)
                                            return fast;
                                    }
                                    LuaValue result = indexTable.get(arg2);
                                    if (result == LuaValue.NIL)
                                        result = wrappedIndexer.call(arg1, arg2);
                                    return result;
                                }
                            });
                        } else {
                            metatable.set(key(name), getWrapper(method));
                        }
                    }
                } else { // regular methods
                    indexTable.set(key(name), getWrapper(method));
                }
            }
            currentClass = currentClass.getSuperclass();
        }

        if (metatable.rawget("__index") == LuaValue.NIL)
            metatable.set(INDEX, indexTable);

        // if we don't have a special toString, then have our toString give the type name from the annotation
        if (metatable.rawget("__tostring") == LuaValue.NIL) {
            metatable.set(TOSTRING, new OneArgFunction() {
                private final LuaString val = LuaString.valueOf(clazz.getName());
                @Override
                public LuaValue call(LuaValue arg) {
                    return val;
                }
            });
        }

        // if we don't have a special __index, then have our indexer look in the next metatable up in the java inheritance.
        if (indexTable.rawget("__index") == LuaValue.NIL) {
            LuaTable superclassMetatable = metatables.get(clazz.getSuperclass());
            if (superclassMetatable != null) {
                LuaTable newMetatable = new TypeMetatable();
                newMetatable.set(INDEX, superclassMetatable.get(INDEX));
                indexTable.setmetatable(newMetatable);
            }
        }

        if (clazz == org.figuramc.figura.math.vector.FiguraVec3.class)
            VecFastPaths.install(metatable, indexTable);

        metatables.put(clazz, metatable);
    }

    // LuaJ looks metamethods up with its own constant strings (LuaValue.INDEX, ADD, ...): keys made from the method
    // names are equal but other objects, and every lookup then compared them byte by byte. Method names share the
    // pool of compiled scripts' constants (ConstantStrings), so v:dot() in compiled Lua finds them by identity.
    private static final Map<String, LuaString> KEYS = new java.util.concurrent.ConcurrentHashMap<>();
    static {
        for (LuaValue k : new LuaValue[]{INDEX, NEWINDEX, CALL, MODE, METATABLE, ADD, SUB, DIV, MUL, POW, MOD, UNM, LEN, EQ, LT, LE, TOSTRING, CONCAT})
            KEYS.put(k.tojstring(), (LuaString) k);
    }

    private static LuaString key(String name) {
        return KEYS.computeIfAbsent(name, n -> org.figuramc.luaj.vm2.lib.ConstantStrings.intern(LuaString.valueOf(n)));
    }

    private static boolean hasShortMethodName(Class<?> clazz) {
        for (Class<?> c = clazz; c != null && c.isAnnotationPresent(LuaWhitelist.class); c = c.getSuperclass())
            for (Method m : c.getDeclaredMethods())
                if (m.getName().length() == 1 && m.isAnnotationPresent(LuaWhitelist.class))
                    return true;
        return false;
    }

    public void dumpMetatables(LuaTable table) {
        for (Map.Entry<Class<?>, LuaTable> entry : metatables.entrySet()) {
            if (!entry.getKey().isAnnotationPresent(LuaTypeDoc.class))
                continue;
            String name = entry.getKey().getAnnotation(LuaTypeDoc.class).name();
            if (table.get(name) != LuaValue.NIL)
                throw new IllegalStateException("Two classes have the same type name: " + name);
            table.set(name, entry.getValue());
        }
    }

    private final Map<Class<?>, String> namesCache = new HashMap<>();
    public String getTypeName(Class<?> clazz) {
        return namesCache.computeIfAbsent(clazz, someClass -> {
            if (someClass.isAnnotationPresent(LuaTypeDoc.class))
                return someClass.getAnnotation(LuaTypeDoc.class).name();
            return someClass.getSimpleName();
        });
    }

    private static boolean[] getRequiredNotNil(Method method) {
        Parameter[] params = method.getParameters();
        boolean[] result = new boolean[params.length];
        for (int i = 0; i < params.length; i++)
            if (params[i].isAnnotationPresent(LuaNotNil.class))
                result[i] = true;
        return result;
    }

    private static final int K_USERDATA = 0, K_DOUBLE = 1, K_STRING = 2, K_BOOLEAN = 3, K_FLOAT = 4, K_INT = 5, K_LONG = 6,
            K_TABLE = 7, K_FUNCTION = 8, K_VALUE = 9, K_OBJECT = 10, K_ARRAY = 11;

    private static int[] argumentKinds(Class<?>[] types) {
        int[] kinds = new int[types.length];
        for (int i = 0; i < types.length; i++) {
            kinds[i] = switch (types[i].getName()) {
                case "java.lang.Number", "java.lang.Double", "double" -> K_DOUBLE;
                case "java.lang.String" -> K_STRING;
                case "java.lang.Boolean", "boolean" -> K_BOOLEAN;
                case "java.lang.Float", "float" -> K_FLOAT;
                case "java.lang.Integer", "int" -> K_INT;
                case "java.lang.Long", "long" -> K_LONG;
                case "org.figuramc.luaj.vm2.LuaTable" -> K_TABLE;
                case "org.figuramc.luaj.vm2.LuaFunction" -> K_FUNCTION;
                case "org.figuramc.luaj.vm2.LuaValue" -> K_VALUE;
                case "java.lang.Object" -> K_OBJECT;
                default -> types[i].isArray() ? K_ARRAY : K_USERDATA;
            };
        }
        return kinds;
    }

    private static final Object REFLECTION = new Object();

    private static final int R_ANY = 0, R_VOID = 1, R_DOUBLE = 2, R_BOOLEAN = 3, R_INT = 4, R_WRAP = 5;

    private static int resultKind(Class<?> type) {
        if (type == void.class)
            return R_VOID;
        if (type == double.class || type == Double.class)
            return R_DOUBLE;
        if (type == boolean.class || type == Boolean.class)
            return R_BOOLEAN;
        if (type == int.class || type == Integer.class)
            return R_INT;
        // a whitelisted class that javaToLua would only wrap (no Map, Collection, Component or array)
        if (type.isAnnotationPresent(LuaWhitelist.class) && !Map.class.isAssignableFrom(type) && !Collection.class.isAssignableFrom(type)
                && !Component.class.isAssignableFrom(type) && !LuaValue.class.isAssignableFrom(type))
            return R_WRAP;
        return R_ANY;
    }

    public VarArgFunction getWrapper(Method method) {
        return new VarArgFunction() {

            private final boolean isStatic = Modifier.isStatic(method.getModifiers());
            private Object caller;


            private final Class<?> clazz = method.getDeclaringClass();
            private final Class<?>[] argumentTypes = method.getParameterTypes();
            private final Object[] actualArgs = new Object[argumentTypes.length];
            private final boolean[] requiredNotNil = getRequiredNotNil(method);
            // the conversion for each parameter, worked out once instead of switching on its class name per call
            private final int[] kinds = argumentKinds(argumentTypes);
            // off the game thread (an avatar drawn on a worker), this call is carried over to the game thread
            private final boolean mainOnly = ThreadSafety.mainOnly(method);
            private final boolean tolerant = ThreadSafety.tolerant(method);
            // how the result becomes a Lua value, from the declared return type instead of javaToLua's instanceof chain
            private final int resultKind = resultKind(method.getReturnType());
            // direct call made on first use (Invokers), REFLECTION when the method has none
            private Object invoker;
            // looked up on first use: the returned class may get its metatable after this one
            private LuaTable resultMetatable;

            {
                // public methods of public classes: skips the caller access check on every call
                try {
                    method.setAccessible(true);
                } catch (RuntimeException ignored) {}
            }

            @Override
            public Varargs invoke(Varargs args) {

                if (!isStatic) {
                    try {
                        caller = args.checkuserdata(1, clazz);
                    } catch (LuaError e) {
                        String methodName = method.getName();
                        String targetType = getTypeName(clazz);
                        if (OPERATORS.containsKey(methodName)) {
                            String typeName;
                            if (args.isuserdata(1)) {
                                typeName = FiguraDocsManager.getNameFor(args.checkuserdata(1).getClass());
                            } else typeName = args.arg1().typename();

                            OperatorInfo operator = OPERATORS.get(methodName);
                            if (operator.binary) throw new LuaError(String.format(
                                    "Expected left-hand side of %s to be a %s; actually got %s",
                                    operator.name,
                                    targetType,
                                    typeName
                            ));
                            else throw new LuaError(String.format(
                                    "Expected subject of %s to be a %s; actually got %s",
                                    operator.name,
                                    targetType,
                                    typeName
                            ));
                        }
                        throw new LuaError(String.format(
                                "Use a colon (:) to call %s on a %s, instead of a dot.\nFor example, change .%s( to :%s(",
                                methodName,
                                targetType,
                                methodName,
                                methodName
                        ));
                    }
                }

                // dirty hack for QOL of ignoring the first argument if the method is static and the arg matches the class type
                int offset = isStatic && argumentTypes.length > 0 && !argumentTypes[0].isAssignableFrom(clazz) && args.isuserdata(1) && clazz.isAssignableFrom(args.checkuserdata(1).getClass()) ? 1 : 0;

                // Fill in actualArgs from args
                for (int i = 0; i < argumentTypes.length; i++) {
                    int argIndex = i + (isStatic ? 1 : 2) + offset;
                    boolean nil = args.isnil(argIndex);
                    if (nil && requiredNotNil[i])
                        throw new LuaError("bad argument: " + method.getName() + " " + argIndex + " do not allow nil values, expected " + FiguraDocsManager.getNameFor(argumentTypes[i]));
                    if (argIndex <= args.narg() && !nil) {
                        try {
                            actualArgs[i] = switch (kinds[i]) {
                                case K_DOUBLE -> args.checkdouble(argIndex);
                                case K_STRING -> args.checkjstring(argIndex);
                                case K_BOOLEAN -> args.toboolean(argIndex);
                                case K_FLOAT -> (float) args.checkdouble(argIndex);
                                case K_INT -> args.checkint(argIndex);
                                case K_LONG -> args.checklong(argIndex);
                                case K_TABLE -> args.checktable(argIndex);
                                case K_FUNCTION -> args.checkfunction(argIndex);
                                case K_VALUE -> args.arg(argIndex);
                                case K_OBJECT -> luaToJava(args.arg(argIndex));
                                case K_ARRAY -> luaVarargToJava(args, argIndex, argumentTypes[i]);
                                default -> args.checkuserdata(argIndex, argumentTypes[i]);
                            };
                        } catch (LuaError err) {
                            String expectedType = FiguraDocsManager.getNameFor(argumentTypes[i]);
                            String actualType;
                            if (args.arg(argIndex).type() == LuaValue.TUSERDATA)
                                actualType = FiguraDocsManager.getNameFor(args.arg(argIndex).checkuserdata().getClass());
                            else
                                actualType = args.arg(argIndex).typename();
                            throw new LuaError("Invalid argument " + argIndex + " to function " + method.getName() + ". Expected " + expectedType + ", but got " + actualType);
                        }
                    } else {
                        actualArgs[i] = switch (argumentTypes[i].getName()) {
                            case "double" -> 0D;
                            case "int" -> 0;
                            case "long" -> 0L;
                            case "float" -> 0f;
                            case "boolean" -> false;
                            default -> null;
                        };
                    }
                }

                // Invoke the wrapped method
                Object result;
                if (!org.figuramc.figura.avatar.AvatarJobs.isMain() && (mainOnly || tolerant)) {
                    Object target = caller;
                    Object[] callArgs = actualArgs.clone();
                    if (!tolerant)
                        org.figuramc.figura.avatar.AvatarJobs.countCarried(method);
                    try {
                        result = tolerant
                                ? method.invoke(target, callArgs)
                                : org.figuramc.figura.avatar.AvatarJobs.callOnMain(() -> method.invoke(target, callArgs));
                    } catch (InvocationTargetException e) {
                        if (tolerant)
                            return LuaValue.NIL;
                        throw e.getCause() instanceof LuaError l ? l : new LuaError(e.getCause());
                    } catch (LuaError e) {
                        throw e;
                    } catch (Exception e) {
                        if (tolerant)
                            return LuaValue.NIL;
                        throw new LuaError(e);
                    }
                } else {
                    Object inv = invoker;
                    if (inv == null)
                        invoker = inv = java.util.Objects.requireNonNullElse(Invokers.of(method), REFLECTION);
                    if (inv != REFLECTION && fastBridge) {
                        try {
                            result = Invokers.call(inv, isStatic, caller, actualArgs);
                        } catch (LuaError e) {
                            throw e;
                        } catch (Throwable e) {
                            throw new LuaError(e);
                        }
                    } else {
                        try {
                            result = method.invoke(caller, actualArgs);
                        } catch (IllegalAccessException | InvocationTargetException e) {
                            throw e.getCause() instanceof LuaError l ? l : new LuaError(e.getCause());
                        }
                    }
                }

                // Convert the return value
                return switch (fastBridge ? resultKind : R_ANY) {
                    case R_VOID -> NIL;
                    case R_DOUBLE -> result == null ? NIL : LuaValue.valueOf((Double) result);
                    case R_BOOLEAN -> result == null ? NIL : LuaValue.valueOf((Boolean) result);
                    case R_INT -> result == null ? NIL : LuaValue.valueOf((Integer) result);
                    case R_WRAP -> {
                        if (result == null)
                            yield NIL;
                        // the declared class itself (not a subclass with its own metatable) gets its metatable directly
                        LuaTable mt = resultMetatable;
                        if (mt == null)
                            resultMetatable = mt = metatables.get(method.getReturnType());
                        if (mt != null && result.getClass() == method.getReturnType()) {
                            LuaUserdata u = new LuaUserdata(result);
                            u.setmetatable(mt);
                            yield u;
                        }
                        yield javaToLua(result);
                    }
                    default -> result instanceof Varargs v ? v : javaToLua(result);
                };
            }

            @Override
            public String tojstring() {
                return "function: " + method.getName();
            }
        };
    }

    private LuaValue wrap(Object instance) {
        Class<?> clazz = instance.getClass();
        LuaTable metatable = metatables.get(clazz);
        while (metatable == null) {
            clazz = clazz.getSuperclass();
            if (clazz == Object.class)
                throw new RuntimeException("Attempt to wrap illegal type " + instance.getClass().getName() + " (not registered in LuaTypeManager's \"metatables\" map)!");
            metatable = metatables.get(clazz);
        }

        LuaUserdata result = new LuaUserdata(instance);
        result.setmetatable(metatable);
        return result;
    }

    private LuaValue wrapMap(Map<?, ?> map) {
        LuaTable table = new LuaTable();

        for (Map.Entry<?, ?> entry : map.entrySet()) {
            LuaValue key = javaToLua(entry.getKey()).arg1();
            LuaValue val = javaToLua(entry.getValue()).arg1();
            table.set(key, val);
        }

        return table;
    }

    private LuaValue wrapCollection(Collection<?> collection) {
        LuaTable table = new LuaTable();

        int i = 1;
        for (Object o : collection) {
            table.set(i++, javaToLua(o).arg1());
        }

        return table;
    }

    private Varargs wrapArray(Object array) {
        int len = Array.getLength(array);
        LuaValue[] args = new LuaValue[len];

        for (int i = 0; i < len; i++)
            args[i] = javaToLua(Array.get(array, i)).arg1();

        return LuaValue.varargsOf(args);
    }

    public Object luaVarargToJava(Varargs args, int argIndex, Class<?> argumentType) {
        if (args.arg(argIndex).istable()) {
            return luaVarargToJava(args.checktable(argIndex).unpack(), 1, argumentType);
        } else {
            Object[] obj = new Object[args.narg() - argIndex + 1];
            for (int start = argIndex; argIndex <= args.narg(); argIndex++) {
                obj[argIndex - start] = switch (argumentType.getName()) {
                    case "[Ljava.lang.Number;", "[Ljava.lang.Double;", "[D" -> args.checkdouble(argIndex);
                    case "[Ljava.lang.String;" -> args.checkjstring(argIndex);
                    case "[Ljava.lang.Boolean;", "[B" -> args.toboolean(argIndex);
                    case "[Ljava.lang.Float;", "[F" -> (float) args.checkdouble(argIndex);
                    case "[Ljava.lang.Integer;", "[I" -> args.checkint(argIndex);
                    case "[Ljava.lang.Long;", "[J" -> args.checklong(argIndex);
                    case "[Lorg.figuramc.luaj.vm2.LuaTable;" -> args.checktable(argIndex);
                    case "[Lorg.figuramc.luaj.vm2.LuaFunction;" -> args.checkfunction(argIndex);
                    case "[Lorg.figuramc.luaj.vm2.LuaValue;" -> args.arg(argIndex);
                    case "[Ljava.lang.Object;" -> luaToJava(args.arg(argIndex));
                    default -> args.checkuserdata(argIndex, argumentType);
                };
            }
            return Arrays.copyOf(obj, obj.length, (Class<? extends Object[]>) argumentType);
        }
    }

    // we need to allow string being numbers here
    // however in places like pings and print we should keep strings as strings
    public Object luaToJava(LuaValue val) {
        if (val.istable())
            return val.checktable();
        else if (val.isnumber())
            if (val instanceof LuaInteger i) // dumb
                return i.checkint();
            else if (val.isint() && val instanceof LuaString s) // very dumb
                return s.checkint();
            else
                return val.checkdouble();
        else if (val.isstring())
            return val.checkjstring();
        else if (val.isboolean())
            return val.checkboolean();
        else if (val.isfunction())
            return val.checkfunction();
        else if (val.isuserdata())
            return val.checkuserdata(Object.class);
        else
            return null;
    }

    /** Switch for the crowd A/B (1.5.5). */
    public static boolean internJavaStrings = true;
    private static final Map<String, LuaString> JAVA_STRINGS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Short strings from Java (part names, ids, modes) as one LuaString each, the same object as the compiled
     * scripts' constants (ConstantStrings): a new LuaString per call made every table lookup with it, like
     * physBone[part:getName()], compare the bytes (about a tenth of the heavy avatars' worker time).
     */
    public static LuaString luaString(String s) {
        if (!internJavaStrings || s.length() > 40)
            return LuaValue.valueOf(s);
        LuaString cached = JAVA_STRINGS.get(s);
        if (cached != null)
            return cached;
        LuaString made = org.figuramc.luaj.vm2.lib.ConstantStrings.intern(LuaValue.valueOf(s));
        if (JAVA_STRINGS.size() < 65536)
            JAVA_STRINGS.put(s, made);
        return made;
    }

    public Varargs javaToLua(Object val) {
        if (val == null)
            return LuaValue.NIL;
        else if (val instanceof LuaValue l)
            return l;
        else if (val instanceof Double d)
            return LuaValue.valueOf(d);
        else if (val instanceof String s)
            return luaString(s);
        else if (val instanceof Boolean b)
            return LuaValue.valueOf(b);
        else if (val instanceof Integer i)
            return LuaValue.valueOf(i);
        else if (val instanceof Float f)
            return LuaValue.valueOf(f);
        else if (val instanceof Byte b)
            return LuaValue.valueOf(b);
        else if (val instanceof Long l)
            return LuaValue.valueOf(l);
        else if (val instanceof Character c)
            return LuaValue.valueOf(c);
        else if (val instanceof Short s)
            return LuaValue.valueOf(s);
        else if (val instanceof Map<?,?> map)
            return wrapMap(map);
        else if (val instanceof Collection<?> collection)
            return wrapCollection(collection);
        else if (val.getClass().isArray())
            return wrapArray(val);
        else if (val instanceof Component c) {
            TextUtils.allowScriptEvents = true;
            LuaValue ret = LuaValue.valueOf(ComponentSerialization.CODEC.encodeStart(TextUtils.OPS, c).getOrThrow().toString());
            TextUtils.allowScriptEvents = false;
            return ret;
        }
        else
            return wrap(val);
    }

    private record OperatorInfo(String name, boolean binary) {}

    private static final Map<String, OperatorInfo> OPERATORS = Map.ofEntries(
            entry(INDEX.tojstring(), new OperatorInfo("indexing", true)),
            entry(NEWINDEX.tojstring(), new OperatorInfo("indexing", true)),
            entry(CALL.tojstring(), new OperatorInfo("function call", false)),
            entry(ADD.tojstring(), new OperatorInfo("+", true)),
            entry(SUB.tojstring(), new OperatorInfo("-", true)),
            entry(DIV.tojstring(), new OperatorInfo("/", true)),
            entry(MUL.tojstring(), new OperatorInfo("*", true)),
            entry(POW.tojstring(), new OperatorInfo("^", true)),
            entry(MOD.tojstring(), new OperatorInfo("%", true)),
            entry(UNM.tojstring(), new OperatorInfo("-", false)),
            entry(LEN.tojstring(), new OperatorInfo("#", false)),
            entry(EQ.tojstring(), new OperatorInfo("==", true)),
            entry(LT.tojstring(), new OperatorInfo("<", true)),
            entry(LE.tojstring(), new OperatorInfo("<=", true)),
            entry(TOSTRING.tojstring(), new OperatorInfo("tostring", false)),
            entry(CONCAT.tojstring(), new OperatorInfo("..", true))
    );
}
