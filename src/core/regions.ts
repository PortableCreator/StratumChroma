import { labToRgb, rgbToLab } from './color'
import { cv, rgbMat } from './cv'
import type { RawImage } from './types'

/**
 * Edge-aware flattening, before the palette is chosen (#11).
 *
 * k-means picks colors by how common they are and nothing knows where the
 * image's edges are, so a crease between two close shades could vanish (both
 * sides nearest the same color) while a smooth fade got split in its middle,
 * where the image has no edge at all.
 *
 * Here the image is grown into regions first: a pixel joins a neighbouring
 * region while it is within `de` (≈ ΔE) of that region's running mean and it
 * is not on an edge. Edges come from OpenCV's Canny (#12), run on L, a and b
 * so a color-only edge counts, with thresholds that follow `de`; its
 * hysteresis joins an edge through its faint stretches, which the earlier
 * three-pixel contrast test could not, so close colors with a soft edge
 * between them no longer leak into each other. Edge pixels grow only among
 * themselves into thin lines, which the thin-band rule below folds into the
 * nearer side. A fade stays one region; a hard edge starts a new one. Comparing
 * against the mean rather than the neighbour stops a slow gradient chaining
 * across the whole image. Regions under MIN_AREA pixels (the blends along an edge) fold into
 * their closest-colored neighbour. Every region is then painted its mean, so
 * the reduction sees each side of an edge as one flat population.
 *
 * Alpha is untouched; pixels under the cutoff take part in nothing.
 */

const ALPHA_CUTOFF = 128
/** Regions smaller than this many source pixels are edge blends, not areas. */
const MIN_AREA = 8
/** Contrast across an edge, as a share of `de`, that Canny starts at (its high threshold). */
const EDGE_SHARE = 0.6
/** A shared boundary with less than this share on edges is no real edge: the regions merge. */
const WEAK_EDGE_SHARE = 0.2

/**
 * Canny edge mask, 1 per edge pixel. A 3x3 blur first, so JPG noise does not
 * draw edges; then Canny on each 8-bit Lab channel, OR'd. Sobel answers a step
 * of height H with about 3H after that blur, and one L* is 2.55 units of the
 * 8-bit L channel (a and b are 1:1), hence the thresholds.
 */
function edgeMask(src: RawImage, de: number): Uint8Array {
  const c = cv()
  const rgb = rgbMat(src)
  const blur = new c.Mat()
  const lab = new c.Mat()
  const chans = new c.MatVector()
  const e = new c.Mat()
  const all = c.Mat.zeros(src.height, src.width, c.CV_8UC1)
  try {
    c.GaussianBlur(rgb, blur, new c.Size(3, 3), 0)
    c.cvtColor(blur, lab, c.COLOR_RGB2Lab)
    c.split(lab, chans)
    for (let i = 0; i < 3; i++) {
      const high = 3 * de * EDGE_SHARE * (i === 0 ? 2.55 : 1)
      const ch = chans.get(i)
      c.Canny(ch, e, high / 2, high)
      c.bitwise_or(all, e, all)
      ch.delete()
    }
    return Uint8Array.from(all.data, (v) => (v ? 1 : 0))
  } finally {
    rgb.delete()
    blur.delete()
    lab.delete()
    chans.delete()
    e.delete()
    all.delete()
  }
}
/** A region with less than this share of its cells inside (not on its boundary) is a band. */
const THIN_INSIDE = 0.35
/** How close (≈ ΔE) an edge strip's color must lie to the mix of two neighbours to be a blend. */
const BLEND_DE = 10

/** Squared Lab distance from `p` to the segment between `a` and `b`. */
function blendDist2(p: number[], a: number[], b: number[]): number {
  const u = [b[0] - a[0], b[1] - a[1], b[2] - a[2]]
  const len2 = u[0] * u[0] + u[1] * u[1] + u[2] * u[2]
  const t = len2 > 0 ? Math.max(0, Math.min(1, ((p[0] - a[0]) * u[0] + (p[1] - a[1]) * u[1] + (p[2] - a[2]) * u[2]) / len2)) : 0
  return (p[0] - a[0] - t * u[0]) ** 2 + (p[1] - a[1] - t * u[1]) ** 2 + (p[2] - a[2] - t * u[2]) ** 2
}

export interface Flattened {
  /** every region one color: what the palette is chosen from */
  flat: RawImage
  /**
   * the same, except each cell on a region boundary is a mix of its region's
   * color and its neighbour's, as far along as its own color lies: what pixels
   * are matched against the palette. That is the source's anti-aliasing; painted flat too, every edge became a staircase of whole
   * source pixels that no smoothing could move, since each cell then sat
   * exactly on a palette color. The palette still comes from `flat`, so the
   * edge blends do not pull it.
   */
  soft: RawImage
}

const cache = new WeakMap<RawImage, Map<number, Flattened>>()

/** flattenRegions, once per image and threshold: a drag or another slider never redoes it. */
export function flattenRegionsCached(src: RawImage, de: number): Flattened {
  let byDe = cache.get(src)
  if (!byDe) cache.set(src, (byDe = new Map()))
  let out = byDe.get(de)
  if (!out) byDe.set(de, (out = flattenRegions(src, de)))
  return out
}

export function flattenRegions(src: RawImage, de: number): Flattened {
  const { width: w, height: h, data: px } = src
  const n = w * h
  // ponytail: one Float32 Lab triple per pixel (~80 MB at 2560²); tile it if huge sources matter.
  const lab = new Float32Array(n * 3)
  for (let p = 0; p < n; p++) rgbToLab(px[p * 4], px[p * 4 + 1], px[p * 4 + 2], lab, p * 3)

  const label = new Int32Array(n).fill(-1)
  const sums: number[] = [] // L, a, b per region
  const area: number[] = []
  const queue = new Int32Array(n)
  const de2 = de * de
  const edge = edgeMask(src, de)

  for (let seed = 0; seed < n; seed++) {
    if (label[seed] !== -1) continue
    if (px[seed * 4 + 3] < ALPHA_CUTOFF) {
      label[seed] = -2
      continue
    }
    const r = area.length
    let sL = lab[seed * 3]
    let sA = lab[seed * 3 + 1]
    let sB = lab[seed * 3 + 2]
    let count = 1
    const onEdge = edge[seed]
    label[seed] = r
    let head = 0
    let tail = 0
    queue[tail++] = seed
    // Breadth first, so the mean settles on the seed's surroundings before
    // the region reaches its far edges.
    while (head < tail) {
      const p = queue[head++]
      const x = p % w
      for (const q of [x > 0 ? p - 1 : -1, x < w - 1 ? p + 1 : -1, p - w, p + w]) {
        if (q < 0 || q >= n || label[q] !== -1 || px[q * 4 + 3] < ALPHA_CUTOFF) continue
        const dL = lab[q * 3] - sL / count
        const dA = lab[q * 3 + 1] - sA / count
        const dB = lab[q * 3 + 2] - sB / count
        if (dL * dL + dA * dA + dB * dB >= de2 || edge[q] !== onEdge) continue
        label[q] = r
        sL += lab[q * 3]
        sA += lab[q * 3 + 1]
        sB += lab[q * 3 + 2]
        count++
        queue[tail++] = q
      }
    }
    sums.push(sL, sA, sB)
    area.push(count)
  }

  // Fold the small regions into the neighbour whose mean is closest, smallest
  // first; `into` chains so a blend next to a blend ends in a real area.
  const regions = area.length
  const into = new Int32Array(regions)
  for (let r = 0; r < regions; r++) into[r] = r
  const find = (r: number): number => {
    while (into[r] !== r) r = into[r] = into[into[r]]
    return r
  }
  const mean = (r: number, c: number) => sums[r * 3 + c] / area[r]
  const best = new Int32Array(regions).fill(-1)
  const bestD = new Float64Array(regions).fill(Infinity)
  for (let p = 0; p < n; p++) {
    const r = label[p]
    if (r < 0 || area[r] >= MIN_AREA) continue
    const x = p % w
    for (const q of [x > 0 ? p - 1 : -1, x < w - 1 ? p + 1 : -1, p - w, p + w]) {
      if (q < 0 || q >= n) continue
      const s = label[q]
      if (s < 0 || s === r) continue
      const d = (mean(s, 0) - mean(r, 0)) ** 2 + (mean(s, 1) - mean(r, 1)) ** 2 + (mean(s, 2) - mean(r, 2)) ** 2
      if (d < bestD[r]) {
        bestD[r] = d
        best[r] = s
      }
    }
  }
  const small = [...Array(regions).keys()].filter((r) => area[r] < MIN_AREA && best[r] >= 0).sort((x, y) => area[x] - area[y])
  for (const r of small) {
    const to = find(best[r])
    if (to === r) continue
    into[r] = to
    sums[to * 3] += sums[r * 3]
    sums[to * 3 + 1] += sums[r * 3 + 1]
    sums[to * 3 + 2] += sums[r * 3 + 2]
    area[to] += area[r]
  }

  // Merge neighbours with no edge between them. Growth compares against the
  // region's mean, so a fade longer than `de` (a background vignette) is cut
  // into bands wherever it drifted, with no edge there at all: flat, they
  // showed as ghost patches, and the cells kept along each cut as left-behind
  // lines. Two regions whose shared boundary lies on Canny edges for under
  // WEAK_EDGE_SHARE of its length are one area. Taken over the whole boundary,
  // so a crease that fades out at one end still keeps its two sides apart.
  const pairSum = new Map<number, number>()
  const pairCount = new Map<number, number>()
  for (let p = 0; p < n; p++) {
    if (label[p] < 0) continue
    const r = find(label[p])
    const x = p % w
    for (const q of [x < w - 1 ? p + 1 : -1, p + w < n ? p + w : -1]) {
      if (q < 0 || label[q] < 0) continue
      const s = find(label[q])
      if (s === r) continue
      const key = r < s ? r * regions + s : s * regions + r
      pairSum.set(key, (pairSum.get(key) ?? 0) + (edge[p] | edge[q]))
      pairCount.set(key, (pairCount.get(key) ?? 0) + 1)
    }
  }
  const weak = [...pairSum.entries()]
    .map(([key, sum]) => ({ key, onEdges: sum / pairCount.get(key)! }))
    .filter((e) => e.onEdges < WEAK_EDGE_SHARE)
    .sort((x, y) => x.onEdges - y.onEdges)
  for (const { key } of weak) {
    const r = find(Math.floor(key / regions))
    const s = find(key % regions)
    if (r === s) continue
    // Only neighbours within 4 × de: merges chain, and a long faint ramp has
    // no Canny edge in it, so at a low `de` its narrow bands bridged an orange
    // arc into the navy beside it and all were painted their brown mean.
    let gap = 0
    for (let c = 0; c < 3; c++) gap += (mean(r, c) - mean(s, c)) ** 2
    if (gap >= 16 * de2) continue
    const [big, other] = area[r] >= area[s] ? [r, s] : [s, r]
    into[other] = big
    sums[big * 3] += sums[other * 3]
    sums[big * 3 + 1] += sums[other * 3 + 1]
    sums[big * 3 + 2] += sums[other * 3 + 2]
    area[big] += area[other]
  }

  // A thin region (under THIN_INSIDE of it interior) is a band along an
  // edge: the last column of a fade that the edge test cut off, or the blend
  // round a line (an orange arc's rim against its dark outline, which printed
  // as a tan ring). If its color is a mix of two regions it touches (or lies
  // within `de` of one), it is that edge's blend and joins the nearer side. A
  // real thin line is not a mix of what surrounds it — a white outline on
  // green — so it stays.
  const insideCount = new Int32Array(regions)
  const touches = new Map<number, Set<number>>()
  for (let p = 0; p < n; p++) {
    if (label[p] < 0) continue
    const r = find(label[p])
    const x = p % w
    let interior = true
    for (const q of [x > 0 ? p - 1 : -1, x < w - 1 ? p + 1 : -1, p - w, p + w]) {
      const s = q < 0 || q >= n || label[q] < 0 ? -1 : find(label[q])
      if (s === r) continue
      interior = false
      if (s < 0) continue
      let set = touches.get(r)
      if (!set) touches.set(r, (set = new Set()))
      set.add(s)
    }
    if (interior) insideCount[r]++
  }
  const thin = (r: number) => insideCount[r] < area[r] * THIN_INSIDE
  const m = (r: number) => [mean(r, 0), mean(r, 1), mean(r, 2)]
  const d2 = (u: number[], v: number[]) => (u[0] - v[0]) ** 2 + (u[1] - v[1]) ** 2 + (u[2] - v[2]) ** 2
  for (const [r, set] of touches) {
    if (!thin(r) || find(r) !== r) continue
    const own = m(r)
    const near = [...set].map(find).filter((s) => s !== r && !thin(s))
    if (near.length === 0) continue
    let mixed = near.some((s) => d2(own, m(s)) < de2)
    for (let i = 0; i < near.length && !mixed; i++)
      for (let j = i + 1; j < near.length && !mixed; j++) mixed = blendDist2(own, m(near[i]), m(near[j])) < BLEND_DE * BLEND_DE
    if (!mixed) continue
    const to = near.reduce((a, b) => (d2(own, m(b)) < d2(own, m(a)) ? b : a))
    into[r] = to
    sums[to * 3] += sums[r * 3]
    sums[to * 3 + 1] += sums[r * 3 + 1]
    sums[to * 3 + 2] += sums[r * 3 + 2]
    area[to] += area[r]
  }

  // Paint each region the mean of its interior (cells whose four neighbours
  // are in it too; the image border is no boundary): a thin white outline's
  // rim is half green, and the full mean would print it cream. A region with
  // no interior keeps its full mean.
  const inner = new Float64Array(regions * 4)
  const isInner = new Uint8Array(n)
  for (let p = 0; p < n; p++) {
    if (label[p] < 0) continue
    const r = find(label[p])
    const x = p % w
    let interior = true
    for (const q of [x > 0 ? p - 1 : -1, x < w - 1 ? p + 1 : -1, p - w, p + w])
      if (q >= 0 && q < n && (label[q] < 0 || find(label[q]) !== r)) interior = false
    if (!interior) continue
    isInner[p] = 1
    inner[r * 4] += lab[p * 3]
    inner[r * 4 + 1] += lab[p * 3 + 1]
    inner[r * 4 + 2] += lab[p * 3 + 2]
    inner[r * 4 + 3]++
  }
  // Each region's painted color, in Lab.
  const color = (r: number): number[] => {
    const k = inner[r * 4 + 3]
    return k > 0 ? [inner[r * 4] / k, inner[r * 4 + 1] / k, inner[r * 4 + 2] / k] : m(r)
  }
  const colorOf = new Map<number, number[]>()
  const labOf = (r: number) => {
    let c = colorOf.get(r)
    if (!c) colorOf.set(r, (c = color(r)))
    return c
  }
  const flat = new Uint8ClampedArray(px)
  const soft = new Uint8ClampedArray(px)
  const rgb = new Map<number, ReturnType<typeof labToRgb>>()
  for (let p = 0; p < n; p++) {
    if (label[p] < 0) continue
    const r = find(label[p])
    let c = rgb.get(r)
    if (!c) {
      const l = labOf(r)
      rgb.set(r, (c = labToRgb(l[0], l[1], l[2])))
    }
    flat[p * 4] = c.r
    flat[p * 4 + 1] = c.g
    flat[p * 4 + 2] = c.b
    let o = c
    if (!isInner[p]) {
      // A boundary cell keeps where it sits between its region and the
      // neighbour it best blends with (the anti-aliasing), but only as a mix
      // of those two: its raw color could be a lighter rim, say, that matched
      // a third palette color and left a line round the edge.
      const own = labOf(r)
      const at = [lab[p * 3], lab[p * 3 + 1], lab[p * 3 + 2]]
      const x = p % w
      let bestS = -1
      let bestD = Infinity
      for (const q of [x > 0 ? p - 1 : -1, x < w - 1 ? p + 1 : -1, p - w, p + w]) {
        if (q < 0 || q >= n || label[q] < 0) continue
        const s2 = find(label[q])
        if (s2 === r) continue
        const d = blendDist2(at, own, labOf(s2))
        if (d < bestD) {
          bestD = d
          bestS = s2
        }
      }
      if (bestS >= 0) {
        const other = labOf(bestS)
        const u = [other[0] - own[0], other[1] - own[1], other[2] - own[2]]
        const len2 = u[0] * u[0] + u[1] * u[1] + u[2] * u[2]
        const t = len2 > 0 ? Math.max(0, Math.min(1, ((at[0] - own[0]) * u[0] + (at[1] - own[1]) * u[1] + (at[2] - own[2]) * u[2]) / len2)) : 0
        o = labToRgb(own[0] + t * u[0], own[1] + t * u[1], own[2] + t * u[2])
      }
    }
    soft[p * 4] = o.r
    soft[p * 4 + 1] = o.g
    soft[p * 4 + 2] = o.b
  }
  return { flat: { width: w, height: h, data: flat }, soft: { width: w, height: h, data: soft } }
}
