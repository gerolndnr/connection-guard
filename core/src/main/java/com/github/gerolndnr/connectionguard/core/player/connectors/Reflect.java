package com.github.gerolndnr.connectionguard.core.player.connectors;

import java.lang.reflect.Method;

/** Public getters of another plugin's objects, read without compiling against it. Every failure is a null. */
public final class Reflect {
    private Reflect() { }

    public static Object call(Object target, String method) {
        if (target == null) return null;
        try {
            Method m = target.getClass().getMethod(method);
            return m.invoke(target);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return null; }
    }

    public static long number(Object target, String method, long fallback) {
        Object value = call(target, method);
        return value instanceof Number ? ((Number) value).longValue() : fallback;
    }

    public static boolean flag(Object target, String method) { return Boolean.TRUE.equals(call(target, method)); }

    public static String text(Object target, String method) {
        Object value = call(target, method);
        return value == null ? null : value.toString();
    }

    /** The name of an enum constant (or toString of anything else). */
    public static String name(Object value) {
        return value instanceof Enum<?> ? ((Enum<?>) value).name() : value == null ? null : value.toString();
    }
}
