import { DEFAULT_ADDED, DEFAULT_SETTINGS, addedOf, newLayerId, withAdded, type AddedImage, type RawImage, type Settings } from './types'
import { alphaBox } from './compose'

/**
 * The .scproj file: one JSON document with both source images embedded, so a
 * project travels as a single file and never points at images that moved.
 *
 * Opening a file is a trust boundary — it may be old, hand-edited or not a
 * project at all — so parsing validates the shape and merges settings over
 * the defaults, which also lets files from older versions keep opening.
 */

/** 2 (#74): `settings.added` and `images.added` lists in place of v1's
 *  `settings.secondary` and `images.b`, so an older app refuses them rather than drop B. */
export const PROJECT_VERSION = 2

export interface ProjectImage {
  name: string
  bytes: Uint8Array
}

export interface Project {
  name: string
  settings: Settings
  overrides: Record<number, string>
  /** each goes with the `settings.added` entry of its id (#74) */
  images: { a: ProjectImage | null; added: (ProjectImage & { id: string })[] }
  /** saved before #72, when B was placed on A's whole canvas: see `fromCanvasFace` */
  faceFromCanvas?: boolean
}

/**
 * Before #72 the face was A's whole canvas; since, it is A's printed part
 * (`alphaBox`). B's transform is mm from the face's centre and its scale is
 * of a fit into the face, so on a padded A a project from then would open
 * with B moved and resized against the art (#97). This rewrites it so B sits
 * where it did relative to the art. A layer on A's very canvas is cut to A's
 * box either way, so only its offset changes. Not with a Shape (its face is
 * the shape) nor on the back face, where B is mostly locked to Auto and its
 * transform unused. Uses A's own alpha: a box cut by A's transparent colors
 * is not followed.
 */
export function fromCanvasFace(settings: Settings, a: RawImage, b: { width: number; height: number }): Settings {
  const s = addedOf(settings)
  if (settings.shape.kind !== 'image' || s.placement === 'back') return settings
  const box = alphaBox(a)
  const [wc, hc, wb, hb] = [a.width, a.height, box.x1 - box.x0, box.y1 - box.y0]
  if (wb === wc && hb === hc) return settings
  const oldMm = settings.size.widthMm / wc // per pixel of A, then and now
  const newMm = settings.size.widthMm / wb
  const layer = b.width === wc && b.height === hc
  const dx = layer ? 0 : (box.x0 + box.x1) / 2 - wc / 2
  const dy = layer ? 0 : (box.y0 + box.y1) / 2 - hc / 2
  const t = s.transform
  const fit = (w: number, h: number) => Math.min(w / b.width, h / b.height)
  const transform = {
    ...t,
    xMm: (t.xMm / oldMm - dx) * newMm,
    yMm: (t.yMm / oldMm - dy) * newMm,
    scale: layer ? t.scale : (t.scale * fit(wc, hc)) / fit(wb, hb),
  }
  return { ...settings, added: withAdded(settings, 0, { transform }) }
}

interface FileImage {
  name: string
  /** base64 of the original file */
  data: string
}

function toBase64(bytes: Uint8Array): string {
  let s = ''
  // Chunked: fromCharCode over a whole image overflows the argument limit.
  for (let i = 0; i < bytes.length; i += 0x8000) {
    s += String.fromCharCode(...bytes.subarray(i, i + 0x8000))
  }
  return btoa(s)
}

function fromBase64(data: string): Uint8Array {
  const s = atob(data)
  const out = new Uint8Array(s.length)
  for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i)
  return out
}

export function buildProject(p: Project): string {
  const image = (img: ProjectImage | null): FileImage | null =>
    img && { name: img.name, data: toBase64(img.bytes) }
  return JSON.stringify({
    app: 'StratumChroma',
    version: PROJECT_VERSION,
    name: p.name,
    settings: p.settings,
    overrides: p.overrides,
    // Each names its settings entry (#74); the app saves them in layer order, as 2a pairs them by position.
    images: { a: image(p.images.a), added: p.images.added.map((x) => ({ id: x.id, ...image(x) })) },
  })
}

const isObject = (v: unknown): v is Record<string, unknown> =>
  typeof v === 'object' && v !== null && !Array.isArray(v)

const isHex = (v: unknown): boolean => typeof v === 'string' && /^#[0-9a-f]{6}$/i.test(v)

/** The values a setting may hold, by key: side A's clean-up shares its names with B's. */
const ENUMS: Record<string, readonly string[]> = {
  placement: ['none', 'merge', 'back'],
  mirror: ['none', 'horizontal', 'vertical'],
  noiseMethod: ['bilateral', 'guided', 'median'],
  kind: ['image', 'rect', 'rounded-rect', 'circle', 'hexagon', 'tag'],
  fit: ['cover', 'contain'],
  edge: ['left', 'right', 'top', 'bottom'],
}

/** The UI's own limits. Only a floor for sizes: a linked Height is derived, so it can pass its field's maximum. */
const RANGES: Record<string, readonly [number, number]> = {
  maxColors: [2, 16],
  mergeDE: [0, 20],
  contrast: [0, 100],
  noise: [0, 100],
  sharpen: [0, 100],
  regions: [0, 20],
  smoothing: [0, 100],
  straighten: [0, 100],
  detail: [0, 100],
  lineWidth: [0, 1.2],
  mergeOpacity: [0, 100],
  resolution: [128, 2048],
  widthMm: [Number.MIN_VALUE, Infinity],
  heightMm: [Number.MIN_VALUE, Infinity],
  slabMm: [Number.MIN_VALUE, Infinity],
  layerHeight: [Number.MIN_VALUE, Infinity],
  scale: [Number.MIN_VALUE, Infinity],
  baseThickness: [0, Infinity],
  thicknessMm: [0, Infinity],
  cornerMm: [0, Infinity],
  diameterMm: [0, Infinity],
  insetMm: [0, Infinity],
}

/** One saved value, or the default when it isn't one this setting can hold. */
function checked(key: string, def: unknown, v: unknown): unknown {
  if (Array.isArray(def)) return Array.isArray(v) ? v.filter(key === 'transparent' ? isHex : Number.isFinite) : []
  if (isObject(def)) return overDefaults(def, v)
  if (def === null) return Number.isFinite(v) ? v : null // backing.colorIndex
  if (typeof v !== typeof def) return def
  if (typeof v === 'number') {
    const [lo, hi] = RANGES[key] ?? [-Infinity, Infinity]
    return Number.isFinite(v) && v >= lo && v <= hi ? v : def
  }
  if (typeof v === 'string' && ENUMS[key] && !ENUMS[key].includes(v)) return def
  return v
}

/** Every key of `def`, checked against the saved value at every depth; keys it doesn't have are dropped. */
function overDefaults(def: Record<string, unknown>, saved: unknown): Record<string, unknown> {
  const from = isObject(saved) ? saved : {}
  return Object.fromEntries(Object.entries(def).map(([key, d]) => [key, checked(key, d, from[key])]))
}

function mergeSettings(saved: unknown): Settings {
  if (!isObject(saved)) return DEFAULT_SETTINGS
  const out = overDefaults(DEFAULT_SETTINGS as unknown as Record<string, unknown>, saved) as unknown as Settings
  // Projects from before SVG mode (#9) were made as 3D models.
  if (saved.mode !== 'svg' && saved.mode !== '3d') out.mode = '3d'
  // A Shape is a solid base from #52 on, older shaped projects included; its color must be a hex.
  if (!isHex(out.shape.baseHex)) out.shape.baseHex = DEFAULT_SETTINGS.shape.baseHex
  // A Shape's height lived on the shape before #72.
  const oldH = isObject(saved.shape) ? saved.shape.heightMm : undefined
  if (!(isObject(saved.size) && typeof saved.size.heightMm === 'number') && typeof oldH === 'number' && oldH > 0) out.size.heightMm = oldH
  return out
}

/** Throws with a message fit to show the user. */
export function parseProject(text: string, fileName: string): Project {
  const bad = new Error(`Couldn't open ${fileName}. It isn't a StratumChroma project.`)
  let doc: unknown
  try {
    doc = JSON.parse(text)
  } catch {
    throw bad
  }
  if (!isObject(doc) || doc.app !== 'StratumChroma' || typeof doc.version !== 'number') throw bad
  if (doc.version > PROJECT_VERSION) {
    throw new Error(`${fileName} was saved by a newer StratumChroma. Update the app to open it.`)
  }
  const images = isObject(doc.images) ? doc.images : {}
  const image = (v: unknown): ProjectImage | null => {
    if (!isObject(v) || typeof v.name !== 'string' || typeof v.data !== 'string') return null
    try {
      return { name: v.name, bytes: fromBase64(v.data) }
    } catch {
      return null
    }
  }
  const a = image(images.a)
  if (!a) throw bad
  const overrides: Record<number, string> = {}
  if (isObject(doc.overrides)) {
    for (const [k, v] of Object.entries(doc.overrides)) {
      if (typeof v === 'string' && isHex(v)) overrides[Number(k)] = v
    }
  }
  // An entry per added image that decodes, each checked like any setting; v1 had one, as `secondary` and `images.b` (#74).
  const saved = isObject(doc.settings) ? doc.settings : {}
  const entries: unknown[] = Array.isArray(saved.added) ? saved.added : [saved.secondary]
  const settings: Settings = { ...mergeSettings(doc.settings), added: [] }
  const added: Project['images']['added'] = []
  const files: unknown[] = Array.isArray(images.added) ? images.added : [images.b]
  const idOf = (v: unknown) => (isObject(v) && typeof v.id === 'string' ? v.id : '')
  // Each image names its entry since 2b (#74); one without (v1, 2a) pairs by position. In layer order.
  const pairs = files
    .map((f, i) => {
      const at = idOf(f) ? entries.findIndex((x) => idOf(x) === idOf(f)) : -1
      return { img: image(f), id: idOf(f), at: at >= 0 ? at : i }
    })
    .sort((x, y) => x.at - y.at)
  for (const { img, id, at } of pairs) {
    if (!img) continue
    const e = overDefaults(DEFAULT_ADDED as unknown as Record<string, unknown>, entries[at]) as unknown as AddedImage
    if (!e.id) e.id = id
    // A missing or repeated id gets a fresh one; 'a' is the base's name.
    if (!e.id || e.id === 'a' || settings.added.some((x) => x.id === e.id)) e.id = newLayerId([...settings.added, ...pairs].map((x) => x.id).concat(entries.map(idOf)))
    added.push({ ...img, id: e.id })
    settings.added.push(e)
  }
  return {
    name: typeof doc.name === 'string' && doc.name ? doc.name : 'untitled',
    settings,
    overrides,
    images: { a, added },
    // Size's link came with #72, so a file without it placed B on A's canvas.
    faceFromCanvas: !(isObject(doc.settings) && isObject(doc.settings.size) && 'linked' in doc.settings.size),
  }
}
