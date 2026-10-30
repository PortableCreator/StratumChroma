import { cv } from './cv'
import { NO_MATERIAL } from './types'

/** Simplification tolerance at Straighten outlines 100, in source pixels.
 *  The issue suggested 1.5, but a one-pixel JPG bump on a sloped edge sits
 *  up to 1.5 px off the line once the grid's own stairs are added, so the
 *  middle setting needs 1.5 to take it out. */
export const STRAIGHTEN_MAX_PX = 3

/**
 * Straighten outlines (#18): each color's outline is traced (OpenCV
 * findContours, with holes), simplified with approxPolyDP to within
 * `strength`/100 × STRAIGHTEN_MAX_PX source pixels, and filled back with
 * fillPoly, the most used color first so small shapes keep theirs. A wobble
 * from the pixel grid or JPG blur becomes a straight line; a curve keeps its
 * shape to within that tolerance.
 *
 * Only cells with material change, so holes and the outline stay. A cell no
 * polygon covers joins a neighbour (or keeps its label), so nothing opens a gap.
 */
export function straightenLabels(index: Uint8Array, width: number, height: number, k: number, scale: number, strength: number): void {
  if (strength <= 0 || k < 2) return
  const eps = (Math.min(100, strength) / 100) * STRAIGHTEN_MAX_PX * scale
  const c = cv()
  const n = width * height
  const count = new Int32Array(k)
  for (let p = 0; p < n; p++) if (index[p] < k) count[index[p]]++
  const order = [...count.keys()].filter((l) => count[l] > 0).sort((x, y) => count[y] - count[x])
  if (order.length < 2) return

  const UNSET = 254
  const out = new Uint8Array(n).fill(UNSET)
  const mask = new c.Mat(height, width, c.CV_8UC1)
  const fill = new c.Mat(height, width, c.CV_8UC1)
  try {
    for (const l of order) {
      const m = mask.data
      for (let p = 0; p < n; p++) m[p] = index[p] === l ? 1 : 0
      fill.setTo(new c.Scalar(0))
      const contours = new c.MatVector()
      const hier = new c.Mat()
      try {
        c.findContours(mask, contours, hier, c.RETR_CCOMP, c.CHAIN_APPROX_NONE)
        const h = hier.data32S
        // One fillPoly per outer contour with its holes, so its even-odd fill
        // leaves the holes open; an island inside a hole is its own outer.
        for (let i = 0; i < contours.size(); i++) {
          if (h[4 * i + 3] !== -1) continue
          const polys = new c.MatVector()
          try {
            for (let j = i; j !== -1; j = j === i ? h[4 * i + 2] : h[4 * j]) {
              const src = contours.get(j)
              const poly = new c.Mat()
              c.approxPolyDP(src, poly, eps, true)
              polys.push_back(poly)
              src.delete()
              poly.delete()
            }
            c.fillPoly(fill, polys, new c.Scalar(1))
          } finally {
            polys.delete()
          }
        }
      } finally {
        contours.delete()
        hier.delete()
      }
      const f = fill.data
      for (let p = 0; p < n; p++) if (f[p] && index[p] !== NO_MATERIAL) out[p] = l
    }
  } finally {
    mask.delete()
    fill.delete()
  }
  // A cell no polygon covers was cut off by its own body's simplified edge:
  // it goes to a neighbour across that edge, so the edge is the straight one
  // rather than the old one wherever the two neighbours' polygons disagree.
  for (let pass = 0; pass < 3; pass++) {
    const moves: number[] = []
    for (let p = 0; p < n; p++) {
      if (out[p] !== UNSET || index[p] === NO_MATERIAL) continue
      const x = p % width
      let pick = UNSET
      for (const q of [x > 0 ? p - 1 : -1, x < width - 1 ? p + 1 : -1, p - width, p + width]) {
        if (q < 0 || q >= n || out[q] === UNSET) continue
        if (pick === UNSET || (pick === index[p] && out[q] !== index[p])) pick = out[q]
      }
      if (pick !== UNSET) moves.push(p, pick)
    }
    if (moves.length === 0) break
    for (let i = 0; i < moves.length; i += 2) out[moves[i]] = moves[i + 1]
  }
  for (let p = 0; p < n; p++) if (out[p] !== UNSET && index[p] !== NO_MATERIAL) index[p] = out[p]
}
