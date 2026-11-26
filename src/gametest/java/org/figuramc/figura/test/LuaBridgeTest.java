package org.figuramc.figura.test;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.nbt.CompoundTag;
import org.figuramc.figura.avatar.Avatar;
import org.figuramc.figura.avatar.AvatarManager;
import org.figuramc.figura.permissions.PermissionManager;
import org.figuramc.figura.permissions.Permissions;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Compiled Lua of another player against the 1.4.0 shortcuts of the Lua-Java bridge: vector components without
 * __index, direct method calls, typed results, cached __index of type metatables (also after a script replaces
 * it), pooled string constants, and the instruction limit counted from the worker thread's field.
 */
final class LuaBridgeTest {
    private LuaBridgeTest() {
    }

    private static final String CHECKS = """
            local function check(name, ok) if not ok then error("bridge check failed: " .. name) end end
            local v = vec(1, 2, 3)
            check("xyz", v.x == 1 and v.y == 2 and v.z == 3)
            check("rgb", v.r == 1 and v.g == 2 and v.b == 3)
            check("numeric keys", v[1] == 1 and v[3] == 3 and v["2"] == 2)
            check("underscore", v._ == 0)
            check("w of a vec3", v.w == nil and v[4] == nil and v.a == nil)
            check("swizzle", v.xy.x == 1 and v.xy.y == 2 and v.zyx.x == 3 and v.xxxx.w == 1)
            check("unknown keys", v.q == nil and v[1.5] == nil and v[0] == nil)
            local w = vec(1, 2, 3, 4)
            check("vec4", w.w == 4 and w.a == 4 and w[4] == 4)
            local u = vec(5, 6)
            check("vec2", u.x == 5 and u.y == 6 and u.z == nil and u[3] == nil)
            check("methods", v:length() > 3.74 and v:length() < 3.75 and v:dot(vec(1, 0, 0)) == 1)
            check("operators", (v + v).x == 2 and (v - v):length() == 0 and (-v).y == -2 and (v * 2).z == 6 and (v / 2).x == 0.5)
            check("method returning self", v:copy():add(1, 1, 1).x == 2 and v.x == 1)
            check("static call", vectors.vec3(7, 8, 9).z == 9 and vectors.vec(1, 2):length() > 2.23)
            check("matrix", matrices.mat4():apply(vec(1, 2, 3)).y == 2)
            check("tostring", tostring(v):find("1") ~= nil)
            check("colon misuse", not pcall(function() return v.length() end))
            check("bad argument", not pcall(function() return v:dot("x") end))
            -- the script may replace a type's __index: the cached copy follows it
            local mt = figuraMetatables.Vector3
            local old = mt.__index
            mt.__index = function(t, k) if k == "zz9" then return 42 end return old(t, k) end
            local replaced = v.zz9 == 42 and v.x == 1 and v:length() > 3
            mt.__index = old
            check("replaced __index", replaced and v.zz9 == nil)
            -- constants of different functions are one string: tables keyed in one, read in another
            local function make() return {normals = 1, pos = 2} end
            local function read(t) return t.normals + t.pos end
            check("table keys across functions", read(make()) == 3)
            -- 1.4.9 typed vec3 paths: the same results and errors as the generic wrapper
            local a, b = vec(1, 2, 3), vec(4, 5, 6)
            check("fast dot", a:dot(b) == 32)
            check("fast cross", a:crossed(b) == vec(-3, 6, -3) and a == vec(1, 2, 3))
            local c = a:copy() c:cross(b)
            check("fast cross in place", c == vec(-3, 6, -3))
            check("fast normalized", math.abs(b:normalized():length() - 1) < 1e-9 and b.x == 4)
            check("fast lengthSquared", a:lengthSquared() == 14)
            local d = a:copy() d:add(b) d:sub(vec(1, 1, 1)) d:mul(vec(2, 2, 2))
            check("fast add/sub/mul", d == vec(8, 12, 16) and a.x == 1)
            check("add with numbers", a:copy():add(1, 2, 3) == vec(2, 4, 6))
            check("number operators", (2 + a) == vec(3, 4, 5) and (a - 1) == vec(0, 1, 2) and (a * b) == vec(4, 10, 18) and (b / a).x == 4 and (2 * a).y == 4)
            check("unary minus", -a == vec(-1, -2, -3))
            check("bad operand", not pcall(function() return a + "x" end) and not pcall(function() return a + {} end))
            check("vec3 with vec2", not pcall(function() return a:dot(vec(1, 2)) end))
            check("dot without argument", not pcall(function() return a:dot() end))
            check("results are vectors", type(a + b) == "Vector3" and type(a:normalized()) == "Vector3")
            -- 1.4.9 shared item tags stay read-only
            local item = world.newItem("minecraft:diamond_sword")
            local t1, t2 = item:getTag(), world.newItem("minecraft:diamond_sword"):getTag()
            check("item tag shared", t1 == t2)
            check("item tag read-only", not pcall(function() t1.x = 1 end) and not pcall(function() table.insert(t1, 1) end) and not pcall(function() table.sort(t1) end))
            avatar:store("bridge", "passed")
            """;

    private static final int ENTITY_ID = 0x700000;

    private static final String LOOP = "local i = 0 while true do i = i + 1 end";

    static void run(ClientGameTestContext ctx, TestLog log) {
        UUID checks = load(ctx, "bridge-checks", CHECKS, 0);
        UUID loop = load(ctx, "bridge-loop", LOOP, 1);
        ctx.waitFor(mc -> loaded(checks) && loaded(loop), 1200);
        ctx.waitTicks(40); // init runs on the avatars' first ticks
        Avatar a = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(checks));
        if (!log.check("bridge test avatar loads", a != null && a.luaRuntime != null))
            return;
        log.check("bridge test script is compiled Lua", a.luaRuntime.compiled);
        String stored = ctx.computeOnClient(mc -> a.luaRuntime.avatar_meta.storedStuff.get("bridge").tojstring());
        log.check("bridge checks pass" + (a.errorText != null ? ": " + a.errorText.getString() : ""), !a.scriptError && "passed".equals(stored));
        // made like the first one, so compiled too (the runtime is dropped on the error, its flag cannot be read)
        Avatar b = ctx.computeOnClient(mc -> AvatarManager.getLoadedAvatar(loop));
        String error = b == null || b.errorText == null ? "" : b.errorText.getString();
        log.check("endless loop stops at the instruction limit (" + error.lines().findFirst().orElse("no error") + ")",
                b != null && b.scriptError && error.contains("resource limits"));
        ctx.runOnClient(mc -> {
            AvatarManager.clearAvatars(checks);
            AvatarManager.clearAvatars(loop);
            for (int i = 0; i < 2; i++) {
                net.minecraft.world.entity.Entity e = mc.level.getEntity(ENTITY_ID + i);
                if (e != null)
                    e.discard();
            }
        });
    }

    private static boolean loaded(UUID id) {
        Avatar a = AvatarManager.getLoadedAvatar(id);
        return a != null && a.loaded;
    }

    private static UUID load(ClientGameTestContext ctx, String name, String script, int index) {
        UUID id = UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
        ctx.runOnClient(mc -> {
            RemotePlayer player = new RemotePlayer(mc.level, new GameProfile(id, name));
            player.setId(ENTITY_ID + index);
            player.snapTo(-3 + index * 2, -60, 1.5, 180, 0);
            mc.level.addEntity(player);
            PermissionManager.setDefaultFor(id, Permissions.Category.MAX);
            CompoundTag nbt = new CompoundTag();
            CompoundTag metadata = new CompoundTag();
            metadata.putString("name", name);
            nbt.put("metadata", metadata);
            CompoundTag scripts = new CompoundTag();
            scripts.putByteArray("script", script.getBytes(StandardCharsets.UTF_8));
            nbt.put("scripts", scripts);
            AvatarManager.setAvatarNoFetch(id, nbt);
        });
        return id;
    }
}
