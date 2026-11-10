import type { Mirror, RawImage } from './types'

/** Resampling, merging and mirroring — everything that happens to pixels
 *  before color reduction. */

export interface Grid {
  width: number
  height: number
}

/**
 * Fit an image onto the working grid, longest edge = resolution — up as well
 * as down. Scaling a small image up (smoothly, see placeImage) lets color
 * boundaries fall between its pixels, so the mesh grid's setting is real for
 * any image, and outlines get finer than the source's own pixels.
 */
export function fitGrid(srcW: number, srcH: number, resolution: number): Grid {
  if (srcW <= 0 || srcH <= 0) return { width: 1, height: 1 }
  const scale = resolution / Math.max(srcW, srcH)
  return {
    width: Math.max(1, Math.round(srcW * scale)),
    height: Math.max(1, Math.round(srcH * scale)),
  }
}

/**
 * Box-filter resample into `grid`. Alpha is premultiplied during the average
 * so transparent pixels don't bleed their (undefined) color into neighbours,
 * then un-premultiplied on the way out.
 */
export function resample(src: RawImage, grid: Grid): Uint8ClampedArray {
  const { width: dw, height: dh } = grid
  const { width: sw, height: sh, data } = src
  const out = new Uint8ClampedArray(dw * dh * 4)

  const xRatio = sw / dw
  const yRatio = sh / dh

  for (let dy = 0; dy < dh; dy++) {
    const sy0 = Math.floor(dy * yRatio)
    const sy1 = Math.max(sy0 + 1, Math.min(sh, Math.ceil((dy + 1) * yRatio)))

    for (let dx = 0; dx < dw; dx++) {
      const sx0 = Math.floor(dx * xRatio)
      const sx1 = Math.max(sx0 + 1, Math.min(sw, Math.ceil((dx + 1) * xRatio)))

      let r = 0
      let g = 0
      let b = 0
      let a = 0
      let n = 0

      for (let sy = sy0; sy < sy1; sy++) {
        let o = (sy * sw + sx0) * 4
        for (let sx = sx0; sx < sx1; sx++, o += 4) {
          const al = data[o + 3] / 255
          r += data[o] * al
          g += data[o + 1] * al
          b += data[o + 2] * al
          a += data[o + 3]
          n++
        }
      }

      const d = (dy * dw + dx) * 4
      if (n === 0 || a === 0) {
        out[d] = 0
        out[d + 1] = 0
        out[d + 2] = 0
        out[d + 3] = 0
        continue
      }
      const avgA = a / n
      const wsum = (a / 255) || 1
      out[d] = r / wsum
      out[d + 1] = g / wsum
      out[d + 2] = b / wsum
      out[d + 3] = avgA
    }
  }

  return out
}

/**
 * Give anti-aliased edge pixels the colour of the artwork they border.
 *
 * Exporters often store a matte (usually black) in partly transparent
 * pixels. Alpha only says how much of the pixel is covered, so that matte is
 * not part of the design — but a pixel over the alpha cutoff is material,
 * and its matte colour would land on the nearest palette entry and print as
 * a dark ring round the outline. Each partly transparent pixel, and the
 * outermost opaque one, takes the average colour of the trusted pixels next
 * to it instead, growing a few rings outward for wider feathering. Alpha, and
 * so the outline, is untouched.
 */
/** How deep into the opaque area, from the outline, edge pixels are re-coloured. */
const RIM_PX = 2
/** Below this short side the canvas edge is not an outline to bleed (#104). */
export const CANVAS_RIM_MIN_PX = 32

const bled = new WeakMap<RawImage, RawImage>()

/** bleedEdges, once per source image: the worker keeps the same image object
 *  between runs, so a drag or a slider never re-bleeds it. */
export function bleedEdgesCached(src: RawImage): RawImage {
  let out = bled.get(src)
  if (!out) {
    out = bleedEdges(src)
    bled.set(src, out)
  }
  return out
}

export function bleedEdges(src: RawImage, rings = 4): RawImage {
  const { width: w, height: h } = src
  const data = new Uint8ClampedArray(src.data)
  // 1 = colour trusted: fully opaque and off the rim, or already bled.
  // The outermost opaque pixels are treated as edge too: exporters often
  // paint the matte, or a hairline stroke, into the opaque area, and the
  // outermost pixels become the model's side walls. RIM_PX source pixels are
  // far below printable width. A real outline stroke is wider than that, so
  // its rim just copies the stroke. The canvas edge counts as outline: an
  // image that runs to the edge of its canvas has its outline there. Not on a
  // tiny image (#104): there the rim is much of the art, and its averaged
  // colors (blue by white made light blues) took palette slots of their own.
  const canvasRim = Math.min(w, h) >= CANVAS_RIM_MIN_PX
  const solid = new Uint8Array(w * h)
  let pending: number[] = []
  const clear = (x: number, y: number) =>
    x < 0 || y < 0 || x >= w || y >= h ? canvasRim : data[(y * w + x) * 4 + 3] < 255
  const nearOutline = (x: number, y: number) => {
    for (let d = 1; d <= RIM_PX; d++) {
      if (clear(x - d, y) || clear(x + d, y) || clear(x, y - d) || clear(x, y + d)) return true
    }
    return false
  }
  for (let p = 0; p < w * h; p++) {
    const a = data[p * 4 + 3]
    if (a === 0) continue
    const x = p % w
    const y = (p / w) | 0
    const rim = a === 255 && nearOutline(x, y)
    if (a === 255 && !rim) solid[p] = 1
    else pending.push(p)
  }
  if (pending.length === 0) return src

  for (let ring = 0; ring < rings && pending.length > 0; ring++) {
    const next: number[] = []
    const done: number[] = []
    for (const p of pending) {
      const x = p % w
      const y = (p / w) | 0
      let r = 0
      let g = 0
      let b = 0
      let n = 0
      for (let dy = -1; dy <= 1; dy++) {
        for (let dx = -1; dx <= 1; dx++) {
          const nx = x + dx
          const ny = y + dy
          if ((dx === 0 && dy === 0) || nx < 0 || ny < 0 || nx >= w || ny >= h) continue
          const q = ny * w + nx
          if (!solid[q]) continue
          r += data[q * 4]
          g += data[q * 4 + 1]
          b += data[q * 4 + 2]
          n++
        }
      }
      if (n === 0) {
        next.push(p)
        continue
      }
      data[p * 4] = r / n
      data[p * 4 + 1] = g / n
      data[p * 4 + 2] = b / n
      done.push(p)
    }
    // Mark after the ring, so a ring only reads the one inside it.
    for (const p of done) solid[p] = 1
    pending = next
  }
  return { width: w, height: h, data }
}

/** Mirror RGBA in place-free fashion. Applied to side B before reduction so
 *  the preview already shows it "as it will print" (Viewport README). */
export function mirrorRgba(
  src: Uint8ClampedArray,
  width: number,
  height: number,
  mode: Mirror,
): Uint8ClampedArray {
  if (mode === 'none') return src
  const out = new Uint8ClampedArray(src.length)

  for (let y = 0; y < height; y++) {
    const sy = mode === 'vertical' ? height - 1 - y : y
    for (let x = 0; x < width; x++) {
      const sx = mode === 'horizontal' ? width - 1 - x : x
      const s = (sy * width + sx) * 4
      const d = (y * width + x) * 4
      out[d] = src[s]
      out[d + 1] = src[s + 1]
      out[d + 2] = src[s + 2]
      out[d + 3] = src[s + 3]
    }
  }
  return out
}

/**
 * Source-over composite of `top` onto `base`, both already on the same grid.
 * Used by the Merge placement: side B lands on the front face with side A
 * before anything is reduced.
 */
export function mergeOver(
  base: Uint8ClampedArray,
  top: Uint8ClampedArray,
  opacity: number,
): Uint8ClampedArray {
  const k = Math.max(0, Math.min(100, opacity)) / 100
  const out = new Uint8ClampedArray(base.length)

  for (let i = 0; i < base.length; i += 4) {
    const ta = (top[i + 3] / 255) * k
    if (ta <= 0) {
      out[i] = base[i]
      out[i + 1] = base[i + 1]
      out[i + 2] = base[i + 2]
      out[i + 3] = base[i + 3]
      continue
    }
    const ba = base[i + 3] / 255
    const oa = ta + ba * (1 - ta)
    if (oa <= 0) {
      out[i + 3] = 0
      continue
    }
    out[i] = (top[i] * ta + base[i] * ba * (1 - ta)) / oa
    out[i + 1] = (top[i + 1] * ta + base[i + 1] * ba * (1 - ta)) / oa
    out[i + 2] = (top[i + 2] * ta + base[i + 2] * ba * (1 - ta)) / oa
    out[i + 3] = oa * 255
  }
  return out
}

/** Where an image lands on the grid, in grid pixels: centre, size, angle. */
export interface Placed {
  cx: number
  cy: number
  w: number
  h: number
  rotationDeg: number
}

/** Size of `src` letterboxed (contain) or cropped (cover) into `grid`. */
export function fittedSize(sw: number, sh: number, grid: Grid, fit: 'contain' | 'cover') {
  const pick = fit === 'cover' ? Math.max : Math.min
  const k = pick(grid.width / sw, grid.height / sh)
  return { w: sw * k, h: sh * k }
}

/**
 * Rasterise `src` onto `grid` through an affine placement, transparent
 * outside. Downscaling goes through the same premultiplied box filter as
 * `resample` so edges stay clean; the affine step then samples bilinearly,
 * premultiplied, so transparent pixels never bleed colour. An unrotated
 * placement snaps to whole pixels so the identity is an exact blit.
 */
export function placeImage(src: RawImage, grid: Grid, at: Placed): Uint8ClampedArray {
  const tw = Math.max(1, Math.round(at.w))
  const th = Math.max(1, Math.round(at.h))
  // Box-filter down to the placed size; never box-filter up.
  const dim = { width: Math.min(tw, src.width), height: Math.min(th, src.height) }
  const img: RawImage =
    tw < src.width || th < src.height ? { ...dim, data: resample(src, dim) } : src

  const { width: gw, height: gh } = grid
  const out = new Uint8ClampedArray(gw * gh * 4)
  const rot = (((at.rotationDeg % 360) + 360) % 360) * (Math.PI / 180)
  const cos = Math.cos(rot)
  const sin = Math.sin(rot)
  // Dest pixel -> source pixel: undo rotation about the centre, then scale.
  const sx = img.width / at.w
  const sy = img.height / at.h
  const snap = rot === 0
  const ox = snap ? Math.round(at.cx - at.w / 2) + at.w / 2 : at.cx
  const oy = snap ? Math.round(at.cy - at.h / 2) + at.h / 2 : at.cy
  const { width: iw, height: ih, data } = img

  for (let y = 0; y < gh; y++) {
    for (let x = 0; x < gw; x++) {
      const dx = x + 0.5 - ox
      const dy = y + 0.5 - oy
      // inverse rotation
      const u = (dx * cos + dy * sin) * sx + iw / 2 - 0.5
      const v = (-dx * sin + dy * cos) * sy + ih / 2 - 0.5
      if (u < -0.5 || v < -0.5 || u > iw - 0.5 || v > ih - 0.5) continue

      const x0 = Math.floor(u)
      const y0 = Math.floor(v)
      const fx = u - x0
      const fy = v - y0
      let r = 0
      let g = 0
      let b = 0
      let a = 0
      for (let j = 0; j < 2; j++) {
        const yy = Math.min(ih - 1, Math.max(0, y0 + j))
        const wy = j ? fy : 1 - fy
        for (let i = 0; i < 2; i++) {
          const w = wy * (i ? fx : 1 - fx)
          if (w === 0) continue
          const xx = Math.min(iw - 1, Math.max(0, x0 + i))
          const o = (yy * iw + xx) * 4
          const al = data[o + 3] * w
          r += data[o] * al
          g += data[o + 1] * al
          b += data[o + 2] * al
          a += al
        }
      }
      if (a <= 0) continue
      const d = (y * gw + x) * 4
      out[d] = r / a
      out[d + 1] = g / a
      out[d + 2] = b / a
      out[d + 3] = a
    }
  }
  return out
}

/** Source pixels [x0, x1) x [y0, y1). */
export interface PixelBox {
  x0: number
  y0: number
  x1: number
  y1: number
}

/** The box round `img`'s printed part: alpha 128 and up, as the outline cuts it
 *  (#72). The whole image when it has none, so a blank image still has a size. */
const boxes = new WeakMap<RawImage, PixelBox>()
export function alphaBox(img: RawImage): PixelBox {
  const hit = boxes.get(img)
  if (hit) return hit
  const box = scanAlpha(img)
  boxes.set(img, box)
  return box
}
function scanAlpha(img: RawImage): PixelBox {
  const { width: w, height: h, data } = img
  let x0 = w
  let y0 = h
  let x1 = 0
  let y1 = 0
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (data[(y * w + x) * 4 + 3] < 128) continue
      if (x < x0) x0 = x
      if (x >= x1) x1 = x + 1
      if (y < y0) y0 = y
      if (y >= y1) y1 = y + 1
    }
  }
  return x1 > x0 ? { x0, y0, x1, y1 } : { x0: 0, y0: 0, x1: w, y1: h }
}

const crops = new WeakMap<RawImage, { key: string; out: RawImage }>()
/** `img` cut to `box`; the image itself when the box is all of it. */
export function cropRaw(img: RawImage, box: PixelBox): RawImage {
  if (box.x0 === 0 && box.y0 === 0 && box.x1 === img.width && box.y1 === img.height) return img
  const key = `${box.x0},${box.y0},${box.x1},${box.y1}`
  const hit = crops.get(img)
  if (hit?.key === key) return hit.out
  const w = box.x1 - box.x0
  const h = box.y1 - box.y0
  const data = new Uint8ClampedArray(w * h * 4)
  for (let y = 0; y < h; y++) data.set(img.data.subarray(((box.y0 + y) * img.width + box.x0) * 4, ((box.y0 + y) * img.width + box.x1) * 4), y * w * 4)
  const out = { width: w, height: h, data }
  crops.set(img, { key, out })
  return out
}
