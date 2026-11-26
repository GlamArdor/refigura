package org.figuramc.figura.math.vector;

import org.figuramc.figura.lua.FiguraLuaPrinter;
import org.figuramc.figura.math.matrix.FiguraMatrix;
import org.figuramc.figura.utils.MathUtils;
import org.figuramc.luaj.vm2.LuaInteger;
import org.figuramc.luaj.vm2.LuaString;
import org.figuramc.luaj.vm2.LuaValue;

public abstract class FiguraVector<T extends FiguraVector<T, M>, M extends FiguraMatrix<M, T>> {

    public abstract double lengthSquared();
    public double length() {
        return Math.sqrt(lengthSquared());
    }

    public abstract T copy();
    public abstract double dot(T other);

    public abstract T set(T other);
    public abstract T add(T other);
    public abstract T subtract(T other);
    public abstract T offset(double factor);
    public abstract T multiply(T other);
    public abstract T transform(M mat);
    public abstract T divide(T other);
    public abstract T reduce(T other);
    public abstract T scale(double factor);
    public abstract double[] unpack();

    @SuppressWarnings("unchecked")
    public T normalize() {
        double len = length();
        if (len > 0)
            scale(1 / len);
        return (T) this;
    }
    @SuppressWarnings("unchecked")
    public T clampLength(Double minLength, Double maxLength) {
        if (minLength == null) minLength = 0d;
        if (maxLength == null) maxLength = Double.POSITIVE_INFINITY;
        double len = length();
        if (len == 0)
            return (T) this;
        if (len < minLength) {
            scale(minLength / len);
        } else if (len > maxLength) {
            scale(maxLength / len);
        }
        return (T) this;
    }

    public T clamped(Double minLength, Double maxLength) {
        return copy().clampLength(minLength, maxLength);
    }

    public T plus(T other) {
        return copy().add(other);
    }

    public T minus(T other) {
        return copy().subtract(other);
    }

    public T offseted(double factor) {
        return copy().offset(factor);
    }

    public T times(T other) {
        return copy().multiply(other);
    }

    public T dividedBy(T other) {
        return copy().divide(other);
    }

    public T mod(T other) {
        return copy().reduce(other);
    }

    public T scaled(double factor) {
        return copy().scale(factor);
    }

    public T normalized() {
        return copy().normalize();
    }

    public T toRad() {
        return copy().scale(MathUtils.DEG_TO_RAD);
    }

    public T toDeg() {
        return copy().scale(MathUtils.RAD_TO_DEG);
    }

    public abstract int size();
    public abstract double index(int i);

    /**
     * A one-component lookup (v.x, v.r, v[1]) as __index gives it, without the reflective call, the key's
     * conversion to a Java string and the boxing; null when the key needs the full __index (swizzles and the rest).
     */
    public LuaValue fastIndex(LuaValue key) {
        int c;
        if (key instanceof LuaString s) {
            if (s.m_length != 1)
                return null;
            c = s.m_bytes[s.m_offset];
        } else if (key instanceof LuaInteger i) {
            if (i.v < 1 || i.v > 9)
                return null;
            c = '0' + i.v;
        } else {
            return null;
        }
        int component = switch (c) {
            case '1', 'x', 'r' -> 0;
            case '2', 'y', 'g' -> 1;
            case '3', 'z', 'b' -> 2;
            case '4', 'w', 'a' -> 3;
            case '_' -> -1;
            default -> 4;
        };
        if (component < 0)
            return LuaValue.ZERO;
        return component < size() ? LuaValue.valueOf(index(component)) : LuaValue.NIL;
    }
    public abstract boolean equals(Object other);

    // Return 0 by default.
    public double x() {
        return 0;
    }
    public double y() {
        return 0;
    }
    public double z() {
        return 0;
    }
    public double w() {
        return 0;
    }

    public abstract String toString();

    protected static String getString(Double... d) {
        StringBuilder sb = new StringBuilder();
        sb.append("{");

        for (int i = 0; i < d.length; i++) {
            sb.append(FiguraLuaPrinter.df.format(d[i]));
            if (i < d.length - 1)
                sb.append(", ");
        }

        return sb.append("}").toString();
    }
}
