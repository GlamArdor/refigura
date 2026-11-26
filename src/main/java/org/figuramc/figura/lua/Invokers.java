package org.figuramc.figura.lua;

import java.lang.invoke.LambdaMetafactory;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Direct calls of whitelisted methods for the Lua wrappers, in place of Method.invoke: a small class per method
 * (LambdaMetafactory) that calls it like compiled Java would, without the reflective access check, the argument
 * array and the accessor in between. One per method for the whole game (wrappers exist per avatar), made on the
 * method's first call from Lua. Methods it cannot handle (more than six parameters with the receiver) stay on
 * reflection.
 */
final class Invokers {
    interface R0 { Object invoke() throws Throwable; }
    interface R1 { Object invoke(Object a) throws Throwable; }
    interface R2 { Object invoke(Object a, Object b) throws Throwable; }
    interface R3 { Object invoke(Object a, Object b, Object c) throws Throwable; }
    interface R4 { Object invoke(Object a, Object b, Object c, Object d) throws Throwable; }
    interface R5 { Object invoke(Object a, Object b, Object c, Object d, Object e) throws Throwable; }
    interface R6 { Object invoke(Object a, Object b, Object c, Object d, Object e, Object f) throws Throwable; }
    interface V0 { void invoke() throws Throwable; }
    interface V1 { void invoke(Object a) throws Throwable; }
    interface V2 { void invoke(Object a, Object b) throws Throwable; }
    interface V3 { void invoke(Object a, Object b, Object c) throws Throwable; }
    interface V4 { void invoke(Object a, Object b, Object c, Object d) throws Throwable; }
    interface V5 { void invoke(Object a, Object b, Object c, Object d, Object e) throws Throwable; }
    interface V6 { void invoke(Object a, Object b, Object c, Object d, Object e, Object f) throws Throwable; }

    private static final Class<?>[] RETURNING = {R0.class, R1.class, R2.class, R3.class, R4.class, R5.class, R6.class};
    private static final Class<?>[] VOID = {V0.class, V1.class, V2.class, V3.class, V4.class, V5.class, V6.class};
    private static final Object NONE = new Object();
    private static final Map<Method, Object> CACHE = new ConcurrentHashMap<>();

    private Invokers() {}

    /** The invoker for the method, or null when it has to go through reflection. */
    static Object of(Method method) {
        Object invoker = CACHE.computeIfAbsent(method, Invokers::create);
        return invoker == NONE ? null : invoker;
    }

    private static Object create(Method method) {
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            MethodHandle impl = lookup.unreflect(method);
            MethodType implType = impl.type();
            int n = implType.parameterCount();
            if (n >= RETURNING.length)
                return NONE;
            boolean isVoid = implType.returnType() == void.class;
            Class<?> type = (isVoid ? VOID : RETURNING)[n];
            MethodType erased = MethodType.genericMethodType(n);
            MethodType dynamic = implType.wrap();
            if (isVoid) {
                erased = erased.changeReturnType(void.class);
                dynamic = dynamic.changeReturnType(void.class);
            }
            return LambdaMetafactory.metafactory(lookup, "invoke", MethodType.methodType(type), erased, impl, dynamic)
                    .getTarget().invoke();
        } catch (Throwable t) {
            return NONE;
        }
    }

    /** Calls the invoker with the receiver (null for static methods) and the converted arguments. */
    static Object call(Object invoker, boolean isStatic, Object receiver, Object[] args) throws Throwable {
        int n = args.length + (isStatic ? 0 : 1);
        Object a = isStatic ? (n > 0 ? args[0] : null) : receiver;
        int s = isStatic ? 1 : 0; // the second parameter is args[s]
        return switch (n) {
            case 0 -> invoker instanceof R0 r ? r.invoke() : run((V0) invoker);
            case 1 -> invoker instanceof R1 r ? r.invoke(a) : run((V1) invoker, a);
            case 2 -> invoker instanceof R2 r ? r.invoke(a, args[0 + s]) : run((V2) invoker, a, args[0 + s]);
            case 3 -> invoker instanceof R3 r ? r.invoke(a, args[0 + s], args[1 + s])
                    : run((V3) invoker, a, args[0 + s], args[1 + s]);
            case 4 -> invoker instanceof R4 r ? r.invoke(a, args[0 + s], args[1 + s], args[2 + s])
                    : run((V4) invoker, a, args[0 + s], args[1 + s], args[2 + s]);
            case 5 -> invoker instanceof R5 r ? r.invoke(a, args[0 + s], args[1 + s], args[2 + s], args[3 + s])
                    : run((V5) invoker, a, args[0 + s], args[1 + s], args[2 + s], args[3 + s]);
            default -> invoker instanceof R6 r ? r.invoke(a, args[0 + s], args[1 + s], args[2 + s], args[3 + s], args[4 + s])
                    : run((V6) invoker, a, args[0 + s], args[1 + s], args[2 + s], args[3 + s], args[4 + s]);
        };
    }

    private static Object run(V0 v) throws Throwable { v.invoke(); return null; }
    private static Object run(V1 v, Object a) throws Throwable { v.invoke(a); return null; }
    private static Object run(V2 v, Object a, Object b) throws Throwable { v.invoke(a, b); return null; }
    private static Object run(V3 v, Object a, Object b, Object c) throws Throwable { v.invoke(a, b, c); return null; }
    private static Object run(V4 v, Object a, Object b, Object c, Object d) throws Throwable { v.invoke(a, b, c, d); return null; }
    private static Object run(V5 v, Object a, Object b, Object c, Object d, Object e) throws Throwable { v.invoke(a, b, c, d, e); return null; }
    private static Object run(V6 v, Object a, Object b, Object c, Object d, Object e, Object f) throws Throwable { v.invoke(a, b, c, d, e, f); return null; }
}
