import { cv, rgbMat } from './cv'
import { labToRgb, rgbToLab } from './color'
import { assignToPalette } from './quantize'
import type { RawImage, RGB } from './types'
import { recent } from './cache'

/**
 * Sharpen before the palette is chosen (#17): an unsharp mask in Lab, so a
 * soft or upscaled edge's blend band gets narrow enough for the thin-band
 * fold (smoothLabels) to take it. It only changes what the palette is chosen
 * from and matched against; the printed colors come from the unsharpened
 * pixels (sourceColors).
 *
 * `level` is the Sharpen slider, 0..100: the amount and the blur radius both
 * grow with it. Each pixel is clamped to its unsharpened neighbourhood's
 * min/max in L, a and b (an erode / dilate over the blur's reach), so a hard
 * edge gets no light or dark halo. a and b are sharpened with L: a JPEG
 * chroma-bleed rim keeps the lightness of one side, so L alone leaves it.
 * Alpha is untouched.
 */
export function sharpen(src: RawImage, level: number): RawImage {
  const c = cv()
  const amount = level / 25
  const sigma = 0.5 + level / 50
  const reach = 2 * Math.ceil(sigma) + 1
  const rgb = rgbMat(src)
  const lab = new c.Mat()
  const blur = new c.Mat()
  const out = new c.Mat()
  const lo = new c.Mat()
  const hi = new c.Mat()
  const kernel = c.Mat.ones(reach, reach, c.CV_8U)
  try {
    c.cvtColor(rgb, lab, c.COLOR_RGB2Lab)
    c.GaussianBlur(lab, blur, new c.Size(0, 0), sigma, sigma)
    c.addWeighted(lab, 1 + amount, blur, -amount, 0, out)
    // Clamped in Lab: clamping RGB channels apart gave navy beside a tan rim a blue fringe.
    c.erode(lab, lo, kernel)
    c.dilate(lab, hi, kernel)
    c.max(out, lo, out)
    c.min(out, hi, out)
    c.cvtColor(out, rgb, c.COLOR_Lab2RGB)
    const data = new Uint8ClampedArray(src.data)
    const o = rgb.data
    for (let p = 0, i = 0, j = 0; p < src.width * src.height; p++, i += 4, j += 3) {
      data[i] = o[j]
      data[i + 1] = o[j + 1]
      data[i + 2] = o[j + 2]
    }
    return { width: src.width, height: src.height, data }
  } finally {
    for (const m of [rgb, lab, blur, out, lo, hi, kernel]) m.delete()
  }
}

const cache = new WeakMap<RawImage, Map<number, RawImage>>()

/** sharpen, remembered for the image's last levels. */
export function sharpenCached(src: RawImage, level: number): RawImage {
  return recent(cache, src, level, () => sharpen(src, level))
}

/** Already cached, so nothing to compute ahead (#118). */
export function sharpenIsCached(src: RawImage, level: number): boolean {
  return cache.get(src)?.has(level) ?? false
}

/** A result computed elsewhere (in strips, #118), for sharpenCached to return. */
export function primeSharpen(src: RawImage, level: number, out: RawImage): void {
  recent(cache, src, level, () => out)
}

/**
 * The palette's printed colors with Sharpen on: each cluster's Lab mean over
 * the unsharpened pixels it was given that would have gone to it unsharpened
 * too, so neither sharpening's pushed edges nor the blends it moved across
 * shift a filament. A cluster with no such pixel keeps its center.
 */
export function sourceColors(unsharp: Uint8ClampedArray[], indices: Uint8Array[], colors: RGB[]): RGB[] {
  const k = colors.length
  const sum = new Float64Array(k * 3)
  const n = new Float64Array(k)
  const lab = new Float32Array(3)
  unsharp.forEach((f, i) => {
    const own = assignToPalette(f, colors)
    const idx = indices[i]
    for (let p = 0; p < idx.length; p++) {
      const c = idx[p]
      if (c >= k || own[p] !== c) continue
      rgbToLab(f[p * 4], f[p * 4 + 1], f[p * 4 + 2], lab, 0)
      sum[c * 3] += lab[0]
      sum[c * 3 + 1] += lab[1]
      sum[c * 3 + 2] += lab[2]
      n[c]++
    }
  })
  return colors.map((col, c) => (n[c] ? labToRgb(sum[c * 3] / n[c], sum[c * 3 + 1] / n[c], sum[c * 3 + 2] / n[c]) : col))
}
