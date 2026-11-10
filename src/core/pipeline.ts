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
  addedOf,
  askedPlacements,
  cleanupOf,
  type AddedImage,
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
  /** every added image as placed, before reduction, by id (#74): its row's
   *  picture (sourceB is added[0]'s); mirrored when on the back */
  layers: Record<string, Uint8ClampedArray<ArrayBuffer>>
  /** the same with each layer's own transparent colors cleared: its As placed pane,
   *  so a key shows on its own row (in Edit, the only row shown) */
  keyed: Record<string, Uint8ClampedArray<ArrayBuffer>>
  /** 1 on the Shape's edge pixels, for the outline overlay; null without a Shape */
  outline: Uint8Array | null
}

/** An added image as a run applied it (#74). */
export interface LayerInfo {
  placement: Placement
  mirror: Mirror
  reverse: boolean
  fit: { w: number; h: number } | null
  /** the palette ids it shows on the model, where it is opaque (its Image settings'
   *  chips); empty while not placed, as its colors are not in the palette */
  colors: number[]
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
  /** where each added image went, by id (#74) */
  placements: Record<string, Placement>
  /** the palette ids A shows on the model: where no merged layer covers it */
  aColors: number[]
  /** each added image as applied, by id (#74): where it went, its mirror, whether
   *  it is the base's locked reverse, and its fitted size (scale 1), null while not placed */
  layers: Record<string, LayerInfo>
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
  /** the added images by id (#74), each with its `settings.added` entry; one
   *  without an image is not in the run */
  added?: Record<string, RawImage>
  /** shorthand, when `added` is not given: `settings.added[0]`'s image (the
   *  defaults' while there is no entry) */
  b?: RawImage | null
  settings: Settings
  /** palette index -> hex, from the swatch color picker */
  overrides?: Record<number, string>
  /** an interactive drag is under way: skip the full-resolution view pass;
   *  the next non-draft run restores it */
  draft?: boolean
  /** the largest size the image view is shown at on screen, in device pixels
   *  (#118): the view pass draws no finer; a larger pane asks again. Absent
   *  (verify, exports) is the artwork's own resolution, up to VIEW_MAX. */
  viewMax?: number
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
  originals?: { a: RawImage; added: Record<string, RawImage> }
}

/** Depth is front-face only, so a back-face secondary disables it. */
export function depthIsBlocked(settings: Settings, hasSecondary: boolean): boolean {
  return hasSecondary && askedPlacements(settings).includes('back')
}

/** The input with `b` as `added`: one image for added[0], the defaults' entry while there is none. */
function withLayers(raw: PipelineInput): PipelineInput & { added: Record<string, RawImage> } {
  if (raw.added) return raw as PipelineInput & { added: Record<string, RawImage> }
  if (!raw.b) return { ...raw, added: {} }
  const e = addedOf(raw.settings)
  return { ...raw, added: { [e.id]: raw.b }, settings: raw.settings.added.length ? raw.settings : { ...raw.settings, added: [e] } }
}

/** The run's added images in layer order, each with its settings entry. */
function layersOf(input: PipelineInput): { e: AddedImage; img: RawImage }[] {
  return input.settings.added.flatMap((e) => (input.added?.[e.id] ? [{ e, img: input.added[e.id] }] : []))
}

/** `f` on A with its clean-up and on each added image with its own (#36); the
 *  same input when nothing changes, which the stages below compare by. */
function eachImage(from: PipelineInput, f: (img: RawImage, c: Cleanup) => RawImage): PipelineInput {
  const a = f(from.a, cleanupOf(from.settings, 'a'))
  let changed = a !== from.a
  const added: Record<string, RawImage> = {}
  for (const { e, img } of layersOf(from)) {
    added[e.id] = f(img, e.cleanup)
    changed ||= added[e.id] !== img
  }
  return changed ? { ...from, a, added } : from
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

/** One added image as laid out (#74). Where it went is decided once on the
 *  mesh grid and reused at full resolution. */
interface LayerOut {
  e: AddedImage
  /** its silhouette matches the base's, so it is locked to Auto on the back */
  reverse: boolean
  /** where it went: a detected reverse overrides the settings */
  placement: Placement
  mirror: Mirror
  /** cut to its own printed part (a reverse) or to A's box (a layer on A's canvas), #72 */
  crop: PixelBox | null
  /** its source pixels as laid out (cut, when it is tied to A) */
  src: RawImage
  /** centred and letterboxed in grid pixels: the transform's scale 1 */
  fit: { w: number; h: number }
  /** fitted and centred, wherever it has been moved: what the palette sees */
  centred: Uint8ClampedArray
  /** as placed (and mirrored if on the back) */
  placed: Uint8ClampedArray
}

interface Composed {
  grid: Grid
  /** the face's size in mm (#72): the grid spans exactly W x H */
  heightMm: number
  /** without a Shape, A cut to its printed part (#72); null under a Shape */
  cropA: PixelBox | null
  /** A's source pixels as laid out (cut to its printed part without a Shape) */
  aSize: { width: number; height: number }
  /** A, with the merged layers painted on in list order, clipped to the outline */
  faceApx: Uint8ClampedArray
  faceBpx: Uint8ClampedArray | null
  silhouette: Uint8Array
  /** the added images in the run, in layer order; at most one on the back */
  layers: LayerOut[]
  /** A's fitted size under a Shape, the scale 1 of its transform */
  aFit: { w: number; h: number } | null
  /**
   * What the palette is clustered from: A on its own, and each added image
   * fitted and centred, by id so reordering the layers changes nothing. None
   * depends on where an image has been moved, so dragging one never changes
   * the colors, nor the cluster ids that a picked fill, a removed color or a
   * swatch override refer to.
   */
  paletteFaces: Uint8ClampedArray[]
}

/**
 * Lay the images out on a grid whose longest edge is `res`. Run once at the
 * mesh grid, which the palette and the mesh come from, and again at the
 * image's own resolution for the preview, so the image view keeps the
 * artwork's quality while the mesh grid only decides the mesh.
 */
function compose(input: PipelineInput, res: number, decided: Composed | null): Composed {
  const { settings } = input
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

  const at = (img: RawImage, fit: { w: number; h: number }) => placeImage(img, grid, { cx: grid.width / 2, cy: grid.height / 2, ...fit, rotationDeg: 0 })
  const full = { w: grid.width, h: grid.height }
  const asked = askedPlacements(settings)
  let locked = false
  const layers: LayerOut[] = []
  settings.added.forEach((e, i) => {
    const b = input.added?.[e.id]
    if (!b) return
    let { mirror } = e
    let placement = asked[i]
    let reverse = false
    let src = b
    let fit = fittedSize(b.width, b.height, grid, 'contain')
    let centred = at(b, fit)
    let crop: PixelBox | null = null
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
      crop = box
    }

    const before = decided?.layers.find((l) => l.e.id === e.id)
    if (before) {
      ;({ reverse, placement, mirror } = before)
      if (before.crop) cutTo(before.crop)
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
       * `none`. Only the first layer that is one locks (#74): one back face.
       */
      const candidates: Mirror[] = locked || !hasOwnOutline(b) || !fits
        ? []
        : placement === 'back'
          ? [mirror, 'horizontal', 'vertical']
          : ['horizontal', 'vertical']
      for (const m of candidates) {
        if (iou(mirrorRgba(test, grid.width, grid.height, m), aOutline) >= REVERSE_IOU) {
          reverse = locked = true
          placement = 'back'
          mirror = m
          break
        }
      }
      if (reverse && own) cutTo(own)
      else if (cropA && b.width === input.a.width && b.height === input.a.height) cutTo(cropA)
    }
    layers.push({ e, reverse, placement, mirror, crop, src, fit, centred, placed: centred })
  })
  // One back face (#74): a locked reverse takes it from a layer that only asked for it.
  if (locked) for (const l of layers) if (l.placement === 'back' && !l.reverse) l.placement = 'merge'

  let faceBpx: Uint8ClampedArray | null = null
  for (const l of layers) {
    // Mirror after placing, so moving B right on its own face is what the
    // back-face preview shows, and before reduction so preview and mesh agree.
    const onBack = l.placement === 'back'
    const t = l.e.transform
    const aT = settings.shape.transform
    const { src } = l
    if (l.reverse && shaped && !isIdentity(aT)) {
      // A locked reverse follows A wherever A has been moved (#52): mirrored, then placed by A's transform.
      const flipped = { width: src.width, height: src.height, data: mirrorRgba(src.data, src.width, src.height, l.mirror) }
      l.placed = placeImage(flipped, grid, placedFrom(aT, l.fit, grid, widthMm))
    } else {
      const placed = l.reverse || isIdentity(t) ? l.centred : placeImage(src, grid, placedFrom(t, l.fit, grid, widthMm))
      l.placed = mirrorRgba(placed, grid.width, grid.height, onBack ? l.mirror : 'none')
    }

    // Merged layers paint over what is below, in list order (#74).
    if (onBack) faceBpx = l.placed
    else faceApx = mergeOver(faceApx, l.placed, l.e.mergeOpacity)
  }

  // Nothing outside the outline takes part in the palette: a merged image
  // must not grow it, and art cropped off by a Shape must not spend a color.
  for (let p = 0; p < silhouette.length; p++) {
    if (silhouette[p]) continue
    faceApx[p * 4 + 3] = 0
    aBase[p * 4 + 3] = 0
  }

  const byId = [...layers].sort((x, y) => (x.e.id < y.e.id ? -1 : x.e.id > y.e.id ? 1 : 0))
  const paletteFaces = [aBase, ...byId.map((l) => l.centred)]
  return { grid, heightMm, cropA, aSize: { width: a.width, height: a.height }, faceApx, faceBpx, silhouette, layers, aFit, paletteFaces }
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
let plain: { a: RawImage; added: Record<string, RawImage>; key: string; liveKey: string; colors: RGB[]; printed: RGB[]; live: number[]; palette: PaletteEntry[] } | null = null
function plainClusters(raw: PipelineInput & { added: Record<string, RawImage> }): { colors: RGB[]; printed: RGB[]; live: number[]; palette: PaletteEntry[] } {
  const s = raw.settings
  const added = s.added.map((e) => ({ ...e, cleanup: { ...e.cleanup, transparent: [] as string[], backgroundOnly: false } }))
  const settings: Settings = { ...s, transparent: [], backgroundOnly: false, added }
  // Guides are never in a run (#65).
  const liveKey = JSON.stringify({ ...settings, guides: null })
  const { removedColors: _r, depth: _d, backing: _b, smoothing: _s, straighten: _g, detail: _t, lineWidth: _w, guides: _u, ...chooses } = settings
  const key = JSON.stringify({
    ...chooses,
    // Neither moves nor recolours a cluster: the palette is A fitted and centred, the base is never clustered.
    shape: { ...chooses.shape, transform: null, baseHex: null },
    // By id: the palette is clustered from the layers by id, so their order chooses nothing (#74).
    added: chooses.added
      .map(({ cleanup: c, ...e }) => ({ ...e, transform: null, mergeOpacity: null, cleanup: { contrast: c.contrast, noise: c.noise, noiseMethod: c.noiseMethod, sharpen: c.sharpen, regions: c.regions } }))
      .sort((x, y) => (x.id < y.id ? -1 : x.id > y.id ? 1 : 0)),
  })
  const liveOf = (r: ImageResult) => r.palette.flatMap((p) => p.members ?? [p.index])
  const ids = Object.keys(raw.added)
  const sameImages = plain !== null && ids.length === Object.keys(plain.added).length && ids.every((id) => plain!.added[id] === raw.added[id])
  if (!plain || plain.a !== raw.a || !sameImages || plain.key !== key) {
    const r = runImageStage({ ...raw, settings, overrides: {}, draft: true })
    plain = { a: raw.a, added: raw.added, key, liveKey, colors: r.clusters, printed: r.printed, live: liveOf(r), palette: r.palette }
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

/**
 * `early`, when given, gets the result at the Mesh grid's resolution before
 * the view pass redoes the clean-up at the image's own (#118): the same
 * palette, ids and bounds, only coarser. Only when there is a view pass to
 * wait for. Its buffers are its own, so the caller may transfer them.
 */
export function runImageStage(given: PipelineInput, early?: (r: ImageResult) => void): ImageResult {
  const raw = withLayers(given)
  const s0 = raw.settings
  // Not placed yet: an added image is in the image preview only. The model and
  // the palette leave it out, so it spends no filament (#25). SVG mode has no
  // back face (#9): an image placed there is out of it, as if not placed.
  const asked = askedPlacements(s0)
  const out = s0.added.filter((e, i) => raw.added[e.id] && (asked[i] === 'none' || (s0.mode === 'svg' && asked[i] === 'back')))
  if (out.length > 0) {
    const first = s0.added[0]
    const unplaced = (r: ImageResult): ImageResult => {
      for (const e of out) r.placements[e.id] = 'none'
      const grid = { width: r.view.width, height: r.view.height }
      // Its transparent colors apply once it is placed and in the palette.
      for (const e of out) {
        const img = raw.added[e.id]
        const fit = fittedSize(img.width, img.height, grid, 'contain')
        r.view.layers[e.id] = new Uint8ClampedArray(placeImage(bleedEdgesCached(img), grid, { cx: grid.width / 2, cy: grid.height / 2, ...fit, rotationDeg: 0 }))
        // Not placed, so not in the palette: its keys don't apply yet.
        r.view.keyed[e.id] = r.view.layers[e.id]
        r.layers[e.id] = { placement: 'none', mirror: e.mirror, reverse: false, fit: null, colors: [] }
      }
      if (out.includes(first)) {
        r.view.sourceB = r.view.layers[first.id]
        r.placement = 'none'
      }
      return r
    }
    const placed = Object.fromEntries(Object.entries(raw.added).filter(([id]) => !out.some((e) => e.id === id)))
    return unplaced(runImageStage({ ...raw, added: placed }, early && ((e) => early(unplaced(e)))))
  }
  // Each image is cleaned with its own sliders (#36).
  const ca = cleanupOf(s0, 'a')
  const inRun = layersOf(raw)
  // Every image's keys, placed or not, as B's were before #74.
  const allKeys = [...ca.transparent, ...s0.added.flatMap((e) => e.cleanup.transparent)]
  // Transparent colors (#38): the palette comes from the images as they are,
  // then each image's keyed clusters go clear and the run repeats on that
  // palette, so clearing a color only takes it away.
  if (!raw.palette && (ca.transparent.length > 0 || inRun.some((l) => l.e.cleanup.transparent.length > 0))) {
    // Keys and source pixels are matched to the printed colors: those are
    // the source's own (Local contrast, #16).
    const { colors, printed, live, palette } = plainClusters(raw)
    const gone = keyedClusters(printed, allKeys)
    const withCleared = (r: ImageResult): ImageResult => {
      r.cleared = palette
        .map((p, rank) => ({ p, rank }))
        .filter(({ p }) => gone.has(p.index) && !r.palette.some((q) => q.index === p.index))
        .map(({ p, rank }) => ({ center: p.center, coverage: p.coverage, rank }))
      return r
    }
    const keyed = eachImage(raw, (img, c) => clearKeysCached(img, printed, c.transparent, c.backgroundOnly, s0.removedColors))
    return withCleared(
      runImageStage(
        { ...keyed, palette: colors, printed, paletteLive: live, originals: { a: raw.a, added: raw.added } },
        early && ((e) => early(withCleared(e))),
      ),
    )
  }
  const started = performance.now()
  // Edge pixels' matte colour is not artwork (bleedEdges).
  const bled = eachImage(raw, (img) => bleedEdgesCached(img))
  const sharpenOn = ca.sharpen > 0 || inRun.some((l) => l.e.cleanup.sharpen > 0)
  const prepare = (from: PipelineInput, sharpened: boolean) => {
    // Noise reduction next, so JPG noise never reaches the palette (denoise).
    const quiet = eachImage(from, (img, c) => (c.noise > 0 ? denoiseCached(img, c.noise, c.noiseMethod) : img))
    // Then sharpening (sharpen): after noise reduction, or the noise is sharpened too.
    const sharp = sharpened && sharpenOn ? eachImage(quiet, (img, c) => (c.sharpen > 0 ? sharpenCached(img, c.sharpen) : img)) : quiet
    // Then each region between the image's edges is flattened to one color, so
    // the reduction splits at edges rather than inside shading (flattenRegions):
    // the palette from the flat images, the pixels matched from the soft ones.
    const flat = (img: RawImage, c: Cleanup) => (c.regions > 0 ? flattenRegionsCached(img, c.regions) : null)
    const soft = eachImage(sharp, (img, c) => flat(img, c)?.soft ?? img)
    if (soft === sharp) return { input: sharp, paletteInput: sharp, quiet, sharp }
    return { input: soft, paletteInput: eachImage(sharp, (img, c) => flat(img, c)?.flat ?? img), quiet, sharp }
  }
  // Local contrast before both (#16), Sharpen after Noise reduction (#17): the
  // palette is chosen from and matched against the enhanced images, and prints
  // as the plain ones' colors.
  const contrastOn = ca.contrast > 0 || inRun.some((l) => l.e.cleanup.contrast > 0)
  const plainStages = prepare(bled, false)
  const lifted =
    contrastOn || sharpenOn
      ? prepare(contrastOn ? eachImage(bled, (img, c) => (c.contrast > 0 ? localContrastCached(img, c.contrast) : img)) : bled, true)
      : plainStages
  const { input, paletteInput } = lifted
  const sharpened = lifted.sharp !== lifted.quiet
  const { settings } = input
  const warnings: string[] = []
  const shaped = settings.shape.kind !== 'image'

  const mesh = compose(input, settings.resolution, null)
  const { grid, faceApx, faceBpx, silhouette, aFit } = mesh
  // Image B, the first added image, as the result reports it; and the one on the back face.
  const bOf = (c: Composed) => c.layers.find((l) => l.e.id === settings.added[0]?.id) ?? null
  const backOf = (c: Composed) => c.layers.find((l) => l.placement === 'back') ?? null
  const bLayer = bOf(mesh)
  // Which ids an image shows (its Image settings' chips, #74): inside its opaque
  // pixels, or for A (null) wherever no merged layer is.
  const merges = mesh.layers.filter((l) => l.placement === 'merge')
  const idsUnder = (index: Uint8Array | null, px: Uint8ClampedArray | null): number[] => {
    const ids = new Set<number>()
    if (index)
      for (let p = 0; p < index.length; p++)
        if (px ? px[p * 4 + 3] >= 128 : !merges.some((l) => l.placed[p * 4 + 3] >= 128)) ids.add(index[p])
    return [...ids]
  }
  // The images keyed but not cleaned up, for each layer's As placed pane: the loaded ones when nothing is keyed.
  const keyedOf = (res: number, plain: Composed): Composed => (loaded === bled ? plain : compose(bled, res, mesh))
  const placedOf = (c: Composed) => Object.fromEntries(c.layers.map((l) => [l.e.id, new Uint8ClampedArray(l.placed)]))
  const back = backOf(mesh)
  const cb = back?.e.cleanup ?? cleanupOf(settings, 'b')
  const silhouetteCount = silhouette.reduce((n, v) => n + v, 0)
  const depthBlocked = back !== null

  // One palette across both faces: a print uses one filament set. It comes
  // from the unplaced images (see paletteFaces); the placed faces are then
  // matched to it. And it comes from no more than the artwork's own
  // resolution: a mesh grid that scales a small image up blends colors along
  // every edge, and clustering those halos would spend palette slots on them
  // (on ChessKids at 2048 it pushed out the pawn's green). Matching the
  // upscaled faces to the source palette is what puts each boundary between
  // the source pixels. Nor from less: a coarser grid samples other pixels, and
  // each Mesh grid step swapped a color (ChessKids, 384 -> 512 -> 640).
  const sourceRes = Math.max(mesh.aSize.width, mesh.aSize.height, ...mesh.layers.flatMap((l) => [l.src.width, l.src.height]))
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

  // The back image's base color: its most common color as an image, wherever
  // it sits — only when it has a base at all (see B_BASE_MIN_OPAQUE).
  let bBase: number | null = null
  const paletteBack = backOf(paletteSrc)
  if (paletteBack) {
    const n = new Array<number>(q.colors.length).fill(0)
    const opaque = countCoverage(q.indices[paletteSrc.paletteFaces.indexOf(paletteBack.centred)], q.colors.length, n)
    const fit = paletteBack.fit
    if (opaque >= fit.w * fit.h * B_BASE_MIN_OPAQUE) bBase = n.reduce((best, v, c) => (v > n[best] ? c : best), 0)
  }

  // Neighbour-aware relabel, Straighten outlines, then Detail. The smoothing radius is one source
  // pixel, so an upscaled grid smooths over the source's noise, not its own.
  type Pass = (index: Uint8Array, px: Uint8ClampedArray, w: number, h: number, cell: number, c: Cleanup) => void
  const baseRgb = parseHex(settings.shape.baseHex) ?? { r: 255, g: 255, b: 255 }
  // Under a Shape A's clear cells are the base, which prints (#52): Minimum line
  // width sees it as one more color, so a line on it is thickened onto it.
  // Face A's pixels to their own pass's outline: the view pass adds its pair below (#89).
  const outlineOfFaceA = new Map<Uint8ClampedArray, Uint8Array>([[faceApx, silhouette]])
  const lineWidth = (index: Uint8Array, px: Uint8ClampedArray, w: number, h: number, cell: number, c: Cleanup): number => {
    const outline = shaped && c.lineWidth > 0 ? outlineOfFaceA.get(px) : undefined
    if (!outline) return enforceLineWidth(index, w, h, q.colors, c.lineWidth, cell)
    const base = q.colors.length
    for (let p = 0; p < index.length; p++) if (index[p] === NO_MATERIAL && outline[p]) index[p] = base
    const n = enforceLineWidth(index, w, h, [...q.colors, baseRgb], c.lineWidth, cell)
    for (let p = 0; p < index.length; p++) if (index[p] === base) index[p] = NO_MATERIAL
    return n
  }
  const clean: Pass = (index, px, w, h, cell, c) => {
    smoothLabels(index, px, w, h, q.colors, Math.max(w, h) / sourceRes, c.smoothing)
    straightenLabels(index, w, h, q.colors.length, Math.max(w, h) / sourceRes, c.straighten)
    despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes, q.colors)
    // Minimum line width after Detail; what it folds away can leave a speck.
    if (lineWidth(index, px, w, h, cell, c)) despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes, q.colors)
  }
  // Face A with layers merged onto it: each layer's own Edge smoothing and
  // Detail inside its placed area, the topmost's where they overlap (#74), A's
  // everywhere else (#36). Equal values are one pass, as before.
  type Area = { px: Uint8ClampedArray; c: Cleanup }
  const passKey = (c: Cleanup) => `${c.smoothing},${c.straighten},${c.detail},${c.lineWidth}`
  const onFaceA = (pass: Pass, index: Uint8Array, px: Uint8ClampedArray, w: number, h: number, cell: number, areas: Area[]): void => {
    const own = passKey(ca)
    if (areas.every((x) => passKey(x.c) === own)) return pass(index, px, w, h, cell, ca)
    const before = index.slice()
    pass(index, px, w, h, cell, ca)
    const top = new Int16Array(index.length).fill(-1)
    areas.forEach((x, i) => {
      for (let p = 0; p < index.length; p++) if (x.px[4 * p + 3] >= 128) top[p] = i
    })
    const theirs = new Map<string, Uint8Array>()
    for (let p = 0; p < index.length; p++) {
      if (top[p] < 0) continue
      const { c } = areas[top[p]]
      const key = passKey(c)
      if (key === own) continue
      let r = theirs.get(key)
      if (!r) {
        r = before.slice()
        pass(r, px, w, h, cell, c)
        theirs.set(key, r)
      }
      index[p] = r[p]
    }
  }
  const areasOf = (c: Composed): Area[] => c.layers.filter((l) => l.placement === 'merge').map((l) => ({ px: l.placed, c: l.e.cleanup }))
  const mergedArea = areasOf(mesh)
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
    const cleared = keyedClusters(input.printed ?? input.palette, allKeys)
    for (const c of blendsOfCleared(input.palette, cleared, input.paletteLive)) removedSet.add(c)
  }
  let keep: number[] | null = null
  const o = raw.originals
  const loaded: PipelineInput = o ? eachImage({ ...raw, a: o.a, added: o.added }, (img) => bleedEdgesCached(img)) : bled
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
    despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes, q.colors)
    if (lineWidth(index, px, w, h, cell, c)) despeckle(index, w, h, c.detail, cell, Math.max(w, h) / sourceRes, q.colors)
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
  // No finer than the pane shows it (#118): a 2000 px image in a 600 px pane needs no view pass.
  const viewRes = Math.min(VIEW_MAX, sourceRes, input.viewMax ?? Infinity)
  const viewPass = viewRes > settings.resolution && !input.draft
  const faces = (): Pick<ImageResult, 'faceA' | 'faceB'> => ({
    faceA: { width: grid.width, height: grid.height, index: indexA, preview: renderIndexed(indexA, shownColors) },
    faceB: indexB ? { width: grid.width, height: grid.height, index: indexB, preview: renderIndexed(indexB, shownColors) } : null,
  })
  const resultWith = (view: ViewFaces): ImageResult => ({
    palette,
    ...faces(),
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
    bReverse: bLayer?.reverse ?? false,
    placement: bLayer?.placement ?? addedOf(settings).placement,
    mirror: bLayer?.mirror ?? addedOf(settings).mirror,
    placements: Object.fromEntries(mesh.layers.map((l) => [l.e.id, l.placement])),
    layers: Object.fromEntries(
      mesh.layers.map((l) => [l.e.id, { placement: l.placement, mirror: l.mirror, reverse: l.reverse, fit: l.fit, colors: idsUnder(l.placement === 'back' ? indexB : indexA, l.placed) }]),
    ),
    aColors: idsUnder(indexA, null),
    bFit: bLayer?.fit ?? null,
    aAspect: mesh.aSize.height / mesh.aSize.width,
    aFit,
    view,
    elapsedMs: performance.now() - started,
    warnings: [...warnings],
  })
  // The view pass is most of a run on an image larger than the Mesh grid, so
  // the mesh pass's picture goes out first, in fresh buffers (#118).
  if (early && viewPass) {
    const source = input === loaded ? mesh : compose(loaded, settings.resolution, mesh)
    early(
      resultWith({
        width: grid.width,
        height: grid.height,
        a: renderIndexed(indexA, shownColors),
        b: indexB ? renderIndexed(indexB, shownColors) : null,
        sourceA: new Uint8ClampedArray(source.faceApx),
        sourceB: bOf(source) ? new Uint8ClampedArray(bOf(source)!.placed) : null,
        layers: placedOf(source),
        keyed: placedOf(keyedOf(settings.resolution, source)),
        outline: shaped ? edgeOf(mesh.silhouette, grid) : null,
      }),
    )
  }
  const full = viewPass ? compose(input, viewRes, mesh) : mesh
  outlineOfFaceA.set(full.faceApx, full.silhouette)
  const reduce =(px: Uint8ClampedArray, isB: boolean): Uint8Array => {
    if (full === mesh) return isB ? indexB! : indexA
    const index = assignToPalette(px, q.colors)
    const cell = settings.size.widthMm / full.grid.width
    const { width: w, height: h } = full.grid
    if (isB) {
      clean(index, px, w, h, cell, cb)
      removeFrom(index, px, w, h, cell, cb)
    } else {
      const area = areasOf(full)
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
    sourceB: bOf(original) ? new Uint8ClampedArray(bOf(original)!.placed) : null,
    layers: placedOf(original),
    keyed: placedOf(keyedOf(full === mesh ? settings.resolution : viewRes, original)),
    outline: shaped ? edgeOf(full.silhouette, full.grid) : null,
  }
  return resultWith(view)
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
export function suggestColors(a: RawImage, settings: Settings, added: Record<string, RawImage> = {}): number {
  // With the placed layers too (#74): what the images have together, their keys aside like A's.
  const unkeyed = settings.added.map((e) => ({ ...e, cleanup: { ...e.cleanup, transparent: [] } }))
  const palette = (maxColors: number) =>
    runImageStage({
      a,
      added,
      settings: { ...settings, maxColors, removedColors: [], transparent: [], added: unkeyed },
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
