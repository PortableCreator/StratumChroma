import type { RGB } from './types'

/** sRGB <-> CIELAB, plus the small helpers the palette code needs. */

const toLinear = (c: number): number => {
  const s = c / 255
  return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4)
}

const fromLinear = (v: number): number => {
  const s = v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055
  return Math.max(0, Math.min(255, Math.round(s * 255)))
}

// D65 white point
const XN = 0.95047
const YN = 1.0
const ZN = 1.08883

const fLab = (t: number): number => (t > 216 / 24389 ? Math.cbrt(t) : (841 / 108) * t + 4 / 29)

const fLabInv = (t: number): number => (t > 6 / 29 ? t * t * t : (108 / 841) * (t - 4 / 29))

/** Writes L,a,b into `out` at `o`. */
export function rgbToLab(r: number, g: number, b: number, out: Float32Array, o: number): void {
  const lr = toLinear(r)
  const lg = toLinear(g)
  const lb = toLinear(b)

  const x = (0.4124564 * lr + 0.3575761 * lg + 0.1804375 * lb) / XN
  const y = (0.2126729 * lr + 0.7151522 * lg + 0.072175 * lb) / YN
  const z = (0.0193339 * lr + 0.119192 * lg + 0.9503041 * lb) / ZN

  const fx = fLab(x)
  const fy = fLab(y)
  const fz = fLab(z)

  out[o] = 116 * fy - 16
  out[o + 1] = 500 * (fx - fy)
  out[o + 2] = 200 * (fy - fz)
}

export function labToRgb(L: number, a: number, bb: number): RGB {
  const fy = (L + 16) / 116
  const fx = fy + a / 500
  const fz = fy - bb / 200

  const x = fLabInv(fx) * XN
  const y = fLabInv(fy) * YN
  const z = fLabInv(fz) * ZN

  const lr = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z
  const lg = -0.969266 * x + 1.8760108 * y + 0.041556 * z
  const lb = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z

  return { r: fromLinear(lr), g: fromLinear(lg), b: fromLinear(lb) }
}

/** Squared CIE76 distance; fine for clustering and far cheaper than CIEDE2000. */
export function labDist2(
  a: Float32Array,
  ai: number,
  b: Float32Array,
  bi: number,
): number {
  const dl = a[ai] - b[bi]
  const da = a[ai + 1] - b[bi + 1]
  const db = a[ai + 2] - b[bi + 2]
  return dl * dl + da * da + db * db
}

const HEX = '0123456789abcdef'

export function toHex(r: number, g: number, b: number): string {
  return (
    '#' +
    HEX[(r >> 4) & 15] +
    HEX[r & 15] +
    HEX[(g >> 4) & 15] +
    HEX[g & 15] +
    HEX[(b >> 4) & 15] +
    HEX[b & 15]
  )
}

export function parseHex(hex: string): RGB | null {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex.trim())
  if (!m) return null
  const n = parseInt(m[1], 16)
  return { r: (n >> 16) & 255, g: (n >> 8) & 255, b: n & 255 }
}

/** Perceptual lightness 0..100, used to order depth bands dark -> light. */
export function lightness(r: number, g: number, b: number): number {
  const tmp = new Float32Array(3)
  rgbToLab(r, g, b, tmp, 0)
  return tmp[0]
}

/** An eyedropper pick (#56): within ΔE `maxDE` of a palette hex it snaps to
 *  that exact hex, so screen rounding does not stop a merge; else it is kept. */
export function snapHex(picked: string, targets: string[], maxDE = 1): string {
  const p = parseHex(picked)
  if (!p) return picked
  const lab = new Float32Array(6)
  rgbToLab(p.r, p.g, p.b, lab, 0)
  let best = maxDE * maxDE
  let out = toHex(p.r, p.g, p.b)
  for (const hex of targets) {
    const t = parseHex(hex)
    if (!t) continue
    rgbToLab(t.r, t.g, t.b, lab, 3)
    const d = labDist2(lab, 0, lab, 3)
    if (d <= best) {
      best = d
      out = toHex(t.r, t.g, t.b)
    }
  }
  return out
}
