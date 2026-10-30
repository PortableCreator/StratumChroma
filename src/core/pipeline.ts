import { labDist2, parseHex, rgbToLab, toHex } from './color'
import {
  alphaBox,
  bleedEdgesCached,
  cropRaw,
  fitGrid,
  fittedSize,
  mergeOver,
  mirrorRgba,
  placeImage,
  resample,
  type Grid,
  type PixelBox,
  type Placed,
} from './compose'
import { shapeGrid, shapeHeightMm, shapeMask } from './shapes'
import { buildLayerPlan, reconcileDepth } from './depth'
import { despeckle } from './despeckle'
import { enforceLineWidth } from './linewidth'
import { straightenLabels } from './straighten'
import { flattenRegionsCached } from './regions'
import { denoiseCached } from './denoise'
import { sharpenCached, sourceColors } from './sharpen'
import { localContrastCached } from './contrast'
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
  /** raw cluster count, plus one when a Shape's base is its own color (#52):
   *  the mesh's body ids index into it */
  clusterCount: number
  /** the raw cluster colors (q.colors), in cluster order */
  clusters: RGB[]
  /** the colors that print, in cluster order: the clusters, or with Local
   *  contrast each one's mean in the image without it (#16) */
  printed: RGB[]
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
  /** A's fitted size under a Shape, its transform's scale 1; null without one */
  aFit: { w: number; h: number } | null
  /** height / width of A's printed part (#72), which a linked Size keeps */
  aAspect: number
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
  /** and the colors they print as (ImageResult.printed) */
  printed?: RGB[]
  /** which of those were on screen then; the rest were edge blends the
   *  clean-up folded away, and are folded away again */
  paletteLive?: number[]
  /** the images as loaded, before any color was made transparent: the
   *  Original pane shows these (#44) */
  originals?: { a: RawImage; b: RawImage | null }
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
  /** without a Shape, A cut to its printed part (#72), and a reverse B to its
   *  own; null under a Shape (and for a B that is not a reverse) */
  cropA: PixelBox | null
  cropB: PixelBox | null
}

interface Composed extends BDecision {
  grid: Grid
  /** the face's size in mm (#72): the grid spans exactly W x H */
  heightMm: number
  /** A's source pixels as laid out (cut to its printed part without a Shape) */
  aSize: { width: number; height: number }
  /** B's source pixels as laid out (cut, when it is tied to A) */
  bSize: { width: number; height: number } | null
  /** A, with B merged if it is, clipped to the outline */
  faceApx: Uint8ClampedArray
  faceBpx: Uint8ClampedArray | null
  silhouette: Uint8Array
  /** B as placed (and mirrored if on the back) */
  bPlaced: Uint8ClampedArray | null
  bFit: { w: number; h: number } | null
  /** A's fitted size under a Shape, the scale 1 of its transform */
  aFit: { w: number; h: number } | null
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
  const { b, settings } = input
  const { widthMm } = settings.size
  const shaped = settings.shape.kind !== 'image'
  // Without a Shape the model is A's printed part, not its canvas (#72):
  // clear margins (its alpha, or colors made transparent) are cut off first.
  const cropA = shaped ? null : decided ? decided.cropA : alphaBox(input.a)
  const a = cropA ? cropRaw(input.a, cropA) : input.a

  /**
   * The outline is captured before anything composites onto side A, so every
   * other image is confined to the same footprint. It is side A's alpha, or
   * the chosen Shape alone (#52): a solid base in its own color, with A fitted
   * into it (cover or contain) and placed by its own transform like B.
   *
   * That is what makes flip designs work: one silhouette, cut once, with
   * different artwork on each face. It is also what keeps the print solid —
   * if the front half had material where the back half did not, the front
   * would be hanging in the air.
   */
  let grid: Grid
  let faceApx: Uint8ClampedArray
  let silhouette: Uint8Array
  // A as the palette sees it: fitted and centred, wherever it has been moved.
  let aBase: Uint8ClampedArray
  let aFit: { w: number; h: number } | null = null
  let heightMm: number
  if (shaped) {
    heightMm = shapeHeightMm(settings.shape, settings.size)
    grid = shapeGrid(widthMm, heightMm, res)
    aFit = fittedSize(a.width, a.height, grid, settings.shape.fit)
    aBase = placeImage(a, grid, { cx: grid.width / 2, cy: grid.height / 2, ...aFit, rotationDeg: 0 })
    const t = settings.shape.transform
    faceApx = isIdentity(t) ? aBase : placeImage(a, grid, placedFrom(t, aFit, grid, widthMm))
    // The Shape overrides A's alpha: A's clear areas show the base, not a hole.
    silhouette = shapeMask(settings.shape, grid, widthMm, heightMm)
  } else {
    // Linked, Height follows A's printed part; unlinked, A is stretched to W x H.
    heightMm = settings.size.linked ? (widthMm * a.height) / a.width : Math.max(1, settings.size.heightMm)
    grid = settings.size.linked ? fitGrid(a.width, a.height, res) : shapeGrid(widthMm, heightMm, res)
    // Down: the box filter. Up: bilinear, so edges land between source pixels.
    faceApx =
      grid.width > a.width || grid.height > a.height
        ? placeImage(a, grid, { cx: grid.width / 2, cy: grid.height / 2, w: grid.width, h: grid.height, rotationDeg: 0 })
        : resample(a, grid)
    silhouette = new Uint8Array(grid.width * grid.height)
    for (let p = 0; p < silhouette.length; p++) silhouette[p] = faceApx[p * 4 + 3] >= 128 ? 1 : 0
    aBase = faceApx
  }
  // B's reverse is told from A's own outline, not the Shape's, so a flip pair
  // still locks and a plain rectangle does not.
  const aOutline = shaped ? Uint8Array.from({ length: silhouette.length }, (_, p) => (aBase[p * 4 + 3] >= 128 ? 1 : 0)) : silhouette

  let bCentred: Uint8ClampedArray | null = null
  let { placement, mirror } = settings.secondary
  let bReverse = false
  let faceBpx: Uint8ClampedArray | null = null
  let bPlaced: Uint8ClampedArray | null = null
  let bFit: { w: number; h: number } | null = null
  let cropB: PixelBox | null = null
  let bSize: Composed['bSize'] = null
  if (b) {
    const at = (img: RawImage, fit: { w: number; h: number }) => placeImage(img, grid, { cx: grid.width / 2, cy: grid.height / 2, ...fit, rotationDeg: 0 })
    const full = { w: grid.width, h: grid.height }
    let src = b
    let fit = fittedSize(b.width, b.height, grid, 'contain')
    let centred = at(b, fit)
    /**
     * Without a Shape, A is cut to its printed part (#72), so a B tied to A is
     * cut too and fills the face as A does (stretched with it, unlinked): a
     * reverse by its own printed part, a layer on A's very canvas (the same
     * size) by A's box, so it stays registered. Any other B is a facepaint,
     * fitted and centred on the face as before.
     */
    const cutTo = (box: PixelBox) => {
      src = cropRaw(b, box)
      fit = full
      centred = at(src, full)
      cropB = box
    }

    if (decided) {
      ;({ bReverse, placement, mirror } = decided)
      if (decided.cropB) cutTo(decided.cropB)
    } else {
      const own = shaped ? null : alphaBox(b)
      const cut = own && cropRaw(b, own)
      const test = cut ? at(cut, full) : centred
      // Cut and stretched to the face, any solid part would match A's box, so a
      // cut B is a reverse only with transparency of its own inside the cut and
      // A's proportions (within 5%), as an opaque B never is.
      const fits = !cut || (hasOwnOutline(cut) && Math.abs((cut.height / cut.width) * (a.width / a.height) - 1) < 0.05)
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
      const candidates: Mirror[] = !hasOwnOutline(b) || !fits
        ? []
        : placement === 'back'
          ? [mirror, 'horizontal', 'vertical']
          : ['horizontal', 'vertical']
      for (const m of candidates) {
        if (iou(mirrorRgba(test, grid.width, grid.height, m), aOutline) >= REVERSE_IOU) {
          bReverse = true
          placement = 'back'
          mirror = m
          break
        }
      }
      if (bReverse && own) cutTo(own)
      else if (cropA && b.width === input.a.width && b.height === input.a.height) cutTo(cropA)
    }
    bFit = fit
    bCentred = centred
    bSize = { width: src.width, height: src.height }

    // Mirror after placing, so moving B right on its own face is what the
    // back-face preview shows, and before reduction so preview and mesh agree.
    const onBack = placement === 'back'
    const t = settings.secondary.transform
    const aT = settings.shape.transform
    if (bReverse && shaped && !isIdentity(aT)) {
      // A locked reverse follows A wherever A has been moved (#52): mirrored, then placed by A's transform.
      const flipped = { width: src.width, height: src.height, data: mirrorRgba(src.data, src.width, src.height, mirror) }
      bPlaced = placeImage(flipped, grid, placedFrom(aT, fit, grid, widthMm))
    } else {
      const placed = bReverse || isIdentity(t) ? centred : placeImage(src, grid, placedFrom(t, fit, grid, widthMm))
      bPlaced = mirrorRgba(placed, grid.width, grid.height, onBack ? mirror : 'none')
    }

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
  return { grid, heightMm, aSize: { width: a.width, height: a.height }, bSize, faceApx, faceBpx, silhouette, bPlaced, bFit, aFit, bReverse, placement, mirror, cropA, cropB, paletteFaces }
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
      ? buildDepthBodies(r.faceA.index, width, height, r.plan, r.bounds.x, r.bounds.y)
      : buildFlatBodies(
          r.faceA.index,
          r.faceB?.index ?? null,
          width,
          height,
          r.clusterCount,
          r.bounds.x,
          r.bounds.y,
          settings.size.slabMm,
          r.backing,
        )
  return { ...built, palette: r.palette, bounds: r.bounds }
}

/** The palette the images have with no color made transparent: the last one
 *  is kept, keyed by the images and the settings that choose it, so moving a
 *  slider that only cleans (Detail, Edge smoothing) does not choose it again.
 *  Which of its clusters survive the clean-up (`live`) does follow those
 *  sliders, the removals and the placement, so it is redone on that palette
 *  whenever any of them changes; a stale one folded a live color away (#86). */
let plain: { a: RawImage; b: RawImage | null; key: string; liveKey: string; colors: RGB[]; printed: RGB[]; live: number[]; palette: PaletteEntry[] } | null = null
function plainClusters(raw: PipelineInput): { colors: RGB[]; printed: RGB[]; live: number[]; palette: PaletteEntry[] } {
  const s = raw.settings
  const none = { ...s.secondary.cleanup, transparent: [] as string[], backgroundOnly: false }
  const settings: Settings = { ...s, transparent: [], backgroundOnly: false, secondary: { ...s.secondary, cleanup: none } }
  // Guides are never in a run (#65).
  const liveKey = JSON.stringify({ ...settings, guides: null })
  const { removedColors: _r, depth: _d, backing: _b, smoothing: _s, straighten: _g, detail: _t, lineWidth: _w, guides: _u, ...chooses } = settings
  const key = JSON.stringify({
    ...chooses,
    // Neither moves nor recolours a cluster: the palette is A fitted and centred, the base is never clustered.
    shape: { ...chooses.shape, transform: null, baseHex: null },
    secondary: { ...chooses.secondary, transform: null, mergeOpacity: null, cleanup: { contrast: none.contrast, noise: none.noise, sharpen: none.sharpen, regions: none.regions } },
  })
  const liveOf = (r: ImageResult) => r.palette.flatMap((p) => p.members ?? [p.index])
  if (!plain || plain.a !== raw.a || plain.b !== raw.b || plain.key !== key) {
    const r = runImageStage({ ...raw, settings, overrides: {}, draft: true })
    plain = { a: raw.a, b: raw.b, key, liveKey, colors: r.clusters, printed: r.printed, live: liveOf(r), palette: r.palette }
  } else if (plain.liveKey !== liveKey) {
    // The same palette, cleaned with the current sliders: no k-means.
    const r = runImageStage({ ...raw, settings, overrides: {}, draft: true, palette: plain.colors, printed: plain.printed })
    plain = { ...plain, liveKey, live: liveOf(r) }
  }
  return plain
}

/** Each cluster's mean color over the faces, by an index map per face; an
 *  empty cluster keeps its fallback. */
function clusterMeans(faces: Uint8ClampedArray[], indices: Uint8Array[], fallback: RGB[]): RGB[] {
  const sum = new Float64Array(fallback.length * 4)
  faces.forEach((f, k) => {
    const idx = indices[k]
    for (let p = 0; p < idx.length; p++) {
      const c = idx[p]
      if (c === NO_MATERIAL) continue
      sum[c * 4] += f[p * 4]
      sum[c * 4 + 1] += f[p * 4 + 1]
      sum[c * 4 + 2] += f[p * 4 + 2]
      sum[c * 4 + 3]++
    }
  })
  return fallback.map((rgb, c) => {
    const n = sum[c * 4 + 3]
    return n ? { r: Math.round(sum[c * 4] / n), g: Math.round(sum[c * 4 + 1] / n), b: Math.round(sum[c * 4 + 2] / n) } : rgb
  })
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
    // Keys and source pixels are matched to the printed colors: those are
    // the source's own (Local contrast, #16).
    const { colors, printed, live, palette } = plainClusters(raw)
    const r = runImageStage({
      ...raw,
      palette: colors,
      printed,
      paletteLive: live,
      originals: { a: raw.a, b: raw.b },
      a: clearKeysCached(raw.a, printed, ca.transparent, ca.backgroundOnly, raw.settings.removedColors),
      b: raw.b && clearKeysCached(raw.b, printed, cb.transparent, cb.backgroundOnly, raw.settings.removedColors),
    })
    const gone = keyedClusters(printed, [...ca.transparent, ...cb.transparent])
    r.cleared = palette
      .map((p, rank) => ({ p, rank }))
      .filter(({ p }) => gone.has(p.index) && !r.palette.some((q) => q.index === p.index))
      .map(({ p, rank }) => ({ center: p.center, coverage: p.coverage, rank }))
    return r
  }
  const started = performance.now()
  // Edge pixels' matte colour is not artwork (bleedEdges).
  const bled: PipelineInput = { ...raw, a: bleedEdgesCached(raw.a), b: raw.b && bleedEdgesCached(raw.b) }
  const sharpenOn = ca.sharpen > 0 || (bled.b !== null && cb.sharpen > 0)
  const prepare = (from: PipelineInput, sharpened: boolean) => {
    // Noise reduction next, so JPG noise never reaches the palette (denoise).
    const quiet: PipelineInput =
      ca.noise > 0 || (from.b && cb.noise > 0)
        ? {
            ...from,
            a: ca.noise > 0 ? denoiseCached(from.a, ca.noise) : from.a,
            b: from.b && (cb.noise > 0 ? denoiseCached(from.b, cb.noise) : from.b),
          }
        : from
    // Then sharpening (sharpen): after noise reduction, or the noise is sharpened too.
    const sharp: PipelineInput =
      sharpened && sharpenOn
        ? {
            ...quiet,
            a: ca.sharpen > 0 ? sharpenCached(quiet.a, ca.sharpen) : quiet.a,
            b: quiet.b && (cb.sharpen > 0 ? sharpenCached(quiet.b, cb.sharpen) : quiet.b),
          }
        : quiet
    // Then each region between the image's edges is flattened to one color, so
    // the reduction splits at edges rather than inside shading (flattenRegions):
    // the palette from the flat images, the pixels matched from the soft ones.
    const fa = ca.regions > 0 ? flattenRegionsCached(sharp.a, ca.regions) : null
    const fb = cb.regions > 0 && sharp.b ? flattenRegionsCached(sharp.b, cb.regions) : null
    if (!fa && !fb) return { input: sharp, paletteInput: sharp, quiet, sharp }
    return {
      input: { ...sharp, a: fa ? fa.soft : sharp.a, b: fb ? fb.soft : sharp.b },
      paletteInput: { ...sharp, a: fa ? fa.flat : sharp.a, b: fb ? fb.flat : sharp.b },
      quiet,
      sharp,
    }
  }
  // Local contrast before both (#16), Sharpen after Noise reduction (#17): the
  // palette is chosen from and matched against the enhanced images, and prints
  // as the plain ones' colors.
  const contrastOn = ca.contrast > 0 || (bled.b !== null && cb.contrast > 0)
  const plainStages = prepare(bled, false)
  const lifted =
    contrastOn || sharpenOn
      ? prepare(
          contrastOn
            ? {
                ...bled,
                a: ca.contrast > 0 ? localContrastCached(bled.a, ca.contrast) : bled.a,
                b: bled.b && (cb.contrast > 0 ? localContrastCached(bled.b, cb.contrast) : bled.b),
              }
            : bled,
          true,
        )
      : plainStages
  const { input, paletteInput } = lifted
  const sharpened = lifted.sharp !== lifted.quiet
  const { b, settings } = input
  const warnings: string[] = []
  const shaped = settings.shape.kind !== 'image'

  const mesh = compose(input, settings.resolution, null)
  const { grid, faceApx, faceBpx, silhouette, bFit, aFit, bReverse, placement, mirror } = mesh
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
  const sourceRes = Math.max(mesh.aSize.width, mesh.aSize.height, mesh.bSize?.width ?? 0, mesh.bSize?.height ?? 0)
  const paletteRes = Math.min(VIEW_MAX, sourceRes)
  const paletteSrc =
    paletteRes !== settings.resolution || paletteInput !== input ? compose(paletteInput, paletteRes, mesh) : mesh
  const q = input.palette
    ? { colors: input.palette, indices: paletteSrc.paletteFaces.map((f) => assignToPalette(f, input.palette!)) }
    : quantize({ faces: paletteSrc.paletteFaces, k: settings.maxColors, mergeDE: settings.mergeDE })
  // Sharpen picks the clusters, never the printed colors: those come from the
  // unsharpened pixels.
  if (!input.palette && sharpened) q.colors = sourceColors(compose(lifted.quiet, paletteRes, mesh).paletteFaces, q.indices, q.colors)
  // Each cluster's mean where Local contrast lifted it, so filaments stay true to the artwork.
  const printed =
    input.printed ??
    (contrastOn ? clusterMeans(compose(plainStages.paletteInput, paletteRes, mesh).paletteFaces, q.indices, q.colors) : q.colors)
  const indexA = faceApx !== mesh.paletteFaces[0] || paletteSrc !== mesh || sharpened ? assignToPalette(faceApx, q.colors) : q.indices[0]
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

  // Neighbour-aware relabel, Straighten outlines, then Detail. The smoothing radius is one source
  // pixel, so an upscaled grid smooths over the source's noise, not its own.
  type Pass = (index: Uint8Array, px: Uint8ClampedArray, w: number, h: number, cell: number, c: Cleanup) => void
  const baseRgb = parseHex(settings.shape.baseHex) ?? { r: 255, g: 255, b: 255 }
  // Under a Shape A's clear cells are the base, which prints (#52): Minimum line
  // width sees it as one more color, so a line on it is thickened onto it.
  const lineWidth = (index: Uint8Array, px: Uint8ClampedArray, w: number, h: number, cell: number, c: Cleanup): number => {
    if (!shaped || px !== faceApx || c.lineWidth <= 0) return enforceLineWidth(index, w, h, q.colors, c.lineWidth, cell)
    const base = q.colors.length
    for (let p = 0; p < index.length; p++) if (index[p] === NO_MATERIAL && silhouette[p]) index[p] = base
    const n = enforceLineWidth(index, w, h, [...q.colors, baseRgb], c.lineWidth, cell)
    for (let p = 0; p < index.length; p++) if (index[p] === base) index[p] = NO_MATERIAL
    return n
  }
  const clean: Pass = (index, px, w, h, cell, c) => {
    smoothLabels(index, px, w, h, q.colors, Math.max(w, h) / sourceRes, c.smoothing)
    straightenLabels(index, w, h, q.colors.length, Math.max(w, h) / sourceRes, c.straighten)
    despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes)
    // Minimum line width after Detail; what it folds away can leave a speck.
    if (lineWidth(index, px, w, h, cell, c)) despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes)
  }
  // Face A with B merged onto it: B's own Edge smoothing and Detail inside its
  // placed area, A's everywhere else (#36). Equal values are one pass, as before.
  const sameClean = ca.smoothing === cb.smoothing && ca.straighten === cb.straighten && ca.detail === cb.detail && ca.lineWidth === cb.lineWidth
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
  const chosen = new Set(settings.removedColors)
  const removedSet = new Set(chosen)
  // With a color made clear, an edge blend between it and a kept color is no
  // longer between two solid colors, so the clean-up keeps it as a ring of its
  // own: fold those into their neighbours (blendsOfCleared).
  if (input.palette && input.paletteLive) {
    const cleared = keyedClusters(input.printed ?? input.palette, [...ca.transparent, ...cb.transparent])
    for (const c of blendsOfCleared(input.palette, cleared, input.paletteLive)) removedSet.add(c)
  }
  let keep: number[] | null = null
  const o = raw.originals
  const loaded: PipelineInput = o ? { ...raw, a: bleedEdgesCached(o.a), b: o.b && bleedEdgesCached(o.b) } : bled
  // Each face's pixels before keying, so removal can tell key-cleared cells from the image's own alpha (#53).
  const unkeyed = new Map<Uint8ClampedArray, Uint8ClampedArray | null>()
  const unkeyFaces = (keyedFaces: Composed, plain: Composed): void => {
    unkeyed.set(keyedFaces.faceApx, plain.faceApx)
    if (keyedFaces.faceBpx) unkeyed.set(keyedFaces.faceBpx, plain.faceBpx)
  }
  const removeFrom: Pass = (index, px, w, h, cell, c) => {
    if (!keep) return
    const plain = unkeyed.get(px)
    const keyed = plain ? Uint8Array.from({ length: w * h }, (_, p) => (px[4 * p + 3] < 128 && plain[4 * p + 3] >= 128 ? 1 : 0)) : null
    reassignRemoved(index, px, w, q.colors, removedSet, keep, keyed, chosen)
    despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes)
    if (lineWidth(index, px, w, h, cell, c)) despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes)
  }
  if (removedSet.size > 0) {
    const live = new Array<number>(q.colors.length).fill(0)
    countCoverage(indexA, q.colors.length, live)
    if (indexB) countCoverage(indexB, q.colors.length, live)

    keep = survivingColors(removedSet, live)
    if (keep) {
      if (loaded !== bled) unkeyFaces(mesh, compose(loaded, settings.resolution, mesh))
      onFaceA(removeFrom, indexA, faceApx, grid.width, grid.height, cellMm, mergedArea)
      if (indexB && faceBpx) removeFrom(indexB, faceBpx, grid.width, grid.height, cellMm, cb)
    } else if (live.some((n, c) => n > 0 && removedSet.has(c))) {
      // Something was removable but nothing could be kept.
      warnings.push('That would remove every color, so the palette was kept.')
    }
  }

  // A Shape is a solid base (#52): wherever the images leave it clear, it
  // shows its own color. That is an on-screen color within Merge similar of
  // it, so no filament is added, else one more id past the clusters, k, that
  // is never clustered nor matched against: moving an image, removals,
  // overrides and transparent keys keep their ids.
  const k = q.colors.length
  let baseId: number | null = null
  if (shaped) {
    // Live in the palette faces, not the placed ones, so moving A never switches the base's id.
    const live = new Array<number>(k).fill(0)
    for (const idx of q.indices) countCoverage(idx, k, live)
    const lab = new Float32Array(6)
    rgbToLab(baseRgb.r, baseRgb.g, baseRgb.b, lab, 0)
    let best = settings.mergeDE * settings.mergeDE
    baseId = k
    for (let c = 0; c < k; c++) {
      if (!live[c] || removedSet.has(c)) continue
      const o = input.overrides?.[c] ? parseHex(input.overrides[c]) : null
      const rgb = o ?? printed[c]
      rgbToLab(rgb.r, rgb.g, rgb.b, lab, 3)
      const d = labDist2(lab, 0, lab, 3)
      if (d <= best) {
        best = d
        baseId = c
      }
    }
    clipToOutline(indexA, silhouette, baseId)
  }
  // Ids in use: the clusters, and the base when it is its own.
  const ids = baseId === k ? k + 1 : k

  // Apply the shared silhouette to the back face. B is a facepaint: clipped
  // to the base's outline, and wherever B is clear *inside* that outline it
  // falls back to a solid color rather than becoming a hole — otherwise the
  // front half would overhang empty space.
  let backFill: number | null = null
  let backFillShare = 0
  let backFillFrom: PipelineResult['backFillFrom'] = null
  if (indexB) {
    const live = new Array<number>(ids).fill(0)
    countCoverage(indexA, ids, live)
    countCoverage(indexB, ids, live)

    const wanted = settings.backing.colorIndex
    // Where B is clear, the back takes B's own base color unless the user
    // picked one, so it follows the image rather than whatever the two faces
    // happen to share most of; failing both, a Shape's base color.
    backFillFrom = wanted !== null && live[wanted] > 0 ? 'picked' : bBase !== null && live[bBase] > 0 ? 'b-base' : 'fallback'
    backFill =
      backFillFrom === 'picked'
        ? wanted!
        : backFillFrom === 'b-base'
          ? bBase!
          : baseId ?? live.reduce((best, n, c) => (n > live[best] ? c : best), 0)
    if (silhouetteCount > 0) backFillShare = clipToOutline(indexB, silhouette, backFill) / silhouetteCount
  }

  // Previews are indexed by cluster id, so build a cluster-ordered color
  // table with any swatch overrides applied.
  const overrides = input.overrides ?? {}
  const shownColors = printed.map((c, i) => {
    const over = overrides[i] ? parseHex(overrides[i]) : null
    return over ?? c
  })
  if (ids > k) shownColors.push(baseRgb)

  // Colors that print the same hex are one (#56): one entry, T number, body
  // and SVG group. Each id maps to the first id of its hex (the base first,
  // then the lowest cluster) before coverage, so every later stage sees one
  // region. Derived from the overrides each run; the clusters stay apart.
  const cells = new Array<number>(ids).fill(0)
  countCoverage(indexA, ids, cells)
  if (indexB) countCoverage(indexB, ids, cells)
  const rep = new Uint8Array(256).map((_, i) => i)
  const firstOf = new Map<string, number>()
  for (const c of ids > k ? [k, ...Array.from({ length: k }, (_, i) => i)] : Array.from({ length: k }, (_, i) => i)) {
    if (!cells[c]) continue
    const { r: cr, g: cg, b: cbl } = shownColors[c]
    const hex = toHex(cr, cg, cbl)
    const first = firstOf.get(hex)
    if (first === undefined) firstOf.set(hex, c)
    else rep[c] = first
  }
  const merged = firstOf.size < cells.filter((n) => n > 0).length
  const remap = (index: Uint8Array) => {
    if (merged) for (let p = 0; p < index.length; p++) index[p] = rep[index[p]]
  }
  remap(indexA)
  if (indexB) remap(indexB)
  if (baseId !== null) baseId = rep[baseId]
  if (backFill !== null) backFill = rep[backFill]

  // Coverage last, so the swatch percentages match the mesh.
  const counts = new Array<number>(ids).fill(0)
  let total = countCoverage(indexA, ids, counts)
  if (indexB) total += countCoverage(indexB, ids, counts)
  if (total === 0) total = 1

  const baseHex = toHex(baseRgb.r, baseRgb.g, baseRgb.b)
  const palette: PaletteEntry[] = printed
    .map((rgb, index): PaletteEntry => {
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
    .concat(ids > k ? [{ index: k, rgb: baseRgb, hex: baseHex, coverage: counts[k] / total, slot: 1, overridden: false, center: baseHex, base: true }] : [])
    .filter((p) => counts[p.index] > 0)
    // A Shape's own base color first: it does not come from the images, so its row and T1 stay put (#52).
    .sort((x, y) => Number(y.base === true) - Number(x.base === true) || y.coverage - x.coverage)
  for (const p of palette) {
    const members = cells.flatMap((n, c) => (n > 0 && rep[c] === p.index && c < k ? [c] : []))
    if (members.length > 1) p.members = members
  }

  palette.forEach((p, rank) => {
    // One filament per color, numbered by coverage: T1 is the most used (after the base).
    p.slot = rank + 1
  })


  const depth = reconcileDepth(settings.depth, palette, baseId)
  const useDepth = depth.enabled && !depthBlocked && settings.mode !== 'svg'
  const plan = useDepth ? buildLayerPlan(depth, palette) : null

  // A single image gets a blank backing in one color, so the reverse of the
  // print doesn't read as a mirror of the artwork.
  let backing: Backing | null = null
  if (settings.backing.enabled && !indexB && palette.length > 0) {
    const wanted = settings.backing.colorIndex === null ? null : rep[settings.backing.colorIndex]
    // Unpicked, a Shape's base color, when it shows.
    const fallback = baseId !== null && palette.some((p) => p.index === baseId) ? baseId : palette[0].index
    const colorIndex = wanted !== null && palette.some((p) => p.index === wanted) ? wanted : fallback
    // Leave at least one tenth of the slab for the artwork on top.
    const maxBacking = settings.size.slabMm * 0.9
    const thicknessMm = Math.min(Math.max(0.04, settings.backing.thicknessMm), maxBacking)
    backing = { colorIndex, thicknessMm }
  }

  // The size buildModel's frame will have: W x H exactly (#72), and the depth
  // bands' total height or the slab.
  const { heightMm } = mesh
  const zTop = plan !== null ? plan.bands.reduce((n, band) => n + band.layers, 0) * plan.layerHeight : settings.size.slabMm

  // The image view: the same reduction at the artwork's own resolution. It
  // reuses the palette, removals, fill and B's placement from the mesh pass,
  // so the two never disagree on anything but detail.
  const viewRes = Math.min(VIEW_MAX, sourceRes)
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
    if (!isB && baseId !== null) clipToOutline(index, full.silhouette, baseId)
    remap(index)
    return index
  }
  // The Original pane shows the source as it is: not flattened, nor cleared.
  const original = input === loaded ? full : compose(loaded, full === mesh ? settings.resolution : viewRes, mesh)
  if (keep && loaded !== bled && full !== mesh) unkeyFaces(full, original)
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
    clusterCount: ids,
    clusters: q.colors,
    printed,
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
    aAspect: mesh.aSize.height / mesh.aSize.width,
    aFit,
    view,
    elapsedMs: performance.now() - started,
    warnings,
  }
}

/** A color holding less of the image than this is a rim or noise, not one to
 *  print (#68). */
export const SUGGEST_MIN_SHARE = 0.005

/** Max colors for a freshly loaded side A (#68): the colors the image really
 *  has, found the way the palette is, at the 16-color ceiling with the
 *  current Merge similar and clean-up, counting only those with a real share.
 *  Fewer centers are placed differently, so the count is then checked: the
 *  run at that count must hold every one of those colors (within
 *  `SUGGEST_MATCH_DE`), or it takes one more, up to 16. A Shape's base color
 *  is not the image's, so it does not count. */
export function suggestColors(a: RawImage, settings: Settings): number {
  const palette = (maxColors: number) =>
    runImageStage({
      a,
      b: null,
      settings: { ...settings, maxColors, removedColors: [], transparent: [] },
      overrides: {},
      draft: true,
    }).palette.filter((p) => !p.base && p.coverage >= SUGGEST_MIN_SHARE)
  const lab = (c: { rgb: { r: number; g: number; b: number } }) => {
    const out = new Float32Array(3)
    rgbToLab(c.rgb.r, c.rgb.g, c.rgb.b, out, 0)
    return out
  }
  const real = palette(16).map(lab)
  const holds = (n: number) => {
    const got = palette(n).map(lab)
    return real.every((c) => got.some((g) => labDist2(c, 0, g, 0) <= SUGGEST_MATCH_DE ** 2))
  }
  let n = Math.min(16, Math.max(2, real.length))
  while (n < 16 && !holds(n)) n++
  return n
}

/** How near a color at the suggested count must come to one found at 16. */
export const SUGGEST_MATCH_DE = 10
