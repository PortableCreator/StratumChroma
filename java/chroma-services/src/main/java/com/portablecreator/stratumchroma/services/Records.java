package com.portablecreator.stratumchroma.services;

import java.lang.reflect.RecordComponent;
import java.util.LinkedHashMap;
import java.util.Map;

/** A record with fields changed, as TypeScript's `{ ...r, field: value }` (chroma-app's Records, with a patch). */
public final class Records {
    private Records() {}

    public static <R extends Record> R with(R r, String field, Object value) {
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put(field, value);
        return with(r, patch);
    }

    /** `{ ...r, ...patch }`: every key must name a component. */
    @SuppressWarnings("unchecked")
    public static <R extends Record> R with(R r, Map<String, ?> patch) {
        RecordComponent[] cs = r.getClass().getRecordComponents();
        Object[] args = new Object[cs.length];
        Class<?>[] types = new Class<?>[cs.length];
        int found = 0;
        try {
            for (int i = 0; i < cs.length; i++) {
                types[i] = cs[i].getType();
                if (patch.containsKey(cs[i].getName())) { args[i] = patch.get(cs[i].getName()); found++; }
                else args[i] = cs[i].getAccessor().invoke(r);
            }
            if (found != patch.size()) throw new IllegalArgumentException(r.getClass().getSimpleName() + " has no field among " + patch.keySet());
            return (R) r.getClass().getDeclaredConstructor(types).newInstance(args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A component's value by name. */
    public static Object get(Record r, String field) {
        try {
            for (RecordComponent c : r.getClass().getRecordComponents())
                if (c.getName().equals(field)) return c.getAccessor().invoke(r);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalArgumentException(r.getClass().getSimpleName() + " has no " + field);
    }
}
