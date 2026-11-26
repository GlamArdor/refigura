package org.figuramc.figura.lua;

import org.figuramc.luaj.vm2.LuaTable;
import org.figuramc.luaj.vm2.LuaValue;
import org.figuramc.luaj.vm2.Varargs;

public class ReadOnlyLuaTable extends LuaTable {
    public ReadOnlyLuaTable(LuaValue table) {
        presize(table.length(), 0);
        for (Varargs n = table.next(LuaValue.NIL); !n.arg1().isnil(); n = table
                .next(n.arg1())) {
            LuaValue key = n.arg1();
            LuaValue value = n.arg(2);
            super.rawset(key, value.istable() ? value == table ? this : new ReadOnlyLuaTable(value) : value);
        }
    }
    public LuaValue setmetatable(LuaValue metatable) { return error("table is read-only"); }
    public void set(int key, LuaValue value) { error("table is read-only"); }
    public void rawset(int key, LuaValue value) { error("table is read-only"); }
    public void rawset(LuaValue key, LuaValue value) { error("table is read-only"); }
    public LuaValue remove(int pos) { return error("table is read-only"); }
    // table.sort swaps the array part directly; item tags are shared between scripts (ItemStackAPI), so no sorting either
    public void insert(int pos, LuaValue value) { error("table is read-only"); }
    public void sort(LuaValue comparator) { error("table is read-only"); }
}
