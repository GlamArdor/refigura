package org.figuramc.figura.lua;

import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.luaj.vm2.LuaFunction;
import org.figuramc.luaj.vm2.LuaString;
import org.figuramc.luaj.vm2.LuaTable;
import org.figuramc.luaj.vm2.LuaUserdata;
import org.figuramc.luaj.vm2.LuaValue;
import org.figuramc.luaj.vm2.Varargs;
import org.figuramc.luaj.vm2.lib.VarArgFunction;

/**
 * Typed calls for the hottest vec3 methods and operators (physics and animation libraries call them thousands of
 * times a frame): when the arguments are what the method takes, the Java method is called directly, without the
 * generic wrapper's argument array, boxing and result conversion. Anything else (other types, more arguments,
 * errors) goes to the generic wrapper, so behaviour and error messages stay the same. Off with fastBridge.
 */
final class VecFastPaths {
    private VecFastPaths() {
    }

    static void install(LuaTable metatable, LuaTable indexTable) {
        // methods: self only
        unary(indexTable, "length", metatable, v -> LuaValue.valueOf(v.length()));
        unary(indexTable, "lengthSquared", metatable, v -> LuaValue.valueOf(v.lengthSquared()));
        unary(indexTable, "normalized", metatable, v -> wrap(v.normalized(), metatable));
        unary(indexTable, "normalize", metatable, v -> wrap(v.normalize(), metatable));
        unary(indexTable, "copy", metatable, v -> wrap(v.copy(), metatable));
        // methods: self and another vector
        binary(indexTable, "dot", (a, b) -> LuaValue.valueOf(a.dot(b)));
        binary(indexTable, "crossed", (a, b) -> wrap(a.crossed(b), metatable));
        binary(indexTable, "cross", (a, b) -> wrap(a.cross(b), metatable));
        binary(indexTable, "add", (a, b) -> wrap(a.add(b, 0, 0), metatable));
        binary(indexTable, "sub", (a, b) -> wrap(a.sub(b, 0, 0), metatable));
        binary(indexTable, "mul", (a, b) -> wrap(a.mul(b, 0, 0), metatable));
        // operators: vector or number on either side, the static Java metamethods decide
        operator(metatable, LuaValue.ADD, FiguraVec3::__add);
        operator(metatable, LuaValue.SUB, FiguraVec3::__sub);
        operator(metatable, LuaValue.MUL, FiguraVec3::__mul);
        operator(metatable, LuaValue.DIV, FiguraVec3::__div);
        LuaValue unm = metatable.rawget(LuaValue.UNM);
        if (unm instanceof LuaFunction generic)
            metatable.rawset(LuaValue.UNM, new VarArgFunction() {
                @Override
                public LuaValue call(LuaValue a) {
                    if (LuaTypeManager.fastBridge && a.touserdata() instanceof FiguraVec3 v)
                        return wrap(v.__unm(), metatable);
                    return generic.call(a);
                }

                @Override
                public LuaValue call(LuaValue a, LuaValue b) {
                    // Lua passes the operand twice to __unm
                    if (LuaTypeManager.fastBridge && a.touserdata() instanceof FiguraVec3 v)
                        return wrap(v.__unm(), metatable);
                    return generic.call(a, b);
                }

                @Override
                public Varargs invoke(Varargs args) {
                    return generic.invoke(args);
                }
            });
    }

    private interface Unary {
        LuaValue apply(FiguraVec3 v);
    }

    private interface Binary {
        LuaValue apply(FiguraVec3 a, FiguraVec3 b);
    }

    private interface Operator {
        FiguraVec3 apply(Object a, Object b);
    }

    private static LuaValue wrap(FiguraVec3 v, LuaTable metatable) {
        LuaUserdata u = new LuaUserdata(v);
        u.setmetatable(metatable);
        return u;
    }

    private static void unary(LuaTable index, String name, LuaTable metatable, Unary fast) {
        LuaString key = key(index, name);
        if (key == null)
            return;
        LuaFunction generic = (LuaFunction) index.rawget(key);
        index.rawset(key, new VarArgFunction() {
            @Override
            public LuaValue call(LuaValue self) {
                if (LuaTypeManager.fastBridge && self.touserdata() instanceof FiguraVec3 v && self.getmetatable() == metatable)
                    return fast.apply(v);
                return generic.call(self);
            }

            @Override
            public LuaValue call() {
                return generic.call();
            }

            @Override
            public LuaValue call(LuaValue a, LuaValue b) {
                return generic.call(a, b);
            }

            @Override
            public LuaValue call(LuaValue a, LuaValue b, LuaValue c) {
                return generic.call(a, b, c);
            }

            @Override
            public Varargs invoke(Varargs args) {
                if (args.narg() == 1)
                    return call(args.arg1());
                return generic.invoke(args);
            }

            @Override
            public String tojstring() {
                return generic.tojstring();
            }
        });
    }

    private static void binary(LuaTable index, String name, Binary fast) {
        LuaString key = key(index, name);
        if (key == null)
            return;
        LuaFunction generic = (LuaFunction) index.rawget(key);
        index.rawset(key, new VarArgFunction() {
            @Override
            public LuaValue call(LuaValue self, LuaValue other) {
                if (LuaTypeManager.fastBridge && self.touserdata() instanceof FiguraVec3 a && a.getClass() == FiguraVec3.class
                        && other.touserdata() instanceof FiguraVec3 b)
                    return fast.apply(a, b);
                return generic.call(self, other);
            }

            @Override
            public LuaValue call() {
                return generic.call();
            }

            @Override
            public LuaValue call(LuaValue a) {
                return generic.call(a);
            }

            @Override
            public LuaValue call(LuaValue a, LuaValue b, LuaValue c) {
                return generic.call(a, b, c);
            }

            @Override
            public Varargs invoke(Varargs args) {
                if (args.narg() == 2)
                    return call(args.arg1(), args.arg(2));
                return generic.invoke(args);
            }

            @Override
            public String tojstring() {
                return generic.tojstring();
            }
        });
    }

    private static void operator(LuaTable metatable, LuaValue key, Operator fast) {
        LuaValue existing = metatable.rawget(key);
        if (!(existing instanceof LuaFunction generic))
            return;
        metatable.rawset(key, new VarArgFunction() {
            @Override
            public LuaValue call(LuaValue a, LuaValue b) {
                if (LuaTypeManager.fastBridge) {
                    Object x = operand(a), y = operand(b);
                    if (x != null && y != null && (x instanceof FiguraVec3 || y instanceof FiguraVec3))
                        return wrap(fast.apply(x, y), metatable);
                }
                return generic.call(a, b);
            }

            @Override
            public Varargs invoke(Varargs args) {
                if (args.narg() == 2)
                    return call(args.arg1(), args.arg(2));
                return generic.invoke(args);
            }
        });
    }

    /** A vec3 or a number as the Java metamethod takes it, null for anything else (left to the generic path). */
    private static Object operand(LuaValue v) {
        if (v.isuserdata()) {
            Object o = v.touserdata();
            return o != null && o.getClass() == FiguraVec3.class ? o : null;
        }
        if (v.type() == LuaValue.TNUMBER)
            return v.todouble();
        return null;
    }

    private static LuaString key(LuaTable index, String name) {
        for (LuaValue k = index.next(LuaValue.NIL).arg1(); !k.isnil(); k = index.next(k).arg1())
            if (k.isstring() && k.tojstring().equals(name) && index.rawget(k) instanceof LuaFunction)
                return (LuaString) k;
        return null;
    }
}
