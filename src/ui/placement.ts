/** Placing an image on its face (#59): the box, a drag as a new transform, and
 *  its snap guides, shared by the model gizmo and the image preview's. */
import { placedFrom } from '../core/pipeline'
import { boxLines, snapAngle, snapBox, type Box, type SnapLine } from '../core/snap'
import { layerOf, letterOfId, withAdded, type ImageKey, type Mirror, type Transform } from '../core/types'
import { useApp } from '../state/store'

/** What the placement gizmo needs, refreshed every React render. */
export interface Placement {
  /** whose transform it is: an added image's (by id, #74), or A's ('a') on a Shape's base (#52) */
  side: ImageKey
  /** its letter, for labels */
  letter: string
  fit: { w: number; h: number }
  transform: Transform
  mirror: Mirror
  /** z of the face B lands on: the top for Merge, 0 for the back face */
  zFace: number
  /** model width / height in mm, and the grid they are cut into */
  W: number
  H: number
  gw: number
  gh: number
  onChange(t: Transform): void
  /** snap targets on the face, in mm from its centre, y down (#59) */
  lines: { xs: SnapLine[]; ys: SnapLine[] }
}

export const NO_LINES = { xs: [], ys: [] }
/** How near, on screen, a drag snaps. */
export const SNAP_PX = 6

/** What the guides show: lines in mm from the face's centre, and a label. */
export interface Guides {
  x: number | null
  y: number | null
  label: string
}

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v))
const round = (v: number, k: number) => Math.round(v * k) / k
const wrapDeg = (d: number) => ((((d + 180) % 360) + 360) % 360) - 180

/** The placed box on the face, in grid pixels (y down), mirror applied. */
export function displayBox(p: Placement) {
  const hflip = p.mirror === 'horizontal'
  const vflip = p.mirror === 'vertical'
  const at = placedFrom(p.transform, p.fit, { width: p.gw, height: p.gh }, p.W)
  const cx = hflip ? p.gw - at.cx : at.cx
  const cy = vflip ? p.gh - at.cy : at.cy
  const rad = ((hflip || vflip ? -at.rotationDeg : at.rotationDeg) * Math.PI) / 180
  const cos = Math.cos(rad)
  const sin = Math.sin(rad)
  /** local box offset -> grid point */
  const pt = (u: number, v: number) => ({ x: cx + u * cos - v * sin, y: cy + u * sin + v * cos })
  return { cx, cy, w: at.w, h: at.h, pt, hflip, vflip }
}

/** The placed box's bounds on the face, in mm from its centre, y down. */
export function boxMm(p: Placement): Box {
  const b = displayBox(p)
  const pts = [
    [-1, -1],
    [1, -1],
    [1, 1],
    [-1, 1],
  ].map(([u, v]) => b.pt((u * b.w) / 2, (v * b.h) / 2))
  const cell = p.W / p.gw
  const xs = pts.map((q) => q.x * cell - p.W / 2)
  const ys = pts.map((q) => q.y * cell - p.H / 2)
  return { x0: Math.min(...xs), x1: Math.max(...xs), y0: Math.min(...ys), y1: Math.max(...ys) }
}

type AppState = ReturnType<typeof useApp.getState>

/** What a drag on `p` can snap to: the face's edges and centre (the shape,
 *  or A's outline box), every other image on the same face (#74), and a
 *  Shape's ring hole. */
export function snapLines(p: Placement, settings: AppState['settings'], result: AppState['result']): Placement['lines'] {
  // shortcut: without a Shape this is the face's box, not the silhouette's own
  // bounds (the UI has no index map); use those if a transparent margin matters.
  const face = (half: number): SnapLine[] => [
    { at: -half, name: 'edge' },
    { at: 0, name: 'centered' },
    { at: half, name: 'edge' },
  ]
  const xs = face(p.W / 2)
  const ys = face(p.H / 2)
  if (!result) return { xs, ys }
  // The other images on this face: the back face holds one, so only the front has others.
  const others: Placement[] = []
  if (p.zFace > 0) {
    if (p.side !== 'a' && result.aFit) others.push({ ...p, side: 'a', letter: 'A', fit: result.aFit, transform: settings.shape.transform, mirror: 'none' })
    settings.added.forEach((e) => {
      const info = result.layers[e.id]
      if (e.id === p.side || !info?.fit || info.placement !== 'merge' || info.reverse) return
      others.push({ ...p, side: e.id, letter: letterOfId(e.id), fit: info.fit, transform: e.transform, mirror: 'none' })
    })
  }
  for (const other of others) {
    const o = boxMm(other)
    const name = other.letter + "'s"
    xs.push(...boxLines(o.x0, o.x1, name))
    ys.push(...boxLines(o.y0, o.y1, name))
  }
  // Ruler guides (#65), only while the rulers show them.
  if (useApp.getState().rulers) {
    xs.push(...settings.guides.xs.map((at) => ({ at, name: 'guide' })))
    ys.push(...settings.guides.ys.map((at) => ({ at, name: 'guide' })))
  }
  const { hole } = settings.shape
  if (result.aFit && hole.enabled) {
    const bx = p.W / 2
    const by = p.H / 2
    // As shapeMask places it.
    xs.push({ at: hole.edge === 'left' ? -bx + hole.insetMm : hole.edge === 'right' ? bx - hole.insetMm : 0, name: 'hole' })
    ys.push({ at: hole.edge === 'top' ? -by + hole.insetMm : hole.edge === 'bottom' ? by - hole.insetMm : 0, name: 'hole' })
  }
  return { xs, ys }
}

/** Snap a dragged transform to the face's lines, within `tol` mm (#59). */
export function snapTransform(p: Placement, mode: DragMode, t: Transform, tol: number): { t: Transform; guides: Guides | null } {
  if (mode === 'rotate') {
    const deg = snapAngle(t.rotationDeg)
    // No label: the Rotation field shows the angle.
    return { t: { ...t, rotationDeg: deg }, guides: null }
  }
  const box = boxMm({ ...p, transform: t })
  if (mode === 'scale') {
    // Where the box exactly fits the face's width or height.
    const w = box.x1 - box.x0
    const h = box.y1 - box.y0
    const fits = [
      { d: Math.abs(w - p.W), k: p.W / w, label: 'fits the width' },
      { d: Math.abs(h - p.H), k: p.H / h, label: 'fits the height' },
    ].filter((f) => f.d <= 2 * tol)
    if (!fits.length) return { t, guides: null }
    const f = fits.reduce((m, x) => (x.d < m.d ? x : m))
    return { t: { ...t, scale: Math.round(t.scale * f.k * 1000) / 1000 }, guides: { x: null, y: null, label: `Scale ${f.label}` } }
  }
  const s = snapBox(box, p.lines.xs, p.lines.ys, tol)
  if (!s.x && !s.y) return { t, guides: null }
  // Back to the stored transform: the mirror is applied after it.
  const dx = s.x?.d ?? 0
  const dy = s.y?.d ?? 0
  const next = {
    ...t,
    xMm: Math.round((t.xMm + (p.mirror === 'horizontal' ? -dx : dx)) * 1000) / 1000,
    yMm: Math.round((t.yMm + (p.mirror === 'vertical' ? -dy : dy)) * 1000) / 1000,
  }
  // No label: the guide lines and the X / Y fields already say where it is.
  return { t: next, guides: { x: s.x?.line.at ?? null, y: s.y?.line.at ?? null, label: '' } }
}

/** The image `key` moves on its face, or null: an added image placed on the
 *  model and not locked to the base's reverse (#74), or A only on a Shape's
 *  base (#52), where it is a facepaint. */
export function placementOf(
  key: ImageKey,
  result: AppState['result'],
  settings: AppState['settings'],
  patchSettings: AppState['patchSettings'],
): Placement | null {
  if (!result) return null
  const face = { W: result.bounds.x, H: result.bounds.y, gw: result.faceA.width, gh: result.faceA.height, lines: NO_LINES }
  let p: Placement | null = null
  if (key === 'a') {
    if (result.aFit)
      p = {
        ...face,
        side: 'a',
        letter: 'A',
        fit: result.aFit,
        transform: settings.shape.transform,
        mirror: 'none',
        zFace: result.bounds.z,
        onChange: (transform) => patchSettings({ shape: { ...useApp.getState().settings.shape, transform } }),
      }
  } else {
    const e = layerOf(settings, key)
    const info = e && result.layers[e.id]
    if (e && info?.fit && !info.reverse && info.placement !== 'none') {
      const id = e.id
      const back = info.placement === 'back'
      p = {
        ...face,
        side: id,
        letter: letterOfId(id),
        fit: info.fit,
        transform: e.transform,
        mirror: back ? info.mirror : 'none',
        zFace: back ? 0 : result.bounds.z,
        onChange: (transform) => {
          const s = useApp.getState().settings
          patchSettings({ added: withAdded(s, s.added.findIndex((x) => x.id === id), { transform }) })
        },
      }
    }
  }
  if (p) p.lines = snapLines(p, settings, result)
  return p
}

export type DragMode = 'move' | 'scale' | 'rotate'

/** A drag on the face, in grid pixels, as a new stored transform. */
export function dragTo(p: Placement, mode: DragMode, from: { x: number; y: number }, to: { x: number; y: number }, t0: Transform): Transform {
  const b = displayBox({ ...p, transform: t0 })
  const cell = p.W / p.gw
  if (mode === 'move') {
    const dx = to.x - from.x
    const dy = to.y - from.y
    return {
      ...t0,
      xMm: round(t0.xMm + (b.hflip ? -dx : dx) * cell, 10),
      yMm: round(t0.yMm + (b.vflip ? -dy : dy) * cell, 10),
    }
  }
  if (mode === 'scale') {
    const r0 = Math.hypot(from.x - b.cx, from.y - b.cy) || 1
    const r1 = Math.hypot(to.x - b.cx, to.y - b.cy)
    return { ...t0, scale: round(clamp(t0.scale * (r1 / r0), 0.05, 20), 1000) }
  }
  const a0 = Math.atan2(from.y - b.cy, from.x - b.cx)
  const a1 = Math.atan2(to.y - b.cy, to.x - b.cx)
  const delta = ((a1 - a0) * 180) / Math.PI
  return { ...t0, rotationDeg: round(wrapDeg(t0.rotationDeg + (b.hflip || b.vflip ? -delta : delta)), 10) }
}

/** Under the box if it fits in the picture, else over it, else at the top. */
export function labelY(corners: { y: number }[], height: number): number {
  const below = Math.max(...corners.map((c) => c.y)) + 20
  const above = Math.min(...corners.map((c) => c.y)) - 26
  return below <= height - 4 ? below : above >= 14 ? above : 14
}
