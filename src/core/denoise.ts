import type * as CV from '@techstark/opencv-js'
import { cv, rgbMat } from './cv'
import type { NoiseMethod, RawImage } from './types'
import { recent } from './cache'

/**
 * Noise reduction before the palette is chosen (#12): an edge-preserving
 * bilateral filter on the source image, so JPG noise and grain never reach
 * the clustering. Edges stay because the filter only averages pixels of a
 * similar color; flat art has nothing to average away.
 *
 * `level` is Settings.noise, 0..100: the color range averaged together
 * (sigmaColor, in 8-bit RGB) and the reach in source pixels (sigmaSpace) both
 * grow with it. Alpha is untouched.
 *
 * `method` 'median' (#142) takes each channel's median over a 3, 5 or 7 px
 * square by level instead: specks and scan dust go, edges stay straight.
 * 'guided' is a self-guided filter (He et al.) per channel: each pixel becomes
 * a local linear fit of its window, flat where the window varies less than
 * eps, so noise smooths, edges keep their step and no halo forms.
 */
export function denoise(src: RawImage, level: number, method: NoiseMethod = 'bilateral'): RawImage {
  const c = cv()
  const rgb = rgbMat(src)
  const out = new c.Mat()
  try {
    if (method === 'guided') return guided(src, rgb, level)
    if (method === 'median') c.medianBlur(rgb, out, medianKsize(level))
    else c.bilateralFilter(rgb, out, -1, 0.3 * level, 1 + level / 25)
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

/** Guided's window radius (2..6 px) and eps (sigma 0.3 x level in 8-bit, as Bilateral's color range). */
export function guidedParams(level: number): { r: number; eps: number } {
  return { r: 2 + Math.round(level / 25), eps: (0.3 * level) ** 2 }
}

/**
 * The guided filter in doubles. Box sums use a kernel of ones on whole numbers,
 * so they are exact in any order and a strip matches the whole image (#118);
 * two box passes of radius 6 stay inside STRIP_MARGIN.
 */
function guided(src: RawImage, rgb: CV.Mat, level: number): RawImage {
  const c = cv()
  const { r, eps } = guidedParams(level)
  const n = 2 * r + 1
  const ones = c.matFromArray(1, n, c.CV_64F, new Array(n).fill(1))
  // Copied out at once: a Mat's data is a view of the WASM heap, emptied when a later allocation grows it.
  const box = (data: Float64Array): Float64Array => {
    const m = new c.Mat(src.height, src.width, c.CV_64FC3)
    const o = new c.Mat()
    try {
      m.data64F.set(data)
      c.sepFilter2D(m, o, c.CV_64F, ones, ones, new c.Point(-1, -1), 0, c.BORDER_REFLECT_101)
      return o.data64F.slice()
    } finally {
      m.delete()
      o.delete()
    }
  }
  try {
    const len = src.width * src.height * 3
    const I = Float64Array.from(rgb.data)
    const sq = I.map((v) => v * v)
    const k = n * n
    const mean = box(I)
    const corr = box(sq)
    const a = new Float64Array(len)
    const b = new Float64Array(len)
    for (let i = 0; i < len; i++) {
      const m = mean[i] / k
      const v = corr[i] / k - m * m
      a[i] = v / (v + eps)
      b[i] = m - a[i] * m
    }
    const ma = box(a)
    const mb = box(b)
    const data = new Uint8ClampedArray(src.data)
    for (let p = 0, i = 0, j = 0; p < src.width * src.height; p++, i += 4, j += 3)
      for (let ch = 0; ch < 3; ch++) data[i + ch] = Math.round((ma[j + ch] * I[j + ch] + mb[j + ch]) / k)
    return { width: src.width, height: src.height, data }
  } finally {
    ones.delete()
  }
}

/** Median's square, from the level: 3 px to 33, 5 to 66, 7 above. */
export function medianKsize(level: number): number {
  return level <= 33 ? 3 : level <= 66 ? 5 : 7
}

const cache = new WeakMap<RawImage, Map<string, RawImage>>()
const keyOf = (level: number, method: NoiseMethod) => `${method}:${level}`

/** denoise, remembered for the image's last levels: another slider never redoes it. */
export function denoiseCached(src: RawImage, level: number, method: NoiseMethod = 'bilateral'): RawImage {
  return recent(cache, src, keyOf(level, method), () => denoise(src, level, method))
}

/** Already cached, so nothing to compute ahead (#118). */
export function denoiseIsCached(src: RawImage, level: number, method: NoiseMethod): boolean {
  return cache.get(src)?.has(keyOf(level, method)) ?? false
}

/** A result computed elsewhere (in strips, #118), for denoiseCached to return. */
export function primeDenoise(src: RawImage, level: number, method: NoiseMethod, out: RawImage): void {
  recent(cache, src, keyOf(level, method), () => out)
}
