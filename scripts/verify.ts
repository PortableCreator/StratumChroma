/**
 * Headless check of the whole pipeline: quantize -> despeckle -> mirror ->
 * depth plan -> mesh -> 3MF/STL. No DOM, so it runs under plain Node after
 * esbuild bundles it.
 *
 *   npm run verify
 */
import { writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { runPipeline, type PipelineResult, buildModel, runImageStage } from '../src/core/pipeline'
import { buildPackage } from '../src/core/threemf'
import { writeBinaryStl } from '../src/core/stl'
import { weld } from '../src/core/mesh'
import { makeZip } from '../electron/zip'
import { mirrorRgba, placeImage } from '../src/core/compose'
import { shapeAreaMm2, shapeMask } from '../src/core/shapes'
import { buildProject, parseProject } from '../src/core/project'
import { svgDocument, traceSvg } from '../src/core/svg'
import { toHex } from '../src/core/color'
import { flattenRegions } from '../src/core/regions'
import { quantize } from '../src/core/quantize'
import * as opencv from '@techstark/opencv-js'
import { loadCv } from '../src/core/cv'
import {
  DEFAULT_CLEANUP,
  DEFAULT_SETTINGS,
  IDENTITY_TRANSFORM,
  type RawImage,
  type RGB,
  type Settings,
  type ShapeKind,
  type ShapeSettings,
  type Transform,
} from '../src/core/types'

// Noise reduction and Flatten shading's edges run on OpenCV.
await loadCv(opencv)

let failures = 0
function check(label: string, ok: boolean, detail = ''): void {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${label}${detail ? ` — ${detail}` : ''}`)
  if (!ok) failures++
}

/** 64x64: four color quadrants, a 2px speck, and a transparent corner. */
function makeImage(): RawImage {
  const w = 64
  const h = 64
  const data = new Uint8ClampedArray(w * h * 4)
  const quads = [
    [30, 42, 58],
    [61, 90, 128],
    [152, 193, 217],
    [238, 108, 77],
  ]
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const o = (y * w + x) * 4
      const c = quads[(y < 32 ? 0 : 2) + (x < 32 ? 0 : 1)]
      data[o] = c[0]
      data[o + 1] = c[1]
      data[o + 2] = c[2]
      data[o + 3] = 255
    }
  }
  for (let y = 10; y < 12; y++)
    for (let x = 10; x < 12; x++) {
      const o = (y * w + x) * 4
      data[o] = 244
      data[o + 1] = 211
      data[o + 2] = 94
      data[o + 3] = 255
    }
  // "Alpha is kept as no material."
  for (let y = 0; y < 8; y++) for (let x = 56; x < 64; x++) data[(y * w + x) * 4 + 3] = 0

  return { width: w, height: h, data }
}

const settings: Settings = {
  ...DEFAULT_SETTINGS,
  // Most checks are about the model; SVG mode (the app's default) has its own section.
  mode: '3d',
  maxColors: 4,
  resolution: 64,
  size: { widthMm: 80, slabMm: 2.4 },
}

console.log('--- flat multicolor ---')
const flat = runPipeline({ a: makeImage(), b: null, settings })
check('palette extracted', flat.palette.length === 4, `${flat.palette.length} colors`)
check('one body per color', flat.bodies.length === flat.palette.length, `${flat.bodies.length} bodies`)
check(
  'one filament per color: T1..Tn, most used first',
  flat.palette.every((p, i) => p.slot === i + 1),
  flat.palette.map((p) => `T${p.slot}`).join(' '),
)
check('triangles produced', flat.triangleCount > 0, `${flat.triangleCount} tris`)
check('coverage sums to ~1', Math.abs(flat.palette.reduce((a, p) => a + p.coverage, 0) - 1) < 1e-6)
check(
  'bounds respect width and slab',
  Math.abs(flat.bounds.x - 80) < 1e-6 && Math.abs(flat.bounds.z - 2.4) < 1e-6,
  `${flat.bounds.x} x ${flat.bounds.y.toFixed(1)} x ${flat.bounds.z} mm`,
)
check('alpha hole excluded', flat.faceA.index.includes(255), 'NO_MATERIAL present')
check('no secondary face', flat.faceB === null)
check('depth not blocked', flat.depthBlocked === false)

console.log('\n--- blank back face (single image) ---')
check('backing resolved', flat.backing !== null, flat.backing ? `color ${flat.backing.colorIndex}, ${flat.backing.thicknessMm} mm` : '')
check(
  'three z levels: back, artwork, top',
  flat.frame.zLevels.length === 3,
  `z levels ${Array.from(flat.frame.zLevels).join(', ')}`,
)
check('backing sits at the bottom', flat.frame.zLevels[1] === flat.backing!.thicknessMm)
check('backing follows the largest color', flat.backing!.colorIndex === flat.palette[0].index)
check(
  'backing body is the biggest',
  (() => {
    const b = flat.bodies.find((x) => x.colorIndex === flat.backing!.colorIndex)!
    return flat.bodies.every((x) => x.triangleCount <= b.triangleCount)
  })(),
)
const noBack = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...settings, backing: { ...settings.backing, enabled: false } },
})
check('backing can be turned off', noBack.backing === null && noBack.frame.zLevels.length === 2)
const pickedBack = runPipeline({
  a: makeImage(),
  b: null,
  settings: {
    ...settings,
    backing: { enabled: true, colorIndex: flat.palette[2].index, thicknessMm: 0.5 },
  },
})
check('backing color can be chosen', pickedBack.backing!.colorIndex === flat.palette[2].index)
check('backing thickness honoured', pickedBack.frame.zLevels[1] === 0.5)

console.log('\n--- removing colors ---')
const smallest = flat.palette[flat.palette.length - 1]
const dropped = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...settings, removedColors: [smallest.index] },
})
check('palette shrank by one', dropped.palette.length === flat.palette.length - 1, `${dropped.palette.length} colors`)
check('dropped color is gone', !dropped.palette.some((p) => p.index === smallest.index))
check('one fewer body', dropped.bodies.length === flat.bodies.length - 1)
check('coverage still sums to ~1', Math.abs(dropped.palette.reduce((a, p) => a + p.coverage, 0) - 1) < 1e-6)
check(
  'no pixel still carries the dropped color',
  !dropped.faceA.index.includes(smallest.index),
)
check(
  'its pixels went to a surviving color, not to a hole',
  (() => {
    const holes = (m: Uint8Array) => m.reduce((n, v) => n + (v === 255 ? 1 : 0), 0)
    return holes(dropped.faceA.index) === holes(flat.faceA.index)
  })(),
)
const reduced = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...settings, removedColors: flat.palette.slice(2).map((p) => p.index) },
})
check('can reduce down to two colors', reduced.palette.length === 2, `${reduced.palette.length} colors`)
const allGone = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...settings, removedColors: flat.palette.map((p) => p.index) },
})
check('removing every color is refused', allGone.palette.length === flat.palette.length)
check('and it says so', allGone.warnings.some((w) => w.includes('every color')))

// The speck is small enough that Detail wipes it out, which empties its
// cluster. An emptied cluster must not be a remap target either.
const speckGone = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...settings, maxColors: 12, detail: 0 },
})
const afterSpeck = runPipeline({
  a: makeImage(),
  b: null,
  settings: {
    ...settings,
    maxColors: 12,
    detail: 0,
    removedColors: [speckGone.palette[speckGone.palette.length - 1].index],
  },
})
check(
  'despeckled-away clusters are not remap targets',
  afterSpeck.palette.length === speckGone.palette.length - 1 &&
    afterSpeck.palette.every((p) => speckGone.palette.some((q2) => q2.hex === p.hex)),
  `${speckGone.palette.length} -> ${afterSpeck.palette.length} colors`,
)

// Regression: k above the number of distinct colors leaves empty clusters.
// Those must never be remap targets, or removing a color swaps it for a
// colour that was never in the palette instead of shrinking it.
const sparse: Settings = { ...settings, maxColors: 12 }
const before = runPipeline({ a: makeImage(), b: null, settings: sparse })
const victim = before.palette[before.palette.length - 1]
const after = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...sparse, removedColors: [victim.index] },
})
check(
  'empty clusters are never remap targets',
  after.palette.length === before.palette.length - 1,
  `${before.palette.length} -> ${after.palette.length} colors`,
)
check(
  'no colour appears that was not already in the palette',
  after.palette.every((p) => before.palette.some((q2) => q2.hex === p.hex)),
  after.palette.map((p) => p.hex).join(' '),
)

// A gray ramp in three colors: dropping the middle one must split its pixels
// between dark and light by each pixel's own color. A whole-cluster remap sent
// them all one way, which is what cut outlines that had an anti-aliased rim.
{
  const w = 64
  const ramp = new Uint8ClampedArray(w * 16 * 4)
  for (let p = 0; p < w * 16; p++) ramp.fill((p % w) * 4, p * 4, p * 4 + 3), (ramp[p * 4 + 3] = 255)
  const img: RawImage = { width: w, height: 16, data: ramp }
  const three: Settings = { ...settings, maxColors: 3, detail: 1 }
  const r0 = runPipeline({ a: img, b: null, settings: three })
  const byL = [...r0.palette].sort((p, q2) => parseInt(p.hex.slice(1, 3), 16) - parseInt(q2.hex.slice(1, 3), 16))
  const r1 = runPipeline({ a: img, b: null, settings: { ...three, removedColors: [byL[1].index] } })
  const n = (r: PipelineResult, c: number) => r.faceA.index.reduce((s, v) => s + (v === c ? 1 : 0), 0)
  check(
    'a removed color splits between its neighbours, pixel by pixel',
    r0.palette.length === 3 && n(r1, byL[0].index) > n(r0, byL[0].index) && n(r1, byL[2].index) > n(r0, byL[2].index),
    byL.map((p) => p.hex).join(' '),
  )

  // Two shades a JPG could not tell apart, and orange: one color each, even at 16.
  const noisy = new Uint8ClampedArray(64 * 64 * 4)
  for (let p = 0; p < 64 * 64; p++) {
    const c = p % 64 < 32 ? (p % 2 ? [40, 48, 58] : [44, 54, 64]) : [238, 108, 77]
    noisy.set([...c, 255], p * 4)
  }
  // An orange block on navy, and a light-blue block far from it. Orange is
  // nearer light blue than navy, but light blue never touched it.
  const far = new Uint8ClampedArray(64 * 64 * 4)
  for (let p = 0; p < 64 * 64; p++) {
    const x = p % 64
    const y = (p / 64) | 0
    const c = x < 16 && y < 16 ? [195, 214, 226] : x >= 36 && x < 56 && y >= 36 && y < 56 ? [240, 140, 60] : [20, 30, 50]
    far.set([...c, 255], p * 4)
  }
  const farIn = { a: { width: 64, height: 64, data: far }, b: null, settings: { ...settings, maxColors: 3 } }
  const f0 = runPipeline(farIn)
  const orangeIdx = f0.palette.find((p) => p.rgb.r > 200 && p.rgb.b < 120)?.index ?? -1
  const blueIdx = f0.palette.find((p) => p.rgb.r > 150 && p.rgb.b > 200)?.index ?? -1
  const f1 = runPipeline({ ...farIn, settings: { ...farIn.settings, removedColors: [orangeIdx] } })
  const s = f1.faceA.width / 64
  let phantom = 0
  for (let y = Math.ceil(36 * s); y < 56 * s; y++)
    for (let x = Math.ceil(36 * s); x < 56 * s; x++) if (f1.faceA.index[y * f1.faceA.width + x] === blueIdx) phantom++
  check('a removed area takes only the colors that border it', orangeIdx >= 0 && blueIdx >= 0 && phantom === 0, `${phantom} light-blue cells`)

  const r16 = runPipeline({ a: { width: 64, height: 64, data: noisy }, b: null, settings: { ...settings, maxColors: 16 } })
  const darks = r16.palette.filter((p) => parseInt(p.hex.slice(1, 3), 16) < 64)
  check('near-identical shades are one color, even at 16', darks.length === 1, r16.palette.map((p) => p.hex).join(' '))
  const r16keep = runPipeline({ a: { width: 64, height: 64, data: noisy }, b: null, settings: { ...settings, maxColors: 16, mergeDE: 0 } })
  const darksKept = r16keep.palette.filter((p) => parseInt(p.hex.slice(1, 3), 16) < 64)
  check('Merge similar at 0 keeps both shades', darksKept.length >= 2, r16keep.palette.map((p) => p.hex).join(' '))

  // Navy | white along a soft, noisy diagonal; a solid grey-blue patch puts an
  // in-between color in the palette for the edge to flake into; a crisp 1px
  // orange line must survive. Detail 100 (no despeckle), grid upscaled 2x.
  const W = 96
  const soft = new Uint8ClampedArray(W * W * 4)
  let seed = 7
  const noise = () => ((seed = (seed * 1103515245 + 12345) >>> 0) / 2 ** 32 - 0.5) * 16
  for (let y = 0; y < W; y++)
    for (let x = 0; x < W; x++) {
      const t = Math.max(0, Math.min(1, (x - y * 0.3 - 30) / 2 + 0.5))
      const grain = noise() // luma noise, as a JPG has
      let c = [20 + 220 * t, 30 + 210 * t, 50 + 190 * t].map((v) => v + grain)
      if (x >= 70 && x < 90 && y < 20) c = [120, 135, 150]
      if (x === 80 && y >= 30 && y < 80) c = [238, 108, 77]
      soft.set([...c, 255], (y * W + x) * 4)
    }
  const rs = runPipeline({
    a: { width: W, height: W, data: soft },
    b: null,
    settings: { ...settings, maxColors: 8, detail: 100, resolution: W * 2 },
  })
  const { index: si, width: sw, height: sh } = rs.faceA
  const seen = new Uint8Array(si.length)
  let regions = 0
  for (let s = 0; s < si.length; s++) {
    if (seen[s]) continue
    regions++
    const stack = [s]
    seen[s] = 1
    while (stack.length) {
      const p = stack.pop()!
      const x = p % sw
      for (const q of [x > 0 ? p - 1 : -1, x < sw - 1 ? p + 1 : -1, p - sw, p + sw])
        if (q >= 0 && q < si.length && !seen[q] && si[q] === si[p]) {
          seen[q] = 1
          stack.push(q)
        }
    }
  }
  const orange = rs.palette.find((p) => parseInt(p.hex.slice(1, 3), 16) > 200 && parseInt(p.hex.slice(5, 7), 16) < 120)
  check('a soft, noisy edge is one clean boundary (navy, white, patch, line)', regions === 4, `${regions} regions in ${sw}x${sh}`)
  check('a crisp 1px line survives the cleanup', orange !== undefined && orange.coverage > 0)
  const regionsOf = (extra: Partial<Settings>): number => {
    const r = runPipeline({
      a: { width: W, height: W, data: soft },
      b: null,
      settings: { ...settings, maxColors: 8, detail: 100, resolution: W * 2, ...extra },
    })
    const idx = r.faceA.index
    const w = r.faceA.width
    const seen2 = new Uint8Array(idx.length)
    let n = 0
    for (let s0 = 0; s0 < idx.length; s0++) {
      if (seen2[s0]) continue
      n++
      const stack = [s0]
      seen2[s0] = 1
      while (stack.length) {
        const p = stack.pop()!
        const x = p % w
        for (const q of [x > 0 ? p - 1 : -1, x < w - 1 ? p + 1 : -1, p - w, p + w])
          if (q >= 0 && q < idx.length && !seen2[q] && idx[q] === idx[p]) {
            seen2[q] = 1
            stack.push(q)
          }
      }
    }
    return n
  }
  const rawRegions = regionsOf({ smoothing: 0 })
  check('Edge smoothing at 0 leaves the raw, flaky edge', rawRegions > regions, `${rawRegions} regions vs ${regions}`)
  const rawQuiet = regionsOf({ smoothing: 0, noise: 50 })
  check('Noise reduction leaves fewer flakes on a raw noisy edge', rawQuiet < rawRegions, `${rawQuiet} regions vs ${rawRegions}`)
  const quiet = regionsOf({ noise: 50 })
  check('Noise reduction does not fragment the cleaned edge', quiet <= regions, `${quiet} regions vs ${regions}`)

  // An orange band on navy with a 2px JPEG chroma-bleed rim each side: the
  // orange's lightness, its color pulled toward navy (tan), as on Icon.jpg's
  // arcs. No straight Lab mix of the two, so it used to stay as a tan outline.
  const bleed = new Uint8ClampedArray(W * W * 4)
  for (let y = 0; y < W; y++)
    for (let x = 0; x < W; x++) {
      const c = y === 39 || y === 40 || y === 56 || y === 57 ? [218, 126, 79] : y > 40 && y < 56 ? [246, 117, 48] : [17, 33, 51]
      bleed.set([...c, 255], (y * W + x) * 4)
    }
  const rb = runPipeline({
    a: { width: W, height: W, data: bleed },
    b: null,
    settings: { ...settings, maxColors: 16, detail: 100, resolution: W * 2 },
  })
  const rgbOf = (hex: string) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16))
  const tan = rb.palette.find((p) => rgbOf(p.hex).every((v, i) => Math.abs(v - [218, 126, 79][i]) < 20))
  check('a JPEG chroma-bleed rim is not kept as its own color', tan === undefined, rb.palette.map((p) => `${p.hex} ${(p.coverage * 100).toFixed(1)}%`).join(' '))
  check('the band itself stays (orange, navy)', rb.palette.length === 2, `${rb.palette.length} colors`)
}

console.log('\n--- a small change to the image moves the palette a little ---')
{
  // Icon.jpg's five tones for 4 colors: background, outline, blue, white
  // (7%), orange. Random k-means++ seeds flipped between near-equal palettes
  // as Noise reduction moved one step, or merged white into blue.
  const tones = [[47, 53, 64, 55], [18, 34, 52, 20], [92, 122, 150, 14], [218, 230, 237, 7], [238, 134, 64, 4]]
  // The same image with a different pattern of ±3 noise each time.
  const palettes = Array.from({ length: 8 }, (_, variant) => {
    const data = new Uint8ClampedArray(100 * 100 * 4)
    let p = 0
    let s0 = 11 + variant
    const jitter = () => ((s0 = (s0 * 1103515245 + 12345) >>> 0) / 2 ** 32 - 0.5) * 6
    for (const [r, g, b, pct] of tones)
      for (let i = 0; i < pct * 100; i++, p++) data.set([r + jitter(), g + jitter(), b + jitter(), 255], p * 4)
    return quantize({ faces: [data], k: 4, mergeDE: 0 }).colors
  })
  const dist = (a: RGB, b: RGB) => Math.hypot(a.r - b.r, a.g - b.g, a.b - b.b)
  const moved = palettes.slice(1).map((pal, i) => Math.max(...pal.map((c) => Math.min(...palettes[i].map((o) => dist(c, o))))))
  check('white keeps its own color in every variant', palettes.every((pal) => pal.some((c) => c.r > 200 && c.b > 200)))
  check('the palette barely moves between variants', moved.every((m) => m < 6), moved.map((m) => m.toFixed(1)).join(' '))
}

console.log('\n--- 16 filament colors, clean art: every color, no specks ---')
{
  // 16 Bambu Lab colors in a 4x4 grid of tiles, each with an anti-aliased
  // disc in another color. At Max colors 16 and Detail 100 every color must
  // survive, and no island of a few cells may be left along any edge.
  const AMS = ['FFFFFF', '000000', '8E9089', 'C12E1F', 'FF6A13', 'F4EE2A', '00AE42', '3F8E43', '0086D6', '0A2989', '5E43B7', 'EC008C', 'F55A74', '9D432C', 'F7E6DE', 'E4BD68']
  const rgb = AMS.map((h) => [0, 2, 4].map((o) => parseInt(h.slice(o, o + 2), 16)))
  const W = 320
  const H = 240
  const data = new Uint8ClampedArray(W * H * 4)
  for (let y = 0; y < H; y++)
    for (let x = 0; x < W; x++) {
      const acc = [0, 0, 0]
      for (let s = 0; s < 16; s++) {
        const px = x + ((s % 4) + 0.5) / 4
        const py = y + (Math.floor(s / 4) + 0.5) / 4
        const i = Math.floor(py / 60) * 4 + Math.floor(px / 80)
        const inDisc = (px % 80 - 40) ** 2 + (py % 60 - 30) ** 2 < 18 ** 2
        const c = rgb[inDisc ? (i + 5) % 16 : i]
        acc[0] += c[0] / 16
        acc[1] += c[1] / 16
        acc[2] += c[2] / 16
      }
      data.set([...acc.map(Math.round), 255], (y * W + x) * 4)
    }
  for (const noise of [0, 50]) {
    const r = runPipeline({ a: { width: W, height: H, data }, b: null, settings: { ...DEFAULT_SETTINGS, maxColors: 16, detail: 100, noise } })
    const at = noise ? ` (Noise reduction ${noise})` : ''
    check(`16 filament colors all survive${at}`, r.palette.length === 16, `${r.palette.length} colors`)
    const { index, width } = r.faceA
    const seen = new Uint8Array(index.length)
    let specks = 0
    for (let s = 0; s < index.length; s++) {
      if (seen[s]) continue
      let area = 0
      const stack = [s]
      seen[s] = 1
      while (stack.length) {
        const p = stack.pop()!
        area++
        const x = p % width
        for (const q of [x > 0 ? p - 1 : -1, x < width - 1 ? p + 1 : -1, p - width, p + width])
          if (q >= 0 && q < index.length && !seen[q] && index[q] === index[s]) {
            seen[q] = 1
            stack.push(q)
          }
      }
      if (area <= 4) specks++
    }
    check(`no specks along the edges, even at Detail 100${at}`, specks === 0, `${specks} islands of 4 cells or fewer`)
  }
}

console.log('\n--- Flatten shading: one color per region between edges ---')
{
  // A fade from L≈62 to L≈56 (no edge in it), then a hard step to a darker
  // blue: the fade must come out as one flat color, the step must stay.
  const w = 60
  const data = new Uint8ClampedArray(w * 20 * 4)
  for (let y = 0; y < 20; y++)
    for (let x = 0; x < w; x++) {
      const c = x < 40 ? [112 - x / 3, 140 - x / 3, 165 - x / 3] : [59, 94, 128]
      data.set([...c.map(Math.round), 255], (y * w + x) * 4)
    }
  const flat = flattenRegions({ width: w, height: 20, data }, 10).flat.data
  const key = (x: number) => {
    const i = (10 * w + x) * 4
    return (flat[i] << 16) | (flat[i + 1] << 8) | flat[i + 2]
  }
  const fade = new Set(Array.from({ length: 40 }, (_, x) => key(x)))
  check('a fade flattens to one color', fade.size === 1, `${fade.size} colors`)
  check('a hard edge between close blues stays two regions', key(10) !== key(50))

  // ChessKids' pawn: two close greens (ΔE ≈ 13) whose edge is crisp in the
  // top half and fades over 12px in the bottom half, and a 1px dark outline
  // inside the darker one. The old three-pixel contrast test let the light
  // green leak through the faint stretch; Canny's hysteresis follows the edge
  // through it from the crisp part.
  const pw = 60
  const ph = 40
  const pawn = new Uint8ClampedArray(pw * ph * 4)
  const light = [113, 174, 75]
  const darker = [91, 132, 64]
  for (let y = 0; y < ph; y++)
    for (let x = 0; x < pw; x++) {
      const span = y < 20 ? 2 : 12
      const t = Math.max(0, Math.min(1, (x - 30 + span / 2) / span))
      let c = light.map((v, i) => v + (darker[i] - v) * t)
      if (x === 50) c = [39, 38, 34]
      pawn.set([...c.map(Math.round), 255], (y * pw + x) * 4)
    }
  const pf = flattenRegions({ width: pw, height: ph, data: pawn }, 10).flat.data
  const at = (x: number, y: number) => [0, 1, 2].map((i) => pf[(y * pw + x) * 4 + i]).join()
  check('two close greens stay apart where their edge goes soft', at(5, 30) !== at(45, 30) && at(5, 5) !== at(45, 5), `${at(5, 30)} vs ${at(45, 30)}`)
  check('a 1px dark outline inside one survives', Number(at(50, 30).split(',')[0]) < 60, at(50, 30))

  // Orange into navy over a long, faint ramp at a low Flatten value: Canny
  // finds no edge in it, and the weak-edge merges chained its narrow bands
  // into one region painted their brown mean (Icon.jpg at Flatten 3).
  const rw = 340
  const ramp = new Uint8ClampedArray(rw * 10 * 4)
  const orangeEnd = [238, 134, 64]
  const navyEnd = [36, 47, 61]
  for (let y = 0; y < 10; y++)
    for (let x = 0; x < rw; x++) {
      const t = Math.max(0, Math.min(1, (x - 20) / 300))
      ramp.set([...orangeEnd.map((v, i) => Math.round(v + (navyEnd[i] - v) * t)), 255], (y * rw + x) * 4)
    }
  const rf = flattenRegions({ width: rw, height: 10, data: ramp }, 3).flat.data
  const red = (x: number) => rf[(5 * rw + x) * 4]
  check('a long ramp at a low Flatten value keeps its ends (no brown mean)', red(5) > 180 && red(rw - 5) < 90, `ends r=${red(5)} and r=${red(rw - 5)}`)
}

console.log('\n--- PNG alpha carves the silhouette ---')
/** Same artwork, but with a circular alpha cut-out through the middle. */
function makeHoledImage(): RawImage {
  const img = makeImage()
  const { width: w, height: h, data } = img
  const cx = w / 2
  const cy = h / 2
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const d = Math.hypot(x - cx, y - cy)
      // A hard disc, plus a soft ramp outside it to prove the alpha cutoff.
      if (d < 12) data[(y * w + x) * 4 + 3] = 0
      else if (d < 15) data[(y * w + x) * 4 + 3] = 100 // under the 128 cutoff
      else if (d < 18) data[(y * w + x) * 4 + 3] = 200 // over it
    }
  }
  return img
}
const holed = runPipeline({ a: makeHoledImage(), b: null, settings })
const holeCount = (m: Uint8Array) => m.reduce((n, v) => n + (v === 255 ? 1 : 0), 0)
check('transparent pixels carry no material', holeCount(holed.faceA.index) > holeCount(flat.faceA.index))
check(
  'the alpha cutoff sits at 128',
  // disc r<15 is transparent (alpha 0 and 100), the r<18 ring at alpha 200 is solid
  Math.abs(holeCount(holed.faceA.index) - holeCount(flat.faceA.index) - Math.PI * 15 * 15) < 60,
  `${holeCount(holed.faceA.index) - holeCount(flat.faceA.index)} px carved, pi*15^2 = ${Math.round(Math.PI * 225)}`,
)
check(
  'the hole becomes real geometry, not a painted region',
  // A hole adds interior walls, so the mesh gains triangles despite losing area.
  holed.triangleCount > flat.triangleCount,
  `${holed.triangleCount} vs ${flat.triangleCount} tris`,
)
check('the blank back face respects the hole too', holed.backing !== null)

console.log('\n--- flip design: one silhouette, two faces ---')
/** A small heart-ish blob on a fully transparent ground, to stand in for a
 *  back-face design that covers only part of the tag. */
function makeSparseImage(): RawImage {
  const w = 64
  const h = 64
  const data = new Uint8ClampedArray(w * h * 4)
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const o = (y * w + x) * 4
      // Offset from centre so it does not land inside A's ring hole.
      if (Math.hypot(x - w * 0.3, y - h * 0.72) < 12) {
        data[o] = 193
        data[o + 1] = 18
        data[o + 2] = 31
        data[o + 3] = 255
      }
    }
  }
  return { width: w, height: h, data }
}

const flipSettings: Settings = {
  ...settings,
  // Four quadrants and the heart: at 4 colors the heart merging into orange
  // (also the back fill) was the better palette, and the heart vanished.
  maxColors: 6,
  secondary: { ...DEFAULT_SETTINGS.secondary, placement: 'back', mirror: 'none' },
}
const flip = runPipeline({ a: makeHoledImage(), b: makeSparseImage(), settings: flipSettings })
const holesA = (m: Uint8Array) => {
  const out: number[] = []
  for (let i = 0; i < m.length; i++) if (m[i] === 255) out.push(i)
  return out
}
check('both faces exist', flip.faceB !== null)
check(
  'the two faces share one silhouette',
  (() => {
    const a2 = flip.faceA.index
    const b2 = flip.faceB!.index
    for (let i = 0; i < a2.length; i++) {
      if ((a2[i] === 255) !== (b2[i] === 255)) return false
    }
    return true
  })(),
  `${holesA(flip.faceA.index).length} holes on A, ${holesA(flip.faceB!.index).length} on B`,
)
check(
  "A's ring hole punched through to the back",
  holesA(flip.faceB!.index).length > 0,
)
check('B\'s clear area was filled, not cut', flip.backFill !== null, `fill = palette index ${flip.backFill}`)
check(
  'most of the back is the fill color',
  flip.backFillShare > 0.5 && flip.backFillShare < 1,
  `${Math.round(flip.backFillShare * 100)}% filled`,
)
check(
  "B's own artwork survives inside the outline",
  (() => {
    const b2 = flip.faceB!.index
    let other = 0
    for (let i = 0; i < b2.length; i++) {
      if (b2[i] !== 255 && b2[i] !== flip.backFill) other++
    }
    return other > 100
  })(),
  `${flip.faceB!.index.reduce((n, v) => n + (v !== 255 && v !== flip.backFill ? 1 : 0), 0)} px of B art`,
)
check(
  'B cannot grow past the outline',
  (() => {
    // A wide B against a small A: B must be clipped to A.
    const wide = runPipeline({
      a: makeHoledImage(),
      b: makeImage(), // fully opaque, covers the whole grid
      settings: flipSettings,
    })
    const a2 = wide.faceA.index
    const b2 = wide.faceB!.index
    for (let i = 0; i < a2.length; i++) if (a2[i] === 255 && b2[i] !== 255) return false
    return true
  })(),
)
check(
  'a merged image is clipped to the outline too',
  (() => {
    const merged = runPipeline({
      a: makeHoledImage(),
      b: makeImage(),
      settings: { ...settings, secondary: { ...DEFAULT_SETTINGS.secondary, placement: 'merge', mirror: 'none' } },
    })
    // The merged result must keep A's hole count, not be filled in by B.
    return holesA(merged.faceA.index).length === holesA(holed.faceA.index).length
  })(),
)
check('nothing can float: every front pixel has a back pixel under it', (() => {
  const a2 = flip.faceA.index
  const b2 = flip.faceB!.index
  let orphans = 0
  for (let i = 0; i < a2.length; i++) if (a2[i] !== 255 && b2[i] === 255) orphans++
  return orphans === 0
})())

console.log('\n--- detail slider ---')
const edges = (r: PipelineResult): number => {
  let n = 0
  for (let i = 1; i < r.faceA.index.length; i++) if (r.faceA.index[i] !== r.faceA.index[i - 1]) n++
  return n
}
const fine = runPipeline({ a: makeImage(), b: null, settings: { ...settings, detail: 100 } })
const smooth = runPipeline({ a: makeImage(), b: null, settings: { ...settings, detail: 0 } })
check('smooth merges at least as much as fine', edges(smooth) <= edges(fine), `${edges(smooth)} vs ${edges(fine)} edges`)
check('speck survives at detail 100', fine.palette.length === 4)

console.log('\n--- back face + mirror ---')
const dual = runPipeline({
  a: makeImage(),
  b: makeImage(),
  settings: {
    ...settings,
    secondary: { ...DEFAULT_SETTINGS.secondary, placement: 'back', mirror: 'horizontal' },
  },
})
check('second face built', dual.faceB !== null)
check('depth blocked by back face', dual.depthBlocked === true)
check(
  'mirror applied to side B',
  (() => {
    const w = dual.faceA.width
    for (let x = 0; x < w; x++) {
      if (dual.faceB!.index[20 * w + x] !== dual.faceA.index[20 * w + (w - 1 - x)]) return false
    }
    return true
  })(),
)
check(
  'slab split in two',
  dual.frame.zLevels.length === 3,
  `z levels ${Array.from(dual.frame.zLevels).join(', ')}`,
)
check('side B owns the back, so no blank backing', dual.backing === null)
check('split is at half thickness', dual.frame.zLevels[1] === settings.size.slabMm / 2)

console.log('\n--- depth mode ignores the backing ---')

const depth = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...settings, depth: { ...settings.depth, enabled: true } },
})
const plan = depth.plan!
check('plan built', plan != null)
check('no separate backing: the base band already covers it', depth.backing === null)
check(
  'base band spans the whole footprint',
  depth.bodies[0].colorIndex === plan.bands[0].colorIndex,
)
check('base is 6 layers at 0.08 mm', plan.baseLayers === 6, `${plan.baseLayers} layers`)
check(
  'total layers = base + 2 per extra color',
  plan.totalLayers === 6 + 2 * (plan.bands.length - 1),
  `${plan.totalLayers} layers over ${plan.bands.length} bands`,
)
check('one swap per color above base', plan.swaps.length === plan.bands.length - 1, plan.swaps[0] ?? '')
check(
  'bands ordered dark to light',
  plan.bands.every((b, i, arr) => i === 0 || arr[i - 1].startMm < b.startMm),
)
check('base band starts at 0', plan.bands[0].startMm === 0)
check('one body per band', depth.bodies.length === plan.bands.length, `${depth.bodies.length} bodies`)
check(
  'model height matches plan',
  Math.abs(depth.bounds.z - plan.totalMm) < 1e-9,
  `${depth.bounds.z.toFixed(2)} mm`,
)

console.log('\n--- shapes own the outline ---')
const shapeAt = (patch: Partial<ShapeSettings>): ShapeSettings => ({
  ...DEFAULT_SETTINGS.shape,
  heightMm: 50,
  cornerMm: 8,
  ...patch,
})
const shapeSettings: Settings = { ...settings, resolution: 256 }
for (const kind of ['rect', 'rounded-rect', 'circle', 'hexagon', 'tag'] as ShapeKind[]) {
  const shape = shapeAt({ kind })
  const r = runPipeline({ a: makeImage(), b: null, settings: { ...shapeSettings, shape } })
  const mask = shapeMask(shape, { width: r.faceA.width, height: r.faceA.height }, 80)
  const cell = 80 / r.faceA.width
  const area = mask.reduce((n, v) => n + v, 0) * cell * cell
  const analytic = shapeAreaMm2(shape, 80)
  check(
    `${kind}: area within 1% of analytic`,
    Math.abs(area - analytic) / analytic < 0.01,
    `${area.toFixed(1)} vs ${analytic.toFixed(1)} mm²`,
  )
  check(`${kind}: outside the shape is NO_MATERIAL`, mask.every((m, p) => m === 1 || r.faceA.index[p] === 255))
}
{
  // makeHoledImage has a transparent disc in the middle: under a shape it
  // must stay open, not be filled.
  const r = runPipeline({ a: makeHoledImage(), b: null, settings: { ...shapeSettings, shape: shapeAt({ kind: 'circle' }) } })
  const c = r.faceA.width / 2
  check("A's clear areas cut through the shape", r.faceA.index[c * r.faceA.width + c] === 255)
}

const tagNoHole = shapeAt({ kind: 'tag' })
const tagHole = shapeAt({ kind: 'tag', hole: { enabled: true, diameterMm: 6, insetMm: 8, edge: 'left' } })
const plainTag = runPipeline({ a: makeImage(), b: null, settings: { ...shapeSettings, shape: tagNoHole } })
const holedTag = runPipeline({ a: makeImage(), b: null, settings: { ...shapeSettings, shape: tagHole } })
{
  // In lattice units (the frame's cells): the hole's centre and radius.
  const { frame } = holedTag
  const hx = 8 / frame.cellMm
  const hy = frame.gridH / 2
  const r = 3 / frame.cellMm
  const centroids = holedTag.bodies.flatMap((body) =>
    Array.from({ length: body.triangleCount }, (_, t) => {
      const o = t * 9
      const x = (body.tris[o] + body.tris[o + 3] + body.tris[o + 6]) / 3
      const y = (body.tris[o + 1] + body.tris[o + 4] + body.tris[o + 7]) / 3
      return Math.hypot(x - hx, y - hy)
    }),
  )
  // Smoothing may move an outline by up to half a pixel (one lattice unit).
  check('the hole has walls round it', centroids.filter((d) => Math.abs(d - r) < 2).length > 20)
  check(
    'hole is absent from every body, backing included',
    centroids.every((d) => d >= r - 2) && holedTag.backing !== null,
  )
}
const shapedDepth = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...shapeSettings, shape: shapeAt({ kind: 'circle' }), depth: { ...settings.depth, enabled: true } },
})
check(
  'depth mode respects the shape',
  shapedDepth.plan !== null &&
    shapeMask(shapeAt({ kind: 'circle' }), { width: shapedDepth.faceA.width, height: shapedDepth.faceA.height }, 80)
      .every((m, p) => m === 1 || shapedDepth.faceA.index[p] === 255),
)
const contain = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...shapeSettings, shape: shapeAt({ kind: 'rect', fit: 'contain' }) },
})
// 80 x 50 rect, square art: contain leaves open bars left and right.
check('contain letterboxes A, and the bars stay open', contain.faceA.index[contain.faceA.width * 128] === 255)
check('cover crops A to fill the shape', plainTag.faceA.index[(plainTag.faceA.height / 2) * plainTag.faceA.width - 3] !== 255)

console.log('\n--- placing an added image ---')
const placeFlip = (
  transform: Transform,
  b = makeSparseImage(),
  extra: Partial<Settings['secondary']> = {},
  a = makeHoledImage(),
) =>
  runPipeline({
    a,
    b,
    settings: { ...flipSettings, secondary: { ...flipSettings.secondary, transform, ...extra } },
  })
const centroid = (rgba: Uint8ClampedArray, w: number) => {
  let sx = 0
  let sy = 0
  let n = 0
  for (let p = 0; p < rgba.length / 4; p++) {
    if (rgba[p * 4 + 3] < 128) continue
    sx += p % w
    sy += Math.floor(p / w)
    n++
  }
  return { x: sx / n, y: sy / n }
}
const still = placeFlip(IDENTITY_TRANSFORM)
const shifted = placeFlip({ ...IDENTITY_TRANSFORM, xMm: 10, yMm: -5 })
{
  const c0 = centroid(still.view.sourceB!, still.view.width)
  const c1 = centroid(shifted.view.sourceB!, shifted.view.width)
  // 80 mm over 64 px: 10 mm = 8 px, -5 mm = -4 px
  check(
    'a translated image lands within a pixel',
    Math.abs(c1.x - c0.x - 8) <= 1 && Math.abs(c1.y - c0.y + 4) <= 1,
    `moved ${(c1.x - c0.x).toFixed(2)}, ${(c1.y - c0.y).toFixed(2)} px`,
  )
}
check('a sparse image is decoration, so Free', still.bReverse === false)
{
  let img = makeImage()
  for (let i = 0; i < 4; i++) {
    const data = placeImage(img, { width: 64, height: 64 }, { cx: 32, cy: 32, w: 64, h: 64, rotationDeg: 90 })
    img = { width: 64, height: 64, data }
  }
  const src = makeImage().data
  // A clear pixel's colour is undefined, so compare colour only where opaque.
  check(
    'rotating 90 degrees four times is the identity',
    img.data.every((v, i) => (i % 4 !== 3 && src[i - (i % 4) + 3] === 0) || Math.abs(v - src[i]) <= 1),
  )
}
check(
  'no transform changes the outline',
  [
    { xMm: 30, yMm: 0, scale: 1, rotationDeg: 0 },
    { xMm: 0, yMm: 0, scale: 3, rotationDeg: 45 },
    { xMm: -12, yMm: 20, scale: 0.3, rotationDeg: 200 },
  ].every((t) => {
    const r = placeFlip(t)
    return r.faceA.index.every((v, p) => (v === 255) === (r.faceB!.index[p] === 255))
  }),
)
{
  // An asymmetric base (left 20 columns clear), and B as that base drawn
  // mirrored: the back-face mirror undoes it, so B is A's reverse.
  const asym = () => {
    const img = makeHoledImage()
    for (let y = 0; y < 64; y++) for (let x = 0; x < 20; x++) img.data[(y * 64 + x) * 4 + 3] = 0
    return img
  }
  const reverse: RawImage = { width: 64, height: 64, data: mirrorRgba(asym().data, 64, 64, 'horizontal') }
  const flipH = (t: Transform) => placeFlip(t, reverse, { mirror: 'horizontal' }, asym())
  const moved = { xMm: 10, yMm: 4, scale: 0.6, rotationDeg: 30 }
  const locked = flipH(moved)
  const auto = flipH(IDENTITY_TRANSFORM)
  check("the base's mirror reports Auto", locked.bReverse === true)
  check(
    'and cannot be moved: any transform is ignored',
    locked.faceB!.index.every((v, p) => v === auto.faceB!.index[p]),
  )
  const fromMerge = placeFlip(moved, reverse, { placement: 'merge', mirror: 'none' }, asym())
  check(
    'a reverse added as Merge goes to the back face, mirrored to register',
    fromMerge.bReverse && fromMerge.placement === 'back' && fromMerge.mirror === 'horizontal' &&
      fromMerge.depthBlocked && fromMerge.faceB!.index.every((v, p) => v === auto.faceB!.index[p]),
  )
  check(
    'the wrong mirror on the back face is corrected',
    placeFlip(IDENTITY_TRANSFORM, reverse, { mirror: 'vertical' }, asym()).mirror === 'horizontal',
  )
  // A is not a mirror of itself here (asymmetric), so a copy of A is a facepaint.
  const copy = placeFlip(moved, asym(), { placement: 'merge', mirror: 'none' }, asym())
  check('the base itself, unmirrored, stays a movable facepaint', !copy.bReverse && copy.placement === 'merge')
  const makeSolid = (): RawImage => {
    const img = makeImage()
    for (let i = 3; i < img.data.length; i += 4) img.data[i] = 255
    return img
  }
  const opaque = runPipeline({
    a: makeImage(),
    b: makeSolid(),
    settings: { ...settings, secondary: { ...DEFAULT_SETTINGS.secondary, placement: 'merge' } },
  })
  check('a fully opaque image has no outline of its own, so stays Merge', !opaque.bReverse && opaque.placement === 'merge')
  // Opaque B on the back of an opaque A of the same aspect: outlines match,
  // but with no transparency to guide it, it must stay movable.
  const opaqueBack = runPipeline({
    a: makeSolid(),
    b: makeSolid(),
    settings: { ...settings, secondary: { ...DEFAULT_SETTINGS.secondary, placement: 'back', mirror: 'none' } },
  })
  check('no transparency, no lock, even on the back face', !opaqueBack.bReverse)
}



console.log("\n--- the image view keeps the artwork's resolution ---")
{
  // 4x the mesh grid: the preview must stay at the source's size, while the
  // mesh stays on the grid, and the two must share one palette.
  const src = makeImage()
  const w = 256
  const data = new Uint8ClampedArray(w * w * 4)
  for (let y = 0; y < w; y++)
    for (let x = 0; x < w; x++) {
      const s0 = ((y >> 2) * 64 + (x >> 2)) * 4
      data.set(src.data.subarray(s0, s0 + 4), (y * w + x) * 4)
    }
  // a 1px line, finer than one mesh cell
  for (let x = 0; x < w; x++) data.set([244, 211, 94, 255], (100 * w + x) * 4)
  const r = runPipeline({ a: { width: w, height: w, data }, b: null, settings: { ...settings, maxColors: 5, detail: 100 } })
  check('mesh stays on the grid', r.faceA.width === 64, `${r.faceA.width} px`)
  check('view is at the source resolution', r.view.width === 256 && r.view.height === 256, `${r.view.width} px`)
  const hexes = new Set(r.palette.map((p) => p.hex.toLowerCase()))
  let foreign = 0
  for (let i = 0; i < r.view.a.length; i += 4) {
    if (r.view.a[i + 3] === 0) continue
    const h = '#' + [0, 1, 2].map((k) => r.view.a[i + k].toString(16).padStart(2, '0')).join('')
    if (!hexes.has(h)) foreign++
  }
  check('view uses only palette colors', foreign === 0, `${foreign} foreign px`)
  const at = (y: number, x: number) => r.view.a[(y * w + x) * 4]
  check('a 1px line finer than a mesh cell survives in the view', at(100, 40) !== at(99, 40), `${at(100, 40)} vs ${at(99, 40)}`)
}

console.log('\n--- an export matte on the edge is not artwork ---')
{
  // The holed image, exported the way Front.png was: a black matte in every
  // partly clear pixel and one pixel into the opaque rim.
  const clean = makeHoledImage()
  const matte = makeHoledImage()
  const { data } = matte
  const clear = (x: number, y: number) => x >= 0 && y >= 0 && x < 64 && y < 64 && data[(y * 64 + x) * 4 + 3] < 255
  const rim: number[] = []
  for (let y = 0; y < 64; y++)
    for (let x = 0; x < 64; x++) {
      const p = y * 64 + x
      const a = data[p * 4 + 3]
      if ((a > 0 && a < 255) || (a === 255 && (clear(x - 1, y) || clear(x + 1, y) || clear(x, y - 1) || clear(x, y + 1)))) rim.push(p)
    }
  for (const p of rim) data.set([0, 0, 0], p * 4)
  const s4: Settings = { ...settings, maxColors: 4, detail: 100 }
  const r0 = runPipeline({ a: clean, b: null, settings: s4 })
  const r1 = runPipeline({ a: matte, b: null, settings: s4 })
  const dark = r1.palette.filter((p) => p.rgb.r + p.rgb.g + p.rgb.b < 120)
  check('no near-black color appears from the matte', dark.length === 0, `${rim.length} matte px, palette ${r1.palette.map((p) => p.hex).join(' ')}`)
  check('the outline is unchanged by the bleed', r0.faceA.index.every((v, p) => (v === 255) === (r1.faceA.index[p] === 255)))

  // ChessKids.png: a 1px opaque black stroke along the canvas edge itself,
  // with no transparency outside it. The canvas edge is an outline too.
  const framed = makeImage()
  for (let i = 0; i < 64; i++) {
    for (const p of [i, 63 * 64 + i, i * 64, i * 64 + 63]) framed.data.set([0, 0, 0, 255], p * 4)
  }
  const r2 = runPipeline({ a: framed, b: null, settings: s4 })
  check(
    'a hairline stroke on the canvas edge does not print on the sides',
    r2.palette.every((p) => p.rgb.r + p.rgb.g + p.rgb.b >= 120),
    r2.palette.map((p) => p.hex).join(' '),
  )
}

console.log('\n--- project files ---')
{
  const a = { name: 'front.png', bytes: Uint8Array.from({ length: 70000 }, (_, i) => (i * 31) & 255) }
  const b = { name: 'back.png', bytes: Uint8Array.from([1, 2, 3, 250]) }
  const saved: Settings = {
    ...DEFAULT_SETTINGS,
    maxColors: 5,
    shape: { ...DEFAULT_SETTINGS.shape, kind: 'tag', hole: { ...DEFAULT_SETTINGS.shape.hole, enabled: true } },
    secondary: { ...DEFAULT_SETTINGS.secondary, transform: { xMm: 3, yMm: -2, scale: 1.5, rotationDeg: 30 } },
  }
  const text = buildProject({ name: 'tag', settings: saved, overrides: { 2: '#123456' }, images: { a, b } })
  const back = parseProject(text, 'tag.scproj')
  check('round trip keeps the settings', JSON.stringify(back.settings) === JSON.stringify(saved))
  check(
    'round trip keeps both images byte for byte',
    back.images.a!.bytes.every((v, i) => v === a.bytes[i]) && back.images.a!.bytes.length === a.bytes.length &&
      back.images.b!.bytes.every((v, i) => v === b.bytes[i]),
    `${a.bytes.length} + ${b.bytes.length} bytes`,
  )
  check('round trip keeps overrides and name', back.overrides[2] === '#123456' && back.name === 'tag')

  const refuses = (t: string, word: string) => {
    try {
      parseProject(t, 'x.scproj')
      return false
    } catch (e) {
      return String(e).includes(word)
    }
  }
  check('junk is refused with a reason', refuses('not json', "isn't a StratumChroma project"))
  check('a project without side A is refused', refuses(JSON.stringify({ app: 'StratumChroma', version: 1, images: {} }), "isn't"))
  check('a newer file asks for an update', refuses(JSON.stringify({ ...JSON.parse(text), version: 99 }), 'newer'))

  // An older file that predates shapes and the transform still opens.
  const old = JSON.parse(text)
  delete old.settings.shape
  delete old.settings.secondary.transform
  old.settings.secondary.mirror = 'vertical'
  old.overrides = { 1: 'red', 2: '#abcdef' }
  const upgraded = parseProject(JSON.stringify(old), 'old.scproj')
  check(
    'an older file gets the defaults it lacks, and keeps the rest',
    JSON.stringify(upgraded.settings.shape) === JSON.stringify(DEFAULT_SETTINGS.shape) &&
      JSON.stringify(upgraded.settings.secondary.transform) === JSON.stringify(DEFAULT_SETTINGS.secondary.transform) &&
      upgraded.settings.secondary.mirror === 'vertical' &&
      upgraded.settings.maxColors === 5,
  )
  check('malformed overrides are dropped', upgraded.overrides[1] === undefined && upgraded.overrides[2] === '#abcdef')
}

console.log('\n--- moving B never changes the colors ---')
{
  // B with a clear base: a beige card with a dark mark, mostly opaque (so it
  // has a base) but with a margin, so it is a facepaint, not A's mirror, and
  // moving it leaves clear areas to fill.
  const w = 64
  const data = new Uint8ClampedArray(w * w * 4)
  for (let y = 4; y < 60; y++)
    for (let x = 4; x < 60; x++) {
      const mark = x >= 24 && x < 40 && y >= 26 && y < 38
      data.set(mark ? [30, 40, 60, 255] : [220, 190, 160, 255], (y * w + x) * 4)
    }
  const baseB: RawImage = { width: w, height: w, data }
  const runs = [
    IDENTITY_TRANSFORM,
    { xMm: 6, yMm: 0, scale: 1, rotationDeg: 0 },
    { xMm: -5, yMm: 4, scale: 0.8, rotationDeg: 15 },
  ].map((transform) =>
    runPipeline({
      a: makeHoledImage(),
      b: baseB,
      settings: {
        ...settings,
        maxColors: 6,
        secondary: { ...DEFAULT_SETTINGS.secondary, placement: 'back', mirror: 'none', transform },
      },
    }),
  )
  check('B is a free facepaint here', runs.every((r) => !r.bReverse))
  const allHex = (r: PipelineResult) => [...r.palette].map((p) => p.hex).sort().join(' ')
  const colorsOf = (r: PipelineResult) => new Set(r.palette.map((p) => `${p.index}:${p.hex}`))
  // Coverage changes as B moves, so compare the colors by cluster id, not the order.
  check(
    'the palette colors and their ids stay put while B moves',
    runs.every((r) => [...colorsOf(r)].every((c) => colorsOf(runs[0]).has(c))),
    allHex(runs[0]),
  )
  check('the back fill stays put while B moves', runs.every((r) => r.backFill === runs[0].backFill))
  const fill = runs[0].palette.find((p) => p.index === runs[0].backFill)!
  check(
    "the back fill is B's own base color",
    Math.abs(fill.rgb.r - 220) + Math.abs(fill.rgb.g - 190) + Math.abs(fill.rgb.b - 160) < 40,
    fill.hex,
  )
}

console.log('\n--- an added image is not placed until the user places it ---')
{
  // #25: a new B sits in the image preview only. The model and the palette
  // are A's alone; the row still gets B's picture.
  const alone = runPipeline({ a: makeHoledImage(), b: null, settings: flipSettings })
  const unplaced = runPipeline({
    a: makeHoledImage(),
    b: makeSparseImage(),
    settings: { ...flipSettings, secondary: { ...flipSettings.secondary, placement: 'none' } },
  })
  check(
    'not placed: same palette as A alone',
    unplaced.palette.map((p) => p.hex).join() === alone.palette.map((p) => p.hex).join(),
    unplaced.palette.map((p) => p.hex).join(' '),
  )
  check('not placed: no back face, same mesh', unplaced.faceB === null && unplaced.triangleCount === alone.triangleCount)
  check('not placed: the preview row still shows B', unplaced.placement === 'none' && unplaced.view.sourceB !== null)
}

console.log('\n--- a chosen back color fills around a logo ---')
{
  // The heart is one color on transparency: auto can't use it as a base.
  const auto = runPipeline({ a: makeHoledImage(), b: makeSparseImage(), settings: flipSettings })
  check('a one-color logo falls back, rather than filling the back in its own color', auto.backFillFrom === 'fallback')
  const pick = auto.palette.find((p) => p.index !== auto.backFill)!.index
  const chosen = runPipeline({
    a: makeHoledImage(),
    b: makeSparseImage(),
    settings: { ...flipSettings, backing: { ...flipSettings.backing, colorIndex: pick } },
  })
  check('the chosen color is used', chosen.backFill === pick && chosen.backFillFrom === 'picked')
  // Everywhere auto filled, the chosen color fills now; the logo is untouched.
  check(
    'it fills all of the back around the logo',
    chosen.faceB!.index.every((v, p) => (auto.faceB!.index[p] === auto.backFill ? v === pick : true)),
    `${Math.round(chosen.backFillShare * 100)}% of the back`,
  )
}

console.log('\n--- Detail is measured in mm, not as a share of the image ---')
{
  // 256px over 40 mm: cells are 0.156 mm. A letter stroke 3 x 30 px is
  // 0.47 x 4.7 mm (2.2 mm²); a 3 x 3 px speck is 0.22 mm².
  const w = 256
  const data = new Uint8ClampedArray(w * w * 4)
  for (let p = 0; p < w * w; p++) data.set([113, 175, 75, 255], p * 4)
  for (let y = 100; y < 130; y++) for (let x = 60; x < 63; x++) data.set([250, 250, 245, 255], (y * w + x) * 4)
  for (let y = 180; y < 183; y++) for (let x = 180; x < 183; x++) data.set([250, 250, 245, 255], (y * w + x) * 4)
  const r = runPipeline({
    a: { width: w, height: w, data },
    b: null,
    settings: { ...DEFAULT_SETTINGS, maxColors: 2, resolution: 256, size: { widthMm: 40, slabMm: 2.4 } },
  })
  const at = (x: number, y: number) => r.faceA.index[y * w + x]
  check('a thin letter stroke survives the default Detail', at(61, 115) !== at(20, 20))
  check('a speck smaller than a nozzle is still merged', at(181, 181) === at(20, 20))
}

console.log('\n--- smoothed outlines: closed, outward, and true to the image ---')
{
  /**
   * Each body welded: every edge must be matched by its reverse (closed and
   * wound one way), and its signed volume. A color that is also the blank
   * back's has two stacked layers in one body; the edges where they touch are
   * used twice each way, which is still closed.
   */
  const audit = (r: PipelineResult) =>
    r.bodies.map((body) => {
      const { vertices: v, triangles: t } = weld(body, r.frame)
      const edges = new Map<string, number>()
      let vol = 0
      for (let i = 0; i < t.length; i += 3) {
        const [a, b, c] = [t[i], t[i + 1], t[i + 2]]
        for (const [p, q] of [[a, b], [b, c], [c, a]]) edges.set(`${p}>${q}`, (edges.get(`${p}>${q}`) ?? 0) + 1)
        const [ax, ay, az, bx, by, bz, cx, cy, cz] = [v[a * 3], v[a * 3 + 1], v[a * 3 + 2], v[b * 3], v[b * 3 + 1], v[b * 3 + 2], v[c * 3], v[c * 3 + 1], v[c * 3 + 2]]
        vol += (ax * (by * cz - bz * cy) - ay * (bx * cz - bz * cx) + az * (bx * cy - by * cx)) / 6
      }
      let open = 0
      for (const [k, n] of edges) {
        const [p, q] = k.split('>')
        if (edges.get(`${q}>${p}`) !== n) open++
      }
      return { open, vol }
    })
  const cases: [string, PipelineResult][] = [
    ['flat', flat],
    ['holed', holed],
    ['flip design', flip],
    ['depth', depth],
    ['tag with ring hole', holedTag],
  ]
  for (const [name, r] of cases) {
    const a = audit(r)
    check(`${name}: every body closed and wound one way`, a.every((b) => b.open === 0), a.map((b) => b.open).join(' '))
    check(`${name}: every body faces outward`, a.every((b) => b.vol > 0))
  }
  // Volume: material area x thickness. Smoothing trades corner triangles
  // between neighbours and the outside, so allow a little.
  const cell = flat.frame.cellMm * 2
  const material = flat.faceA.index.reduce((n, v) => n + (v === 255 ? 0 : 1), 0)
  const expected = material * cell * cell * flat.bounds.z
  const actual = audit(flat).reduce((s, b) => s + b.vol, 0)
  check('volume matches the material area within 2%', Math.abs(actual - expected) / expected < 0.02, `${actual.toFixed(0)} vs ${expected.toFixed(0)} mm³`)

  // A diagonal staircase must come out as a diagonal wall, not steps.
  const w = 64
  const data = new Uint8ClampedArray(w * w * 4)
  for (let y = 0; y < w; y++) for (let x = 0; x < w; x++) data.set(x + y < 64 ? [30, 60, 120, 255] : [240, 200, 60, 255], (y * w + x) * 4)
  const diag = runPipeline({ a: { width: w, height: w, data }, b: null, settings: { ...settings, maxColors: 2, backing: { ...settings.backing, enabled: false } } })
  const dirs = diag.bodies.flatMap((b) => Array.from(b.dirs))
  check('a diagonal staircase becomes diagonal walls', dirs.some((d) => d >= 6))
  check(
    'a few long ones, not one per step (a stair would need 128)',
    dirs.filter((d) => d >= 6).length < 32,
    `${dirs.filter((d) => d >= 6).length} diagonal wall triangles`,
  )
}

console.log('\n--- a mesh grid above the image size scales it up, same palette ---')
{
  const at = (resolution: number) => runPipeline({ a: makeImage(), b: null, settings: { ...settings, resolution } })
  const native = at(64)
  const up = at(256)
  check('the mesh grid really is the setting, even above the image size', up.faceA.width === 256, `${up.faceA.width} px`)
  check(
    'scaling up adds no halo colors: the palette matches the native one',
    up.palette.map((p) => p.hex).sort().join() === native.palette.map((p) => p.hex).sort().join(),
    up.palette.map((p) => p.hex).join(' '),
  )
  // Below the image size too: a coarser grid sampled other pixels, and each
  // Mesh grid step could swap a color.
  const down = at(32)
  check(
    'a grid below the image size keeps the same palette',
    down.palette.map((p) => p.hex).sort().join() === native.palette.map((p) => p.hex).sort().join(),
    down.palette.map((p) => p.hex).join(' '),
  )
}

console.log('\n--- 3MF package ---')
const parts = buildPackage({
  bodies: flat.bodies,
  frame: flat.frame,
  palette: flat.palette,
  plan: null,
  title: 'verify',
  appVersion: '0.1.0',
})
const model = parts.find((p) => p.path === '3D/3dmodel.model')!
check('four parts', parts.length === 4, parts.map((p) => p.path).join(', '))
check('one object per body, plus the parent', (model.text.match(/<object /g) ?? []).length === flat.bodies.length + 1)
check('one component per body', (model.text.match(/<component /g) ?? []).length === flat.bodies.length)
check('one build item, so slicers load one object', (model.text.match(/<item /g) ?? []).length === 1)
check('one base material per body', (model.text.match(/<base /g) ?? []).length === flat.bodies.length)
check('millimeter unit declared', model.text.includes('unit="millimeter"'))
check('no NaN in geometry', !model.text.includes('NaN'))

const vertexCounts = [...model.text.matchAll(/<vertices>(.*?)<\/vertices>/gs)].map(
  (m) => (m[1].match(/<vertex /g) ?? []).length,
)
const triBlocks = [...model.text.matchAll(/<triangles>(.*?)<\/triangles>/gs)].map((m) => m[1])
let indicesOk = true
let totalTris = 0
triBlocks.forEach((block, i) => {
  for (const t of block.matchAll(/v1="(\d+)" v2="(\d+)" v3="(\d+)"/g)) {
    totalTris++
    for (let k = 1; k <= 3; k++) if (Number(t[k]) >= vertexCounts[i]) indicesOk = false
  }
})
check('triangle indices all in range', indicesOk)
check('3MF triangle count matches mesh', totalTris === flat.triangleCount, `${totalTris}`)
check(
  'welding removed duplicates',
  vertexCounts.reduce((a, b) => a + b, 0) < flat.triangleCount * 3,
  `${vertexCounts.reduce((a, b) => a + b, 0)} verts for ${flat.triangleCount} tris`,
)

const zipBuf = makeZip(parts.map((p) => ({ path: p.path, data: Buffer.from(p.text, 'utf8') })))
const outPath = join(tmpdir(), 'stratumchroma-verify.3mf')
writeFileSync(outPath, zipBuf)
check('zip local header signature', zipBuf.subarray(0, 4).toString('hex') === '504b0304')
check(
  'zip end-of-central-directory',
  zipBuf.subarray(zipBuf.length - 22, zipBuf.length - 18).toString('hex') === '504b0506',
)
check('3mf written', zipBuf.length > 1000, `${(zipBuf.length / 1024).toFixed(1)} KB at ${outPath}`)

console.log('\n--- STL ---')
const stl = writeBinaryStl(flat.bodies, flat.frame, 'verify')
const declared = new DataView(stl).getUint32(80, true)
check('stl triangle count matches mesh', declared === flat.triangleCount, `${declared}`)
check('stl length matches header', stl.byteLength === 84 + declared * 50)

console.log('\n--- image stage and model stage (#26) ---')
{
  const imageOnly = runImageStage({ a: makeImage(), b: null, settings })
  check('the image stage builds no mesh', !('bodies' in imageOnly) && !('frame' in imageOnly))
  const built = buildModel(imageOnly, settings)
  check(
    'the model built from it equals a full run',
    built.bodies.length === flat.bodies.length && built.triangleCount === flat.triangleCount,
    `${built.bodies.length} bodies, ${built.triangleCount} tris`,
  )
  const frameBounds = (m: { frame: { gridH: number; cellMm: number; zLevels: Float64Array } }) => ({
    y: m.frame.gridH * m.frame.cellMm,
    z: m.frame.zLevels[m.frame.zLevels.length - 1],
  })
  const near = (x: number, y: number) => Math.abs(x - y) < 1e-9
  const fb = frameBounds(built)
  check('size known before the mesh (flat)', near(imageOnly.bounds.y, fb.y) && near(imageOnly.bounds.z, fb.z), `${imageOnly.bounds.y} x ${imageOnly.bounds.z} mm`)
  const deep = { ...settings, depth: { ...settings.depth, enabled: true } }
  const depthImage = runImageStage({ a: makeImage(), b: null, settings: deep })
  const db = frameBounds(buildModel(depthImage, deep))
  check('size known before the mesh (depth)', depthImage.plan !== null && near(depthImage.bounds.y, db.y) && near(depthImage.bounds.z, db.z), `z ${depthImage.bounds.z} mm`)
}

console.log('\n--- SVG mode (#9) ---')
{
  const near = (x: number, y: number) => Math.abs(x - y) < 1e-9
  const svgSettings: Settings = { ...settings, mode: 'svg' }
  const img = runImageStage({ a: makeImage(), b: null, settings: svgSettings })
  const art = traceSvg(img.faceA.index, img.faceA.width, img.faceA.height, img.palette, svgSettings.size.widthMm)
  const doc = svgDocument(art)
  check('one group per palette color', art.groups.length === img.palette.length, `${art.groups.length} groups`)
  check(
    'groups in filament order, named T<n>-<hex>',
    art.groups.every((g, i) => g.id === `T${i + 1}-${g.fill.slice(1).toUpperCase()}`),
    art.groups.map((g) => g.id).join(' '),
  )
  const subpaths = art.groups.map((g) => g.d.split('M').length - 1)
  const closes = art.groups.map((g) => g.d.split('Z').length - 1)
  check('every path closed', subpaths.every((n, i) => n > 0 && n === closes[i]), `${subpaths.join('/')} subpaths`)
  const heightMm = (svgSettings.size.widthMm * img.faceA.height) / img.faceA.width
  check(
    'size in mm, matching the model',
    doc.includes(`width="${svgSettings.size.widthMm}mm"`) && doc.includes(`height="${+heightMm.toFixed(3)}mm"`) && near(heightMm, img.bounds.y),
    `${svgSettings.size.widthMm} x ${heightMm} mm`,
  )
  const one = svgDocument(art, [art.groups[0]])
  check('a per-color file holds that color only', one.split('<g ').length === 2 && one.includes(art.groups[0].id))
  const deep = runImageStage({ a: makeImage(), b: null, settings: { ...svgSettings, depth: { ...svgSettings.depth, enabled: true } } })
  check('depth does not apply in SVG mode', deep.plan === null)
  const back = runImageStage({
    a: makeHoledImage(),
    b: makeSparseImage(),
    settings: { ...svgSettings, secondary: { ...svgSettings.secondary, placement: 'back' } },
  })
  check('a back-face B is out of an SVG (no back face)', back.placement === 'none' && back.faceB === null)
  const { mode: _, ...older } = DEFAULT_SETTINGS
  const reopened = parseProject(buildProject({ name: 'old', settings: older as Settings, overrides: {}, images: { a: { name: 'a.png', bytes: new Uint8Array([1]) }, b: null } }), 'old.scproj')
  check('a project from before SVG mode opens in 3D', reopened.settings.mode === '3d')
  const fresh = parseProject(buildProject({ name: 'new', settings: DEFAULT_SETTINGS, overrides: {}, images: { a: { name: 'a.png', bytes: new Uint8Array([1]) }, b: null } }), 'new.scproj')
  check('a new project keeps SVG mode', fresh.settings.mode === 'svg')
}

console.log('\n--- each image has its own clean-up (#36) ---')
{
  const rough = { noise: 0, regions: 0, smoothing: 0, detail: 100, transparent: [] as string[] }
  const smooth = { noise: 0, regions: 0, smoothing: 100, detail: 0, transparent: [] as string[] }
  // Two-color fields with 3-pixel specks; at 10 mm wide Detail decides whether
  // they stay. B is wide and short, so merged it covers a band across A.
  const speckled = (w: number, h: number, seed: number) => {
    const data = new Uint8ClampedArray(w * h * 4)
    let r = seed
    const rnd = () => (r = (r * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff
    const cols = [[220, 80, 60], [40, 90, 160], [240, 220, 90]]
    const speck = new Set<number>()
    for (let by = 0; by < h / 3; by++) for (let bx = 0; bx < w / 3; bx++) if (rnd() < 0.06) speck.add(by * 1000 + bx)
    for (let p = 0; p < w * h; p++) {
      const x = p % w
      const y = (p / w) | 0
      const c = speck.has(Math.floor(y / 3) * 1000 + Math.floor(x / 3)) ? cols[2] : cols[x < w / 2 ? 0 : 1]
      data.set([c[0], c[1], c[2], 255], 4 * p)
    }
    return { width: w, height: h, data }
  }
  const base: Settings = { ...settings, maxColors: 3, size: { widthMm: 10, slabMm: 2 } }
  const run = (placement: 'back' | 'merge', cleanup: typeof rough, a = base) =>
    runImageStage({
      a: speckled(64, 64, 1),
      b: speckled(64, 16, 2),
      settings: { ...a, secondary: { ...a.secondary, placement, mirror: 'none', cleanup } },
    })
  const diff = (x: Uint8Array, y: Uint8Array) => {
    const at: number[] = []
    for (let i = 0; i < x.length; i++) if (x[i] !== y[i]) at.push(i)
    return at
  }
  const back1 = run('back', rough)
  const back2 = run('back', smooth)
  check('back face: B\'s sliders leave face A alone', diff(back1.faceA.index, back2.faceA.index).length === 0)
  check('back face: B\'s sliders change face B', diff(back1.faceB!.index, back2.faceB!.index).length > 0, `${diff(back1.faceB!.index, back2.faceB!.index).length} cells`)
  const m1 = run('merge', rough)
  const m2 = run('merge', smooth)
  const changed = diff(m1.faceA.index, m2.faceA.index)
  // B is fitted and centred (identity transform): its placed area is that box.
  const { width: gw, height: gh } = m1.faceA
  const fit = m1.bFit!
  const inBox = (i: number) => Math.abs((i % gw) + 0.5 - gw / 2) <= fit.w / 2 + 1 && Math.abs(Math.floor(i / gw) + 0.5 - gh / 2) <= fit.h / 2 + 1
  check('merged: B\'s sliders change only B\'s area', changed.length > 0 && changed.every(inBox), `${changed.length} cells, all inside ${fit.w}x${fit.h}`)
  const aOnly = run('merge', rough, { ...base, detail: 100, smoothing: 0 })
  check('merged: A\'s sliders still apply outside B', diff(aOnly.faceA.index, m1.faceA.index).some((i) => !inBox(i)))
  const kept = parseProject(
    buildProject({ name: 'c', settings: { ...DEFAULT_SETTINGS, secondary: { ...DEFAULT_SETTINGS.secondary, cleanup: rough } }, overrides: {}, images: { a: { name: 'a.png', bytes: new Uint8Array([1]) }, b: null } }),
    'c.scproj',
  )
  check('a project keeps B\'s clean-up', JSON.stringify(kept.settings.secondary.cleanup) === JSON.stringify(rough))
  const { cleanup: _c, ...olderSecondary } = DEFAULT_SETTINGS.secondary
  const older = parseProject(
    buildProject({ name: 'o', settings: { ...DEFAULT_SETTINGS, secondary: olderSecondary as Settings['secondary'] }, overrides: {}, images: { a: { name: 'a.png', bytes: new Uint8Array([1]) }, b: null } }),
    'o.scproj',
  )
  check('an older project gives B the default clean-up', JSON.stringify(older.settings.secondary.cleanup) === JSON.stringify(DEFAULT_CLEANUP))
}

console.log('\n--- transparent colors (#38) ---')
{
  const KEY = '#1e2a3a' // makeImage's top-left quadrant (toHex is lowercase)
  const holes = (x: Uint8Array) => x.map((v) => (v === 255 ? 1 : 0))
  const same = (x: Uint8Array, y: Uint8Array) => x.length === y.length && x.every((v, i) => v === y[i])
  const clearBy = (img: RawImage, rgb: number[]) => {
    const data = new Uint8ClampedArray(img.data)
    for (let o = 0; o < data.length; o += 4) if (data[o] === rgb[0] && data[o + 1] === rgb[1] && data[o + 2] === rgb[2]) data[o + 3] = 0
    return { ...img, data }
  }
  const before = runImageStage({ a: makeImage(), b: null, settings })
  const keyed = runImageStage({ a: makeImage(), b: null, settings: { ...settings, transparent: [KEY] } })
  const byAlpha = runImageStage({ a: clearBy(makeImage(), [30, 42, 58]), b: null, settings })
  check('a key on the base makes the same holes as PNG alpha', same(holes(keyed.faceA.index), holes(byAlpha.faceA.index)), `${keyed.faceA.index.filter((v) => v === 255).length} clear cells`)
  check('a transparent color keeps its row, with its share', keyed.cleared.length === 1 && keyed.cleared[0].center === KEY && keyed.cleared[0].coverage > 0.2, `${(keyed.cleared[0]?.coverage * 100).toFixed(0)}%`)
  check('the palette drops a transparent color', !keyed.palette.some((p) => p.center === KEY), keyed.palette.map((p) => p.center).join(' '))
  check(
    'the other colors stay exactly as they were, same ids',
    keyed.palette.every((p) => before.palette.some((q) => q.index === p.index && q.center === p.center)) && keyed.palette.length === before.palette.length - 1,
  )
  const fewer = runImageStage({ a: makeImage(), b: null, settings: { ...settings, maxColors: 3, transparent: [KEY] } })
  check('keys survive a Max colors change', !fewer.palette.some((p) => p.center === KEY))
  const svgKeyed = runImageStage({ a: makeImage(), b: null, settings: { ...settings, mode: 'svg', transparent: [KEY] } })
  const art = traceSvg(svgKeyed.faceA.index, svgKeyed.faceA.width, svgKeyed.faceA.height, svgKeyed.palette, settings.size.widthMm)
  check('SVG: a transparent color has no group and its area no path', art.groups.length === svgKeyed.palette.length && !art.groups.some((g) => g.id.endsWith(KEY.slice(1).toUpperCase())) && svgKeyed.faceA.index[0] === 255)

  // Two colors, as in a scanned logo: a black disc on white, with a soft edge
  // and noise. Clearing either must leave the other alone: no second shade of
  // it, and no sliver of the edge blend.
  const twoTone = () => {
    const w = 96
    const data = new Uint8ClampedArray(w * w * 4)
    let r = 7
    const rnd = () => (r = (r * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff
    for (let p = 0; p < w * w; p++) {
      const d = Math.hypot((p % w) - w / 2, Math.floor(p / w) - w / 2)
      const t = Math.min(1, Math.max(0, (d - 26) / 3)) // 0 inside, 1 outside, 3 px blend
      const v = Math.round(17 + (255 - 17) * t + (rnd() - 0.5) * (t < 1 ? 30 : 6))
      data.set([v, v, v, 255], p * 4)
    }
    return { width: w, height: w, data }
  }
  const tt = { ...settings, maxColors: 6, resolution: 96 }
  const two = runImageStage({ a: twoTone(), b: null, settings: tt })
  const white = two.palette.reduce((x, y) => (y.rgb.r > x.rgb.r ? y : x))
  const black = two.palette.reduce((x, y) => (y.rgb.r < x.rgb.r ? y : x))
  const noWhite = runImageStage({ a: twoTone(), b: null, settings: { ...tt, transparent: [white.center] } })
  const noBlack = runImageStage({ a: twoTone(), b: null, settings: { ...tt, transparent: [black.center] } })
  check('two colors stay two', two.palette.length === 2, two.palette.map((p) => p.hex).join(' '))
  check('clearing white leaves black alone', noWhite.palette.length === 1 && noWhite.palette[0].center === black.center, noWhite.palette.map((p) => p.hex).join(' '))
  check('clearing black leaves white alone, no sliver', noBlack.palette.length === 1 && noBlack.palette[0].center === white.center, noBlack.palette.map((p) => `${p.hex} ${(p.coverage * 100).toFixed(1)}%`).join(' '))

  // B: a red disc on a green background; making the green clear must look like
  // a B whose background is alpha already (makeSparseImage).
  const GREEN = [44, 140, 60]
  const greenBacked = () => {
    const img = makeSparseImage()
    for (let o = 0; o < img.data.length; o += 4) if (img.data[o + 3] === 0) img.data.set([...GREEN, 255], o)
    return img
  }
  const withB = (b: RawImage, placement: 'merge' | 'back', keys: string[]) =>
    runImageStage({ a: makeImage(), b, settings: { ...flipSettings, secondary: { ...flipSettings.secondary, placement, mirror: 'none', cleanup: { ...DEFAULT_CLEANUP, transparent: keys } } } })
  const plainB = withB(greenBacked(), 'merge', [])
  const greenKey = plainB.palette.reduce((x, y) => (Math.abs(y.rgb.g - 140) + Math.abs(y.rgb.r - 44) < Math.abs(x.rgb.g - 140) + Math.abs(x.rgb.r - 44) ? y : x)).center
  const mergedKeyed = withB(greenBacked(), 'merge', [greenKey])
  const mergedAlpha = withB(makeSparseImage(), 'merge', [])
  const near = (x: Uint8ClampedArray, y: Uint8ClampedArray) => {
    let ok = 0
    for (let o = 0; o < x.length; o += 4) if (Math.abs(x[o] - y[o]) + Math.abs(x[o + 1] - y[o + 1]) + Math.abs(x[o + 2] - y[o + 2]) <= 24) ok++
    return ok / (x.length / 4)
  }
  const agree = near(mergedKeyed.faceA.preview, mergedAlpha.faceA.preview)
  check('merged B: where it is clear, the base shows through', agree >= 0.99 && !mergedKeyed.palette.some((p) => p.center === greenKey), `${(agree * 100).toFixed(1)}% of cells match`)
  const backKeyed = withB(greenBacked(), 'back', [greenKey])
  const sparse = makeSparseImage()
  let filled = true
  for (let p = 0; p < backKeyed.faceB!.index.length; p++) if (sparse.data[p * 4 + 3] === 0 && backKeyed.faceA.index[p] !== 255 && backKeyed.faceB!.index[p] !== backKeyed.backFill) filled = false
  check('back-face B: where it is clear, the back fill', filled && backKeyed.backFill !== null, `fill ${backKeyed.backFillFrom}`)
}

console.log(`\n${failures === 0 ? 'ALL CHECKS PASSED' : `${failures} CHECK(S) FAILED`}`)
process.exit(failures === 0 ? 0 : 1)
