import type { Grid } from './compose'
import type { ShapeSettings } from './types'

/**
 * Parametric outlines. A shape is rasterised to a 0/1 mask over the working
 * grid by testing each pixel centre in millimetres, so corner radii and the
 * hole are exact rather than inherited from someone's image editing.
 */

/** Height of the shape's bounding box for a given model width. */
export function shapeHeightMm(shape: ShapeSettings, widthMm: number): number {
  if (shape.kind === 'circle') return widthMm
  // Flat-top regular hexagon, vertex to vertex across the width.
  if (shape.kind === 'hexagon') return (widthMm * Math.sqrt(3)) / 2
  return Math.max(1, shape.heightMm)
}

/** Grid for a shape: the longest edge gets `resolution` pixels. */
export function shapeGrid(widthMm: number, heightMm: number, resolution: number): Grid {
  const k = resolution / Math.max(widthMm, heightMm)
  return {
    width: Math.max(1, Math.round(widthMm * k)),
    height: Math.max(1, Math.round(heightMm * k)),
  }
}

/** Box of half-size (bx, by) with corner radius r; r may differ per side of x. */
function inRoundBox(px: number, py: number, bx: number, by: number, r: number): boolean {
  r = Math.min(r, bx, by)
  const qx = Math.abs(px) - bx + r
  const qy = Math.abs(py) - by + r
  return Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - r <= 0
}

/** Analytic area in mm², hole excluded. Used by verify to check the raster. */
export function shapeAreaMm2(shape: ShapeSettings, widthMm: number): number {
  const w = widthMm
  const h = shapeHeightMm(shape, widthMm)
  const cornerLoss = (r: number) => (4 - Math.PI) * r * r
  switch (shape.kind) {
    case 'circle':
      return (Math.PI * w * w) / 4
    case 'hexagon':
      return ((3 * Math.sqrt(3)) / 8) * w * w
    case 'rounded-rect':
      return w * h - cornerLoss(Math.min(shape.cornerMm, w / 2, h / 2))
    case 'tag': {
      const r = Math.min(shape.cornerMm, w / 2, h / 2)
      // Left end is a half-disc of radius h/2; the right corners are rounded.
      return w * h - cornerLoss(h / 2) / 2 - cornerLoss(r) / 2
    }
    default:
      return w * h
  }
}

/** 1 inside the shape, 0 outside or inside the hole. */
export function shapeMask(shape: ShapeSettings, grid: Grid, widthMm: number): Uint8Array {
  const { width: gw, height: gh } = grid
  const cell = widthMm / gw
  const bx = widthMm / 2
  const by = (gh * cell) / 2
  const out = new Uint8Array(gw * gh)

  const { hole } = shape
  const hr = hole.diameterMm / 2
  const hx = hole.edge === 'left' ? -bx + hole.insetMm : hole.edge === 'right' ? bx - hole.insetMm : 0
  const hy = hole.edge === 'top' ? -by + hole.insetMm : hole.edge === 'bottom' ? by - hole.insetMm : 0

  for (let y = 0; y < gh; y++) {
    const py = (y + 0.5) * cell - by
    for (let x = 0; x < gw; x++) {
      const px = (x + 0.5) * cell - bx
      let inside: boolean
      switch (shape.kind) {
        case 'circle':
          inside = px * px + py * py <= bx * bx
          break
        case 'hexagon':
          inside = Math.abs(py) <= by && Math.sqrt(3) * Math.abs(px) + Math.abs(py) <= Math.sqrt(3) * bx
          break
        case 'rounded-rect':
          inside = inRoundBox(px, py, bx, by, shape.cornerMm)
          break
        case 'tag':
          inside = inRoundBox(px, py, bx, by, px < 0 ? by : shape.cornerMm)
          break
        default:
          inside = true
      }
      if (inside && hole.enabled && (px - hx) ** 2 + (py - hy) ** 2 < hr * hr) inside = false
      if (inside) out[y * gw + x] = 1
    }
  }
  return out
}
