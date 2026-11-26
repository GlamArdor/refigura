package org.figuramc.figura.compat.svc;

import org.figuramc.figura.FiguraMod;
import org.figuramc.figura.lua.LuaNotNil;
import org.figuramc.figura.lua.LuaWhitelist;
import org.figuramc.figura.lua.docs.LuaMethodDoc;
import org.figuramc.figura.lua.docs.LuaMethodOverload;
import org.figuramc.figura.lua.docs.LuaTypeDoc;
import org.figuramc.luaj.vm2.LuaTable;
import org.figuramc.luaj.vm2.LuaValue;

/** The {@code svc} global from the FiguraSVC add-on by KnownSH (LGPL-2.1), kept with the same behaviour. */
@LuaWhitelist
@LuaTypeDoc(name = "FiguraSVC", value = "svc")
public class FiguraSVCAPI {

    @LuaWhitelist
    @LuaMethodDoc(
            overloads = @LuaMethodOverload(
                    argumentTypes = {LuaTable.class, Number.class},
                    argumentNames = {"pcm", "amplification"}
            ),
            value = "svc.amplify"
    )
    public LuaTable amplify(@LuaNotNil LuaTable table, Number amplification) {
        LuaTable result = new LuaTable();
        short gain = amplification == null ? 1 : amplification.shortValue();
        for (int i = 0; i < table.length(); i++) {
            int sample = table.get(i).toshort() * gain;
            sample = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, sample));
            result.set(i + 1, LuaValue.valueOf((short) sample));
        }
        return result;
    }

    @LuaWhitelist
    @LuaMethodDoc("svc.test")
    public void test() {
        FiguraMod.LOGGER.info("svc.test Logged!");
    }

    @Override
    public String toString() {
        return "FiguraSVCAPI";
    }
}
