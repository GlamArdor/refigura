package org.luaj.vm2.lib;

import java.util.concurrent.ConcurrentHashMap;

import org.luaj.vm2.LuaString;

/**
 * ContikRP fork: one shared instance per short string constant of compiled Lua (LuaJC) and per Java type member
 * name. Each compiled function is its own class with its own constants, so a key written by one function and read
 * by another (t.normals) was an equal but different string, and every table lookup compared it byte by byte.
 * With one instance the lookup ends at the identity check. Only constants come here, never strings made at run
 * time, so the pool grows with the scripts loaded; past the cap strings are returned as they are.
 */
public final class ConstantStrings {
	private static final int MAX_LENGTH = 40;
	private static final int MAX_SIZE = 1 << 18;
	private static final ConcurrentHashMap<LuaString, LuaString> POOL = new ConcurrentHashMap<LuaString, LuaString>();

	private ConstantStrings() {
	}

	public static LuaString intern(LuaString s) {
		if (s.m_length > MAX_LENGTH)
			return s;
		LuaString pooled = POOL.get(s);
		if (pooled != null)
			return pooled;
		if (POOL.size() >= MAX_SIZE)
			return s;
		pooled = POOL.putIfAbsent(s, s);
		return pooled != null ? pooled : s;
	}
}
