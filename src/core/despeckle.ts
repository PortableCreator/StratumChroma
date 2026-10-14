import { NO_MATERIAL } from './types'

/**
 * The Detail slider, in one place.
 *
 * "Low merges small specks into neighbours; high keeps small islands."
 * (Slider README). So detail maps to a minimum island area, in mm² on the
 * printed model: at detail 100 nothing is merged, at detail 0 anything under
 * 2 mm² goes, and the default 50 merges under 0.5 mm².
 *
 * Physical, not a share of the image: a share grows with the image, and at
 * 0.1% it erased the letters of small text on a 900px logo. A nozzle cares
 * about millimetres, and so does the same artwork at any resolution.
 *
 * Islands are 4-connected runs of one palette index. Any island under the
 * threshold is repainted with whichever color borders it most. Smallest
 * islands go first so a speck inside a speck resolves outward.
 */

/** mm² merged at detail 0 */
const MAX_SPECK_MM2 = 2
/**
 * Islands under this many source pixels square are merged at any Detail,
 * 100 included: the blends an upscaled edge leaves behind match some other
 * palette color one cell at a time, and the image should come out clean;
 * printing small features is the slicer's job, not the image's.
 */
export const SPECK_FLOOR_SRC_PX = 2

/** Islands below this many cells are merged, for cells `cellMm` wide. */
export function minIslandArea(detail: number, cellMm: number): number {
  const d = Math.max(0, Math.min(100, detail)) / 100
  if (d >= 1) return 0
  // 2 mm² at detail 0, easing to 0 at detail 100.
  const mm2 = MAX_SPECK_MM2 * Math.pow(1 - d, 2)
  return Math.max(0, Math.floor(mm2 / (cellMm * cellMm)))
}

interface Island {
  id: number
  color: number
  area: number
  /** first pixel, for the flood refill */
  seed: number
}

export function despeckle(
  index: Uint8Array,
  width: number,
  height: number,
  detail: number,
  /** printed size of one cell, so Detail means the same at any resolution */
  cellMm: number,
  /** grid cells per source pixel, for the SPECK_FLOOR_SRC_PX floor */
  scale: number,
): number {
  const minArea = Math.max(minIslandArea(detail, cellMm), Math.ceil((SPECK_FLOOR_SRC_PX * scale) ** 2))
  if (minArea <= 1) return 0
  // Until nothing merges: a speck folded into a small strip that is then
  // folded into a third color keeps the strip's old color, a new speck.
  // ponytail: repeat passes; relabel merged cells if this ever runs long.
  let total = 0
  for (let pass = 0; pass < 8; pass++) {
    const merged = despeckleOnce(index, width, height, minArea)
    total += merged
    if (merged === 0) break
  }
  return total
}

function despeckleOnce(index: Uint8Array, width: number, height: number, minArea: number): number {

  const n = width * height
  const label = new Int32Array(n).fill(-1)
  const islands: Island[] = []
  const stack = new Int32Array(n)

  // Label every 4-connected island.
  for (let start = 0; start < n; start++) {
    if (label[start] !== -1) continue
    const color = index[start]
    if (color === NO_MATERIAL) {
      label[start] = -2
      continue
    }

    const id = islands.length
    let area = 0
    let sp = 0
    stack[sp++] = start
    label[start] = id

    while (sp > 0) {
      const p = stack[--sp]
      area++
      const x = p % width
      const y = (p / width) | 0

      if (x > 0 && label[p - 1] === -1 && index[p - 1] === color) {
        label[p - 1] = id
        stack[sp++] = p - 1
      }
      if (x < width - 1 && label[p + 1] === -1 && index[p + 1] === color) {
        label[p + 1] = id
        stack[sp++] = p + 1
      }
      if (y > 0 && label[p - width] === -1 && index[p - width] === color) {
        label[p - width] = id
        stack[sp++] = p - width
      }
      if (y < height - 1 && label[p + width] === -1 && index[p + width] === color) {
        label[p + width] = id
        stack[sp++] = p + width
      }
    }

    islands.push({ id, color, area, seed: start })
  }

  const doomed = islands.filter((s) => s.area < minArea).sort((a, b) => a.area - b.area)
  if (doomed.length === 0) return 0

  const gone = new Uint8Array(islands.length)
  const tally = new Map<number, number>()
  let merged = 0

  for (const island of doomed) {
    if (gone[island.id]) continue

    // Walk the island again, counting the colors it touches.
    tally.clear()
    let sp = 0
    const seen = new Set<number>()
    stack[sp++] = island.seed
    seen.add(island.seed)
    const cells: number[] = []

    while (sp > 0) {
      const p = stack[--sp]
      cells.push(p)
      const x = p % width
      const y = (p / width) | 0

      const visit = (q: number): void => {
        if (label[q] === island.id) {
          if (!seen.has(q)) {
            seen.add(q)
            stack[sp++] = q
          }
        } else if (index[q] !== NO_MATERIAL) {
          tally.set(index[q], (tally.get(index[q]) ?? 0) + 1)
        }
      }

      if (x > 0) visit(p - 1)
      if (x < width - 1) visit(p + 1)
      if (y > 0) visit(p - width)
      if (y < height - 1) visit(p + width)
    }

    // Pick the dominant neighbour; ties break toward the lower index so the
    // result stays deterministic.
    let bestColor = -1
    let bestCount = 0
    for (const [color, count] of tally) {
      if (count > bestCount || (count === bestCount && color < bestColor)) {
        bestColor = color
        bestCount = count
      }
    }
    if (bestColor < 0) continue // fully surrounded by holes; leave it alone

    for (const p of cells) index[p] = bestColor
    gone[island.id] = 1
    merged++
  }

  return merged
}
