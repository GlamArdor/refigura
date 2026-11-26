package org.figuramc.figura.lua;

import org.figuramc.luaj.vm2.LuaTable;
import org.figuramc.luaj.vm2.LuaValue;

/**
 * The metatable of a Java type. Every field read and method call on its userdata (v.x, v:dot(w)) looks __index up
 * in it; that lookup is a hash probe through LuaJ's slot interfaces, so __index is kept in a field as well. All
 * writes of string keys go through hashset (rawset, set, scripts editing figuraMetatables), which keeps the field
 * in step with the table.
 */
public class TypeMetatable extends LuaTable {
    private LuaValue index = NIL;

    @Override
    public LuaValue rawget(LuaValue key) {
        return key == INDEX ? index : super.rawget(key);
    }

    @Override
    public void hashset(LuaValue key, LuaValue value) {
        super.hashset(key, value);
        if (key.raweq(INDEX))
            index = value == null ? NIL : value;
    }
}
