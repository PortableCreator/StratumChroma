import { cv } from './cv'
import { rgbToLab } from './color'
import { BLEND_DE, blendDist2 } from './quantize'
import { NO_MATERIAL, type RGB } from './types'

/**
 * Minimum line width (#15): a body narrower than a nozzle line at some spot is
 * dropped by the slicer, or printed as a gap the color under it shows through.
 * Detail only looks at area; this looks at width.
 *
 * Per color, OpenCV's distance transform gives each cell's distance to the
 * body's edge. The core is where a disc `minCells` wide fits; cells further
 * than that disc's radius from the core are too thin. Connected stretches of
 * thin cells are then either
 * - thickened (dilated with an ellipse, onto cells of other colors) when they
 *   are a line: long against their width, and not a mix of the two colors
 *   they lie between (smoothLabels' blend test), or
 * - removed (folded into the color they border most): a short stub, or a
 *   sliver that is a blend along another body's edge.
 * Thin stretches that hardly leave the core (a convex corner the disc cannot
 * reach) are left alone, or every corner would be rounded.
 *
 * `widthMm` is Settings.lineWidth, 0 is off; measured through `cellMm`, like
 * Detail, so it means the same at any Mesh grid. Returns cells changed.
 */
export function enforceLineWidth(
  index: Uint8Array,
  width: number,
  height: number,
  colors: RGB[],
  widthMm: number,
  cellMm: number,
): number {
  const W = widthMm / cellMm
  if (W <= 1 || colors.length < 2) return 0
  const c = cv()
  const n = width * height
  const centers = new Float32Array(colors.length * 3)
  colors.forEach((col, i) => rgbToLab(col.r, col.g, col.b, centers, i * 3))
  // Core: 2d - 1 ≥ W, d being a cell's distance to the nearest other cell.
  const coreD = (W + 1) / 2
  // Thin: beyond the disc's reach from every core cell.
  const reach = Math.ceil(coreD) - 1 + 0.5
  const locked = new Uint8Array(n)
  const mask = new c.Mat(height, width, c.CV_8UC1)
  const free = new c.Mat(height, width, c.CV_8UC1)
  const dist = new c.Mat()
  const dCore = new c.Mat()
  const thin = new c.Mat(height, width, c.CV_8UC1)
  const labels = new c.Mat()
  const stats = new c.Mat()
  const centroids = new c.Mat()
  const grow = new c.Mat(height, width, c.CV_8UC1)
  const grown = new c.Mat()
  let changed = 0
  try {
    for (let color = 0; color < colors.length; color++) {
      const m = mask.data
      let any = 0
      for (let p = 0; p < n; p++) any += m[p] = index[p] === color ? 255 : 0
      if (!any) continue
      c.distanceTransform(mask, dist, c.DIST_L2, 5)
      const d = dist.data32F
      const f = free.data
      for (let p = 0; p < n; p++) f[p] = d[p] >= coreD ? 0 : 255
      c.distanceTransform(free, dCore, c.DIST_L2, 5)
      const dc = dCore.data32F
      const t = thin.data
      let thinCount = 0
      for (let p = 0; p < n; p++) thinCount += t[p] = m[p] && dc[p] > reach ? 255 : 0
      if (!thinCount) continue
      const count = c.connectedComponentsWithStats(thin, labels, stats, centroids, 8, c.CV_32S)
      const lab = labels.data32S
      // Per stretch: deepest cell (its width), furthest from the core, and the colors it borders.
      const deep = new Float32Array(count)
      const far = new Float32Array(count)
      const border: Map<number, number>[] = Array.from({ length: count }, () => new Map())
      for (let p = 0; p < n; p++) {
        const s = lab[p]
        if (!s) continue
        if (d[p] > deep[s]) deep[s] = d[p]
        if (dc[p] > far[s]) far[s] = dc[p]
        const x = p % width
        for (const q of [x > 0 ? p - 1 : -1, x < width - 1 ? p + 1 : -1, p - width, p + width]) {
          if (q < 0 || q >= n) continue
          const o = index[q]
          if (o !== color && o !== NO_MATERIAL) border[s].set(o, (border[s].get(o) ?? 0) + 1)
        }
      }
      // What each stretch becomes: -1 leave, 0 remove (into fold[s]), k > 0 thicken by k cells each side.
      const plan = new Int32Array(count).fill(-1)
      const fold = new Int32Array(count).fill(-1)
      for (let s = 1; s < count; s++) {
        const area = stats.intAt(s, c.CC_STAT_AREA)
        if (far[s] < 1.5 * reach + 1) continue // a corner the disc does not reach
        const sides = [...border[s]].sort((a, b) => b[1] - a[1] || a[0] - b[0])
        const thick = Math.max(1, 2 * deep[s] - 1)
        const isLine = area / thick >= LINE_RATIO * W
        const blend = sides.length >= 2 && blendDist2(centers.subarray(color * 3, color * 3 + 3), centers, sides[0][0], sides[1][0]) < BLEND_DE * BLEND_DE
        if (isLine && !blend) plan[s] = Math.max(1, Math.ceil((W - thick) / 2))
        else if (sides.length > 0) {
          plan[s] = 0
          fold[s] = sides[0][0]
        }
      }
      for (let p = 0; p < n; p++) {
        const s = lab[p]
        if (s && plan[s] === 0 && !locked[p]) {
          index[p] = fold[s]
          changed++
        } else if (s && plan[s] > 0) locked[p] = 1
      }
      // One dilation per distinct thickening.
      for (const k of new Set(plan.filter((k) => k > 0))) {
        const g = grow.data
        for (let p = 0; p < n; p++) g[p] = lab[p] && plan[lab[p]] === k ? 255 : 0
        const kernel = c.getStructuringElement(c.MORPH_ELLIPSE, new c.Size(2 * k + 1, 2 * k + 1))
        c.dilate(grow, grown, kernel)
        kernel.delete()
        const gr = grown.data
        for (let p = 0; p < n; p++)
          if (gr[p] && !locked[p] && index[p] !== color && index[p] !== NO_MATERIAL) {
            index[p] = color
            locked[p] = 1
            changed++
          }
      }
    }
  } finally {
    for (const mat of [mask, free, dist, dCore, thin, labels, stats, centroids, grow, grown]) mat.delete()
  }
  return changed
}

/** A thin stretch is a line when it is at least this many widths long. */
const LINE_RATIO = 3
