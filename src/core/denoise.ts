import { cv, rgbMat } from './cv'
import type { RawImage } from './types'

/**
 * Noise reduction before the palette is chosen (#12): an edge-preserving
 * bilateral filter on the source image, so JPG noise and grain never reach
 * the clustering. Edges stay because the filter only averages pixels of a
 * similar color; flat art has nothing to average away.
 *
 * `level` is Settings.noise, 0..100: the color range averaged together
 * (sigmaColor, in 8-bit RGB) and the reach in source pixels (sigmaSpace) both
 * grow with it. Alpha is untouched.
 */
export function denoise(src: RawImage, level: number): RawImage {
  const c = cv()
  const rgb = rgbMat(src)
  const out = new c.Mat()
  try {
    c.bilateralFilter(rgb, out, -1, 0.3 * level, 1 + level / 25)
    const data = new Uint8ClampedArray(src.data)
    const o = out.data
    for (let p = 0, i = 0, j = 0; p < src.width * src.height; p++, i += 4, j += 3) {
      data[i] = o[j]
      data[i + 1] = o[j + 1]
      data[i + 2] = o[j + 2]
    }
    return { width: src.width, height: src.height, data }
  } finally {
    rgb.delete()
    out.delete()
  }
}

const cache = new WeakMap<RawImage, Map<number, RawImage>>()

/** denoise, once per image and level: a drag or another slider never redoes it. */
export function denoiseCached(src: RawImage, level: number): RawImage {
  let byLevel = cache.get(src)
  if (!byLevel) cache.set(src, (byLevel = new Map()))
  let out = byLevel.get(level)
  if (!out) byLevel.set(level, (out = denoise(src, level)))
  return out
}
