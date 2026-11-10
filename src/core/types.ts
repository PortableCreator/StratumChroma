/** Shared types for the StratumChroma image -> multicolor 3MF pipeline. */

export type Side = 'a' | 'b'

/** Where the secondary image goes. Merge composites it onto the front before
 *  color reduction; back puts it on the reverse of the slab. */
/** `none`: added but not placed yet, so it is in the image preview only (#25). */
export type Placement = 'none' | 'merge' | 'back'

/** Mirror applies to the back face only (SegmentedControl README). */
export type Mirror = 'none' | 'horizontal' | 'vertical'

/** Noise reduction's filter (#142): bilateral for soft noise and grain, guided the same without halos, median for specks. */
export type NoiseMethod = 'bilateral' | 'guided' | 'median'

export interface RGB {
  r: number
  g: number
  b: number
}

/** Raw decoded pixels, RGBA, 8 bits per channel. */
export interface RawImage {
  width: number
  height: number
  /** length = width * height * 4 */
  data: Uint8ClampedArray
}

export interface PaletteEntry {
  /** index into the palette, stable across a run */
  index: number
  rgb: RGB
  hex: string
  /** 0..1 share of material-bearing pixels */
  coverage: number
  /** filament slot, 1-based; T1, T2, ... */
  slot: number
  /** user override of the extracted color, if any */
  overridden: boolean
  /** the cluster's own color, before any override: what a transparent key matches (#38) */
  center: string
  /** the Shape's base color (#52): never clustered, removed or made transparent */
  base?: true
  /** the cluster ids printing as this one hex, when there are several (#56):
   *  removing or clearing the row applies to all of them */
  members?: number[]
}

export interface DepthBand {
  /** palette index this band prints in */
  colorIndex: number
  /** 1-based layer at which this filament starts */
  startLayer: number
  startMm: number
  /** how many layers thick this band is */
  layers: number
  thicknessMm: number
}

export interface LayerPlan {
  layerHeight: number
  baseThickness: number
  baseLayers: number
  /** bottom to top; bands[0] is the base color */
  bands: DepthBand[]
  totalLayers: number
  totalMm: number
  /** human-readable filament swap list for the slicer */
  swaps: string[]
}

export interface DepthSettings {
  enabled: boolean
  baseThickness: number
  layerHeight: number
  /** palette indices, bottom to top; defaults dark -> light */
  order: number[]
  /** layers per band, parallel to `order`; order[0] is the base */
  bandLayers: number[]
}

/**
 * Where an added image sits over the base, in millimetres so it survives a
 * change of mesh grid or model width. Image axes: +x right, +y down, from the
 * centre; rotation in degrees, clockwise on screen. Identity is the old
 * behaviour, centred and letterboxed. Stored in the image's own (unmirrored)
 * frame; the back-face mirror is applied afterwards.
 */
export interface Transform {
  xMm: number
  yMm: number
  /** 1 = fitted inside the grid */
  scale: number
  rotationDeg: number
}

export const IDENTITY_TRANSFORM: Transform = { xMm: 0, yMm: 0, scale: 1, rotationDeg: 0 }

/** One image's clean-up (#36). Side A's are the top-level Settings fields, so
 *  older projects load unchanged; side B's are `added[0].cleanup`. */
export interface Cleanup {
  contrast: number
  noise: number
  noiseMethod: NoiseMethod
  sharpen: number
  regions: number
  smoothing: number
  straighten: number
  detail: number
  /** mm, 0 is off: thinner features are thickened or removed (#15) */
  lineWidth: number
  /** colors made clear in this image (#38), as hex: source pixels within
   *  TRANSPARENT_DE of one become transparent before anything else */
  transparent: string[]
  /** the keys clear only what connects to the image's border (#55): a
   *  checker baked into a JPG, not artwork of the same color inside it */
  backgroundOnly: boolean
}

/** What a newly added image starts with. */
export const DEFAULT_CLEANUP: Cleanup = { contrast: 0, noise: 0, noiseMethod: 'bilateral', sharpen: 0, regions: 0, smoothing: 50, straighten: 0, detail: 50, lineWidth: 0, transparent: [], backgroundOnly: false }

export interface SecondarySettings {
  placement: Placement
  mirror: Mirror
  /** 0..100, only used by merge */
  mergeOpacity: number
  transform: Transform
  /** image B's own clean-up sliders */
  cleanup: Cleanup
}

/** One added image's settings (#74): image B is `added[0]`. The list is the
 *  layer order, bottom to top over A; images are keyed by `id`, so reordering
 *  the list (an undo step) moves no pixels. */
export interface AddedImage extends SecondarySettings {
  /** short and unique within the project (`newLayerId`); never 'a', the base's name */
  id: string
}

/** What an absent added image reads as: what `secondary` held before #74. */
export const DEFAULT_ADDED: AddedImage = {
  id: '',
  placement: 'merge',
  mirror: 'horizontal',
  mergeOpacity: 100,
  transform: IDENTITY_TRANSFORM,
  cleanup: DEFAULT_CLEANUP,
}

/** `image` = side A's alpha is the outline, as before shapes existed; any
 *  other kind is a solid base in its own color, with A painted on it (#52). */
export type ShapeKind = 'image' | 'rect' | 'rounded-rect' | 'circle' | 'hexagon' | 'tag'
export type Edge = 'left' | 'right' | 'top' | 'bottom'

export interface ShapeSettings {
  kind: ShapeKind
  /** rounded-rect and tag corners */
  cornerMm: number
  /** how side A sits in the shape: crop to fill, or letterbox */
  fit: 'cover' | 'contain'
  /** the base's color (#52): the shape is solid, and this shows wherever A
   *  and B leave it clear */
  baseHex: string
  /** where A sits on the base, as B's transform; identity is fitted and centred */
  transform: Transform
  hole: {
    enabled: boolean
    diameterMm: number
    /** from the chosen edge to the hole's centre */
    insetMm: number
    edge: Edge
  }
}

export interface SizeSettings {
  /** model width in mm */
  widthMm: number
  /** model height in mm (#72). Linked, it is derived where the size has an
   *  aspect of its own: image A's printed part without a Shape, a circle or
   *  hexagon; a rect, rounded rect or tag keeps it and scales it with Width. */
  heightMm: number
  /** Width and Height move together; unlinked, A is stretched to W x H */
  linked: boolean
  /** total slab thickness in mm, flat (non-depth) mode */
  slabMm: number
}

/**
 * With a single image, the reverse of the slab would otherwise show the
 * artwork mirrored. A backing lays one blank color across the whole back
 * instead, and the artwork sits on top of it.
 *
 * It does not apply when side B is on the back face (B owns that side), nor
 * in depth mode (the base band already covers the whole footprint).
 */
export interface BackingSettings {
  enabled: boolean
  /** palette index, or null to follow the highest-coverage color */
  colorIndex: number | null
  thicknessMm: number
}

/** What the project makes (#9): color-separated SVG for a slicer, or a 3D model. */
export type OutputMode = 'svg' | '3d'

export interface Settings {
  /** svg (the default) or 3d; in svg no mesh is built, and depth and the back face do not apply */
  mode: OutputMode
  /** side A's transparent colors (#38); B's are added[0].cleanup.transparent */
  transparent: string[]
  /** side A's Background only (#55); B's is added[0].cleanup.backgroundOnly */
  backgroundOnly: boolean
  /** 2..16, default 6 */
  maxColors: number
  /**
   * Palette entries the user dropped. Their pixels are repainted with the
   * nearest colour that is still in, which is how a palette gets down to the
   * printer's slot count without re-running the reduction at a lower k.
   *
   * These are raw cluster ids, so they are cleared whenever the clustering
   * changes — a new image, or a different Max colors.
   */
  removedColors: number[]
  /**
   * 0..20, default 8 (≈ ΔE). Palette colors closer than this merge into one.
   * Changes the clustering, so it clears removedColors like Max colors does.
   */
  mergeDE: number
  /**
   * 0..100, 0 is off. Local contrast (#16): CLAHE on the source's lightness,
   * so close shades get their own color; the printed colors stay the
   * unenhanced image's. Changes the clustering, so it clears removedColors.
   */
  contrast: number
  /**
   * 0..100, 0 is off. Edge-preserving noise reduction (OpenCV's bilateral
   * filter) on the source before anything else, so JPG noise never reaches
   * the palette. Changes the clustering, so it clears removedColors.
   */
  noise: number
  /** Noise reduction's filter (#142); the level stays the strength. Clears removedColors while noise is on. */
  noiseMethod: NoiseMethod
  /**
   * 0..100, 0 is off. Unsharp mask after noise reduction (sharpen), so soft
   * edges' blends don't become colors; the printed colors stay the source's.
   * Changes the clustering, so it clears removedColors.
   */
  sharpen: number
  /**
   * 0..20 (≈ ΔE), default 0 (off). Before the palette is chosen, each region between
   * the image's edges is flattened to its mean (flattenRegions), so colors
   * split at edges, not in the middle of shading. Changes the clustering, so
   * it clears removedColors like Max colors does. Opt-in: it needs spare
   * colors (on Icon.jpg the rocket's crease is whole from 8), at 6 it can lose
   * an edge it would otherwise keep, and two close greens with a soft edge
   * between them can merge.
   */
  regions: number
  /** 0..100, default 50. How hard boundaries follow their neighbours over the noise; 0 is off. */
  smoothing: number
  /** 0..100, default 0 (off). Simplifies each color's outline to within 2 source pixels at 100 (#18). */
  straighten: number
  /** 0..100, default 50. Low merges small specks, high keeps small islands. */
  detail: number
  /** 0..1.2 mm, default 0 (off). Features narrower than this are thickened or removed (enforceLineWidth). */
  lineWidth: number
  /** the added images (#74), one entry per image loaded besides A: B is added[0] */
  added: AddedImage[]
  depth: DepthSettings
  size: SizeSettings
  shape: ShapeSettings
  backing: BackingSettings
  /** working grid: longest edge in pixels */
  resolution: number
  /** ruler guides (#65), in mm from the face's centre as each pane shows it,
   *  y down: snap targets for a placement drag. Display only. */
  guides: { xs: number[]; ys: number[] }
}

/** Indexed color map over the working grid. 255 = no material (alpha hole). */
export const NO_MATERIAL = 255

export interface BoundsMm {
  x: number
  y: number
  z: number
}

/** An image in the UI (#74): 'a' is the base, else an added image's id; 'b' is
 *  kept as a name for the first added image. */
export type ImageKey = string

/** Where `id` goes in the layer list when dropped above row `over` ('a' is the base's row, just above it is
 *  index 0), or null when it would not move. The list is back to front; the rows show it front first. */
export function dropIndex(order: string[], id: string, over: string): number | null {
  const from = order.indexOf(id)
  if (from < 0) return null
  const j = over === 'a' ? -1 : order.indexOf(over)
  if (over !== 'a' && j < 0) return null
  // Above row j is just in front of it: j + 1 in the list, one less once `id` is taken out from below.
  const to = from <= j ? j : j + 1
  return to === from ? null : to
}

/** An added image's letter, from its id (#79): L1 is B, L2 is C, …, so moving a
 *  layer never renames it. A is the base's. */
export function letterOfId(id: string): string {
  const n = /^L(\d+)$/.exec(id)
  return n && Number(n[1]) <= 25 ? String.fromCharCode(65 + Number(n[1])) : '?'
}

/** The added image `key` names: 'b' is the first, else by id. */
export function layerOf(s: Settings, key: ImageKey): AddedImage | undefined {
  return key === 'b' ? s.added[0] : s.added.find((e) => e.id === key)
}

export function cleanupOf(s: Settings, side: ImageKey): Cleanup {
  return side === 'a'
    ? { contrast: s.contrast, noise: s.noise, noiseMethod: s.noiseMethod, sharpen: s.sharpen, regions: s.regions, smoothing: s.smoothing, straighten: s.straighten, detail: s.detail, lineWidth: s.lineWidth, transparent: s.transparent, backgroundOnly: s.backgroundOnly }
    : (layerOf(s, side) ?? DEFAULT_ADDED).cleanup
}

/** Added image `i`, or the defaults while there is none. */
export function addedOf(s: Settings, i = 0): AddedImage {
  return s.added[i] ?? DEFAULT_ADDED
}

/** A layer id not in `taken` (#74): the lowest free `L<n>`. */
export function newLayerId(taken: Iterable<string>): string {
  const used = new Set(taken)
  for (let n = 1; ; n++) if (!used.has(`L${n}`)) return `L${n}`
}

/** Each added image's placement as asked, with one back face (#74): a 'back'
 *  after the first is merged. */
export function askedPlacements(s: Settings): Placement[] {
  let back = false
  return s.added.map((e) => {
    if (e.placement !== 'back') return e.placement
    if (back) return 'merge'
    back = true
    return 'back'
  })
}

/** The added list with entry `i` patched; the same list when nothing changes
 *  (or there is no entry `i`), so a no-op patch is no edit (#96). */
export function withAdded(s: Settings, i: number, patch: Partial<AddedImage>): AddedImage[] {
  const e = s.added[i]
  if (!e || Object.entries(patch).every(([k, v]) => e[k as keyof AddedImage] === v)) return s.added
  return s.added.map((x, j) => (j === i ? { ...x, ...patch } : x))
}

export const DEFAULT_SETTINGS: Settings = {
  mode: 'svg',
  transparent: [],
  backgroundOnly: false,
  maxColors: 6,
  removedColors: [],
  mergeDE: 8,
  contrast: 0,
  noise: 0,
  noiseMethod: 'bilateral',
  sharpen: 0,
  regions: 0,
  smoothing: 50,
  straighten: 0,
  detail: 50,
  lineWidth: 0,
  added: [],
  depth: { enabled: false, baseThickness: 0.48, layerHeight: 0.08, order: [], bandLayers: [] },
  size: { widthMm: 80, heightMm: 50, linked: true, slabMm: 2.4 },
  shape: {
    kind: 'image',
    cornerMm: 6,
    fit: 'contain',
    baseHex: '#FFFFFF',
    transform: IDENTITY_TRANSFORM,
    hole: { enabled: false, diameterMm: 4, insetMm: 6, edge: 'left' },
  },
  backing: { enabled: true, colorIndex: null, thicknessMm: 1.2 },
  resolution: 1024,
  guides: { xs: [], ys: [] },
}
