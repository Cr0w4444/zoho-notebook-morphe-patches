package app.morphe.extension.zoho.notebook.export;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/** Reflection helpers so the extension doesn't need compile-time stubs for Zoho's classes. */
final class Reflect {
    private Reflect() {
    }

    /** Calls a public no-arg method; returns null on any failure. */
    static Object call(Object target, String name) {
        if (target == null) return null;
        try {
            Method m = target.getClass().getMethod(name);
            return m.invoke(target);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Calls a public one-arg method looked up by name and parameter count; returns null on failure. */
    static Object call1(Object target, String name, Object arg) {
        if (target == null) return null;
        try {
            for (Method m : target.getClass().getMethods()) {
                if (m.getName().equals(name) && m.getParameterTypes().length == 1) {
                    Class<?> p = m.getParameterTypes()[0];
                    Object a = arg;
                    if (arg instanceof Long && (p == int.class || p == Integer.class)) a = ((Long) arg).intValue();
                    if (arg instanceof Integer && (p == long.class || p == Long.class)) a = ((Integer) arg).longValue();
                    try {
                        return m.invoke(target, a);
                    } catch (IllegalArgumentException e) {
                        // try the next overload
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static Object call2(Object target, String name, Object a1, Object a2) {
        if (target == null) return null;
        try {
            for (Method m : target.getClass().getMethods()) {
                if (m.getName().equals(name) && m.getParameterTypes().length == 2) {
                    Class<?>[] p = m.getParameterTypes();
                    Object x = a1;
                    Object y = a2;
                    if (a1 instanceof Integer && (p[0] == long.class || p[0] == Long.class)) x = ((Integer) a1).longValue();
                    if (a2 instanceof Integer && (p[1] == long.class || p[1] == Long.class)) y = ((Integer) a2).longValue();
                    if (a1 instanceof Long && (p[0] == int.class || p[0] == Integer.class)) x = ((Long) a1).intValue();
                    if (a2 instanceof Long && (p[1] == int.class || p[1] == Integer.class)) y = ((Long) a2).intValue();
                    try {
                        return m.invoke(target, x, y);
                    } catch (IllegalArgumentException e) {
                        // try the next overload
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static String str(Object target, String name) {
        Object o = call(target, name);
        return o == null ? "" : String.valueOf(o);
    }

    static boolean bool(Object target, String name) {
        Object o = call(target, name);
        return o instanceof Boolean && (Boolean) o;
    }

    static long num(Object target, String name) {
        Object o = call(target, name);
        return o instanceof Number ? ((Number) o).longValue() : 0L;
    }

    static Date date(Object target, String name) {
        Object o = call(target, name);
        return o instanceof Date ? (Date) o : null;
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object target, String name) {
        Object o = call(target, name);
        return o instanceof Collection ? new ArrayList<>((Collection<Object>) o) : Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    static List<Object> asList(Object o) {
        return o instanceof Collection ? new ArrayList<>((Collection<Object>) o) : Collections.emptyList();
    }
}
