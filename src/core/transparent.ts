import { parseHex, rgbToLab } from './color'
import { assignToPalette } from './quantize'
import type { RawImage, RGB } from './types'

/**
 * Transparent colors (#38). The palette is chosen from the images as they are;
 * a key then names one of its clusters, and every source pixel whose nearest
 * cluster that is goes clear, before anything else runs, so the alpha rules do
 * the rest (a hole on the base, the base through a merged image, the back fill
 * on a back-face image). By cluster rather than by a radius round the key: the
 * color's noise and its edge blends go with it, so no sliver of a third color
 * is left, and the other colors are exactly what they were.
 */

/** How far (≈ ΔE) a key may be from the cluster it names: keys are cluster
 *  colors, so this only absorbs a palette that moved a little. */
export const TRANSPARENT_DE = 10

/** The clusters the keys name. */
export function keyedClusters(colors: RGB[], keys: string[]): Set<number> {
  const out = new Set<number>()
  const lab = new Float32Array(3)
  const centers = colors.map((c) => {
    const l = new Float32Array(3)
    rgbToLab(c.r, c.g, c.b, l, 0)
    return l
  })
  for (const hex of keys) {
    const c = parseHex(hex)
    if (!c) continue
    rgbToLab(c.r, c.g, c.b, lab, 0)
    let best = -1
    let bestD = TRANSPARENT_DE * TRANSPARENT_DE
    centers.forEach((k, i) => {
      const d = (lab[0] - k[0]) ** 2 + (lab[1] - k[1]) ** 2 + (lab[2] - k[2]) ** 2
      if (d <= bestD) (bestD = d), (best = i)
    })
    if (best >= 0) out.add(best)
  }
  return out
}

/**
 * Edge blends of a cleared color: clusters that were not on screen before
 * (the clean-up folded them into a side) and lie between a keyed cluster and
 * another one. With the key clear they are no longer between two solid
 * colors, so they would survive as a ring; they are folded away instead.
 */
export function blendsOfCleared(colors: RGB[], cleared: Set<number>, live: number[]): number[] {
  const lab = colors.map((c) => {
    const l = new Float32Array(3)
    rgbToLab(c.r, c.g, c.b, l, 0)
    return l
  })
  const out: number[] = []
  for (let c = 0; c < colors.length; c++) {
    if (live.includes(c) || cleared.has(c)) continue
    const isBlend = [...cleared].some((k) =>
      lab.some((j, ji) => {
        if (ji === c || ji === k) return false
        const d = [0, 1, 2].map((i) => j[i] - lab[k][i])
        const v = [0, 1, 2].map((i) => lab[c][i] - lab[k][i])
        const len2 = d[0] ** 2 + d[1] ** 2 + d[2] ** 2
        if (len2 === 0) return false
        const t = (v[0] * d[0] + v[1] * d[1] + v[2] * d[2]) / len2
        if (t <= 0.05 || t >= 0.95) return false
        const off = (v[0] - t * d[0]) ** 2 + (v[1] - t * d[1]) ** 2 + (v[2] - t * d[2]) ** 2
        return off <= TRANSPARENT_DE * TRANSPARENT_DE
      }),
    )
    if (isBlend) out.push(c)
  }
  return out
}

/** The image with every pixel of the keyed clusters made clear. */
export function clearClusters(src: RawImage, colors: RGB[], cleared: Set<number>): RawImage {
  const index = assignToPalette(src.data, colors)
  const data = new Uint8ClampedArray(src.data)
  for (let p = 0; p < index.length; p++) if (cleared.has(index[p])) data[p * 4 + 3] = 0
  return { width: src.width, height: src.height, data }
}

const cache = new WeakMap<RawImage, Map<string, RawImage>>()

/** clearClusters, once per image, palette and key set; no keys is the image itself. */
export function clearKeysCached(src: RawImage, colors: RGB[], keys: string[]): RawImage {
  const cleared = keyedClusters(colors, keys)
  if (cleared.size === 0) return src
  const id = colors.map((c) => `${c.r},${c.g},${c.b}`).join(';') + '|' + [...cleared].sort().join()
  let byKey = cache.get(src)
  if (!byKey) cache.set(src, (byKey = new Map()))
  let out = byKey.get(id)
  if (!out) byKey.set(id, (out = clearClusters(src, colors, cleared)))
  return out
}
