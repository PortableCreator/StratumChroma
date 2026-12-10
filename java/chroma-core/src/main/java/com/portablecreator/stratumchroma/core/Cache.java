package com.portablecreator.stratumchroma.core;

import com.portablecreator.stratumchroma.core.Types.RawImage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/** Port of src/core/cache.ts: per-image results, the last KEPT_PER_IMAGE keys (#90). */
public final class Cache<K, V> {
    /** Results kept per image: the value in use and the one before, so a step back is instant. */
    public static final int KEPT_PER_IMAGE = 2;

    // The WeakMap there. A RawImage record compares its pixel array by reference, so this is keyed by
    // the image object as there, and an image no longer referenced takes its entries with it.
    private final Map<RawImage, LinkedHashMap<K, V>> byImage = new WeakHashMap<>();

    /** make(), remembered per image for its last KEPT_PER_IMAGE keys. */
    public synchronized V recent(RawImage src, K key, Supplier<V> make) {
        LinkedHashMap<K, V> entries = byImage.computeIfAbsent(src, s -> new LinkedHashMap<>());
        V out = entries.remove(key); // a LinkedHashMap iterates oldest first, as a JS Map
        if (out == null) out = make.get();
        entries.put(key, out);
        if (entries.size() > KEPT_PER_IMAGE) entries.remove(entries.keySet().iterator().next());
        return out;
    }
}
