package com.portablecreator.stratumchroma.core;

import java.lang.reflect.RecordComponent;
import java.util.Collection;
import java.util.Map;

/**
 * JSON.stringify, for files the Electron build reads back byte for byte the same: records in component
 * order (the TypeScript field order), Maps in iteration order, numbers as JavaScript writes them
 * (Js.str: 80 not 80.0), strings escaped as JSON.stringify does. Null fields of optional members
 * (JsonInclude NON_NULL) are left out, as an undefined field is.
 */
public final class Json {
    private Json() {}

    public static String stringify(Object v) {
        StringBuilder s = new StringBuilder();
        write(s, v);
        return s.toString();
    }

    private static void write(StringBuilder s, Object v) {
        if (v == null) s.append("null");
        else if (v instanceof String str) string(s, str);
        else if (v instanceof Boolean b) s.append(b);
        else if (v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte) s.append(v);
        else if (v instanceof Number n) {
            double d = n.doubleValue();
            s.append(Double.isFinite(d) ? Js.str(d) : "null");
        } else if (v instanceof Map<?, ?> m) {
            s.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) s.append(',');
                first = false;
                string(s, String.valueOf(e.getKey()));
                s.append(':');
                write(s, e.getValue());
            }
            s.append('}');
        } else if (v instanceof Collection<?> c) {
            s.append('[');
            boolean first = true;
            for (Object x : c) {
                if (!first) s.append(',');
                first = false;
                write(s, x);
            }
            s.append(']');
        } else if (v instanceof Record r) {
            s.append('{');
            boolean first = true;
            for (RecordComponent rc : r.getClass().getRecordComponents()) {
                Object x;
                try {
                    x = rc.getAccessor().invoke(r);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
                com.fasterxml.jackson.annotation.JsonInclude inc = rc.getAccessor().getAnnotation(com.fasterxml.jackson.annotation.JsonInclude.class); // on the accessor: it cannot target a record component
                if (x == null && inc != null && inc.value() == com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) continue;
                if (!first) s.append(',');
                first = false;
                string(s, rc.getName());
                s.append(':');
                write(s, x);
            }
            s.append('}');
        } else throw new IllegalArgumentException("not JSON: " + v.getClass());
    }

    /** JSON.stringify's string escape: quote, backslash, control characters and lone surrogates. */
    private static void string(StringBuilder s, String str) {
        s.append('"');
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            switch (c) {
                case '"' -> s.append("\\\"");
                case '\\' -> s.append("\\\\");
                case '\b' -> s.append("\\b");
                case '\f' -> s.append("\\f");
                case '\n' -> s.append("\\n");
                case '\r' -> s.append("\\r");
                case '\t' -> s.append("\\t");
                default -> {
                    boolean lone = Character.isHighSurrogate(c) ? !(i + 1 < str.length() && Character.isLowSurrogate(str.charAt(i + 1)))
                            : Character.isLowSurrogate(c) && !(i > 0 && Character.isHighSurrogate(str.charAt(i - 1)));
                    if (c < 0x20 || lone) s.append(String.format("\\u%04x", (int) c));
                    else s.append(c);
                }
            }
        }
        s.append('"');
    }
}
