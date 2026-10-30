import { cv, rgbMat } from './cv'
import type { RawImage } from './types'

/** The lift is taken from L blurred by this many source pixels and added to the
 *  real L, so contrast between areas grows and JPG noise inside one does not. */
const SIGMA = 2
/** CLAHE's clip limit at full strength. Even at 1 CLAHE shifts flat tiles'
 *  lightness, so the slider scales the lift instead: 1% is a 1% lift. */
const CLIP = 4

/**
 * Local contrast (#16): OpenCV's CLAHE on the lightness of the source, so two
 * close shades (Icon.jpg's light and dark titanium blue) are far enough apart
 * for each to get a color. Lightness only, so hues are untouched; alpha too.
 * Only what the palette is chosen from and matched against: the colors that
 * print are each cluster's mean in the image without it (see runImageStage).
 *
 * `level` is the clean-up's `contrast`, 0..100: the share of the lift applied,
 * over 8x8 tiles.
 */
export function localContrast(src: RawImage, level: number): RawImage {
  const c = cv()
  const rgb = rgbMat(src)
  const f = new c.Mat()
  const lab = new c.Mat()
  const l = new c.Mat(src.height, src.width, c.CV_8UC1)
  const out = new c.Mat()
  const soft = new c.Mat()
  const tiles = new c.Size(8, 8)
  const clahe = new c.CLAHE(CLIP, tiles)
  try {
    // Lab in float, so only the lift moves a color (8-bit Lab rounds every one).
    rgb.convertTo(f, c.CV_32F, 1 / 255)
    c.cvtColor(f, lab, c.COLOR_RGB2Lab)
    const L = lab.data32F
    const n = src.width * src.height
    for (let p = 0; p < n; p++) l.data[p] = Math.round(L[p * 3] * 2.55)
    c.GaussianBlur(l, soft, new c.Size(0, 0), SIGMA)
    clahe.apply(soft, out)
    for (let p = 0; p < n; p++) L[p * 3] = Math.max(0, Math.min(100, L[p * 3] + ((out.data[p] - soft.data[p]) * level) / 255))
    c.cvtColor(lab, f, c.COLOR_Lab2RGB)
    const data = new Uint8ClampedArray(src.data)
    const o = f.data32F
    for (let p = 0, i = 0, j = 0; p < n; p++, i += 4, j += 3) {
      data[i] = Math.round(o[j] * 255)
      data[i + 1] = Math.round(o[j + 1] * 255)
      data[i + 2] = Math.round(o[j + 2] * 255)
    }
    return { width: src.width, height: src.height, data }
  } finally {
    rgb.delete()
    f.delete()
    lab.delete()
    l.delete()
    out.delete()
    soft.delete()
    clahe.delete()
  }
}

const cache = new WeakMap<RawImage, Map<number, RawImage>>()

/** localContrast, once per image and level, like denoiseCached. */
export function localContrastCached(src: RawImage, level: number): RawImage {
  let byLevel = cache.get(src)
  if (!byLevel) cache.set(src, (byLevel = new Map()))
  let out = byLevel.get(level)
  if (!out) byLevel.set(level, (out = localContrast(src, level)))
  return out
}
