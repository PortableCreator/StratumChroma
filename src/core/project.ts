import { DEFAULT_SETTINGS, type Settings, type Side } from './types'

/**
 * The .scproj file: one JSON document with both source images embedded, so a
 * project travels as a single file and never points at images that moved.
 *
 * Opening a file is a trust boundary — it may be old, hand-edited or not a
 * project at all — so parsing validates the shape and merges settings over
 * the defaults, which also lets files from older versions keep opening.
 */

export const PROJECT_VERSION = 1

export interface ProjectImage {
  name: string
  bytes: Uint8Array
}

export interface Project {
  name: string
  settings: Settings
  overrides: Record<number, string>
  images: Record<Side, ProjectImage | null>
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
    images: { a: image(p.images.a), b: image(p.images.b) },
  })
}

const isObject = (v: unknown): v is Record<string, unknown> =>
  typeof v === 'object' && v !== null && !Array.isArray(v)

/** Saved settings over the defaults, one level deep for the grouped ones. */
function mergeSettings(saved: unknown): Settings {
  if (!isObject(saved)) return DEFAULT_SETTINGS
  const out: Record<string, unknown> = { ...DEFAULT_SETTINGS }
  for (const [key, def] of Object.entries(DEFAULT_SETTINGS)) {
    const v = saved[key]
    if (v === undefined) continue
    if (isObject(def) && !Array.isArray(def)) {
      if (!isObject(v)) continue
      const merged: Record<string, unknown> = { ...def, ...v }
      // one more level for shape.hole and secondary.transform
      for (const [k2, d2] of Object.entries(def)) {
        if (isObject(d2)) merged[k2] = isObject(v[k2]) ? { ...d2, ...v[k2] } : d2
      }
      out[key] = merged
    } else if (typeof v === typeof def || (def === null && typeof v === 'number')) {
      out[key] = v
    }
  }
  // Projects from before SVG mode (#9) were made as 3D models.
  if (saved.mode !== 'svg' && saved.mode !== '3d') out.mode = '3d'
  // A Shape is a solid base from #52 on, older shaped projects included; its color must be a hex.
  // Guides are mm offsets; drop anything else a hand-edited file holds.
  const g = out.guides as Settings['guides']
  const mm = (v: unknown) => (Array.isArray(v) ? v.filter((n): n is number => Number.isFinite(n)) : [])
  out.guides = { xs: mm(g.xs), ys: mm(g.ys) }
  const shape = out.shape as Settings['shape'] & { heightMm?: unknown }
  // A Shape's height lived on the shape before #72.
  const oldH = isObject(saved.shape) ? saved.shape.heightMm : undefined
  const size = { ...(out.size as Settings['size']) }
  out.size = size
  if (!(isObject(saved.size) && typeof saved.size.heightMm === 'number') && typeof oldH === 'number') size.heightMm = oldH
  delete shape.heightMm
  if (typeof shape.baseHex !== 'string' || !/^#[0-9a-f]{6}$/i.test(shape.baseHex)) shape.baseHex = DEFAULT_SETTINGS.shape.baseHex
  return out as unknown as Settings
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
      if (typeof v === 'string' && /^#[0-9a-f]{6}$/i.test(v)) overrides[Number(k)] = v
    }
  }
  return {
    name: typeof doc.name === 'string' && doc.name ? doc.name : 'untitled',
    settings: mergeSettings(doc.settings),
    overrides,
    images: { a, b: image(images.b) },
  }
}
