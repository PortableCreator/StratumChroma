import { rgbToLab } from './color'
import { NO_MATERIAL, type RGB } from './types'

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
  /** the palette, so a kept group takes the color that stands out from its surround */
  colors: RGB[] = [],
): number {
  const floor = Math.ceil((SPECK_FLOOR_SRC_PX * scale) ** 2)
  const detailArea = minIslandArea(detail, cellMm)
  const minArea = Math.max(detailArea, floor)
  if (minArea <= 1) return 0
  const holeArea = Math.max(floor, Math.ceil(HOLE_SHARE * detailArea))
  const lab = new Float32Array(colors.length * 3)
  colors.forEach((c, i) => rgbToLab(c.r, c.g, c.b, lab, i * 3))
  // Until nothing merges: a speck folded into a small strip that is then
  // folded into a third color keeps the strip's old color, a new speck.
  // ponytail: repeat passes; relabel merged cells if this ever runs long.
  let total = 0
  for (let pass = 0; pass < 8; pass++) {
    const merged = despeckleOnce(index, width, height, minArea, holeArea, lab)
    total += merged
    if (merged === 0) break
  }
  return total
}

function despeckleOnce(index: Uint8Array, width: number, height: number, minArea: number, holeArea: number, lab: Float32Array): number {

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
  const small = new Uint8Array(islands.length)
  const judged = new Uint8Array(islands.length)
  const reach: Reach = { open: new Map(), mark: new Int32Array(n) }
  for (const s of doomed) small[s.id] = 1
  const tally = new Map<number, number>()
  let merged = 0

  for (const island of doomed) {
    if (gone[island.id]) continue

    // A feature split into shades (a hole's shadow and fill, #140) is small
    // islands of several colors: judged together, it keeps its largest color.
    // A hole enclosed by one color (a letter's counter) is kept smaller still.
    const group = keepGroup(island, islands, small, gone, judged, reach, label, index, width, height, minArea, holeArea, lab, stack)
    if (group >= 0) {
      merged += group
      continue
    }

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

/** Of a group's border, the share the one color around it must hold: a feature
 *  inside a region, not a rim between two (an edge's blends border both sides). */
const ENCLOSED_SHARE = 0.8

/**
 * A hole wholly inside one color (the counter of an A or a B, #140) is kept
 * down to this share of Detail's minimum area, 0.1 mm² at the default: it is
 * the letter's shape, not noise, which sits on the background or on an edge.
 */
const HOLE_SHARE = 0.2

/**
 * The small islands of other colors touching `island`, through each other.
 * They are kept, painted their largest color, when they reach `minArea`
 * together and one color surrounds most of them, or when one color surrounds
 * all of them, off the canvas edge and the outline, and they reach `holeArea`.
 * Returns how many islands that merged, or -1 when they are not kept.
 */
function keepGroup(
  island: Island,
  islands: Island[],
  small: Uint8Array,
  gone: Uint8Array,
  /** islands already judged in a group that failed, so each group is walked once */
  judged: Uint8Array,
  reach: Reach,
  label: Int32Array,
  index: Uint8Array,
  width: number,
  height: number,
  minArea: number,
  holeArea: number,
  lab: Float32Array,
  stack: Int32Array,
): number {
  if (judged[island.id]) return -1
  const members = new Set<number>([island.id])
  const cells: number[] = []
  const border = new Map<number, number>()
  const seen = new Set<number>([island.seed])
  let open = false // touches the canvas edge or a clear cell: not a hole
  let encloser = -1
  let sp = 0
  stack[sp++] = island.seed
  while (sp > 0) {
    const p = stack[--sp]
    cells.push(p)
    const x = p % width
    const y = (p / width) | 0
    const visit = (q: number): void => {
      const l = label[q]
      if (l >= 0 && small[l] && !gone[l]) {
        if (!seen.has(q)) {
          seen.add(q)
          members.add(l)
          stack[sp++] = q
        }
      } else if (index[q] !== NO_MATERIAL) {
        border.set(index[q], (border.get(index[q]) ?? 0) + 1)
        encloser = l
      } else open = true
    }
    if (x > 0) visit(p - 1)
    if (x < width - 1) visit(p + 1)
    if (y > 0) visit(p - width)
    if (y < height - 1) visit(p + width)
    if (x === 0 || y === 0 || x === width - 1 || y === height - 1) open = true
  }
  for (const id of members) judged[id] = 1
  let total = 0
  let most = 0
  for (const n of border.values()) {
    total += n
    most = Math.max(most, n)
  }
  // A counter sits in a letter that sits in something; a speck sits in the
  // background, which reaches the canvas edge or the outline.
  const hole = !open && border.size === 1 && cells.length >= holeArea && !reaches(encloser, islands, label, index, width, height, reach, stack)
  const feature = members.size > 1 && cells.length >= minArea && total > 0 && most >= ENCLOSED_SHARE * total
  if (!hole && !feature) return -1

  // Its area times its distance from the color around: a small letter's counter
  // is its fill plus the blends of its rim, and the fill is what shows (#140).
  // Ties toward the lower index, for determinism.
  let around = -1
  for (const [c, n] of border) if (n === most) around = c
  const far = (c: number): number =>
    c * 3 + 2 < lab.length && around * 3 + 2 < lab.length
      ? Math.hypot(lab[c * 3] - lab[around * 3], lab[c * 3 + 1] - lab[around * 3 + 1], lab[c * 3 + 2] - lab[around * 3 + 2])
      : 1
  const area = new Map<number, number>()
  for (const id of members) area.set(islands[id].color, (area.get(islands[id].color) ?? 0) + islands[id].area)
  let keep = -1
  let keepScore = -1
  for (const [color, a] of area) {
    const score = a * far(color)
    if (score > keepScore || (score === keepScore && color < keep)) [keep, keepScore] = [color, score]
  }
  for (const p of cells) index[p] = keep
  for (const id of members) gone[id] = 1
  return members.size - 1
}

/** Per pass: whether each enclosing island reaches the edge, and a mark per cell for the walk. */
interface Reach {
  open: Map<number, boolean>
  mark: Int32Array
}

/** Whether island `id` touches the canvas edge or a clear cell (cached in `reach`). */
function reaches(
  id: number,
  islands: Island[],
  label: Int32Array,
  index: Uint8Array,
  width: number,
  height: number,
  reach: Reach,
  stack: Int32Array,
): boolean {
  const known = reach.open.get(id)
  if (known !== undefined) return known
  const { mark } = reach
  let open = false
  let sp = 0
  stack[sp++] = islands[id].seed
  mark[islands[id].seed] = id + 1
  while (sp > 0 && !open) {
    const p = stack[--sp]
    const x = p % width
    const y = (p / width) | 0
    if (x === 0 || y === 0 || x === width - 1 || y === height - 1) open = true
    for (const q of [x > 0 ? p - 1 : -1, x < width - 1 ? p + 1 : -1, y > 0 ? p - width : -1, y < height - 1 ? p + width : -1]) {
      if (q < 0 || mark[q] === id + 1) continue
      if (index[q] === NO_MATERIAL) open = true
      else if (label[q] === id) {
        mark[q] = id + 1
        stack[sp++] = q
      }
    }
  }
  reach.open.set(id, open)
  return open
}
