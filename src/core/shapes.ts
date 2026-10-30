import type { Grid } from './compose'
import type { ShapeSettings, SizeSettings } from './types'

/**
 * Parametric outlines. A shape is rasterised to a 0/1 mask over the working
 * grid by testing each pixel centre in millimetres, so corner radii and the
 * hole are exact rather than inherited from someone's image editing.
 */

/** Height of the shape's bounding box (#72): linked, a circle and a hexagon
 *  keep their own aspect; anything else is Size's Height. */
export function shapeHeightMm(shape: ShapeSettings, size: SizeSettings): number {
  if (size.linked && shape.kind === 'circle') return size.widthMm
  // Flat-top regular hexagon, vertex to vertex across the width.
  if (size.linked && shape.kind === 'hexagon') return (size.widthMm * Math.sqrt(3)) / 2
  return Math.max(1, size.heightMm)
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
export function shapeAreaMm2(shape: ShapeSettings, w: number, h: number): number {
  const cornerLoss = (r: number) => (4 - Math.PI) * r * r
  switch (shape.kind) {
    case 'circle':
      return (Math.PI * w * h) / 4
    case 'hexagon':
      return (3 / 4) * w * h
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
export function shapeMask(shape: ShapeSettings, grid: Grid, widthMm: number, heightMm: number): Uint8Array {
  const { width: gw, height: gh } = grid
  // Cells may be a hair off square, so the grid spans exactly W x H.
  const cx = widthMm / gw
  const cy = heightMm / gh
  const bx = widthMm / 2
  const by = heightMm / 2
  // Unlinked, a circle is an ellipse and a hexagon is stretched: test them with y scaled back.
  const hexBy = (bx * Math.sqrt(3)) / 2
  const out = new Uint8Array(gw * gh)

  const { hole } = shape
  const hr = hole.diameterMm / 2
  const hx = hole.edge === 'left' ? -bx + hole.insetMm : hole.edge === 'right' ? bx - hole.insetMm : 0
  const hy = hole.edge === 'top' ? -by + hole.insetMm : hole.edge === 'bottom' ? by - hole.insetMm : 0

  for (let y = 0; y < gh; y++) {
    const py = (y + 0.5) * cy - by
    for (let x = 0; x < gw; x++) {
      const px = (x + 0.5) * cx - bx
      let inside: boolean
      switch (shape.kind) {
        case 'circle':
          inside = (px / bx) ** 2 + (py / by) ** 2 <= 1
          break
        case 'hexagon': {
          const qy = (Math.abs(py) * hexBy) / by
          inside = qy <= hexBy && Math.sqrt(3) * Math.abs(px) + qy <= Math.sqrt(3) * bx
          break
        }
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
