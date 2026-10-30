import { labDist2, labToRgb, rgbToLab } from './color'
import { NO_MATERIAL, type RGB } from './types'

/**
 * Color reduction in CIELAB: k-means from a deterministic split start.
 *
 * Runs on a subsample for speed, then assigns every pixel to the nearest
 * center. Pixels under the alpha cutoff get NO_MATERIAL and take part in
 * nothing: "alpha is kept as no material" (design README).
 */

const ALPHA_CUTOFF = 128
const MAX_SAMPLES = 24000
const MAX_ITERATIONS = 24
/** A color holding less than this share of the samples wastes a filament. */
const STARVED = 0.002

/** Deterministic PRNG so the same image and settings give the same palette. */
function mulberry32(seed: number): () => number {
  let a = seed >>> 0
  return () => {
    a = (a + 0x6d2b79f5) >>> 0
    let t = a
    t = Math.imul(t ^ (t >>> 15), t | 1)
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61)
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

export interface QuantizeInput {
  /** one or more RGBA faces sharing a single palette */
  faces: Uint8ClampedArray[]
  k: number
  /**
   * Centers closer than this (Lab distance, roughly ΔE) are one color to the
   * eye: JPG noise, a soft vignette, or the anti-aliased rim of a line. k-means
   * would still spend a slot on each, and splitting a dark outline across three
   * navies is what broke lines when one of them was removed. So Max colors is a
   * ceiling, not a target. Settings.mergeDE; 0 keeps every cluster.
   */
  mergeDE: number
  seed?: number
}

export interface QuantizeOutput {
  /** k centers as RGB */
  colors: RGB[]
  /** one index map per input face; 255 = no material */
  indices: Uint8Array[]
  /** pixel count per palette entry, across all faces */
  counts: number[]
}

/** Collect a Lab subsample of all opaque pixels across every face. */
function sampleLab(faces: Uint8ClampedArray[], rnd: () => number): Float32Array {
  let opaque = 0
  for (const f of faces) {
    for (let i = 3; i < f.length; i += 4) if (f[i] >= ALPHA_CUTOFF) opaque++
  }
  if (opaque === 0) return new Float32Array(0)

  const take = Math.min(opaque, MAX_SAMPLES)
  const keep = take / opaque
  const out = new Float32Array(take * 3)
  let n = 0

  for (const f of faces) {
    for (let p = 0, i = 0; i < f.length; i += 4, p++) {
      if (f[i + 3] < ALPHA_CUTOFF) continue
      if (n < take && (keep >= 1 || rnd() < keep)) {
        rgbToLab(f[i], f[i + 1], f[i + 2], out, n * 3)
        n++
      }
    }
  }
  // If rounding left us short, the tail is zeros; trim so they don't pull
  // centers toward black.
  return n === take ? out : out.subarray(0, n * 3)
}

/**
 * Deterministic start: split the samples into k boxes, each time the box with
 * the largest squared error, along its widest Lab axis at the cut that
 * separates the two halves most (Otsu). The cut moves smoothly with the image,
 * so one step of a slider moves the palette a little. Random k-means++ seeds
 * flipped between two near-equal palettes on every other step (Icon.jpg,
 * Noise reduction 4, 5, 6 at 6 colors), or missed a small distinct color
 * (its white at 4 colors) for some seeds.
 */
function splitCenters(samples: Float32Array, k: number): Float32Array {
  type Box = { idx: Int32Array; mean: number[]; sse: number; axis: number }
  const make = (idx: Int32Array): Box => {
    const mean = [0, 0, 0]
    for (const i of idx) for (let c = 0; c < 3; c++) mean[c] += samples[i * 3 + c] / idx.length
    const v = [0, 0, 0]
    for (const i of idx) for (let c = 0; c < 3; c++) v[c] += (samples[i * 3 + c] - mean[c]) ** 2
    return { idx, mean, sse: v[0] + v[1] + v[2], axis: v.indexOf(Math.max(...v)) }
  }
  const boxes = [make(Int32Array.from({ length: samples.length / 3 }, (_, i) => i))]
  while (boxes.length < k) {
    let at = -1
    for (let b = 0; b < boxes.length; b++) if (boxes[b].idx.length > 1 && (at < 0 || boxes[b].sse > boxes[at].sse)) at = b
    if (at < 0 || boxes[at].sse <= 0) break
    const { idx, axis } = boxes[at]
    const v = Array.from(idx, (i) => samples[i * 3 + axis]).sort((a, b) => a - b)
    let total = 0
    for (const x of v) total += x
    let left = 0
    let cut = v[0]
    let best = -1
    for (let j = 0; j < v.length - 1; j++) {
      left += v[j]
      if (v[j] === v[j + 1]) continue
      const nl = j + 1
      const nr = v.length - nl
      const score = nl * nr * (left / nl - (total - left) / nr) ** 2
      if (score > best) {
        best = score
        cut = (v[j] + v[j + 1]) / 2
      }
    }
    const lo = idx.filter((i) => samples[i * 3 + axis] < cut)
    const hi = idx.filter((i) => samples[i * 3 + axis] >= cut)
    if (lo.length === 0 || hi.length === 0) break
    boxes.splice(at, 1, make(lo), make(hi))
  }
  // Fewer distinct colors than k: duplicates, which the empty-cluster handling
  // in lloyd and the merge step sort out.
  const centers = new Float32Array(k * 3)
  for (let c = 0; c < k; c++) centers.set(boxes[Math.min(c, boxes.length - 1)].mean, c * 3)
  return centers
}

/**
 * Move a color that holds almost no samples to the sample furthest from every
 * center and settle again, until none is starved (at most k times).
 */
function feedStarved(samples: Float32Array, centers: Float32Array, k: number): void {
  const n = samples.length / 3
  const hits = new Int32Array(k)
  for (let round = 0; round < k; round++) {
    hits.fill(0)
    let worst = 0
    let worstD = -1
    for (let i = 0; i < n; i++) {
      let best = 0
      let bestD = Infinity
      for (let c = 0; c < k; c++) {
        const d = labDist2(samples, i * 3, centers, c * 3)
        if (d < bestD) {
          bestD = d
          best = c
        }
      }
      hits[best]++
      if (bestD > worstD) {
        worstD = bestD
        worst = i
      }
    }
    let starved = -1
    for (let c = 0; c < k; c++) if (hits[c] < n * STARVED && (starved < 0 || hits[c] < hits[starved])) starved = c
    if (starved < 0) return
    centers.set(samples.subarray(worst * 3, worst * 3 + 3), starved * 3)
    lloyd(samples, centers, k)
  }
}

function lloyd(samples: Float32Array, centers: Float32Array, k: number): void {
  const n = samples.length / 3
  if (n === 0) return

  const sums = new Float64Array(k * 3)
  const hits = new Int32Array(k)
  const assign = new Int32Array(n).fill(-1)

  for (let iter = 0; iter < MAX_ITERATIONS; iter++) {
    sums.fill(0)
    hits.fill(0)
    let moved = 0

    for (let i = 0; i < n; i++) {
      let best = 0
      let bestD = Infinity
      for (let c = 0; c < k; c++) {
        const d = labDist2(samples, i * 3, centers, c * 3)
        if (d < bestD) {
          bestD = d
          best = c
        }
      }
      if (assign[i] !== best) {
        assign[i] = best
        moved++
      }
      sums[best * 3] += samples[i * 3]
      sums[best * 3 + 1] += samples[i * 3 + 1]
      sums[best * 3 + 2] += samples[i * 3 + 2]
      hits[best]++
    }

    for (let c = 0; c < k; c++) {
      if (hits[c] === 0) {
        // Re-seed a dead cluster onto the sample furthest from its center.
        let worst = 0
        let worstD = -1
        for (let i = 0; i < n; i++) {
          const d = labDist2(samples, i * 3, centers, assign[i] * 3)
          if (d > worstD) {
            worstD = d
            worst = i
          }
        }
        centers.set(samples.subarray(worst * 3, worst * 3 + 3), c * 3)
        continue
      }
      centers[c * 3] = sums[c * 3] / hits[c]
      centers[c * 3 + 1] = sums[c * 3 + 1] / hits[c]
      centers[c * 3 + 2] = sums[c * 3 + 2] / hits[c]
    }

    if (moved === 0) break
  }
}

export function quantize(input: QuantizeInput): QuantizeOutput {
  const kMax = Math.max(2, Math.min(16, input.k | 0))
  const rnd = mulberry32(input.seed ?? 0x5eed)

  const samples = sampleLab(input.faces, rnd)
  if (samples.length === 0) {
    return {
      colors: [],
      indices: input.faces.map((f) => new Uint8Array(f.length / 4).fill(NO_MATERIAL)),
      counts: [],
    }
  }

  let centers = splitCenters(samples, kMax)
  let k = kMax
  lloyd(samples, centers, k)
  feedStarved(samples, centers, k)
  for (;;) {
    let drop = -1
    let closest = input.mergeDE * input.mergeDE
    for (let i = 0; i < k; i++)
      for (let j = i + 1; j < k; j++) {
        const d = labDist2(centers, i * 3, centers, j * 3)
        if (d < closest) {
          closest = d
          drop = j
        }
      }
    if (drop < 0 || k <= 2) break
    const next = new Float32Array((k - 1) * 3)
    next.set(centers.subarray(0, drop * 3))
    next.set(centers.subarray(drop * 3 + 3), drop * 3)
    centers = next
    k--
    lloyd(samples, centers, k)
  }

  const colors: RGB[] = []
  for (let c = 0; c < k; c++) {
    colors.push(labToRgb(centers[c * 3], centers[c * 3 + 1], centers[c * 3 + 2]))
  }

  const counts = new Array<number>(k).fill(0)
  const indices = input.faces.map((f) => nearest(f, centers, k, counts))
  return { colors, indices, counts }
}

/** Index each pixel to its nearest center in Lab; alpha under the cutoff is a hole. */
function nearest(f: Uint8ClampedArray, centers: Float32Array, k: number, counts?: number[]): Uint8Array {
  const idx = new Uint8Array(f.length / 4)
  const px = new Float32Array(3)
  // The answer depends only on the RGB value, so each distinct colour is
  // converted to Lab and searched once. Artwork has far fewer distinct
  // colours than pixels; this was the hottest loop in the pipeline.
  const memo = new Map<number, number>()
  for (let p = 0, i = 0; i < f.length; i += 4, p++) {
    if (f[i + 3] < ALPHA_CUTOFF) {
      idx[p] = NO_MATERIAL
      continue
    }
    const key = (f[i] << 16) | (f[i + 1] << 8) | f[i + 2]
    let best = memo.get(key)
    if (best === undefined) {
      rgbToLab(f[i], f[i + 1], f[i + 2], px, 0)
      best = 0
      let bestD = Infinity
      for (let c = 0; c < k; c++) {
        const d = labDist2(px, 0, centers, c * 3)
        if (d < bestD) {
          bestD = d
          best = c
        }
      }
      memo.set(key, best)
    }
    idx[p] = best
    if (counts) counts[best]++
  }
  return idx
}

/** Index a face against an existing palette — the full-resolution preview
 *  reuses the mesh grid's palette rather than clustering again. */
export function assignToPalette(f: Uint8ClampedArray, colors: RGB[]): Uint8Array {
  const centers = new Float32Array(colors.length * 3)
  colors.forEach((c, i) => rgbToLab(c.r, c.g, c.b, centers, i * 3))
  return nearest(f, centers, colors.length)
}

/**
 * Cost of disagreeing with the whole neighbourhood at the default Edge
 * smoothing (50), in squared Lab distance (≈ ΔE 12). A pixel only follows its
 * neighbours when its own color barely prefers the other cluster: noise and
 * anti-aliased blends do, a crisp thin line (ΔE 40+ from what surrounds it)
 * never does.
 */
const SMOOTH_BETA = 144
const SMOOTH_PASSES = 3
/** Bands narrower than this many source pixels may be blends (see dropThinBands). */
const THIN_SOURCE_PX = 2
/** The most grid cells per source pixel the boundary clean-up works at (#85). */
const SMOOTH_MAX_SCALE = 4
/** How close (≈ ΔE) a thin band's color must lie to the mix of two solid neighbours. */
export const BLEND_DE = 10
/** How close (≈ ΔE in L) a chroma-bleed pixel stays to one side's lightness. */
const BLEED_L = 6
/** How far apart (≈ ΔE in a/b) two sides' hues must be for chroma bleed between them. */
const BLEED_AB = 30
/** A color with at least this share of its cells in thin bands is a rim color: an edge, not a filament. */
const RIM_SHARE = 0.8

/** Squared Lab distance from each distinct pixel color to every center. */
function costTable(f: Uint8ClampedArray, centers: Float32Array, k: number): (p: number) => Float32Array {
  const lab = new Float32Array(3)
  const memo = new Map<number, Float32Array>()
  return (p) => {
    const i = p * 4
    const key = (f[i] << 16) | (f[i + 1] << 8) | f[i + 2]
    let d = memo.get(key)
    if (!d) {
      rgbToLab(f[i], f[i + 1], f[i + 2], lab, 0)
      d = new Float32Array(k)
      for (let c = 0; c < k; c++) d[c] = labDist2(lab, 0, centers, c * 3)
      memo.set(key, d)
    }
    return d
  }
}

/**
 * Clean boundaries after nearest-color assignment, which decides each pixel
 * alone: along a soft edge JPG noise throws pixels either way and the boundary
 * comes out as flakes.
 *
 * 1. A band too thin to hold a square of THIN_SOURCE_PX source pixels (`scale`
 *    cells each), whose color is a mix of two solid areas beside it, is the
 *    soft edge between them that matched an in-between palette color — JPG
 *    and anti-aliasing blur, or the bilinear upscale. Each such pixel takes
 *    the nearer of the solid colors around it. A real thin line is not a mix
 *    of its neighbours, so it stays.
 * 2. Neighbour-aware relabel (ICM on a Potts model): every pixel takes the
 *    label minimising its color distance plus beta × the share of its
 *    neighbourhood that disagrees, choosing only among labels already there.
 *
 * `strength` is Settings.smoothing: 0 is off, 50 is beta = SMOOTH_BETA over
 * one source pixel around, 100 is 4× beta over three. A wide, soft shading
 * (a rocket's light and dark side) has no edge for 1 to find, and its midpoint
 * wanders with the noise; only a wider, stronger neighbourhood straightens it.
 */
export function smoothLabels(
  index: Uint8Array,
  f: Uint8ClampedArray,
  width: number,
  height: number,
  colors: RGB[],
  scale: number,
  strength: number,
): void {
  const k = colors.length
  if (k < 2 || strength <= 0) return
  // A small printed part is upscaled a lot (#72), and both steps cost the
  // square of the scale: minutes for a 16 px logo (#85). Past 4 cells per
  // source pixel the bilinear upscale is smooth, not noisy, so a wider
  // window gains nothing.
  scale = Math.min(scale, SMOOTH_MAX_SCALE)
  const t = Math.min(100, strength) / 50
  const beta = SMOOTH_BETA * t * t
  const centers = new Float32Array(k * 3)
  colors.forEach((c, i) => rgbToLab(c.r, c.g, c.b, centers, i * 3))
  const cost = costTable(f, centers, k)
  // Cells taken off a rim color stay put: their own color prefers it, so the
  // relabel would grow the rim back (or push them to a third color). Other
  // blends may move: along a shading ramp the relabel rightly restores bands.
  const fixed = dropThinBands(index, f, width, height, centers, cost, Math.round(scale * THIN_SOURCE_PX))

  const r = Math.max(1, Math.round(scale * (t <= 1 ? 1 : 1 + 2 * (t - 1))))
  const count = new Int32Array(k)
  const add = (x: number, y0: number, y1: number, sign: number): number => {
    let n = 0
    for (let y = y0; y <= y1; y++) {
      const l = index[y * width + x]
      if (l < k) {
        count[l] += sign
        n += sign
      }
    }
    return n
  }
  for (let pass = 0; pass < SMOOTH_PASSES; pass++) {
    let changed = 0
    for (let y = 0; y < height; y++) {
      const y0 = Math.max(0, y - r)
      const y1 = Math.min(height - 1, y + r)
      // A window sliding along the row: one column in, one column out.
      count.fill(0)
      let total = 0
      for (let x = 0; x <= Math.min(width - 1, r); x++) total += add(x, y0, y1, 1)
      for (let x = 0; x < width; x++) {
        const p = y * width + x
        const own = index[p]
        if (own < k && !fixed[p] && count[own] < total) {
          const d = cost(p)
          let best = own
          let bestE = d[own] + (beta * (total - count[own])) / total
          for (let c = 0; c < k; c++) {
            if (count[c] === 0 || c === own) continue
            const e = d[c] + (beta * (total - count[c])) / total
            if (e < bestE) {
              bestE = e
              best = c
            }
          }
          if (best !== own) {
            index[p] = best
            count[own]--
            count[best]++
            changed++
          }
        }
        if (x - r >= 0) total += add(x - r, y0, y1, -1)
        if (x + r + 1 < width) total += add(x + r + 1, y0, y1, 1)
      }
    }
    if (changed === 0) break
  }
}

/** Squared Lab distance from `p` to the segment between centers a and b. */
export function blendDist2(p: Float32Array, c: Float32Array, a: number, b: number): number {
  const ax = c[a * 3], ay = c[a * 3 + 1], az = c[a * 3 + 2]
  const ux = c[b * 3] - ax, uy = c[b * 3 + 1] - ay, uz = c[b * 3 + 2] - az
  const len2 = ux * ux + uy * uy + uz * uz
  const t = len2 > 0 ? Math.max(0, Math.min(1, ((p[0] - ax) * ux + (p[1] - ay) * uy + (p[2] - az) * uz) / len2)) : 0
  const dx = p[0] - ax - t * ux, dy = p[1] - ay - t * uy, dz = p[2] - az - t * uz
  return dx * dx + dy * dy + dz * dz
}

/**
 * JPEG chroma bleed: color is stored at half resolution, so a pixel beside an
 * edge between two hues keeps one side's lightness while its a/b drift toward
 * the other (an orange rim on navy turns tan, not darker), which no straight
 * Lab mix of the two matches. Returns the side whose lightness `p` kept, or -1.
 * Only for sides apart in a/b by BLEED_AB or more: along a shading ramp of one
 * hue every in-between shade would pass.
 */
function chromaBleedSide(p: Float32Array, c: Float32Array, a: number, b: number): number {
  for (const [s, o] of [[a, b], [b, a]]) {
    if (Math.abs(p[0] - c[s * 3]) > BLEED_L) continue
    const ax = c[s * 3 + 1], ay = c[s * 3 + 2]
    const ux = c[o * 3 + 1] - ax, uy = c[o * 3 + 2] - ay
    const len2 = ux * ux + uy * uy
    if (len2 < BLEED_AB * BLEED_AB) continue
    const t = Math.max(0, Math.min(1, ((p[1] - ax) * ux + (p[2] - ay) * uy) / len2))
    const dx = p[1] - ax - t * ux, dy = p[2] - ay - t * uy
    if (dx * dx + dy * dy < BLEND_DE * BLEND_DE) return s
  }
  return -1
}

/**
 * Morphological opening by an s×s square, limited to blends: a cell that no
 * square of its own label covers is relabelled when its color lies between
 * two of the solid labels within 2s (a soft edge can stack several thin
 * in-between bands, so the solid sides sit further out than s). Returns 1 for
 * each cell taken off a rim color (see RIM_SHARE).
 */
function dropThinBands(
  index: Uint8Array,
  f: Uint8ClampedArray,
  width: number,
  height: number,
  centers: Float32Array,
  cost: (p: number) => Float32Array,
  s: number,
): Uint8Array {
  if (s < 2) return new Uint8Array(width * height)
  const n = width * height
  // run[p]: same-label cells to the right of p, then rows of such runs below.
  const run = new Uint16Array(n)
  for (let y = 0; y < height; y++)
    for (let x = width - 1; x >= 0; x--) {
      const p = y * width + x
      run[p] = x < width - 1 && index[p + 1] === index[p] ? Math.min(s, run[p + 1] + 1) : 1
    }
  const down = new Uint16Array(n)
  for (let y = height - 1; y >= 0; y--)
    for (let x = 0; x < width; x++) {
      const p = y * width + x
      if (run[p] < s || index[p] === NO_MATERIAL) continue
      down[p] = y < height - 1 && index[p + width] === index[p] ? Math.min(s, down[p + width] + 1) : 1
    }
  // covered: some full square (top-left q with down[q] >= s) contains p.
  const across = new Uint8Array(n)
  for (let y = 0; y < height; y++)
    for (let x = 0, last = -s; x < width; x++) {
      if (down[y * width + x] >= s) last = x
      if (x - last < s) across[y * width + x] = 1
    }
  const thin: number[] = []
  for (let x = 0; x < width; x++)
    for (let y = 0, last = -s; y < height; y++) {
      const p = y * width + x
      if (across[p]) last = y
      if (y - last >= s && index[p] !== NO_MATERIAL) thin.push(p)
    }
  const solid = new Uint8Array(n).fill(1)
  for (const p of thin) solid[p] = 0
  const next = new Map<number, number>()
  const near: number[] = []
  const lab = new Float32Array(3)
  const blend2 = BLEND_DE * BLEND_DE
  const memo = new Map<number, number>()
  for (const p of thin) {
    const x = p % width
    const y = (p / width) | 0
    near.length = 0
    for (let yy = Math.max(0, y - 2 * s); yy <= Math.min(height - 1, y + 2 * s); yy++)
      for (let xx = Math.max(0, x - 2 * s); xx <= Math.min(width - 1, x + 2 * s); xx++) {
        const q = yy * width + xx
        const l = index[q]
        if (solid[q] && l !== NO_MATERIAL && l !== index[p] && !near.includes(l)) near.push(l)
      }
    if (near.length < 2) continue
    // The answer depends only on the color and the labels around it (Max colors <= 16, so 16 bits).
    near.sort((a, b) => a - b)
    const i4 = p * 4
    const key = ((f[i4] << 16) | (f[i4 + 1] << 8) | f[i4 + 2]) * 65536 + near.reduce((m, l) => m | (1 << l), 0)
    let to = memo.get(key)
    if (to === undefined) {
      to = relabel(p, near)
      memo.set(key, to)
    }
    if (to >= 0) next.set(p, to)
  }
  function relabel(p: number, near: number[]): number {
    rgbToLab(f[p * 4], f[p * 4 + 1], f[p * 4 + 2], lab, 0)
    // Chroma bleed first: a tan rim also passes as some plain mix, and only
    // the bleed test knows which side it belongs to.
    let side = -1
    for (let i = 0; i < near.length && side < 0; i++)
      for (let j = i + 1; j < near.length && side < 0; j++) side = chromaBleedSide(lab, centers, near[i], near[j])
    // Else the pair it is the closest mix of, and of those two the nearer: a
    // JPEG-ringing light rim pixel must not jump to some pale third color.
    let pair = -1
    let pairD = blend2
    for (let i = 0; i < near.length && side < 0; i++)
      for (let j = i + 1; j < near.length; j++) {
        const dd = blendDist2(lab, centers, near[i], near[j])
        if (dd < pairD) {
          pairD = dd
          pair = i * near.length + j
        }
      }
    if (side >= 0) return side
    if (pair < 0) return -1
    const a = near[(pair / near.length) | 0], b = near[pair % near.length]
    const d = cost(p)
    return d[a] <= d[b] ? a : b
  }
  // A color nearly all of whose cells are thin bands exists only as rims.
  const total = new Int32Array(256)
  const rims = new Int32Array(256)
  for (let p = 0; p < n; p++) total[index[p]]++
  for (const p of thin) rims[index[p]]++
  const fixed = new Uint8Array(n)
  for (const [p, l] of next) {
    if (rims[index[p]] >= total[index[p]] * RIM_SHARE) fixed[p] = 1
    index[p] = l
  }
  return fixed
}

/**
 * The colors a removed one may be repainted with: still in the palette and
 * holding pixels. k-means at a k higher than the number of distinct colors
 * leaves empty clusters; they never appear in the palette, so repainting onto
 * one would conjure a color the user never saw and cannot remove.
 *
 * Returns null when nothing would change, or when the request would empty the
 * palette; the caller then leaves the index maps alone.
 */
export function survivingColors(
  removed: ReadonlySet<number>,
  /** pre-removal pixel count per cluster */
  counts: ReadonlyArray<number>,
): number[] | null {
  const keep: number[] = []
  for (let c = 0; c < counts.length; c++) {
    if (!removed.has(c) && counts[c] > 0) keep.push(c)
  }
  if (keep.length === 0) return null
  for (const c of removed) if (counts[c] > 0) return keep
  return null
}

/**
 * Repaint an area of removed pixels with the kept colors that border it, and
 * nothing else: an orange arc on a blue gear must not pick up the light blue
 * of some other part of the image.
 *
 * A pixel whose color is a mix of two of those bordering colors (a soft edge,
 * a ramp) takes the nearer one, so a removed shade between an outline and its
 * fill splits back between the two instead of cutting the line. Every other
 * pixel takes the one bordering color nearest the area's average: split pixel
 * by pixel, a solid orange between dark brown and light blue came out streaked
 * with both.
 *
 * `keyed` marks the cells a transparent color cleared (#38): an area bordered
 * more by those than by kept colors goes clear too, or a checker square removed
 * between cleared squares was filled with some kept grey (#53). The image's own
 * alpha and the outside of the outline never count, so removing a rim along a
 * PNG's alpha never cuts into the outline. Only areas holding a color the user
 * removed (`chosen`): a cleared color's edge blends still fold into the kept side.
 */
export function reassignRemoved(
  index: Uint8Array,
  f: Uint8ClampedArray,
  width: number,
  colors: RGB[],
  removed: ReadonlySet<number>,
  keep: number[],
  keyed: Uint8Array | null = null,
  chosen: ReadonlySet<number> = removed,
): void {
  const centers = new Float32Array(colors.length * 3)
  colors.forEach((c, i) => rgbToLab(c.r, c.g, c.b, centers, i * 3))
  const kept = new Set(keep)
  const everywhere = keep.reduce((m, c) => m | (1 << c), 0)
  const px = new Float32Array(3)
  const mean = new Float32Array(3)
  const blend2 = BLEND_DE * BLEND_DE
  // rgb and candidate mask -> the nearer of a mix, or -1 when it is not one
  const memo = new Map<number, number>()
  const seen = new Uint8Array(index.length)
  const area: number[] = []
  for (let start = 0; start < index.length; start++) {
    if (seen[start] || !removed.has(index[start])) continue
    // One 4-connected area of removed pixels, and the kept colors around it.
    area.length = 0
    area.push(start)
    seen[start] = 1
    let mask = 0
    let solid = 0
    let holes = 0
    let own = chosen.has(index[start])
    for (let n = 0; n < area.length; n++) {
      const p = area[n]
      const x = p % width
      for (const q of [x > 0 ? p - 1 : -1, x < width - 1 ? p + 1 : -1, p - width, p + width]) {
        if (q < 0 || q >= index.length || seen[q] === 1) continue
        if (removed.has(index[q])) {
          seen[q] = 1
          area.push(q)
          own ||= chosen.has(index[q])
        } else if (kept.has(index[q])) {
          mask |= 1 << index[q]
          solid++
        } else if (keyed?.[q]) holes++
      }
    }
    if (own && holes > solid) {
      for (const p of area) index[p] = NO_MATERIAL
      continue
    }
    // Enclosed by holes or the image edge alone: any kept color will do.
    if (mask === 0) mask = everywhere
    const near: number[] = []
    for (let c = 0; c < colors.length; c++) if (mask & (1 << c)) near.push(c)
    const nearest = (lab: Float32Array): number =>
      near.reduce((best, c) => (labDist2(lab, 0, centers, c * 3) < labDist2(lab, 0, centers, best * 3) ? c : best))

    mean.fill(0)
    for (const p of area) {
      rgbToLab(f[p * 4], f[p * 4 + 1], f[p * 4 + 2], px, 0)
      mean[0] += px[0] / area.length
      mean[1] += px[1] / area.length
      mean[2] += px[2] / area.length
    }
    const whole = nearest(mean)

    for (const p of area) {
      const i = p * 4
      const key = ((f[i] << 16) | (f[i + 1] << 8) | f[i + 2]) * 65536 + mask
      let blend = memo.get(key)
      if (blend === undefined) {
        rgbToLab(f[i], f[i + 1], f[i + 2], px, 0)
        let mixed = false
        for (let a = 0; a < near.length && !mixed; a++)
          for (let b = a + 1; b < near.length && !mixed; b++) mixed = blendDist2(px, centers, near[a], near[b]) < blend2
        blend = mixed ? nearest(px) : -1
        memo.set(key, blend)
      }
      index[p] = blend >= 0 ? blend : whole
    }
  }
}

/**
 * Paint an index map back out as RGBA for the image preview.
 *
 * The return type pins the backing store to a plain ArrayBuffer so the
 * result can go straight into an `ImageData` — that constructor rejects a
 * possibly-shared buffer.
 */
export function renderIndexed(
  index: Uint8Array,
  colors: RGB[],
): Uint8ClampedArray<ArrayBuffer> {
  const rgba = new Uint8ClampedArray(index.length * 4)
  for (let p = 0; p < index.length; p++) {
    const ci = index[p]
    const o = p * 4
    if (ci === NO_MATERIAL || ci >= colors.length) {
      rgba[o] = 0
      rgba[o + 1] = 0
      rgba[o + 2] = 0
      rgba[o + 3] = 0
      continue
    }
    const c = colors[ci]
    rgba[o] = c.r
    rgba[o + 1] = c.g
    rgba[o + 2] = c.b
    rgba[o + 3] = 255
  }
  return rgba
}
