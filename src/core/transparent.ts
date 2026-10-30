import { parseHex, rgbToLab, toHex } from './color'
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
    const ds = centers.map((k) => (lab[0] - k[0]) ** 2 + (lab[1] - k[1]) ** 2 + (lab[2] - k[2]) ** 2)
    const best = ds.indexOf(Math.min(...ds))
    if (best < 0 || ds[best] > TRANSPARENT_DE * TRANSPARENT_DE) continue
    // Every cluster printing the best one's hex: they are one merged row (#56).
    const shown = toHex(colors[best].r, colors[best].g, colors[best].b)
    colors.forEach((c, i) => toHex(c.r, c.g, c.b) === shown && out.add(i))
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

/** The image with every pixel of the keyed clusters made clear; with
 *  backgroundOnly (#55) only those connected to the border through keyed
 *  pixels, so artwork of a checker's color enclosed by other colors stays.
 *  The flood also crosses the `through` clusters (the removed ones), so one
 *  checker shade keyed and the other removed reaches every square (#53), but
 *  only those that are background: at least BORDER_SHARE of the image's
 *  border. A removed outline round the art is not, or the flood would
 *  cross it into the art. */
export function clearClusters(src: RawImage, colors: RGB[], cleared: Set<number>, backgroundOnly = false, through: number[] = []): RawImage {
  const index = assignToPalette(src.data, colors)
  const data = new Uint8ClampedArray(src.data)
  const n = index.length
  if (!backgroundOnly) {
    for (let p = 0; p < n; p++) if (cleared.has(index[p])) data[p * 4 + 3] = 0
    return { width: src.width, height: src.height, data }
  }
  const { width: w, height: h } = src
  const onBorder = new Map<number, number>()
  for (let p = 0; p < n; p++) {
    const x = p % w
    if (x === 0 || x === w - 1 || p < w || p >= n - w) onBorder.set(index[p], (onBorder.get(index[p]) ?? 0) + 1)
  }
  const borderN = 2 * (w + h) - 4
  const bgThrough = through.filter((c) => (onBorder.get(c) ?? 0) >= borderN * BORDER_SHARE)
  // The flood steps over pixels within TRANSPARENT_DE of a keyed color too, so a JPG speck does not stop it.
  const keyLab = [...cleared].map((c) => {
    const l = new Float32Array(3)
    rgbToLab(colors[c].r, colors[c].g, colors[c].b, l, 0)
    return l
  })
  const lab = new Float32Array(3)
  const passable = (p: number): boolean => {
    if (cleared.has(index[p]) || bgThrough.includes(index[p]) || src.data[p * 4 + 3] < 128) return true
    rgbToLab(src.data[p * 4], src.data[p * 4 + 1], src.data[p * 4 + 2], lab, 0)
    return keyLab.some((k) => (lab[0] - k[0]) ** 2 + (lab[1] - k[1]) ** 2 + (lab[2] - k[2]) ** 2 <= TRANSPARENT_DE * TRANSPARENT_DE)
  }
  const seen = new Uint8Array(n)
  const queue = new Int32Array(n)
  let tail = 0
  const push = (p: number) => {
    if (seen[p]) return
    seen[p] = 1
    if (passable(p)) queue[tail++] = p
  }
  for (let x = 0; x < w; x++) push(x), push((h - 1) * w + x)
  for (let y = 0; y < h; y++) push(y * w), push(y * w + w - 1)
  for (let head = 0; head < tail; head++) {
    const p = queue[head]
    const x = p % w
    if (cleared.has(index[p])) data[p * 4 + 3] = 0
    if (x > 0) push(p - 1)
    if (x < w - 1) push(p + 1)
    if (p >= w) push(p - w)
    if (p < n - w) push(p + w)
  }
  return { width: w, height: h, data }
}

/** Share of the image's border a removed cluster must cover to count as background (a checker shade covers about half). */
export const BORDER_SHARE = 0.1

const cache = new WeakMap<RawImage, Map<string, RawImage>>()

/** clearClusters, once per image, palette, key set and backgroundOnly; no keys is the image itself. */
export function clearKeysCached(src: RawImage, colors: RGB[], keys: string[], backgroundOnly = false, through: number[] = []): RawImage {
  const cleared = keyedClusters(colors, keys)
  if (cleared.size === 0) return src
  const id = colors.map((c) => `${c.r},${c.g},${c.b}`).join(';') + '|' + [...cleared].sort().join() + (backgroundOnly ? `|bg${[...through].sort()}` : '')
  let byKey = cache.get(src)
  if (!byKey) cache.set(src, (byKey = new Map()))
  let out = byKey.get(id)
  if (!out) byKey.set(id, (out = clearClusters(src, colors, cleared, backgroundOnly, through)))
  return out
}
