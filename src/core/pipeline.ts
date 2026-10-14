import { toHex, parseHex } from './color'
import {
  bleedEdgesCached,
  fitGrid,
  fittedSize,
  mergeOver,
  mirrorRgba,
  placeImage,
  resample,
  type Grid,
  type Placed,
} from './compose'
import { shapeGrid, shapeHeightMm, shapeMask } from './shapes'
import { buildLayerPlan, reconcileDepth } from './depth'
import { despeckle } from './despeckle'
import { flattenRegionsCached } from './regions'
import { denoiseCached } from './denoise'
import { blendsOfCleared, clearKeysCached, keyedClusters } from './transparent'
import {
  buildDepthBodies,
  buildFlatBodies,
  type Backing,
  type MeshOutput,
} from './mesh'
import { assignToPalette, quantize, reassignRemoved, renderIndexed, smoothLabels, survivingColors } from './quantize'
import {
  NO_MATERIAL,
  cleanupOf,
  type Cleanup,
  type RGB,
  type BoundsMm,
  type LayerPlan,
  type PaletteEntry,
  type RawImage,
  type Settings,
  type Mirror,
  type Placement,
  type Transform,
} from './types'

/**
 * Intersection-over-union at which an added image on the back face counts as
 * the base's reverse rather than decoration. Anti-aliased edges and a pixel of
 * export slop must not tip a genuine reverse into Free, so this sits a little
 * under 1; tune it against real artwork.
 */
export const REVERSE_IOU = 0.95

/**
 * B has a base color only if it is mostly opaque over its own image: a full
 * design like a card or a tag's reverse. A logo on a transparent canvas has
 * no base — its top color is the mark itself, and filling the back with it
 * would make the mark vanish — so it takes the fallback, or a picked color.
 */
const B_BASE_MIN_OPAQUE = 0.75

export interface QuantizedFace {
  width: number
  height: number
  index: Uint8Array
  /** RGBA of the reduced-color result, for the image viewport */
  preview: Uint8ClampedArray<ArrayBuffer>
}

/**
 * The image view's faces. The mesh grid only decides the mesh; the preview
 * is the same color reduction applied at the artwork's own resolution (up to
 * VIEW_MAX), so detail is not lost to the grid.
 */
export interface ViewFaces {
  width: number
  height: number
  /** reduced-color result per face */
  a: Uint8ClampedArray<ArrayBuffer>
  b: Uint8ClampedArray<ArrayBuffer> | null
  /** placed pixels before reduction, for the Original pane;
   *  sourceB is set for Merge too, where B has no face of its own */
  sourceA: Uint8ClampedArray<ArrayBuffer>
  sourceB: Uint8ClampedArray<ArrayBuffer> | null
  /** 1 on the Shape's edge pixels, for the outline overlay; null without a Shape */
  outline: Uint8Array | null
}

/** The image stage (#26): everything up to the palette, the index maps and
 *  the image view. Cheap enough to run on every slider step; the mesh is
 *  built from it on demand by `buildModel`. */
export interface ImageResult {
  palette: PaletteEntry[]
  faceA: QuantizedFace
  faceB: QuantizedFace | null
  plan: LayerPlan | null
  /** the model's size, known without building it */
  bounds: BoundsMm
  /** raw cluster count, which the mesh's body ids index into */
  clusterCount: number
  /** the raw cluster colors (q.colors), in cluster order */
  clusters: RGB[]
  /** colors made transparent (#38), with the share they had before, so the
   *  palette can show each in its place */
  cleared: { center: string; coverage: number; rank: number }[]
  /** depth was asked for but the back face vetoed it */
  depthBlocked: boolean
  /** the blank single-color back, once resolved against the palette */
  backing: Backing | null
  /** palette index filling the clear parts of a back-face image, if any */
  backFill: number | null
  /** share of the outline that image B left clear, 0..1 */
  backFillShare: number
  /** how backFill was chosen: picked by the user, B's base color, or the fallback */
  backFillFrom: 'picked' | 'b-base' | 'fallback' | null
  /** B's silhouette matches the base's, so it is locked to Auto */
  bReverse: boolean
  /** where B actually went: a detected reverse overrides the settings */
  placement: Placement
  mirror: Mirror
  /** B's centred, letterboxed size in grid pixels — the transform's scale 1 */
  bFit: { w: number; h: number } | null
  /** the image view, at the artwork's own resolution */
  view: ViewFaces
  elapsedMs: number
  warnings: string[]
}

/** The model stage: the mesh, with the palette and size it was built for, so
 *  a model shown out of date keeps its own colors. */
export interface BuiltModel extends MeshOutput {
  palette: PaletteEntry[]
  bounds: BoundsMm
}

/** Both stages, as one run; what verify and the exporters check. */
export type PipelineResult = ImageResult & BuiltModel

export interface PipelineInput {
  a: RawImage
  b: RawImage | null
  settings: Settings
  /** palette index -> hex, from the swatch color picker */
  overrides?: Record<number, string>
  /** an interactive drag is under way: skip the full-resolution view pass;
   *  the next non-draft run restores it */
  draft?: boolean
  /** the clusters to use instead of choosing them: the images' own palette,
   *  before any color was made transparent (#38) */
  palette?: RGB[]
  /** which of those were on screen then; the rest were edge blends the
   *  clean-up folded away, and are folded away again */
  paletteLive?: number[]
}

/** Depth is front-face only, so a back-face secondary disables it. */
export function depthIsBlocked(settings: Settings, hasSecondary: boolean): boolean {
  return hasSecondary && settings.secondary.placement === 'back'
}

export function isIdentity(t: Transform): boolean {
  return t.xMm === 0 && t.yMm === 0 && t.scale === 1 && t.rotationDeg % 360 === 0
}

/** A transform in mm, as a placement in grid pixels (before any mirror). */
export function placedFrom(t: Transform, fit: { w: number; h: number }, grid: Grid, widthMm: number): Placed {
  const cell = widthMm / grid.width
  return {
    cx: grid.width / 2 + t.xMm / cell,
    cy: grid.height / 2 + t.yMm / cell,
    w: fit.w * t.scale,
    h: fit.h * t.scale,
    rotationDeg: t.rotationDeg,
  }
}

function hasOwnOutline(img: RawImage): boolean {
  for (let i = 3; i < img.data.length; i += 4) if (img.data[i] < 128) return true
  return false
}

function iou(rgba: Uint8ClampedArray, mask: Uint8Array): number {
  let both = 0
  let either = 0
  for (let p = 0; p < mask.length; p++) {
    const a = rgba[p * 4 + 3] >= 128
    if (a && mask[p]) both++
    if (a || mask[p]) either++
  }
  return either === 0 ? 1 : both / either
}

/** Clip to the outline: outside -> hole, a clear pixel inside -> `fill`.
 *  Returns how many pixels were filled. */
function clipToOutline(index: Uint8Array, silhouette: Uint8Array, fill: number): number {
  let filled = 0
  for (let p = 0; p < index.length; p++) {
    if (!silhouette[p]) {
      index[p] = NO_MATERIAL
    } else if (index[p] === NO_MATERIAL) {
      index[p] = fill
      filled++
    }
  }
  return filled
}

/** Inside pixels with a 4-neighbour outside (or on the grid's border). */
function edgeOf(mask: Uint8Array, grid: Grid): Uint8Array {
  const { width: w, height: h } = grid
  const out = new Uint8Array(mask.length)
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const p = y * w + x
      if (!mask[p]) continue
      if (x === 0 || y === 0 || x === w - 1 || y === h - 1) out[p] = 1
      else if (!mask[p - 1] || !mask[p + 1] || !mask[p - w] || !mask[p + w]) out[p] = 1
    }
  }
  return out
}

function countCoverage(index: Uint8Array, k: number, into: number[]): number {
  let total = 0
  for (let p = 0; p < index.length; p++) {
    const c = index[p]
    if (c === NO_MATERIAL || c >= k) continue
    into[c]++
    total++
  }
  return total
}

/** Where B went, decided once on the mesh grid and reused at full resolution. */
interface BDecision {
  bReverse: boolean
  placement: Placement
  mirror: Mirror
}

interface Composed extends BDecision {
  grid: Grid
  /** A, with B merged if it is, clipped to the outline */
  faceApx: Uint8ClampedArray
  faceBpx: Uint8ClampedArray | null
  silhouette: Uint8Array
  /** B as placed (and mirrored if on the back) */
  bPlaced: Uint8ClampedArray | null
  bFit: { w: number; h: number } | null
  /**
   * What the palette is clustered from: A on its own, and B fitted and
   * centred. Neither depends on where B has been moved, so dragging B never
   * changes the colors, nor the cluster ids that a picked fill, a removed
   * color or a swatch override refer to.
   */
  paletteFaces: Uint8ClampedArray[]
}

/**
 * Lay the images out on a grid whose longest edge is `res`. Run once at the
 * mesh grid, which the palette and the mesh come from, and again at the
 * image's own resolution for the preview, so the image view keeps the
 * artwork's quality while the mesh grid only decides the mesh.
 */
function compose(input: PipelineInput, res: number, decided: BDecision | null): Composed {
  const { a, b, settings } = input
  const { widthMm } = settings.size
  const shaped = settings.shape.kind !== 'image'

  /**
   * The outline is captured before anything composites onto side A, so every
   * other image is confined to the same footprint. It is side A's alpha, or
   * the chosen Shape cut by that alpha, in which case A is fitted into the
   * shape (cover or contain).
   *
   * That is what makes flip designs work: one silhouette, cut once, with
   * different artwork on each face. It is also what keeps the print solid —
   * if the front half had material where the back half did not, the front
   * would be hanging in the air.
   */
  let grid: Grid
  let faceApx: Uint8ClampedArray
  let silhouette: Uint8Array
  if (shaped) {
    grid = shapeGrid(widthMm, shapeHeightMm(settings.shape, widthMm), res)
    const f = fittedSize(a.width, a.height, grid, settings.shape.fit)
    faceApx = placeImage(a, grid, { cx: grid.width / 2, cy: grid.height / 2, ...f, rotationDeg: 0 })
    // A's clear areas are a reference for open areas, so they cut the shape
    // too — contain's letterbox bars included.
    silhouette = shapeMask(settings.shape, grid, widthMm)
    for (let p = 0; p < silhouette.length; p++) if (faceApx[p * 4 + 3] < 128) silhouette[p] = 0
  } else {
    grid = fitGrid(a.width, a.height, res)
    // Down: the box filter. Up: bilinear, so edges land between source pixels.
    faceApx =
      grid.width > a.width
        ? placeImage(a, grid, { cx: grid.width / 2, cy: grid.height / 2, w: grid.width, h: grid.height, rotationDeg: 0 })
        : resample(a, grid)
    silhouette = new Uint8Array(grid.width * grid.height)
    for (let p = 0; p < silhouette.length; p++) silhouette[p] = faceApx[p * 4 + 3] >= 128 ? 1 : 0
  }

  const aBase = faceApx
  let bCentred: Uint8ClampedArray | null = null
  let { placement, mirror } = settings.secondary
  let bReverse = false
  let faceBpx: Uint8ClampedArray | null = null
  let bPlaced: Uint8ClampedArray | null = null
  let bFit: { w: number; h: number } | null = null
  if (b) {
    const fit = fittedSize(b.width, b.height, grid, 'contain')
    bFit = fit
    const centred = placeImage(b, grid, { cx: grid.width / 2, cy: grid.height / 2, ...fit, rotationDeg: 0 })
    bCentred = centred

    if (decided) {
      ;({ bReverse, placement, mirror } = decided)
    } else {
      /**
       * An added image whose outline mirrors the base's is not a facepaint,
       * it is the base's other side: it goes on the back face with the mirror
       * that registers it, and is locked to Auto. Derived every run, so
       * swapping the image releases it. B's transparency is the registration
       * guide: with none, nothing locks, wherever B is placed — an opaque
       * image matches any rectangle (its own mirror), so a lock would be a
       * guess. On the back face the chosen mirror is tried first, and may be
       * `none`.
       */
      const candidates: Mirror[] = !hasOwnOutline(b)
        ? []
        : placement === 'back'
          ? [mirror, 'horizontal', 'vertical']
          : ['horizontal', 'vertical']
      for (const m of candidates) {
        if (iou(mirrorRgba(centred, grid.width, grid.height, m), silhouette) >= REVERSE_IOU) {
          bReverse = true
          placement = 'back'
          mirror = m
          break
        }
      }
    }

    // Mirror after placing, so moving B right on its own face is what the
    // back-face preview shows, and before reduction so preview and mesh agree.
    const onBack = placement === 'back'
    const t = settings.secondary.transform
    const placed = bReverse || isIdentity(t) ? centred : placeImage(b, grid, placedFrom(t, fit, grid, widthMm))
    bPlaced = mirrorRgba(placed, grid.width, grid.height, onBack ? mirror : 'none')

    if (onBack) faceBpx = bPlaced
    else faceApx = mergeOver(faceApx, bPlaced, settings.secondary.mergeOpacity)
  }

  // Nothing outside the outline takes part in the palette: a merged image
  // must not grow it, and art cropped off by a Shape must not spend a color.
  for (let p = 0; p < silhouette.length; p++) {
    if (silhouette[p]) continue
    faceApx[p * 4 + 3] = 0
    aBase[p * 4 + 3] = 0
  }

  const paletteFaces = bCentred ? [aBase, bCentred] : [aBase]
  return { grid, faceApx, faceBpx, silhouette, bPlaced, bFit, bReverse, placement, mirror, paletteFaces }
}

/** Longest edge of the full-resolution preview. */
const VIEW_MAX = 2560

export function runPipeline(raw: PipelineInput): PipelineResult {
  const image = runImageStage(raw)
  return { ...image, ...buildModel(image, raw.settings) }
}

/** The model stage on an image stage's result: depth bands or the flat slab. */
export function buildModel(r: ImageResult, settings: Settings): BuiltModel {
  const { width, height } = r.faceA
  const built =
    r.plan !== null
      ? buildDepthBodies(r.faceA.index, width, height, r.plan, settings.size.widthMm)
      : buildFlatBodies(
          r.faceA.index,
          r.faceB?.index ?? null,
          width,
          height,
          r.clusterCount,
          settings.size.widthMm,
          settings.size.slabMm,
          r.backing,
        )
  return { ...built, palette: r.palette, bounds: r.bounds }
}

/** The palette the images have with no color made transparent: the last one
 *  is kept, keyed by the images and the settings that choose it, so moving a
 *  slider that only cleans (Detail, Edge smoothing) does not choose it again. */
let plain: { a: RawImage; b: RawImage | null; key: string; colors: RGB[]; live: number[]; palette: PaletteEntry[] } | null = null
function plainClusters(raw: PipelineInput): { colors: RGB[]; live: number[]; palette: PaletteEntry[] } {
  const s = raw.settings
  const none = { ...s.secondary.cleanup, transparent: [] as string[] }
  const settings: Settings = { ...s, transparent: [], secondary: { ...s.secondary, cleanup: none } }
  const { removedColors: _r, depth: _d, backing: _b, smoothing: _s, detail: _t, ...chooses } = settings
  const key = JSON.stringify({
    ...chooses,
    secondary: { ...chooses.secondary, transform: null, mergeOpacity: null, cleanup: { noise: none.noise, regions: none.regions } },
  })
  if (!plain || plain.a !== raw.a || plain.b !== raw.b || plain.key !== key) {
    const r = runImageStage({ ...raw, settings, overrides: {}, draft: true })
    plain = { a: raw.a, b: raw.b, key, colors: r.clusters, live: r.palette.map((p) => p.index), palette: r.palette }
  }
  return plain
}

export function runImageStage(raw: PipelineInput): ImageResult {
  // Not placed yet: B is in the image preview only. The model and the palette
  // are A's alone, so a B that is not on the model spends no filament (#25).
  // SVG mode has no back face (#9): a B placed there is out of it, as if not placed.
  const backInSvg = raw.settings.mode === 'svg' && raw.settings.secondary.placement === 'back'
  if (raw.b && (raw.settings.secondary.placement === 'none' || backInSvg)) {
    const r = runImageStage({ ...raw, b: null })
    const grid = { width: r.view.width, height: r.view.height }
    const fit = fittedSize(raw.b.width, raw.b.height, grid, 'contain')
    const at = { cx: grid.width / 2, cy: grid.height / 2, ...fit, rotationDeg: 0 }
    // Its transparent colors apply once it is placed and in the palette.
    r.view.sourceB = new Uint8ClampedArray(placeImage(bleedEdgesCached(raw.b), grid, at))
    r.placement = 'none'
    return r
  }
  // Each image is cleaned with its own sliders (#36).
  const ca = cleanupOf(raw.settings, 'a')
  const cb = cleanupOf(raw.settings, 'b')
  // Transparent colors (#38): the palette comes from the images as they are,
  // then each image's keyed clusters go clear and the run repeats on that
  // palette, so clearing a color only takes it away.
  if (!raw.palette && (ca.transparent.length > 0 || (raw.b && cb.transparent.length > 0))) {
    const { colors, live, palette } = plainClusters(raw)
    const r = runImageStage({
      ...raw,
      palette: colors,
      paletteLive: live,
      a: clearKeysCached(raw.a, colors, ca.transparent),
      b: raw.b && clearKeysCached(raw.b, colors, cb.transparent),
    })
    const gone = keyedClusters(colors, [...ca.transparent, ...cb.transparent])
    r.cleared = palette
      .map((p, rank) => ({ p, rank }))
      .filter(({ p }) => gone.has(p.index) && !r.palette.some((q) => q.index === p.index))
      .map(({ p, rank }) => ({ center: p.center, coverage: p.coverage, rank }))
    return r
  }
  const started = performance.now()
  // Edge pixels' matte colour is not artwork (bleedEdges).
  const bled: PipelineInput = { ...raw, a: bleedEdgesCached(raw.a), b: raw.b && bleedEdgesCached(raw.b) }
  // Noise reduction next, so JPG noise never reaches the palette (denoise).
  const quiet: PipelineInput =
    ca.noise > 0 || (bled.b && cb.noise > 0)
      ? {
          ...bled,
          a: ca.noise > 0 ? denoiseCached(bled.a, ca.noise) : bled.a,
          b: bled.b && (cb.noise > 0 ? denoiseCached(bled.b, cb.noise) : bled.b),
        }
      : bled
  // Then each region between the image's edges is flattened to one color, so
  // the reduction splits at edges rather than inside shading (flattenRegions):
  // the palette from the flat images, the pixels matched from the soft ones.
  const fa = ca.regions > 0 ? flattenRegionsCached(quiet.a, ca.regions) : null
  const fb = cb.regions > 0 && quiet.b ? flattenRegionsCached(quiet.b, cb.regions) : null
  const input: PipelineInput = fa || fb ? { ...quiet, a: fa ? fa.soft : quiet.a, b: fb ? fb.soft : quiet.b } : quiet
  const paletteInput: PipelineInput = fa || fb ? { ...quiet, a: fa ? fa.flat : quiet.a, b: fb ? fb.flat : quiet.b } : quiet
  const { a, b, settings } = input
  const warnings: string[] = []
  const shaped = settings.shape.kind !== 'image'

  const mesh = compose(input, settings.resolution, null)
  const { grid, faceApx, faceBpx, silhouette, bFit, bReverse, placement, mirror } = mesh
  const silhouetteCount = silhouette.reduce((n, v) => n + v, 0)
  const depthBlocked = b !== null && placement === 'back'

  // One palette across both faces: a print uses one filament set. It comes
  // from the unplaced images (see paletteFaces); the placed faces are then
  // matched to it. And it comes from no more than the artwork's own
  // resolution: a mesh grid that scales a small image up blends colors along
  // every edge, and clustering those halos would spend palette slots on them
  // (on ChessKids at 2048 it pushed out the pawn's green). Matching the
  // upscaled faces to the source palette is what puts each boundary between
  // the source pixels. Nor from less: a coarser grid samples other pixels, and
  // each Mesh grid step swapped a color (ChessKids, 384 -> 512 -> 640).
  const sourceRes = Math.max(a.width, a.height, b?.width ?? 0, b?.height ?? 0)
  const paletteRes = Math.min(VIEW_MAX, sourceRes)
  const paletteSrc =
    paletteRes !== settings.resolution || paletteInput !== input ? compose(paletteInput, paletteRes, mesh) : mesh
  const q = input.palette
    ? { colors: input.palette, indices: paletteSrc.paletteFaces.map((f) => assignToPalette(f, input.palette!)) }
    : quantize({ faces: paletteSrc.paletteFaces, k: settings.maxColors, mergeDE: settings.mergeDE })
  const indexA = b || paletteSrc !== mesh ? assignToPalette(faceApx, q.colors) : q.indices[0]
  const indexB = faceBpx ? assignToPalette(faceBpx, q.colors) : null

  // B's base color: its most common color as an image, wherever it sits —
  // only when B has a base at all (see B_BASE_MIN_OPAQUE).
  let bBase: number | null = null
  if (b && paletteSrc.bFit) {
    const n = new Array<number>(q.colors.length).fill(0)
    const opaque = countCoverage(q.indices[1], q.colors.length, n)
    const fit = paletteSrc.bFit
    if (opaque >= fit.w * fit.h * B_BASE_MIN_OPAQUE) bBase = n.reduce((best, v, c) => (v > n[best] ? c : best), 0)
  }

  // Neighbour-aware relabel, then Detail. The smoothing radius is one source
  // pixel, so an upscaled grid smooths over the source's noise, not its own.
  type Pass = (index: Uint8Array, px: Uint8ClampedArray, w: number, h: number, cell: number, c: Cleanup) => void
  const clean: Pass = (index, px, w, h, cell, c) => {
    smoothLabels(index, px, w, h, q.colors, Math.max(w, h) / sourceRes, c.smoothing)
    despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes)
  }
  // Face A with B merged onto it: B's own Edge smoothing and Detail inside its
  // placed area, A's everywhere else (#36). Equal values are one pass, as before.
  const sameClean = ca.smoothing === cb.smoothing && ca.detail === cb.detail
  const onFaceA = (pass: Pass, index: Uint8Array, px: Uint8ClampedArray, w: number, h: number, cell: number, bArea: Uint8ClampedArray | null): void => {
    if (!bArea || sameClean) return pass(index, px, w, h, cell, ca)
    const theirs = index.slice()
    pass(index, px, w, h, cell, ca)
    pass(theirs, px, w, h, cell, cb)
    for (let p = 0; p < index.length; p++) if (bArea[4 * p + 3] >= 128) index[p] = theirs[p]
  }
  const mergedArea = placement === 'merge' ? mesh.bPlaced : null
  const cellMm = settings.size.widthMm / grid.width
  onFaceA(clean, indexA, faceApx, grid.width, grid.height, cellMm, mergedArea)
  if (indexB && faceBpx) clean(indexB, faceBpx, grid.width, grid.height, cellMm, cb)

  // Removal runs *after* despeckling, because only then does the live cluster
  // set match the palette the user is looking at. A cluster that k-means
  // created but despeckle then wiped out must not become a remap target, or
  // dropping a color swaps it for one that was never on screen.
  // Repainting goes pixel by pixel, so it can bring back a speck that
  // despeckle had already folded away; despeckle runs once more after it.
  // Not smoothLabels: it weighs each pixel by its source color, and a removed
  // orange is nearer a neighbouring light blue than the brown it was given,
  // so the blue flooded in.
  const removedSet = new Set(settings.removedColors)
  // With a color made clear, an edge blend between it and a kept color is no
  // longer between two solid colors, so the clean-up keeps it as a ring of its
  // own: fold those into their neighbours (blendsOfCleared).
  if (input.palette && input.paletteLive) {
    const cleared = keyedClusters(input.palette, [...ca.transparent, ...cb.transparent])
    for (const c of blendsOfCleared(input.palette, cleared, input.paletteLive)) removedSet.add(c)
  }
  let keep: number[] | null = null
  const removeFrom: Pass = (index, px, w, h, cell, c) => {
    if (!keep) return
    reassignRemoved(index, px, w, q.colors, removedSet, keep)
    despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes)
  }
  if (removedSet.size > 0) {
    const live = new Array<number>(q.colors.length).fill(0)
    countCoverage(indexA, q.colors.length, live)
    if (indexB) countCoverage(indexB, q.colors.length, live)

    keep = survivingColors(removedSet, live)
    if (keep) {
      onFaceA(removeFrom, indexA, faceApx, grid.width, grid.height, cellMm, mergedArea)
      if (indexB && faceBpx) removeFrom(indexB, faceBpx, grid.width, grid.height, cellMm, cb)
    } else if (live.some((n, c) => n > 0 && removedSet.has(c))) {
      // Something was removable but nothing could be kept.
      warnings.push('That would remove every color, so the palette was kept.')
    }
  }

  // Apply the shared silhouette to the back face. B is a facepaint: clipped
  // to the base's outline, and wherever B is clear *inside* that outline it
  // falls back to a solid color rather than becoming a hole — otherwise the
  // front half would overhang empty space.
  let backFill: number | null = null
  let backFillShare = 0
  let backFillFrom: PipelineResult['backFillFrom'] = null
  if (indexB) {
    const live = new Array<number>(q.colors.length).fill(0)
    countCoverage(indexA, q.colors.length, live)
    countCoverage(indexB, q.colors.length, live)

    const wanted = settings.backing.colorIndex
    // Where B is clear, the back takes B's own base color unless the user
    // picked one, so it follows the image rather than whatever the two faces
    // happen to share most of.
    backFillFrom = wanted !== null && live[wanted] > 0 ? 'picked' : bBase !== null && live[bBase] > 0 ? 'b-base' : 'fallback'
    backFill =
      backFillFrom === 'picked'
        ? wanted!
        : backFillFrom === 'b-base'
          ? bBase!
          : live.reduce((best, n, c) => (n > live[best] ? c : best), 0)
    if (silhouetteCount > 0) backFillShare = clipToOutline(indexB, silhouette, backFill) / silhouetteCount
  }

  // Coverage last, so the swatch percentages match the mesh.
  const counts = new Array<number>(q.colors.length).fill(0)
  let total = countCoverage(indexA, q.colors.length, counts)
  if (indexB) total += countCoverage(indexB, q.colors.length, counts)
  if (total === 0) total = 1

  const overrides = input.overrides ?? {}
  const palette: PaletteEntry[] = q.colors
    .map((rgb, index) => {
      const over = overrides[index] ? parseHex(overrides[index]) : null
      const shown = over ?? rgb
      return {
        index,
        rgb: shown,
        hex: toHex(shown.r, shown.g, shown.b),
        coverage: counts[index] / total,
        slot: 1,
        overridden: over !== null,
        center: toHex(rgb.r, rgb.g, rgb.b),
      }
    })
    .filter((p) => counts[p.index] > 0)
    .sort((x, y) => y.coverage - x.coverage)

  palette.forEach((p, rank) => {
    // One filament per color, numbered by coverage: T1 is the most used.
    p.slot = rank + 1
  })


  const depth = reconcileDepth(settings.depth, palette)
  const useDepth = depth.enabled && !depthBlocked && settings.mode !== 'svg'
  const plan = useDepth ? buildLayerPlan(depth, palette) : null

  // A single image gets a blank backing in one color, so the reverse of the
  // print doesn't read as a mirror of the artwork.
  let backing: Backing | null = null
  if (settings.backing.enabled && !indexB && palette.length > 0) {
    const wanted = settings.backing.colorIndex
    const colorIndex =
      wanted !== null && palette.some((p) => p.index === wanted) ? wanted : palette[0].index
    // Leave at least one tenth of the slab for the artwork on top.
    const maxBacking = settings.size.slabMm * 0.9
    const thicknessMm = Math.min(Math.max(0.04, settings.backing.thicknessMm), maxBacking)
    backing = { colorIndex, thicknessMm }
  }

  // The size buildModel's frame will have: rows scaled like the width, and the
  // depth bands' total height or the slab.
  const heightMm = (settings.size.widthMm * grid.height) / grid.width
  const zTop = plan !== null ? plan.bands.reduce((n, band) => n + band.layers, 0) * plan.layerHeight : settings.size.slabMm

  // Previews are indexed by raw cluster id, so build a cluster-ordered color
  // table with any swatch overrides applied.
  const shownColors = q.colors.map((c, i) => {
    const over = overrides[i] ? parseHex(overrides[i]) : null
    return over ?? c
  })

  // The image view: the same reduction at the artwork's own resolution. It
  // reuses the palette, removals, fill and B's placement from the mesh pass,
  // so the two never disagree on anything but detail.
  const viewRes = Math.min(VIEW_MAX, Math.max(a.width, a.height, b?.width ?? 0, b?.height ?? 0))
  const full = viewRes > settings.resolution && !input.draft ? compose(input, viewRes, mesh) : mesh
  const reduce = (px: Uint8ClampedArray, isB: boolean): Uint8Array => {
    if (full === mesh) return isB ? indexB! : indexA
    const index = assignToPalette(px, q.colors)
    const cell = settings.size.widthMm / full.grid.width
    const { width: w, height: h } = full.grid
    if (isB) {
      clean(index, px, w, h, cell, cb)
      removeFrom(index, px, w, h, cell, cb)
    } else {
      const area = placement === 'merge' ? full.bPlaced : null
      onFaceA(clean, index, px, w, h, cell, area)
      onFaceA(removeFrom, index, px, w, h, cell, area)
    }
    if (isB && backFill !== null) clipToOutline(index, full.silhouette, backFill)
    return index
  }
  // The Original pane shows the source as it is, not flattened.
  const original = input === bled ? full : compose(bled, full === mesh ? settings.resolution : viewRes, mesh)
  const view: ViewFaces = {
    width: full.grid.width,
    height: full.grid.height,
    a: renderIndexed(reduce(full.faceApx, false), shownColors),
    b: full.faceBpx ? renderIndexed(reduce(full.faceBpx, true), shownColors) : null,
    sourceA: new Uint8ClampedArray(original.faceApx),
    sourceB: original.bPlaced ? new Uint8ClampedArray(original.bPlaced) : null,
    outline: shaped ? edgeOf(full.silhouette, full.grid) : null,
  }

  const faceA: QuantizedFace = {
    width: grid.width,
    height: grid.height,
    index: indexA,
    preview: renderIndexed(indexA, shownColors),
  }

  const faceB: QuantizedFace | null = indexB
    ? {
        width: grid.width,
        height: grid.height,
        index: indexB,
        preview: renderIndexed(indexB, shownColors),
      }
    : null

  return {
    palette,
    faceA,
    faceB,
    plan,
    bounds: { x: settings.size.widthMm, y: heightMm, z: zTop },
    clusterCount: q.colors.length,
    clusters: q.colors,
    cleared: [],
    depthBlocked,
    backing: plan !== null ? null : backing,
    backFill,
    backFillShare,
    backFillFrom,
    bReverse,
    placement,
    mirror,
    bFit,
    view,
    elapsedMs: performance.now() - started,
    warnings,
  }
}
