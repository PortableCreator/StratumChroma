import type { PaletteEntry, RGB } from './types'
import { snapHex, toHex } from './color'

/** The eyedropper (#56): which pixel of a `gw`×`gh` picture drawn into a
 *  `boxW`×`boxH` element with object-fit: contain lies under (x, y), relative
 *  to the element; null on the letterbox bars. */
export function cellAt(x: number, y: number, boxW: number, boxH: number, gw: number, gh: number): number | null {
  const k = Math.min(boxW / gw, boxH / gh)
  const px = Math.floor((x - (boxW - gw * k) / 2) / k)
  const py = Math.floor((y - (boxH - gh * k) / 2) / k)
  return px >= 0 && py >= 0 && px < gw && py < gh ? py * gw + px : null
}

/** A Result cell's row hex: its pixel is that row's color exactly
 *  (renderIndexed), so it matches by RGB; null on a clear cell. */
export function pickResult(rgba: Uint8ClampedArray, cell: number, palette: PaletteEntry[]): string | null {
  const o = cell * 4
  if (rgba[o + 3] < 128) return null
  const e = palette.find((p) => p.rgb.r === rgba[o] && p.rgb.g === rgba[o + 1] && p.rgb.b === rgba[o + 2])
  return e?.hex ?? null
}

/** An Original cell's color, snapped to a palette hex within ΔE 1; null where clear. */
export function pickOriginal(rgba: Uint8ClampedArray, cell: number, hexes: string[]): string | null {
  const o = cell * 4
  if (rgba[o + 3] < 128) return null
  return snapHex(toHex(rgba[o], rgba[o + 1], rgba[o + 2]), hexes)
}

/** Alt + click (#56): the row a picked hex belongs to, as the eyedropper's
 *  target (the base row arms the base); null when no row prints it. */
export function rowOf(palette: PaletteEntry[], hex: string | null): { index: number } | { base: true } | null {
  const e = hex === null ? undefined : palette.find((p) => p.hex.toLowerCase() === hex.toLowerCase())
  return !e ? null : e.base ? { base: true } : { index: e.index }
}

/** The loupe (#56): its top-left for a `size` box beside the pointer at (x, y),
 *  `gap` off on both axes (so it never covers the cell under the pointer),
 *  below right, flipped to the other side of the pointer where it would leave
 *  the `winW`×`winH` window. */
export function loupeAt(x: number, y: number, size: number, gap: number, winW: number, winH: number): { left: number; top: number } {
  const left = x + gap + size > winW ? x - gap - size : x + gap
  const top = y + gap + size > winH ? y - gap - size : y + gap
  return { left: Math.max(0, left), top: Math.max(0, top) }
}

/** Background only (#55, #63): the cells of color `rgb` that reach the image's
 *  edge through that color, clear cells or the colors already keyed
 *  (`through`), as clearing it would take them. */
export function edgeCells(rgba: Uint8ClampedArray, w: number, rgb: RGB, through: RGB[] = []): Uint8Array {
  const n = rgba.length / 4
  const h = n / w
  const is = (p: number, c: RGB) => rgba[p * 4] === c.r && rgba[p * 4 + 1] === c.g && rgba[p * 4 + 2] === c.b
  const open = (p: number) => rgba[p * 4 + 3] < 128 || is(p, rgb) || through.some((c) => is(p, c))
  const seen = new Uint8Array(n)
  const stack: number[] = []
  const push = (p: number) => {
    if (!seen[p] && open(p)) {
      seen[p] = 1
      stack.push(p)
    }
  }
  for (let x = 0; x < w; x++) push(x), push((h - 1) * w + x)
  for (let y = 0; y < h; y++) push(y * w), push(y * w + w - 1)
  while (stack.length) {
    const p = stack.pop()!
    const x = p % w
    if (x > 0) push(p - 1)
    if (x < w - 1) push(p + 1)
    if (p >= w) push(p - w)
    if (p < n - w) push(p + w)
  }
  return seen
}
