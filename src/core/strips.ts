import type { RawImage } from './types'

/**
 * Horizontal strips of an image for a filter that only looks at nearby pixels
 * (Noise reduction, Sharpen), so several workers can each take one (#118).
 * Each strip carries STRIP_MARGIN rows of context above and below; only its
 * own rows are kept, so the stitched result is the whole-image one exactly
 * (verify checks it). The filters reach at most ~10 px.
 */
export const STRIP_MARGIN = 32

export interface Strip {
  /** the rows this strip owns */
  y0: number
  y1: number
  /** the first row of `img` in the source */
  from: number
  img: RawImage
}

export function stripsOf(src: RawImage, n: number): Strip[] {
  const { width: w, height: h } = src
  const count = Math.max(1, Math.min(n, Math.floor(h / STRIP_MARGIN)))
  const out: Strip[] = []
  for (let s = 0; s < count; s++) {
    const y0 = Math.floor((s * h) / count)
    const y1 = Math.floor(((s + 1) * h) / count)
    const from = Math.max(0, y0 - STRIP_MARGIN)
    const to = Math.min(h, y1 + STRIP_MARGIN)
    out.push({ y0, y1, from, img: { width: w, height: to - from, data: src.data.slice(from * w * 4, to * w * 4) } })
  }
  return out
}

/** The strips' own rows, filtered, back into one image the size of `src`. */
export function stitch(src: RawImage, strips: Strip[], filtered: RawImage[]): RawImage {
  const w = src.width
  const data = new Uint8ClampedArray(src.data.length)
  strips.forEach((s, i) => {
    const rows = filtered[i].data.subarray((s.y0 - s.from) * w * 4, (s.y1 - s.from) * w * 4)
    data.set(rows, s.y0 * w * 4)
  })
  return { width: w, height: src.height, data }
}
