import { ShapeUtils, Vector2 } from 'three'
import { NO_MATERIAL, type LayerPlan } from './types'
import { rankMap } from './depth'

/**
 * Voxel-grid mesher: one solid body per color.
 *
 * Geometry is emitted on an integer lattice (ix, iy, izLevel) rather than in
 * millimetres. Everything downstream — the three.js preview, the 3MF writer,
 * the STL writer — converts from the same lattice, so vertices that should be
 * identical are bit-identical, and the exporter can weld them with an integer
 * key instead of a float hash.
 *
 * Each region is traced as one polygon, so a flat face is a few large
 * triangles, not one per pixel. Every body is closed and two-manifold: each
 * edge is used once each way (`npm run verify` checks it).
 */

export const DIR_PX = 0
export const DIR_NX = 1
export const DIR_PY = 2
export const DIR_NY = 3
export const DIR_PZ = 4
export const DIR_NZ = 5
// The diagonal walls a smoothed outline adds.
export const DIR_PXPY = 6
export const DIR_PXNY = 7
export const DIR_NXPY = 8
export const DIR_NXNY = 9

const S = Math.SQRT1_2
export const DIR_VECTORS: ReadonlyArray<readonly [number, number, number]> = [
  [1, 0, 0],
  [-1, 0, 0],
  [0, 1, 0],
  [0, -1, 0],
  [0, 0, 1],
  [0, 0, -1],
  [S, S, 0],
  [S, -S, 0],
  [-S, S, 0],
  [-S, -S, 0],
]

/** Maps lattice coordinates to millimetres. */
export interface LatticeFrame {
  gridW: number
  gridH: number
  /** cell width, and height: a hair off square, so the grid spans exactly W x H (#72) */
  cellMm: number
  cellYMm: number
  /** model-space Z in mm for each z level index */
  zLevels: Float64Array
  /** model X of lattice ix = 0 */
  originX: number
  /** model Y of lattice iy = 0 */
  originY: number
}

export interface LatticeBody {
  colorIndex: number
  /** the lower layer of a two-layer slab (Blank back, or B on the back face) */
  back?: boolean
  /** 9 ints per triangle: v0(ix,iy,iz) v1(...) v2(...) */
  tris: Int32Array
  /** one face direction per triangle */
  dirs: Uint8Array
  triangleCount: number
}

class TriSink {
  tris: Int32Array
  dirs: Uint8Array
  count = 0

  constructor(capacity = 1024) {
    this.tris = new Int32Array(capacity * 9)
    this.dirs = new Uint8Array(capacity)
  }

  private grow(): void {
    const next = this.dirs.length * 2
    const t = new Int32Array(next * 9)
    t.set(this.tris)
    this.tris = t
    const d = new Uint8Array(next)
    d.set(this.dirs)
    this.dirs = d
  }

  push(
    dir: number,
    ax: number, ay: number, az: number,
    bx: number, by: number, bz: number,
    cx: number, cy: number, cz: number,
  ): void {
    if (this.count === this.dirs.length) this.grow()
    const o = this.count * 9
    const t = this.tris
    t[o] = ax; t[o + 1] = ay; t[o + 2] = az
    t[o + 3] = bx; t[o + 4] = by; t[o + 5] = bz
    t[o + 6] = cx; t[o + 7] = cy; t[o + 8] = cz
    this.dirs[this.count] = dir
    this.count++
  }

  /** Quad v0-v1-v2-v3, wound so the triangles face `dir`. */
  quad(
    dir: number,
    x0: number, y0: number, z0: number,
    x1: number, y1: number, z1: number,
    x2: number, y2: number, z2: number,
    x3: number, y3: number, z3: number,
  ): void {
    this.push(dir, x0, y0, z0, x1, y1, z1, x2, y2, z2)
    this.push(dir, x0, y0, z0, x2, y2, z2, x3, y3, z3)
  }

  finish(colorIndex: number, back = false): LatticeBody {
    return {
      colorIndex,
      ...(back && { back }),
      tris: this.tris.subarray(0, this.count * 9),
      dirs: this.dirs.subarray(0, this.count),
      triangleCount: this.count,
    }
  }
}

/**
 * Extrude a label map between two z levels: one closed body per label, each
 * label's sink from `sinkFor`. NO_MATERIAL is empty space.
 *
 * Outlines are smoothed rather than stair-stepped. Each region is traced as a
 * polygon on the lattice (in half-pixel units, so everything stays integer),
 * and every corner of the pixel staircase is cut through the midpoints of its
 * two edges. Runs of one-pixel steps then line up into a single 45 degree
 * edge, and collinear points are merged, so a diagonal or a curve prints as a
 * slope the nozzle can follow instead of a staircase it has to trace.
 *
 * A corner is cut only where exactly two regions meet (counting empty space
 * as one) and not in a checkerboard. Both regions then cut it the same way,
 * one gaining exactly the triangle the other loses, so neighbouring colors
 * stay watertight. Where three or more meet, the corner is kept.
 *
 * Caps are triangulated with earcut (three's ShapeUtils, already a
 * dependency); walls come straight from the polygon edges.
 */
export function traceLabels(
  labels: Uint8Array,
  w: number,
  h: number,
  onRegion: (label: number, polys: number[][]) => void,
): void {
  const at = (x: number, y: number) => (x < 0 || y < 0 || x >= w || y >= h ? NO_MATERIAL : labels[y * w + x])

  /** May the pixel-corner vertex (vx, vy) be cut? Exactly two regions, no checkerboard. */
  const canCut = (vx: number, vy: number): boolean => {
    const a = at(vx - 1, vy - 1)
    const b = at(vx, vy - 1)
    const c = at(vx - 1, vy)
    const d = at(vx, vy)
    let other = -1
    for (const v of [b, c, d]) {
      if (v === a) continue
      if (other === -1) other = v
      else if (v !== other) return false
    }
    if (other === -1) return false
    return !(a === d && b === c)
  }

  /**
   * A label on exactly one diagonal of the pixel corner (vx, vy): its two
   * pixels meet only at that point. Kept, the body touched itself along an
   * edge there (not two-manifold, #82), so every pixel round it is cut,
   * leaving a speck of nothing half a cell across.
   */
  const pinchAt = (vx: number, vy: number): boolean => {
    const a = at(vx - 1, vy - 1)
    const b = at(vx, vy - 1)
    const c = at(vx - 1, vy)
    const d = at(vx, vy)
    return (a === d && a !== b && a !== c) || (b === c && b !== a && b !== d)
  }

  const comp = new Int32Array(w * h).fill(-1)
  const stack: number[] = []
  const pixels: number[] = []
  const vw = w + 1
  // outgoing boundary edges per corner vertex, for the component being traced
  const out = new Map<number, number[]>()

  for (let seed = 0; seed < w * h; seed++) {
    const label = labels[seed]
    if (label === NO_MATERIAL || comp[seed] >= 0) continue

    // Flood the 4-connected component.
    pixels.length = 0
    stack.push(seed)
    comp[seed] = seed
    while (stack.length) {
      const q = stack.pop()!
      pixels.push(q)
      const qx = q % w
      const qy = (q / w) | 0
      if (qx > 0 && comp[q - 1] < 0 && labels[q - 1] === label) (comp[q - 1] = seed), stack.push(q - 1)
      if (qx < w - 1 && comp[q + 1] < 0 && labels[q + 1] === label) (comp[q + 1] = seed), stack.push(q + 1)
      if (qy > 0 && comp[q - w] < 0 && labels[q - w] === label) (comp[q - w] = seed), stack.push(q - w)
      if (qy < h - 1 && comp[q + w] < 0 && labels[q + w] === label) (comp[q + w] = seed), stack.push(q + w)
    }

    // Boundary edges, clockwise around each pixel as seen (row 0 at the top):
    // the region is on the right of every edge, in screen and model alike.
    out.clear()
    const edge = (ax: number, ay: number, bx: number, by: number) => {
      const k = ay * vw + ax
      const list = out.get(k)
      const to = by * vw + bx
      if (list) list.push(to)
      else out.set(k, [to])
    }
    for (const q of pixels) {
      const x = q % w
      const y = (q / w) | 0
      if (at(x, y - 1) !== label) edge(x, y, x + 1, y)
      if (at(x + 1, y) !== label) edge(x + 1, y, x + 1, y + 1)
      if (at(x, y + 1) !== label) edge(x + 1, y + 1, x, y + 1)
      if (at(x - 1, y) !== label) edge(x, y + 1, x, y)
    }

    // Link the edges into loops of corner vertices. Where a vertex has two
    // ways out (two pixels of this region meeting only at a corner), take the
    // tightest turn, which keeps them apart; `pinchAt` then cuts the corner.
    const loops: number[][] = []
    for (const [startKey, firstList] of out) {
      while (firstList.length) {
        const loop: number[] = [startKey]
        let from = startKey
        let to = firstList.pop()!
        while (to !== startKey) {
          loop.push(to)
          const list = out.get(to)!
          let pick = 0
          if (list.length > 1) {
            const dx = (to % vw) - (from % vw)
            const dy = ((to / vw) | 0) - ((from / vw) | 0)
            let best = -Infinity
            list.forEach((n, i) => {
              const nx = (n % vw) - (to % vw)
              const ny = ((n / vw) | 0) - ((to / vw) | 0)
              // screen coordinates: a right turn has cross > 0
              const score = dx * ny - dy * nx
              if (score > best) (best = score), (pick = i)
            })
          }
          from = to
          to = list.splice(pick, 1)[0]
        }
        loops.push(loop)
      }
    }

    // Smooth each loop: edge midpoints, plus the corner itself where it may
    // not be cut. Coordinates in half-pixel units.
    const polys: number[][] = []
    for (const loop of loops) {
      const pts: number[] = []
      const n = loop.length
      for (let i = 0; i < n; i++) {
        const v = loop[i]
        const nx = loop[(i + 1) % n]
        const vx = v % vw
        const vy = (v / vw) | 0
        if (!canCut(vx, vy) && !pinchAt(vx, vy)) pts.push(2 * vx, 2 * vy)
        pts.push(vx + (nx % vw), vy + ((nx / vw) | 0))
      }
      const simple = dropCollinear(pts)
      if (simple.length >= 6) polys.push(simple)
    }
    if (polys.length > 0) onRegion(label, polys)
  }
}

/** Each traced region as a prism from izBottom to izTop: caps and walls. */
export function extrudeLabels(
  labels: Uint8Array,
  w: number,
  h: number,
  izBottom: number,
  izTop: number,
  sinkFor: (label: number) => TriSink,
): void {
  traceLabels(labels, w, h, (label, polys) => {
    // The outer loop encloses the others, so it has the largest area; the
    // rest are holes.
    let outer = 0
    let outerArea = -Infinity
    polys.forEach((poly, i) => {
      const a = Math.abs(modelArea(poly))
      if (a > outerArea) (outerArea = a), (outer = i)
    })
    const sink = sinkFor(label)
    const toVec = (poly: number[]) => {
      const v: Vector2[] = []
      for (let i = 0; i < poly.length; i += 2) v.push(new Vector2(poly[i], -poly[i + 1]))
      return v
    }
    const contour = toVec(polys[outer])
    const holes = polys.filter((_, i) => i !== outer).map(toVec)
    const all = [contour, ...holes].flat()
    // Earcut can lay a triangle edge straight through another loop's vertex
    // (cut corners line up on 45° lines), leaving a T-junction the walls do
    // not share: an open edge (#88). Such a triangle is split at that vertex.
    const verts = new Set(all.map((v) => v.x * VKEY - v.y))
    const between = (a: Vector2, b: Vector2): Vector2 | null => {
      const dx = b.x - a.x
      const dy = b.y - a.y
      const g = gcd(Math.abs(dx), Math.abs(dy))
      for (let i = 1; i < g; i++) {
        const x = a.x + (dx / g) * i
        const y = a.y + (dy / g) * i
        if (verts.has(x * VKEY - y)) return new Vector2(x, y)
      }
      return null
    }
    const emit = (a: Vector2, b: Vector2, c: Vector2): void => {
      // Split on the first vertex inside an edge; both halves keep the winding.
      for (const [p, q, r] of [[a, b, c], [b, c, a], [c, a, b]]) {
        const v = between(p, q)
        if (v) return emit(p, v, r), emit(v, q, r)
      }
      sink.push(DIR_PZ, a.x, -a.y, izTop, b.x, -b.y, izTop, c.x, -c.y, izTop)
      sink.push(DIR_NZ, a.x, -a.y, izBottom, c.x, -c.y, izBottom, b.x, -b.y, izBottom)
    }
    for (const [i0, i1, i2] of ShapeUtils.triangulateShape(contour, holes)) {
      let a = all[i0]
      let b = all[i1]
      const c = all[i2]
      // Top faces counter-clockwise from above (+Z), bottom faces the reverse.
      if ((b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x) < 0) [a, b] = [b, a]
      emit(a, b, c)
    }

    // Walls along every polygon edge, facing out of the region: the region is
    // on the right of each edge, so outward is to its left.
    for (const poly of polys) {
      for (let i = 0; i < poly.length; i += 2) {
        const ax = poly[i]
        const ay = poly[i + 1]
        const bx = poly[(i + 2) % poly.length]
        const by = poly[(i + 3) % poly.length]
        const dX = bx - ax
        const dY = -(by - ay)
        sink.quad(
          wallDir(-dY, dX),
          ax, ay, izBottom,
          ax, ay, izTop,
          bx, by, izTop,
          bx, by, izBottom,
        )
      }
    }
  })
}

/** Packs a cap vertex (x, and y <= 0, both under 2^14 in half-pixel units) into one number. */
const VKEY = 1 << 15

function gcd(a: number, b: number): number {
  while (b) [a, b] = [b, a % b]
  return a
}

/** Twice the signed area in model space (y up): positive is counter-clockwise. */
function modelArea(poly: number[]): number {
  let a = 0
  for (let i = 0; i < poly.length; i += 2) {
    const j = (i + 2) % poly.length
    a += poly[i] * -poly[j + 1] - poly[j] * -poly[i + 1]
  }
  return a
}

/** Drop points that sit on the straight line between their neighbours. */
function dropCollinear(pts: number[]): number[] {
  const out: number[] = []
  const collinear = (ax: number, ay: number, bx: number, by: number, cx: number, cy: number) =>
    (bx - ax) * (cy - ay) - (by - ay) * (cx - ax) === 0
  for (let i = 0; i < pts.length; i += 2) {
    const x = pts[i]
    const y = pts[i + 1]
    while (out.length >= 4 && collinear(out[out.length - 4], out[out.length - 3], out[out.length - 2], out[out.length - 1], x, y)) {
      out.length -= 2
    }
    out.push(x, y)
  }
  // and across the seam, where the loop closes
  let changed = true
  while (changed && out.length >= 6) {
    changed = false
    const n = out.length
    if (collinear(out[n - 4], out[n - 3], out[n - 2], out[n - 1], out[0], out[1])) {
      out.length -= 2
      changed = true
    } else if (collinear(out[n - 2], out[n - 1], out[0], out[1], out[2], out[3])) {
      out.splice(0, 2)
      changed = true
    }
  }
  return out
}

/** Direction index for an outward wall normal (nx, ny) in model space. */
function wallDir(nx: number, ny: number): number {
  const sx = Math.sign(nx)
  const sy = Math.sign(ny)
  if (sy === 0) return sx > 0 ? DIR_PX : DIR_NX
  if (sx === 0) return sy > 0 ? DIR_PY : DIR_NY
  return sx > 0 ? (sy > 0 ? DIR_PXPY : DIR_PXNY) : sy > 0 ? DIR_NXPY : DIR_NXNY
}

export interface MeshOutput {
  bodies: LatticeBody[]
  frame: LatticeFrame
  triangleCount: number
}

function frameFor(
  gridW: number,
  gridH: number,
  widthMm: number,
  heightMm: number,
  zLevels: number[],
): LatticeFrame {
  return {
    gridW,
    gridH,
    cellMm: widthMm / gridW,
    cellYMm: heightMm / gridH,
    zLevels: Float64Array.from(zLevels),
    originX: -widthMm / 2,
    originY: heightMm / 2,
  }
}

/** A solid single-color layer behind a single image, so the reverse of the
 *  print reads as one blank color instead of a mirror of the artwork. */
export interface Backing {
  colorIndex: number
  thicknessMm: number
}

/**
 * Flat slab: one prism per color.
 *
 * With a secondary image on the back the slab is split in two — A on the
 * front half, B on the back. With a single image the back is either the
 * artwork extruded through the whole thickness, or, with a `backing`, a blank
 * layer in one color that the artwork sits on top of.
 */
export function buildFlatBodies(
  indexA: Uint8Array,
  indexB: Uint8Array | null,
  gridW: number,
  gridH: number,
  paletteSize: number,
  widthMm: number,
  heightMm: number,
  slabMm: number,
  backing: Backing | null,
): MeshOutput {
  // A back-face image owns the reverse, so a backing layer never applies.
  const back = indexB ? null : backing

  const zLevels = indexB
    ? [0, slabMm / 2, slabMm]
    : back
      ? [0, back.thicknessMm, slabMm]
      : [0, slabMm]

  // Half-pixel lattice: smoothed outlines run through pixel-edge midpoints.
  const frame = frameFor(gridW * 2, gridH * 2, widthMm, heightMm, zLevels)
  const n = gridW * gridH
  let triangleCount = 0

  // One sink per color and layer: a color on both layers is two bodies that
  // touch, as neighbouring colors do. In one body their touching faces
  // coincided inside it, which is not two-manifold (#82).
  const sinks = new Map<number, TriSink>()
  const backSinks = new Map<number, TriSink>()
  const sinkIn = (map: Map<number, TriSink>) => (c: number): TriSink => {
    let sink = map.get(c)
    if (!sink) {
      sink = new TriSink()
      map.set(c, sink)
    }
    return sink
  }
  const sinkFor = sinkIn(sinks)
  const backSinkFor = sinkIn(backSinks)

  const aBottom = indexB || back ? 1 : 0
  const aTop = zLevels.length - 1

  extrudeLabels(indexA, gridW, gridH, aBottom, aTop, sinkFor)
  if (indexB) extrudeLabels(indexB, gridW, gridH, 0, 1, backSinkFor)

  if (back) {
    // Every pixel that carries material, as one blank slab. Alpha holes stay
    // holes so the backing never fills in cut-outs.
    const blank = new Uint8Array(n)
    for (let p = 0; p < n; p++) blank[p] = indexA[p] === NO_MATERIAL ? NO_MATERIAL : back.colorIndex
    extrudeLabels(blank, gridW, gridH, 0, 1, backSinkFor)
  }

  const bodies: LatticeBody[] = []
  for (const [map, back] of [[sinks, false], [backSinks, true]] as const) {
    for (let c = 0; c < paletteSize; c++) {
      const sink = map.get(c)
      if (!sink || sink.count === 0) continue
      bodies.push(sink.finish(c, back))
      triangleCount += sink.count
    }
  }

  return { bodies, frame, triangleCount }
}

/**
 * Depth mode: each color is a height band covering every pixel at or above
 * its rank, so each band rests on the one below. Front face only.
 */
export function buildDepthBodies(
  indexA: Uint8Array,
  gridW: number,
  gridH: number,
  plan: LayerPlan,
  widthMm: number,
  heightMm: number,
): MeshOutput {
  const zLevels: number[] = [0]
  let acc = 0
  for (const band of plan.bands) {
    acc += band.layers
    zLevels.push(acc * plan.layerHeight)
  }

  const frame = frameFor(gridW * 2, gridH * 2, widthMm, heightMm, zLevels)
  const n = gridW * gridH
  const ranks = rankMap(plan)

  // rank per pixel, -1 where there is no material
  const rank = new Int16Array(n)
  for (let p = 0; p < n; p++) {
    const ci = indexA[p]
    rank[p] = ci === NO_MATERIAL ? -1 : ranks.get(ci) ?? -1
  }

  const band = new Uint8Array(n)
  const bodies: LatticeBody[] = []
  let triangleCount = 0

  for (let i = 0; i < plan.bands.length; i++) {
    const sink = new TriSink()
    let any = false
    for (let p = 0; p < n; p++) {
      band[p] = rank[p] >= i ? 0 : NO_MATERIAL
      if (rank[p] >= i) any = true
    }
    if (any) {
      extrudeLabels(band, gridW, gridH, i, i + 1, () => sink)
      bodies.push(sink.finish(plan.bands[i].colorIndex))
      triangleCount += sink.count
    }
  }

  return { bodies, frame, triangleCount }
}

export const latticeX = (frame: LatticeFrame, ix: number): number =>
  frame.originX + ix * frame.cellMm

export const latticeY = (frame: LatticeFrame, iy: number): number =>
  frame.originY - iy * frame.cellYMm

export const latticeZ = (frame: LatticeFrame, iz: number): number => frame.zLevels[iz]

/** Expand a lattice body into the flat float arrays three.js wants. */
export function toRenderArrays(
  body: LatticeBody,
  frame: LatticeFrame,
): { positions: Float32Array; normals: Float32Array } {
  const verts = body.triangleCount * 3
  const positions = new Float32Array(verts * 3)
  const normals = new Float32Array(verts * 3)

  for (let t = 0; t < body.triangleCount; t++) {
    const [nx, ny, nz] = DIR_VECTORS[body.dirs[t]]
    for (let v = 0; v < 3; v++) {
      const s = t * 9 + v * 3
      const d = (t * 3 + v) * 3
      positions[d] = latticeX(frame, body.tris[s])
      positions[d + 1] = latticeY(frame, body.tris[s + 1])
      positions[d + 2] = latticeZ(frame, body.tris[s + 2])
      normals[d] = nx
      normals[d + 1] = ny
      normals[d + 2] = nz
    }
  }
  return { positions, normals }
}

export interface WeldedBody {
  colorIndex: number
  /** xyz in mm, 3 per vertex */
  vertices: Float64Array
  /** 3 vertex indices per triangle */
  triangles: Uint32Array
}

/**
 * Weld a lattice body for export. Because vertices live on an integer
 * lattice, a packed integer key is exact — no epsilon, no float hashing.
 */
export function weld(body: LatticeBody, frame: LatticeFrame): WeldedBody {
  const strideY = frame.gridH + 2
  const strideZ = frame.zLevels.length + 1
  const map = new Map<number, number>()
  const vx: number[] = []
  const triangles = new Uint32Array(body.triangleCount * 3)

  for (let t = 0; t < body.triangleCount; t++) {
    for (let v = 0; v < 3; v++) {
      const s = t * 9 + v * 3
      const ix = body.tris[s]
      const iy = body.tris[s + 1]
      const iz = body.tris[s + 2]
      const key = (ix * strideY + iy) * strideZ + iz

      let at = map.get(key)
      if (at === undefined) {
        at = vx.length / 3
        map.set(key, at)
        vx.push(latticeX(frame, ix), latticeY(frame, iy), latticeZ(frame, iz))
      }
      triangles[t * 3 + v] = at
    }
  }

  return {
    colorIndex: body.colorIndex,
    vertices: Float64Array.from(vx),
    triangles,
  }
}
