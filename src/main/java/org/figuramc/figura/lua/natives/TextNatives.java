package org.figuramc.figura.lua.natives;

import org.figuramc.figura.lua.FiguraLuaRuntime;
import org.figuramc.figura.lua.api.ClientAPI;
import org.figuramc.figura.lua.api.entity.EntityAPI;
import org.figuramc.figura.lua.api.extrabone.ExtraBoneAPI;
import org.figuramc.figura.math.vector.FiguraVec3;
import org.figuramc.figura.model.FiguraModelPart;
import org.figuramc.luaj.vm2.LuaError;
import org.figuramc.luaj.vm2.LuaString;
import org.figuramc.luaj.vm2.LuaTable;
import org.figuramc.luaj.vm2.LuaValue;
import org.figuramc.luaj.vm2.Varargs;
import org.figuramc.luaj.vm2.lib.VarArgFunction;

import java.util.ArrayList;
import java.util.List;

/**
 * Java versions of small hot functions, found by their exact text wherever a script has it (many file versions of a
 * library share the function), not by the hash of the whole file as physBone. The function keeps its text, lines
 * and upvalues as a local next to it ({@code __rfnXLua}); a wrapper with the old name, on the line of its last
 * "end", calls the Java version with the locals it needs and that local, and runs the local whenever the Java
 * version answers false (anything not as the library makes it: then the Lua code behaves and fails as before).
 * The Java versions make the same calls on the same Java objects as the Lua code and do the arithmetic the way
 * LuaJ does it (numbers that come out whole become integers, so -0 turns into 0 there too).
 */
final class TextNatives {
    private TextNatives() {
    }

    /** One known function: its text, what it becomes, and the Java version for a runtime. */
    record Known(String name, String text, String replacement, java.util.function.Function<FiguraLuaRuntime, VarArgFunction> make) {
    }

    // ExtraBone's helper (extrabone_lib.lua): every bone of the list bent like the player's limb, every frame
    private static final String EXTRABONE_TEXT = """
            events.RENDER:register(function(delta)
            local uuid = player:getUUID()
            if client:isModLoaded("figuraextrabone") then
            for key, value in pairs(boneList) do
            value[1]:rot(vec((ExtraBone.getBone(uuid,value[2])[2] * (180/math.pi)) * -1, 0, 0))
            end
            end
            end)""";
    private static final String EXTRABONE_NEW = """
            local function __rfnEBLua(delta)
            local uuid = player:getUUID()
            if client:isModLoaded("figuraextrabone") then
            for key, value in pairs(boneList) do
            value[1]:rot(vec((ExtraBone.getBone(uuid,value[2])[2] * (180/math.pi)) * -1, 0, 0))
            end
            end
            end events.RENDER:register(function(delta) if not __rfnEB(boneList, __rfnEBLua, delta) then return __rfnEBLua(delta) end end)""";

    // swinging_physics.lua (manuel_): every swinging part's offset rotation between the last two ticks, every frame
    private static final String SWING_TEXT = """
            function events.render(delta)
            if not handler.enabled then return end
            handler.part:setOffsetRot(lerp(_rot, rot, delta))
            end""";
    private static final String SWING_NEW = """
            local function __rfnSWLua(delta)
            if not handler.enabled then return end
            handler.part:setOffsetRot(lerp(_rot, rot, delta))
            end function events.render(delta) if not __rfnSW(handler, _rot, rot, delta, lerp, __rfnSWLua) then return __rfnSWLua(delta) end end""";

    static final List<Known> KNOWN = List.of(
            new Known("extrabone", EXTRABONE_TEXT, EXTRABONE_NEW, ExtraBoneRender::new),
            new Known("swinging_physics", SWING_TEXT, SWING_NEW, SwingRender::new)
    );

    /** The source with every known function swapped, the Java versions in the order of the prefix, or null. */
    static NativeLibraries.Rewrite rewrite(FiguraLuaRuntime runtime, String source) {
        String out = source;
        List<String> names = new ArrayList<>();
        List<LuaValue> functions = new ArrayList<>();
        for (Known known : KNOWN) {
            if (!out.contains(known.text))
                continue;
            if (known.text.lines().count() != known.replacement.lines().count())
                throw new IllegalStateException("replacement of " + known.name + " moves lines");
            out = out.replace(known.text, known.replacement);
            names.add(known.name);
            functions.add(known.make.apply(runtime));
        }
        if (names.isEmpty())
            return null;
        StringBuilder prefix = new StringBuilder("local ");
        for (int i = 0; i < names.size(); i++)
            prefix.append(i == 0 ? "" : ", ").append(local(names.get(i)));
        prefix.append(" = select(3, ...) ");
        return new NativeLibraries.Rewrite(prefix + out, functions.toArray(new LuaValue[0]), String.join("+", names));
    }

    /** The libraries whose functions a source has, or null. */
    static String known(String source) {
        if (source == null)
            return null;
        List<String> names = new ArrayList<>();
        for (Known known : KNOWN)
            if (source.contains(known.text))
                names.add(known.name);
        return names.isEmpty() ? null : String.join("+", names);
    }

    private static String local(String name) {
        return switch (name) {
            case "extrabone" -> "__rfnEB";
            case "swinging_physics" -> "__rfnSW";
            default -> throw new IllegalArgumentException(name);
        };
    }

    /** A number as LuaJ keeps it: whole values become integers, so -0 is 0. */
    static double lua(double d) {
        return LuaValue.valueOf(d).todouble();
    }

    static boolean sameBits(FiguraVec3 a, FiguraVec3 b) {
        return Double.doubleToRawLongBits(a.x) == Double.doubleToRawLongBits(b.x) && Double.doubleToRawLongBits(a.y) == Double.doubleToRawLongBits(b.y)
                && Double.doubleToRawLongBits(a.z) == Double.doubleToRawLongBits(b.z);
    }

    /** The Java side of a known function: a Java exception (not a Lua error) inside it lets the Lua function run. */
    abstract static class Native extends VarArgFunction {
        final FiguraLuaRuntime runtime;

        Native(FiguraLuaRuntime runtime) {
            this.runtime = runtime;
        }

        @Override
        public final Varargs invoke(Varargs args) {
            if (!NativeLibraries.active)
                return FALSE;
            try {
                return run(args) ? TRUE : FALSE;
            } catch (LuaError e) {
                throw e;
            } catch (RuntimeException e) {
                NativeLibraries.fallbacks++;
                return FALSE;
            }
        }

        abstract boolean run(Varargs args);

        @Override
        public String tojstring() {
            return "function: builtin";
        }
    }

    private static final LuaValue PLAYER = LuaValue.valueOf("player"), CLIENT = LuaValue.valueOf("client"),
            EXTRABONE = LuaValue.valueOf("ExtraBone"), VEC = LuaValue.valueOf("vec"), MATH = LuaValue.valueOf("math"),
            PI = LuaValue.valueOf("pi"), ENABLED = LuaValue.valueOf("enabled"), PART = LuaValue.valueOf("part");

    /**
     * extrabone_lib's RENDER function: for every {part, name} of the list, part:rot(vec(-(bend * (180 / math.pi)), 0, 0))
     * with the bend ExtraBone.getBone gives for the player's limb.
     */
    static final class ExtraBoneRender extends Native {
        /**
         * Lua instructions of the library's function less the wrapper's own (about 8): a base and every bone, measured on
         * the interpreter (game test natives: 175 for eight bones), so instruction limits hold as before.
         */
        static final int COST_BASE = 7, COST_BONE = 20;

        ExtraBoneRender(FiguraLuaRuntime runtime) {
            super(runtime);
        }

        @Override
        boolean run(Varargs args) {
            if (!(args.arg1() instanceof LuaTable boneList) || boneList.getmetatable() != null)
                return false;
            LuaValue player = runtime.global(PLAYER), client = runtime.global(CLIENT), extraBone = runtime.global(EXTRABONE);
            if (!(player.isuserdata() && player.touserdata() instanceof EntityAPI<?> entity) || !(client.isuserdata() && client.touserdata() == ClientAPI.INSTANCE)
                    || !(extraBone.isuserdata() && extraBone.touserdata() == ExtraBoneAPI.INSTANCE) || runtime.global(VEC) != runtime.sandboxVec)
                return false;
            LuaValue math = runtime.global(MATH);
            if (!math.istable())
                return false;
            String uuid = entity.getUUID();
            if (!ClientAPI.isModLoaded("figuraextrabone")) {
                runtime.takeInstructions(COST_BASE);
                return true;
            }
            LuaValue pi = math.get(PI);
            if (pi.type() != LuaValue.TNUMBER)
                return false;
            // 180/math.pi as LuaJ divides
            double scale = LuaValue.valueOf(180).div(pi).todouble();
            List<FiguraModelPart> parts = new ArrayList<>();
            List<FiguraVec3> rots = new ArrayList<>();
            LuaValue k = LuaValue.NIL;
            while (true) {
                Varargs next = boneList.next(k);
                k = next.arg1();
                if (k.isnil())
                    break;
                if (!(next.arg(2) instanceof LuaTable value) || value.getmetatable() != null)
                    return false;
                LuaValue partL = value.rawget(1), nameL = value.rawget(2);
                if (!(partL.isuserdata() && partL.touserdata() instanceof FiguraModelPart part) || !(nameL.isnil() || nameL instanceof LuaString))
                    return false;
                FiguraVec3 bend = ExtraBoneAPI.getBone(uuid, nameL.isnil() ? null : nameL.tojstring());
                // (getBone(...)[2] * (180/math.pi)) * -1 in LuaJ numbers
                double x = lua(lua(lua(bend.y) * scale) * -1);
                parts.add(part);
                rots.add(FiguraVec3.of(x, 0, 0));
            }
            if (NativeLibraries.verify) {
                // the library's own function on the same inputs; a part listed twice ends with its last rotation
                java.util.Map<FiguraModelPart, FiguraVec3> last = new java.util.LinkedHashMap<>();
                for (int i = 0; i < parts.size(); i++)
                    last.put(parts.get(i), rots.get(i));
                long before = runtime.instructionsNow();
                args.arg(2).invoke(args.arg(3));
                NativeLibraries.cost("extrabone " + parts.size(), runtime.instructionsNow() - before);
                NativeLibraries.verified++;
                for (var entry : last.entrySet())
                    if (!sameBits(entry.getKey().customization.getRot(), entry.getValue())) {
                        NativeLibraries.mismatches++;
                        if (NativeLibraries.mismatches <= 5)
                            org.figuramc.figura.FiguraMod.LOGGER.warn("extrabone mismatch on {}: java {} lua {}", entry.getKey().name, entry.getValue(), entry.getKey().customization.getRot());
                        break;
                    }
                return true;
            }
            for (int i = 0; i < parts.size(); i++)
                parts.get(i).rot(rots.get(i), null, null);
            runtime.takeInstructions(COST_BASE + COST_BONE * parts.size());
            return true;
        }
    }

    /** swinging_physics' render function of a handler: part:setOffsetRot(math.lerp(_rot, rot, delta)) while enabled. */
    static final class SwingRender extends Native {
        /** The library's function takes 16 instructions (game test natives), the wrapper about 10 of them itself. */
        static final int COST_OFF = 0, COST_ON = 6;

        SwingRender(FiguraLuaRuntime runtime) {
            super(runtime);
        }

        @Override
        boolean run(Varargs args) {
            if (!(args.arg1() instanceof LuaTable handler) || handler.getmetatable() != null)
                return false;
            if (!handler.rawget(ENABLED).toboolean()) {
                return true;
            }
            LuaValue partL = handler.rawget(PART), oldL = args.arg(2), newL = args.arg(3), deltaL = args.arg(4);
            if (!(partL.isuserdata() && partL.touserdata() instanceof FiguraModelPart part) || !(oldL.isuserdata() && oldL.touserdata() instanceof FiguraVec3 old)
                    || !(newL.isuserdata() && newL.touserdata() instanceof FiguraVec3 now) || deltaL.type() != LuaValue.TNUMBER
                    || args.arg(5) != runtime.sandboxLerp)
                return false;
            // math.lerp(a, b, t): a + (b - a) * t, the vector metamethods __sub, __mul (number), __add
            FiguraVec3 rot = old.plus(now.minus(old).scaled(deltaL.todouble()));
            if (NativeLibraries.verify) {
                long before = runtime.instructionsNow();
                args.arg(6).invoke(args.arg(4));
                NativeLibraries.cost("swinging on", runtime.instructionsNow() - before);
                NativeLibraries.verified++;
                if (!sameBits(part.customization.getOffsetRot(), rot)) {
                    NativeLibraries.mismatches++;
                    if (NativeLibraries.mismatches <= 5)
                        org.figuramc.figura.FiguraMod.LOGGER.warn("swinging_physics mismatch on {}: java {} lua {}", part.name, rot, part.customization.getOffsetRot());
                }
                return true;
            }
            part.setOffsetRot(rot, null, null);
            runtime.takeInstructions(COST_ON);
            return true;
        }
    }
}
