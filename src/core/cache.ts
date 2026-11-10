import type { RawImage } from './types'

/** Results kept per image: the value in use and the one before, so a step back is instant. */
export const KEPT_PER_IMAGE = 2

/**
 * `make()`, remembered per image for its last KEPT_PER_IMAGE keys. Each entry
 * is a whole image, so keeping every slider level took gigabytes (#90).
 */
export function recent<K, V>(cache: WeakMap<RawImage, Map<K, V>>, src: RawImage, key: K, make: () => V): V {
  let entries = cache.get(src)
  if (!entries) cache.set(src, (entries = new Map()))
  let out = entries.get(key)
  if (out === undefined) out = make()
  else entries.delete(key) // a Map iterates oldest first
  entries.set(key, out)
  if (entries.size > KEPT_PER_IMAGE) entries.delete(entries.keys().next().value as K)
  return out
}
