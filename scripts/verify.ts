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
import { runPipeline, type ImageResult, type PipelineResult, buildModel, isIdentity, runImageStage, suggestColors } from '../src/core/pipeline'
import { buildPackage } from '../src/core/threemf'
import { writeBinaryStl } from '../src/core/stl'
import { buildFlatBodies, weld } from '../src/core/mesh'
import { makeZip } from '../electron/zip'
import { mirrorRgba, placeImage } from '../src/core/compose'
import { shapeAreaMm2, shapeMask } from '../src/core/shapes'
import { buildProject, parseProject } from '../src/core/project'
import { svgDocument, traceSvg } from '../src/core/svg'
import { labToRgb, lightness, rgbToLab, snapHex, toHex } from '../src/core/color'
import { keyedClusters } from '../src/core/transparent'
import { cellAt, edgeCells, loupeAt, pickOriginal, pickResult, rowOf } from '../src/core/pick'
import { boxLines, snapAngle, snapBox } from '../src/core/snap'
import { sharpen } from '../src/core/sharpen'
import { flattenRegions } from '../src/core/regions'
import { quantize } from '../src/core/quantize'
import { straightenLabels } from '../src/core/straighten'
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
  size: { widthMm: 80, heightMm: 50, linked: true, slabMm: 2.4 },
}

console.log('--- flat multicolor ---')
const flat = runPipeline({ a: makeImage(), b: null, settings })
check('palette extracted', flat.palette.length === 4, `${flat.palette.length} colors`)
const front = (r: { bodies: { back?: boolean }[] }) => r.bodies.filter((b) => !b.back).length
check('one front body per color, and one for the blank back (#82)', front(flat) === flat.palette.length && flat.bodies.length - front(flat) === 1, `${flat.bodies.length} bodies`)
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
  'the blank back is a body of its own, in the back color (#82)',
  flat.bodies.filter((x) => x.back).map((x) => x.colorIndex).join() === String(flat.backing!.colorIndex),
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
  let plain: RGB[] = []
  for (const [noise, contrast] of [[0, 0], [50, 0], [0, 10], [0, 50]]) {
    const r = runPipeline({ a: { width: W, height: H, data }, b: null, settings: { ...DEFAULT_SETTINGS, maxColors: 16, detail: 100, noise, contrast } })
    const at = noise ? ` (Noise reduction ${noise})` : contrast ? ` (Local contrast ${contrast})` : ''
    check(`16 filament colors all survive${at}`, r.palette.length === 16, `${r.palette.length} colors`)
    if (!noise && !contrast) plain = r.palette.map((p) => p.rgb)
    // The colors that print are the artwork's own, not the lifted ones (#16).
    // Higher up, CLAHE lifts the cream tile's lightness toward the white one.
    const own = r.palette.every((p) => plain.some((c) => Math.abs(c.r - p.rgb.r) + Math.abs(c.g - p.rgb.g) + Math.abs(c.b - p.rgb.b) <= 12))
    if (contrast === 10) check(`16 filament colors print as the artwork's own${at}`, own, r.palette.map((p) => p.hex).join(' '))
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

console.log('\n--- Local contrast (#16): close shades apart, printed as they are ---')
{
  // Navy | stripes of two blue-greys ΔE ≈ 3 apart | white. Merge similar (8)
  // makes the greys one color; Local contrast lifts them apart, and each still
  // prints as its own source color.
  const W = 120
  const H = 80
  const greyA = [100, 120, 140]
  const greyB = [106, 126, 146]
  const data = new Uint8ClampedArray(W * H * 4)
  for (let y = 0; y < H; y++)
    for (let x = 0; x < W; x++) {
      const c = x < 40 ? [30, 40, 60] : x >= 80 ? [240, 240, 240] : y % 16 < 8 ? greyA : greyB
      data.set([...c, 255], (y * W + x) * 4)
    }
  const img: RawImage = { width: W, height: H, data }
  const run = (contrast: number) => runImageStage({ a: img, b: null, settings: { ...DEFAULT_SETTINGS, contrast, resolution: 240 } })
  const off = run(0)
  const { contrast: _c, ...older } = DEFAULT_SETTINGS
  const legacy = runImageStage({ a: img, b: null, settings: { ...older, resolution: 240 } as Settings })
  check('Local contrast off is the run without it', off.palette.map((p) => p.hex).join() === legacy.palette.map((p) => p.hex).join() && off.faceA.index.every((v, i) => v === legacy.faceA.index[i]))
  const label = (r: ImageResult, x: number, y: number) => r.faceA.index[Math.round(y * 2) * r.faceA.width + Math.round(x * 2)]
  check('off: the two close greys are one color', label(off, 60, 36) === label(off, 60, 44))
  const on = run(100)
  check('on: the two close greys each get a color', label(on, 60, 36) !== label(on, 60, 44), `${on.palette.length} colors`)
  const printed = (r: ImageResult, x: number, y: number) => r.palette.find((p) => p.index === label(r, x, y))!.rgb
  const off3 = (c: RGB, want: number[]) => Math.abs(c.r - want[0]) + Math.abs(c.g - want[1]) + Math.abs(c.b - want[2])
  const [pa, pb] = [printed(on, 60, 36), printed(on, 60, 44)]
  const [la, lb] = [on.clusters[label(on, 60, 36)], on.clusters[label(on, 60, 44)]]
  // Within a few units: the stripes' blurred edges go to either side.
  check(
    'on: each grey prints as its source color, not the lifted one',
    off3(pa, greyA) <= 8 && off3(pb, greyB) <= 8 && off3(la, greyA) + off3(lb, greyB) > 2 * (off3(pa, greyA) + off3(pb, greyB)),
    `printed ${toHex(pa.r, pa.g, pa.b)} ${toHex(pb.r, pb.g, pb.b)}, lifted ${toHex(la.r, la.g, la.b)} ${toHex(lb.r, lb.g, lb.b)}`,
  )
  check('on: the Original pane shows the source unlifted', on.view.sourceA.every((v, i) => v === off.view.sourceA[i]))
  // With Sharpen too (#17), the greys still split and print as the source's.
  const both = runImageStage({ a: img, b: null, settings: { ...DEFAULT_SETTINGS, contrast: 100, sharpen: 50, resolution: 240 } })
  const [sa, sb] = [printed(both, 60, 36), printed(both, 60, 44)]
  check('with Sharpen: the greys each get a color, printed as the source', label(both, 60, 36) !== label(both, 60, 44) && off3(sa, greyA) <= 8 && off3(sb, greyB) <= 8, `${toHex(sa.r, sa.g, sa.b)} ${toHex(sb.r, sb.g, sb.b)}`)
  // A transparent color is keyed by the color it prints as (#38).
  const navy = on.palette.find((p) => p.index === label(on, 10, 40))!
  const keyed = runImageStage({ a: img, b: null, settings: { ...DEFAULT_SETTINGS, contrast: 100, resolution: 240, transparent: [navy.center] } })
  // The cleared navy band is cut off the model (#72): the rest, 80 x 80 source px, is the face.
  const cut = (x: number, y: number) => keyed.faceA.index[Math.floor(y * (keyed.faceA.height / H)) * keyed.faceA.width + Math.floor((x - 40) * (keyed.faceA.width / (W - 40)))]
  check(
    'on: making a color transparent clears it and keeps the rest',
    keyed.faceA.width === keyed.faceA.height && !keyed.palette.some((p) => p.index === navy.index) && keyed.palette.length === on.palette.length - 1 && cut(60, 36) !== cut(60, 44),
    `${navy.center}, ${keyed.palette.length} of ${on.palette.length} colors left, face ${keyed.faceA.width} x ${keyed.faceA.height}`,
  )

  // Per-step sweep on a soft vignette, the kind of shading it is for: one
  // step of the slider moves a boundary a little, never repaints the image.
  const VW = 160
  const VH = 120
  const vig = new Uint8ClampedArray(VW * VH * 4)
  for (let y = 0; y < VH; y++)
    for (let x = 0; x < VW; x++) {
      const t = Math.hypot(x - VW / 2, y - VH / 2) / Math.hypot(VW / 2, VH / 2)
      const ring = Math.hypot(x - 50, y - 60) < 25 ? 18 : 0
      vig.set([70 + 90 * (1 - t) + ring, 90 + 80 * (1 - t) + ring, 120 + 60 * (1 - t), 255], (y * VW + x) * 4)
    }
  // A pixel counts as changed when its color moves more than a palette nudge.
  let prev: Uint8ClampedArray | null = null
  const steps: number[] = []
  for (let level = 0; level <= 100; level++) {
    const v = runImageStage({ a: { width: VW, height: VH, data: vig }, b: null, settings: { ...DEFAULT_SETTINGS, contrast: level, resolution: VW } }).view.a
    if (prev) {
      let n = 0
      for (let i = 0; i < v.length; i += 4) if (Math.abs(v[i] - prev[i]) + Math.abs(v[i + 1] - prev[i + 1]) + Math.abs(v[i + 2] - prev[i + 2]) > 24) n++
      steps.push(n / (VW * VH))
    }
    prev = v
  }
  const median = [...steps].sort((x, y) => x - y)[50]
  const jumps = steps.map((v, i) => [v, i + 1]).filter(([v]) => v > 0.05)
  // A k-means palette can still reorganise at a step, as with any slider; rarely.
  check('one Local contrast step moves few pixels (0..100 by 1)', median <= 0.01 && jumps.length <= 3, `median ${(median * 100).toFixed(1)}%, over 5% at ${jumps.map(([v, i]) => `${i} (${(v * 100).toFixed(0)}%)`).join(', ') || 'none'}`)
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
  cornerMm: 8,
  ...patch,
})
const shapeSettings: Settings = { ...settings, resolution: 256 }
for (const kind of ['rect', 'rounded-rect', 'circle', 'hexagon', 'tag'] as ShapeKind[]) {
  const shape = shapeAt({ kind })
  const r = runPipeline({ a: makeImage(), b: null, settings: { ...shapeSettings, shape } })
  const mask = shapeMask(shape, { width: r.faceA.width, height: r.faceA.height }, 80, r.bounds.y)
  const area = mask.reduce((n, v) => n + v, 0) * (80 / r.faceA.width) * (r.bounds.y / r.faceA.height)
  const analytic = shapeAreaMm2(shape, 80, r.bounds.y)
  check(
    `${kind}: area within 1% of analytic`,
    Math.abs(area - analytic) / analytic < 0.01,
    `${area.toFixed(1)} vs ${analytic.toFixed(1)} mm²`,
  )
  check(`${kind}: outside the shape is NO_MATERIAL`, mask.every((m, p) => m === 1 || r.faceA.index[p] === 255))
}
/** The Shape's base id (#52): its own entry, or the image color it reuses. */
const baseOf = (r: ImageResult) => r.palette.find((p) => p.base)?.index ?? -1
check('a Shape fits image A inside by default', DEFAULT_SETTINGS.shape.fit === 'contain')
{
  // makeHoledImage has a transparent disc in the middle: under a shape it is
  // the solid base, in the base color, not a hole (#52).
  const r = runPipeline({ a: makeHoledImage(), b: null, settings: { ...shapeSettings, shape: shapeAt({ kind: 'circle' }) } })
  const c = r.faceA.width / 2
  const base = r.palette.find((p) => p.base)
  check("A's clear areas show the base, not a hole", base !== undefined && r.faceA.index[c * r.faceA.width + c] === base.index)
  check('the base is white by default, one extra entry', base?.hex.toLowerCase() === '#ffffff' && r.palette.filter((p) => p.base).length === 1)
  const mask = shapeMask(shapeAt({ kind: 'circle' }), { width: r.faceA.width, height: r.faceA.height }, 80, r.bounds.y)
  check('the whole shape carries material', mask.every((m, p) => m === 0 || r.faceA.index[p] !== 255))
}
{
  // A one-color logo on transparency: the base must not take the logo's color.
  const r = runPipeline({ a: makeSparseImage(), b: null, settings: { ...shapeSettings, shape: shapeAt({ kind: 'rect' }) } })
  const logo = r.palette.find((p) => !p.base)
  check(
    'a one-color logo in a rect stays distinct from the base',
    r.palette.length === 2 && logo !== undefined && baseOf(r) >= 0 && logo.hex !== r.palette.find((p) => p.base)!.hex,
    r.palette.map((p) => `${p.hex}${p.base ? ' (base)' : ''}`).join(' '),
  )
  check('the base has a filament and a body of its own', new Set(r.palette.map((p) => p.slot)).size === 2 && front(r) === 2)
  // An opaque image in a slightly wider rect: the base is a thin bar, yet its
  // row is first and T1, as it does not depend on the image.
  const bars = runPipeline({ a: makeImage(), b: null, settings: { ...shapeSettings, shape: shapeAt({ kind: 'rect' }), size: { ...shapeSettings.size, heightMm: 90 } } })
  const barBase = bars.palette.find((p) => p.base)
  check(
    'the base is the first row and T1, whatever its coverage',
    barBase !== undefined && bars.palette[0] === barBase && barBase.slot === 1 && barBase.coverage < Math.max(...bars.palette.filter((p) => !p.base).map((p) => p.coverage)),
    bars.palette.map((p) => `T${p.slot} ${p.hex} ${(p.coverage * 100).toFixed(0)}%${p.base ? ' (base)' : ''}`).join(' '),
  )
  // A base within Merge similar of the logo's color reuses it: no filament added.
  const near = runPipeline({ a: makeSparseImage(), b: null, settings: { ...shapeSettings, shape: shapeAt({ kind: 'rect', baseHex: '#C4161F' }) } })
  check(
    'a base within Merge similar of an image color adds no entry',
    near.palette.length === 1 && !near.palette[0].base && near.faceA.index[0] === near.palette[0].index,
    near.palette.map((p) => p.hex).join(' '),
  )
}
{
  // Moving A on the base is a placement, not a new palette (#52).
  const at = (transform: Transform) =>
    runPipeline({ a: makeImage(), b: null, settings: { ...shapeSettings, shape: shapeAt({ kind: 'rect', transform }) } })
  const still = at(IDENTITY_TRANSFORM)
  const moved = at({ xMm: 6, yMm: -4, scale: 0.7, rotationDeg: 20 })
  const ids = (r: ImageResult) => JSON.stringify(r.palette.map((p) => [p.index, p.center]).sort((x, y) => (x[0] as number) - (y[0] as number)))
  check(
    'moving and scaling A under a Shape changes no palette color or id',
    JSON.stringify(still.clusters) === JSON.stringify(moved.clusters) && ids(still) === ids(moved),
    ids(moved),
  )
  check('and A does move', still.faceA.index.some((v, p) => v !== moved.faceA.index[p]) && moved.aFit !== null)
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
    shapeMask(shapeAt({ kind: 'circle' }), { width: shapedDepth.faceA.width, height: shapedDepth.faceA.height }, 80, shapedDepth.bounds.y)
      .every((m, p) => m === 1 || shapedDepth.faceA.index[p] === 255),
)
{
  // makeHoledImage's clear disc shows the base, so it is in the palette.
  const r = runPipeline({
    a: makeHoledImage(),
    b: null,
    settings: { ...shapeSettings, shape: shapeAt({ kind: 'circle' }), depth: { ...settings.depth, enabled: true } },
  })
  check(
    'depth puts the base in band 0',
    r.plan !== null && baseOf(r) >= 0 && r.plan.bands[0].colorIndex === baseOf(r),
    `band 0 is ${r.plan?.bands[0].colorIndex}, base ${baseOf(r)}`,
  )
}
{
  const x = Math.round(8 / holedTag.frame.cellMm / 2)
  check('the ring hole is still a hole', holedTag.faceA.index[(holedTag.faceA.height / 2) * holedTag.faceA.width + x] === 255)
}
const contain = runPipeline({
  a: makeImage(),
  b: null,
  settings: { ...shapeSettings, shape: shapeAt({ kind: 'rect', fit: 'contain' }) },
})
// 80 x 50 rect, square art: contain leaves bars left and right, in the base.
check('contain letterboxes A, and the bars show the base', contain.faceA.index[contain.faceA.width * 128] === baseOf(contain))
const cover = runPipeline({ a: makeImage(), b: null, settings: { ...shapeSettings, shape: shapeAt({ kind: 'tag', fit: 'cover' }) } })
check('cover crops A to fill the shape', ![255, baseOf(cover)].includes(cover.faceA.index[(cover.faceA.height / 2) * cover.faceA.width - 3]))
// B on a Shape: merged and moved, on the back face around a logo, and with a color made transparent.
const onShape = (secondary: Partial<Settings['secondary']>, extra: Partial<Settings> = {}) =>
  runPipeline({
    a: makeImage(),
    b: makeSparseImage(),
    settings: { ...shapeSettings, maxColors: 6, shape: shapeAt({ kind: 'rounded-rect' }), ...extra, secondary: { ...DEFAULT_SETTINGS.secondary, placement: 'merge', ...secondary } },
  })
const shapedMerged = onShape({})
{
  const movedB = onShape({ transform: { xMm: 20, yMm: 10, scale: 0.5, rotationDeg: 0 } })
  check(
    'moving B on a Shape leaves the palette and the base id',
    JSON.stringify(movedB.clusters) === JSON.stringify(shapedMerged.clusters) && baseOf(movedB) === baseOf(shapedMerged) && baseOf(movedB) === movedB.clusters.length,
  )
  const backLogo = onShape({ placement: 'back', mirror: 'none' })
  check(
    'a back-face logo on a Shape is filled with the base',
    backLogo.backFill === baseOf(backLogo) && backLogo.backFillFrom === 'fallback',
    `fill ${backLogo.backFill}, base ${baseOf(backLogo)}`,
  )
  // A color made transparent (#38) re-runs on the plain palette; the base must not come back twice.
  const key = shapedMerged.palette.find((p) => !p.base)!.center
  const keyed = onShape({}, { transparent: [key] })
  check(
    'a transparent color under a Shape keeps one base',
    keyed.palette.filter((p) => p.base).length === 1 &&
      new Set(keyed.palette.map((p) => p.index)).size === keyed.palette.length &&
      !keyed.palette.some((p) => p.center === key),
    keyed.palette.map((p) => `${p.index}:${p.hex}${p.base ? ' (base)' : ''}`).join(' '),
  )
}
{
  // Review fixes for #52, on a 50 x 50 mm rect and 64 px art.
  const px = (f: (x: number, y: number) => number[]): RawImage => {
    const data = new Uint8ClampedArray(64 * 64 * 4)
    for (let y = 0; y < 64; y++) for (let x = 0; x < 64; x++) data.set(f(x, y), (y * 64 + x) * 4)
    return { width: 64, height: 64, data }
  }
  const sq = (s: Partial<Settings>, shape: Partial<ShapeSettings> = {}): Settings => ({
    ...shapeSettings,
    ...s,
    size: { ...shapeSettings.size, widthMm: 50 },
    shape: shapeAt({ kind: 'rect', ...shape }),
  })
  const moved = (xMm: number) => ({ transform: { xMm, yMm: 0, scale: 1, rotationDeg: 0 } })
  // A locked reverse follows A when A is moved, so the flip pair stays registered.
  const ell = (x: number, y: number) => (x >= 10 && x < 30 && y >= 10 && y < 54) || (x >= 10 && x < 50 && y >= 40 && y < 54)
  const flipA = px((x, y) => (ell(x, y) ? [200, 30, 30, 255] : [0, 0, 0, 0]))
  const flipB = px((x, y) => (ell(63 - x, y) ? [30, 30, 200, 255] : [0, 0, 0, 0]))
  const flip = runPipeline({ a: flipA, b: flipB, settings: sq({ secondary: { ...DEFAULT_SETTINGS.secondary, placement: 'merge' } }, moved(10)) })
  const red = flip.palette.find((p) => p.rgb.r > 150 && p.rgb.b < 100)?.index
  const blue = flip.palette.find((p) => p.rgb.b > 150 && p.rgb.r < 100)?.index
  let both = 0
  let either = 0
  flip.faceA.index.forEach((v, p) => {
    const f = v === red
    const k = flip.faceB?.index[p] === blue
    if (f && k) both++
    if (f || k) either++
  })
  check('a locked reverse follows A moved on a Shape', flip.bReverse && either > 0 && both / either > 0.95, `IoU ${(both / Math.max(1, either)).toFixed(3)}`)
  // Minimum line width thickens a line on A's clear areas onto the base, as on an opaque white.
  const lineCells = (bg: number[]) => {
    const r = runPipeline({ a: px((x, y) => (x === 32 && y >= 4 && y < 60 ? [0, 0, 0, 255] : bg)), b: null, settings: sq({ lineWidth: 1.2, maxColors: 2 }) })
    const black = r.palette.find((p) => p.rgb.r < 80)?.index
    return r.faceA.index.filter((v) => v === black).length
  }
  const onClear = lineCells([0, 0, 0, 0])
  const onWhite = lineCells([255, 255, 255, 255])
  check('Minimum line width thickens a line onto the base', onClear === onWhite, `${onClear} vs ${onWhite} cells`)
  // Moving A off the base never switches the base's id.
  const half = px((x) => (x < 32 ? [250, 250, 250, 255] : [200, 30, 30, 255]))
  const ids = (xMm: number) => {
    const r = runPipeline({ a: half, b: null, settings: sq({}, moved(xMm)) })
    return `${r.clusterCount} ${r.palette.map((p) => `${p.index}${p.base ? 'b' : ''}`).sort().join(',')}`
  }
  const [still, off] = [ids(0), ids(-26)]
  check('moving A keeps the base on the same id', still.split(' ')[0] === off.split(' ')[0] && !off.includes('b'), `${still} | ${off}`)
}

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
  // A shaped project from before #52 opens solid: the base color and A's transform default in.
  const preBase = JSON.parse(text)
  delete preBase.settings.shape.baseHex
  delete preBase.settings.shape.transform
  preBase.settings.shape.fit = 'cover'
  const solid = parseProject(JSON.stringify(preBase), 'old-tag.scproj')
  check(
    'an older shaped project opens solid, keeping its fit',
    solid.settings.shape.kind === 'tag' &&
      solid.settings.shape.baseHex === '#FFFFFF' &&
      isIdentity(solid.settings.shape.transform) &&
      solid.settings.shape.fit === 'cover',
  )
  preBase.settings.shape.baseHex = 'red'
  check('a malformed base color is replaced', parseProject(JSON.stringify(preBase), 'x.scproj').settings.shape.baseHex === '#FFFFFF')
  // Ruler guides (#65) round-trip; an older file has none; junk entries are dropped.
  const guided = JSON.parse(text)
  guided.settings.guides = { xs: [20, 'x', null], ys: [-12.5] }
  const g = parseProject(JSON.stringify(guided), 'g.scproj').settings.guides
  check('ruler guides open, junk dropped', JSON.stringify(g) === JSON.stringify({ xs: [20], ys: [-12.5] }))
  check('an older file has no guides', upgraded.settings.guides.xs.length === 0 && upgraded.settings.guides.ys.length === 0)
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
    settings: { ...DEFAULT_SETTINGS, maxColors: 2, resolution: 256, size: { widthMm: 40, heightMm: 50, linked: true, slabMm: 2.4 } },
  })
  const at = (x: number, y: number) => r.faceA.index[y * w + x]
  check('a thin letter stroke survives the default Detail', at(61, 115) !== at(20, 20))
  check('a speck smaller than a nozzle is still merged', at(181, 181) === at(20, 20))
}

console.log('\n--- colors that print one hex merge (#56) ---')
const [mx, my] = [...flat.palette].sort((p, q) => p.index - q.index)
// X overridden to Y's exact printed hex (any case) merges into Y's entry, under the lowest id.
const mergedXY = runPipeline({ a: makeImage(), b: null, settings, overrides: { [mx.index]: my.hex.toUpperCase() } })
const mxy = mergedXY.palette.find((p) => p.hex === my.hex)
check(
  "X to Y's hex: one entry, one T number, one body",
  mergedXY.palette.length === flat.palette.length - 1 && front(mergedXY) === mergedXY.palette.length && new Set(mergedXY.palette.map((p) => p.slot)).size === mergedXY.palette.length,
  `${mergedXY.palette.length} entries, ${mergedXY.bodies.length} bodies`,
)
check(
  'the merged entry keeps the lowest id, sums the coverage and lists its members',
  mxy?.index === Math.min(mx.index, my.index) && Math.abs(mxy.coverage - mx.coverage - my.coverage) < 1e-9 && mxy.members?.join() === [mx.index, my.index].sort((p, q) => p - q).join(),
  `${mxy?.index} ${mxy?.coverage.toFixed(3)} [${mxy?.members}]`,
)
// Two clusters overridden to one new hex; one of them alone stays apart.
const mergedNew = runPipeline({ a: makeImage(), b: null, settings, overrides: { [mx.index]: '#123456', [my.index]: '#123456' } })
check('two clusters to one hex: one entry and one body', mergedNew.palette.filter((p) => p.hex === '#123456').length === 1 && mergedNew.bodies.length === flat.bodies.length - 1)
check('clearing the override splits them again', runPipeline({ a: makeImage(), b: null, settings, overrides: { [mx.index]: '#123456' } }).bodies.length === flat.bodies.length)
const mergedSvg = traceSvg(mergedNew.faceA.index, mergedNew.faceA.width, mergedNew.faceA.height, mergedNew.palette, 80, mergedNew.bounds.y)
check('one SVG group for it', mergedSvg.groups.filter((g) => g.fill === '#123456').length === 1 && mergedSvg.groups.length === mergedNew.palette.length)
const mergedGone = runPipeline({ a: makeImage(), b: null, settings: { ...settings, removedColors: mxy?.members ?? [] }, overrides: { [mx.index]: my.hex } })
check('removing a merged row (all its members) drops the color', !mergedGone.palette.some((p) => p.hex === my.hex) && mergedGone.palette.length === flat.palette.length - 2)
const mergedDepth = runPipeline({ a: makeImage(), b: null, settings: { ...settings, depth: { ...settings.depth, enabled: true } }, overrides: { [mx.index]: my.hex } })
check('depth: one band per merged color', mergedDepth.plan?.bands.length === flat.palette.length - 1 && mergedDepth.bodies.length === mergedDepth.plan!.bands.length, `${mergedDepth.plan?.bands.length} bands`)
{
  // Two clusters printing one hex with no override (Local contrast's means on two blue-grey stripes):
  // make transparent sends one key for both; it must name both, or neither goes clear (review of #56).
  const W = 120, H = 80
  const data = new Uint8ClampedArray(W * H * 4)
  for (let y = 0; y < H; y++)
    for (let x = 0; x < W; x++)
      data.set([...(x < 40 ? [30, 40, 60] : x >= 80 ? [240, 240, 240] : y % 16 < 8 ? [100, 120, 140] : [106, 126, 146]), 255], (y * W + x) * 4)
  const img = { width: W, height: H, data }
  const s = { ...DEFAULT_SETTINGS, contrast: 100, resolution: 240, maxColors: 6 }
  const on = runPipeline({ a: img, b: null, settings: s })
  const m = on.palette.find((p) => p.members)
  const keys = [...new Set((m?.members ?? []).map((c) => toHex(on.printed[c].r, on.printed[c].g, on.printed[c].b)))]
  const off = runPipeline({ a: img, b: null, settings: { ...s, transparent: keys } })
  const white = (r: typeof on) => r.palette.find((p) => p.hex === '#f0f0f0')?.coverage ?? 0
  const keyed = keyedClusters(on.printed, keys)
  check(
    'one key clears every cluster of a merged row',
    m !== undefined && keys.length === 1 && m.members!.every((c) => keyed.has(c)) && white(off) > white(on) * 1.15,
    `${m?.hex} [${m?.members}] keyed [${[...keyed]}], white ${white(on).toFixed(3)} -> ${white(off).toFixed(3)}`,
  )
}
{
  // Alt + click arms the row of the color under the cursor; the base row arms the base.
  const row = (index: number, hex: string, base?: true) => ({ index, hex, base, rgb: { r: 0, g: 0, b: 0 }, coverage: 0, slot: 1, overridden: false, center: hex })
  const pal = [row(6, '#ffffff', true), row(2, '#3D5A80')]
  const t = rowOf(pal, '#3d5a80')
  check('alt + click: a hex arms its row, the base arms the base, else nothing', t !== null && 'index' in t && t.index === 2 && rowOf(pal, '#FFFFFF') !== null && 'base' in rowOf(pal, '#ffffff')! && rowOf(pal, '#123456') === null && rowOf(pal, null) === null)
}
check('eyedropper: a pick within ΔE 1 snaps to the palette hex', snapHex('#3e5a80', ['#3d5a80', '#ffffff']) === '#3d5a80')
check('eyedropper: a pick beyond ΔE 1 stays as picked', snapHex('#4a5a80', ['#3d5a80']) === '#4a5a80' && snapHex('#ABCDEF', []) === '#abcdef')
{
  // Background only's highlight (#63): white reaching the edge (through a clear
  // cell too) lights up; a white middle walled in by black does not.
  const w = 7
  const px = new Uint8ClampedArray(w * w * 4)
  for (let p = 0; p < w * w; p++) {
    const x = p % w, y = Math.floor(p / w)
    const ring = Math.max(Math.abs(x - 3), Math.abs(y - 3))
    px.set(ring === 3 ? (x === 0 && y === 3 ? [0, 0, 0, 0] : [255, 255, 255, 255]) : ring === 2 ? [0, 0, 0, 255] : [255, 255, 255, 255], p * 4)
  }
  const e = edgeCells(px, w, { r: 255, g: 255, b: 255 })
  check('background only highlight: the edge white lights up, the walled-in white does not', e[0] === 1 && e[3 * w] === 1 && e[3 * w + 3] === 0 && e[2 * w + 2] === 0)
  // A white cell behind a grey one (a checker's next square) lights up only once grey is clear too.
  const row = new Uint8ClampedArray([200, 200, 200, 255, 255, 255, 255, 255, 0, 0, 0, 255])
  const grey = { r: 200, g: 200, b: 200 }
  check('background only highlight: it reaches past the colors already clear', edgeCells(row, 3, { r: 255, g: 255, b: 255 })[1] === 1 && edgeCells(new Uint8ClampedArray([...row, ...row, ...row]), 3, { r: 255, g: 255, b: 255 })[4] === 1)
  const inner = new Uint8ClampedArray(5 * 5 * 4)
  for (let p = 0; p < 25; p++) { const x = p % 5, y = Math.floor(p / 5); const r = Math.max(Math.abs(x - 2), Math.abs(y - 2)); inner.set(r === 2 ? [0, 0, 0, 255] : r === 1 && x === 2 && y === 1 ? [200, 200, 200, 255] : r === 1 ? [0, 0, 0, 255] : [255, 255, 255, 255], p * 4) }
  inner.set([200, 200, 200, 255], 2 * 4)
  check('background only highlight: through a clear color only when it is passed', edgeCells(inner, 5, { r: 255, g: 255, b: 255 })[12] === 0 && edgeCells(inner, 5, { r: 255, g: 255, b: 255 }, [grey])[12] === 1)
}
// Gizmo snap guides (#59): a box near the centre snaps to it, one beyond the reach does not, the nearest line wins.
{
  const lines = [{ at: -40, name: 'edge' }, { at: 0, name: 'centered' }, { at: 40, name: 'edge' }]
  const near = snapBox({ x0: -9.5, x1: 10.5, y0: -10, y1: 10 }, lines, lines, 1)
  check('snap: a box 0.5 mm off centre snaps to it', near.x?.d === -0.5 && near.x.line.name === 'centered' && near.y?.d === 0)
  check('snap: a box filling the face reads as centered', snapBox({ x0: -38.7, x1: 41.3, y0: 0, y1: 1 }, lines, [], 1.5).x?.line.name === 'centered')
  check('snap: beyond the reach it does not', snapBox({ x0: -8, x1: 12, y0: 0, y1: 1 }, lines, [], 1).x === null)
  const two = snapBox({ x0: 0.8, x1: 20.3, y0: 0, y1: 1 }, [...lines, ...boxLines(20, 30, "B's")], [], 1)
  check('snap: the nearest line wins', two.x?.line.name === "B's edge" && Math.abs(two.x.d + 0.3) < 1e-9)
  check('snap: rotation in 15 degree steps, only when near', snapAngle(43.5) === 45 && snapAngle(40) === 40 && snapAngle(-14) === -15)
}
// Max colors from the image on load (#68): the colors it really has.
{
  const blocks = (cols: number[][], size: number, edge: (x: number, y: number) => number[] | null = () => null): RawImage => {
    const n = Math.ceil(Math.sqrt(cols.length))
    const w = n * size
    const data = new Uint8ClampedArray(w * w * 4)
    for (let y = 0; y < w; y++)
      for (let x = 0; x < w; x++) {
        const c = edge(x, y) ?? cols[Math.min(cols.length - 1, Math.floor(y / size) * n + Math.floor(x / size))]
        data.set([c[0], c[1], c[2], 255], (y * w + x) * 4)
      }
    return { width: w, height: w, data }
  }
  const nine = [[230, 40, 60], [245, 150, 60], [240, 200, 60], [90, 190, 90], [40, 190, 175], [50, 140, 225], [125, 75, 215], [30, 33, 45], [250, 250, 248]]
  const flat = suggestColors(blocks(nine, 60), DEFAULT_SETTINGS)
  check('Max colors from the image: a flat 9-color image gives 9', flat === 9, `got ${flat}`)
  // Three colors, a 1 px blended rim along every edge and JPG-like noise: still 3.
  const three = [[220, 50, 60], [40, 90, 200], [245, 240, 230], [245, 240, 230]]
  let seed = 7
  const rnd = () => ((seed = (seed * 16807) % 2147483647) / 2147483647 - 0.5) * 12
  // The rim is the mix of the two colors it separates, as anti-aliasing leaves it.
  const at = (x: number, y: number) => three[Math.floor(y / 80) * 2 + Math.floor(x / 80)]
  const mix = (p: number[], q: number[]) => p.map((v, i) => (v + q[i]) / 2)
  const noisy = blocks(three, 80, (x, y) => (x === 80 ? mix(at(79, y), at(80, y)) : y === 80 ? mix(at(x, 79), at(x, 80)) : null))
  for (let i = 0; i < noisy.data.length; i += 4) for (let c = 0; c < 3; c++) noisy.data[i + c] = noisy.data[i + c] + rnd()
  const rims = suggestColors(noisy, DEFAULT_SETTINGS)
  check('Max colors from the image: rims and noise are not colors', rims === 3, `got ${rims}`)
  // A smooth gradient has no flat colors: it gets many.
  const W = 160
  const grad = new Uint8ClampedArray(W * W * 4)
  for (let y = 0; y < W; y++) for (let x = 0; x < W; x++) grad.set([(x * 255) / W, (y * 255) / W, 255 - (x * 255) / W, 255], (y * W + x) * 4)
  const many = suggestColors({ width: W, height: W, data: grad }, DEFAULT_SETTINGS)
  check('Max colors from the image: a gradient takes many colors', many >= 10, `got ${many}`)
}
// The eyedropper button maps a click through the pane's contain fit.
check(
  'eyedropper: the pane centre is the image centre; the letterbox is nothing',
  cellAt(200, 100, 400, 200, 100, 100) === 50 * 100 + 50 && cellAt(20, 100, 400, 200, 100, 100) === null && cellAt(299.9, 199.9, 400, 200, 100, 100) === 99 * 100 + 99,
)
{
  // The loupe sits below right of the pointer, and flips at the window's right and bottom edges.
  const a = loupeAt(100, 100, 120, 20, 1000, 800)
  const b = loupeAt(950, 750, 120, 20, 1000, 800)
  check('eyedropper: the loupe sits off the pointer and flips to stay in the window', a.left === 120 && a.top === 120 && b.left === 810 && b.top === 610)
}
{
  // Picking a Result cell gives exactly that cell's row hex (the view is the mesh grid here).
  const r = mergedXY
  const n = r.faceA.index.length
  const cells = [0, n >> 2, n >> 1, (3 * n) >> 2, n - 1]
  const rowOf = (c: number) => r.palette.find((p) => p.index === c || p.members?.includes(c))?.hex
  const exact = r.view.width === r.faceA.width && cells.every((p) => pickResult(r.view.a, p, r.palette) === rowOf(r.faceA.index[p]))
  const clear = new Uint8ClampedArray([10, 20, 30, 0])
  check(
    "eyedropper: a Result cell picks its row's exact hex; a clear cell picks nothing",
    exact && pickResult(clear, 0, r.palette) === null && pickOriginal(clear, 0, []) === null && pickOriginal(new Uint8ClampedArray([62, 90, 128, 255]), 0, ['#3d5a80']) === '#3d5a80',
  )
}

console.log('\n--- smoothed outlines: closed, outward, and true to the image ---')
{
  /**
   * Each body welded: every edge used once each way (closed, two-manifold and
   * wound one way), and its signed volume. A color on both layers (the blank
   * back's, or on A and a back-face B) is a body per layer, not two stacked in
   * one (#82).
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
        if (n !== 1 || edges.get(`${q}>${p}`) !== 1) open++
      }
      return { open, vol }
    })
  const cases: [string, PipelineResult][] = [
    ['flat', flat],
    ['no blank back', noBack],
    ['chosen back color', pickedBack],
    ['holed', holed],
    ['flip design', flip],
    ['depth', depth],
    ['tag with ring hole', holedTag],
    ['shaped merged', shapedMerged],
    ['merged colors', mergedXY],
    ['merged depth', mergedDepth],
  ]
  // Random blocks: checkerboards and three-color corners everywhere, with holes (#82).
  const blocks = (seed: number): RawImage => {
    const n = 32
    const k = 4
    const colors = [[220, 40, 40, 255], [40, 60, 200, 255], [240, 220, 60, 255], [30, 30, 30, 255], [0, 0, 0, 0]]
    const data = new Uint8ClampedArray(n * k * n * k * 4)
    for (let by = 0; by < n; by++) {
      for (let bx = 0; bx < n; bx++) {
        seed = (seed * 1103515245 + 12345) % 2 ** 31
        const c = colors[seed % 9 < 1 ? 4 : seed % 4]
        for (let y = 0; y < k; y++) for (let x = 0; x < k; x++) data.set(c, ((by * k + y) * n * k + bx * k + x) * 4)
      }
    }
    return { width: n * k, height: n * k, data }
  }
  const noisy: Settings = { ...settings, maxColors: 4, mergeDE: 0, detail: 100, smoothing: 0, resolution: 128 }
  cases.push(
    ['random blocks, blank back', runPipeline({ a: blocks(1), b: null, settings: noisy })],
    ['random blocks, B on the back', runPipeline({ a: blocks(1), b: blocks(7), settings: { ...noisy, secondary: { ...noisy.secondary, placement: 'back', mirror: 'none' } } })],
  )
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

  console.log('\n--- Straighten outlines (#18) ---')
  {
    // A shallow slope with a JPG-like one-pixel wobble (navy over orange), a
    // white disk and a transparent corner. Edge smoothing is off, so only
    // Straighten moves the edges.
    const S = 160
    const px = new Uint8ClampedArray(S * S * 4)
    let seed = 7
    const rnd = () => (seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648
    // One-pixel bumps and dents, never two side by side.
    const wobble: number[] = []
    for (let x = 0; x < S; x++) {
      const r = rnd()
      wobble.push(x > 0 && wobble[x - 1] !== 0 ? 0 : r < 0.1 ? -1 : r > 0.9 ? 1 : 0)
    }
    for (let y = 0; y < S; y++)
      for (let x = 0; x < S; x++) {
        const disk = (x - 105) ** 2 + (y - 105) ** 2 < 35 ** 2
        const c = disk ? [245, 245, 240] : y < 20 + 0.3 * x + wobble[x] ? [30, 42, 90] : [238, 108, 40]
        px.set([...c, x < 12 && y > S - 12 ? 0 : 255], (y * S + x) * 4)
      }
    const st = (straighten: number) =>
      runPipeline({
        a: { width: S, height: S, data: px },
        b: null,
        settings: { ...settings, maxColors: 3, smoothing: 0, detail: 100, resolution: S, straighten },
      })
    const off = st(0)
    const idx0 = off.faceA.index
    const navy = idx0[5 * S + 80]
    const white = idx0[105 * S + 105]
    // A rasterized straight line of slope 0.3 only ever steps down one row:
    // count the cells where the navy/orange boundary steps back up or jumps.
    const jogsOf = (r: PipelineResult): number => {
      let jogs = 0
      let last = -1
      for (let x = 15; x < 60; x++) {
        let y = 0
        while (y < S && r.faceA.index[y * S + x] === navy) y++
        if (last >= 0 && (y < last || y > last + 1)) jogs++
        last = y
      }
      return jogs
    }
    // The disk's area and how far its boundary cells lie from the true circle.
    const roundness = (r: PipelineResult): { area: number; off: number } => {
      let area = 0
      let worst = 0
      for (let y = 1; y < S - 1; y++)
        for (let x = 1; x < S - 1; x++) {
          const p = y * S + x
          if (r.faceA.index[p] !== white) continue
          area++
          if ([p - 1, p + 1, p - S, p + S].some((q) => r.faceA.index[q] !== white))
            worst = Math.max(worst, Math.abs(Math.hypot(x - 105, y - 105) - 35))
        }
      return { area, off: worst }
    }
    const same = (a: Uint8Array, b: Uint8Array) => a.every((v, p) => v === b[p])
    const direct = idx0.slice()
    straightenLabels(direct, S, S, 3, 1, 0)
    check('Straighten at 0 changes nothing', same(direct, idx0))
    // At 1% only collinear points go, so the fill must give back the very
    // same cells: holes stay open, nothing gaps or overlaps.
    straightenLabels(direct, S, S, 3, 1, 1)
    check('traced and filled back unsimplified, every cell is the same', same(direct, idx0))
    const mid = st(50)
    const j0 = jogsOf(off)
    const j50 = jogsOf(mid)
    const j100 = jogsOf(st(100))
    check('a wobbly straight edge comes out straight at 50', j50 * 3 <= j0 && j100 === 0, `${j50} jogs, ${j0} at 0, ${j100} at 100`)
    const r0 = roundness(off)
    const r50 = roundness(mid)
    check(
      'a circle stays round at 50',
      r50.off <= 1.5 && Math.abs(r50.area - r0.area) / r0.area < 0.02,
      `${r50.off.toFixed(2)} px off the circle (${r0.off.toFixed(2)} at 0), area ${r50.area} vs ${r0.area}`,
    )
    const points = (r: PipelineResult) =>
      (svgDocument(traceSvg(r.faceA.index, S, S, r.palette, 80, r.bounds.y)).match(/[ML]/g) ?? []).length
    check('fewer SVG path points at 50', points(mid) < points(off), `${points(mid)} vs ${points(off)}`)
    let steps = ''
    let worstStep = 0
    let prev = idx0
    for (let s = 5; s <= 100; s += 5) {
      const r = st(s)
      const idx = r.faceA.index
      check(`Straighten ${s}: the alpha hole is untouched`, idx.every((v, p) => (v === 255) === (idx0[p] === 255)))
      if (s % 25 === 0) {
        const a = audit(r)
        check(`Straighten ${s}: every body closed and outward`, a.every((b) => b.open === 0 && b.vol > 0), a.map((b) => b.open).join(' '))
      }
      const moved = idx.reduce((n, v, p) => n + (v === prev[p] ? 0 : 1), 0)
      worstStep = Math.max(worstStep, moved)
      steps += `${moved} `
      prev = idx
    }
    check('each 5% step moves only a few cells (per-step sweep)', worstStep < S * S * 0.01, `cells moved per step: ${steps.trim()}`)
  }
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
  const frameBounds = (m: { frame: { gridH: number; cellYMm: number; zLevels: Float64Array } }) => ({
    y: m.frame.gridH * m.frame.cellYMm,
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

console.log('\n--- a small printed part runs quickly (#85) ---')
{
  // A 16 px disc on a 512 px transparent canvas: cut to its part (#72) and
  // upscaled 64x, Edge smoothing used to take minutes on it.
  const data = new Uint8ClampedArray(512 * 512 * 4)
  for (let y = 248; y < 264; y++)
    for (let x = 248; x < 264; x++) {
      const d = Math.hypot(x - 255.5, y - 255.5) / 8
      data.set(d < 0.6 ? [220, 40, 40, 255] : d < 0.8 ? [40, 60, 200, 255] : [250, 250, 250, 255], (y * 512 + x) * 4)
    }
  const tiny = { width: 512, height: 512, data }
  const t0 = performance.now()
  const k = suggestColors(tiny, DEFAULT_SETTINGS)
  const r = runPipeline({ a: tiny, b: null, settings: { ...DEFAULT_SETTINGS, mode: '3d', maxColors: k } })
  const ms = performance.now() - t0
  check('a 16 px part loads and runs in seconds, not minutes', ms < 10000 && r.bodies.length > 0, `${ms.toFixed(0)} ms, ${r.palette.length} colors`)
}

console.log('\n--- transparent colors: the live clusters follow the clean-up (#86) ---')
{
  // K red | X, the Lab midpoint of K and J | J blue, on white. With K clear
  // at Detail 0, X folds away as K's edge blend; at Detail 100 it is live,
  // and must not stay folded because the plain run was cached at Detail 0.
  const K = { r: 200, g: 20, b: 20 }
  const J = { r: 20, g: 20, b: 200 }
  const lab = new Float32Array(6)
  rgbToLab(K.r, K.g, K.b, lab, 0)
  rgbToLab(J.r, J.g, J.b, lab, 3)
  const X = labToRgb((lab[0] + lab[3]) / 2, (lab[1] + lab[4]) / 2, (lab[2] + lab[5]) / 2)
  const make = (): RawImage => {
    const data = new Uint8ClampedArray(200 * 200 * 4)
    for (let y = 0; y < 200; y++)
      for (let x = 0; x < 200; x++) {
        const c = x >= 90 && x < 110 && y >= 90 && y < 110 ? X : x < 90 ? K : x >= 110 ? J : { r: 250, g: 250, b: 250 }
        data.set([c.r, c.g, c.b, 255], (y * 200 + x) * 4)
      }
    return { width: 200, height: 200, data }
  }
  const base: Settings = { ...DEFAULT_SETTINGS, mode: '3d', maxColors: 4, mergeDE: 0, smoothing: 0, resolution: 200, transparent: [toHex(K.r, K.g, K.b)], size: { widthMm: 10, heightMm: 10, linked: true, slabMm: 2 } }
  const a = make()
  runImageStage({ a, b: null, settings: { ...base, detail: 0 } })
  const warm = runImageStage({ a, b: null, settings: { ...base, detail: 100 } })
  const fresh = runImageStage({ a: make(), b: null, settings: { ...base, detail: 100 } })
  const pal = (r: ImageResult) => r.palette.map((p) => p.hex).sort().join(' ')
  check('a Detail change after keying keeps the same colors as a fresh run', pal(warm) === pal(fresh), `warm ${pal(warm)} / fresh ${pal(fresh)}`)
  // A guide moves nothing: it must not choose the palette again.
  const g0 = runImageStage({ a, b: null, settings: { ...base, detail: 100, guides: { xs: [3], ys: [] } } })
  check('a guide leaves the keyed palette as it was', pal(g0) === pal(warm))
}

console.log('\n--- cap triangles share the walls\' vertices (#88) ---')
{
  // Every edge of every body used once each way.
  const open = (m: Uint8Array, w: number, h: number, k: number) => {
    let n = 0
    for (const body of buildFlatBodies(m, null, w, h, k, w, h, 1, null).bodies) {
      const { triangles: t } = weld(body, { gridW: w * 2, gridH: h * 2, cellMm: 0.5, cellYMm: 0.5, zLevels: Float64Array.from([0, 1]), originX: 0, originY: 0 })
      const e = new Map<string, number>()
      for (let i = 0; i < t.length; i += 3)
        for (const [p, q] of [[t[i], t[i + 1]], [t[i + 1], t[i + 2]], [t[i + 2], t[i]]]) e.set(`${p}>${q}`, (e.get(`${p}>${q}`) ?? 0) + 1)
      for (const [key, c] of e) {
        const [p, q] = key.split('>')
        if (c !== 1 || e.get(`${q}>${p}`) !== 1) n++
      }
    }
    return n
  }
  // Two one-pixel holes on a 45° line: earcut bridged one through the other's corner.
  const two = new Uint8Array(81)
  two[4 * 9 + 4] = 255
  two[6 * 9 + 2] = 255
  check('two holes on a 45° line: no open cap edges', open(two, 9, 9, 1) === 0, `${open(two, 9, 9, 1)} open`)
  // Blobs of 3 colors with 1-3 px holes, as in the review (it found 1 in 50 open).
  let bad = 0
  for (let seed = 1; seed <= 200; seed++) {
    let s = seed
    const rnd = () => (s = (s * 1103515245 + 12345) % 2 ** 31) / 2 ** 31
    const m = new Uint8Array(64 * 64)
    for (let i = 0; i < 120; i++) {
      const cx = Math.floor(rnd() * 64), cy = Math.floor(rnd() * 64), r = 1 + rnd() * 5, c = Math.floor(rnd() * 3)
      for (let y = 0; y < 64; y++) for (let x = 0; x < 64; x++) if ((x - cx) ** 2 + (y - cy) ** 2 <= r * r) m[y * 64 + x] = c
    }
    for (let i = 0; i < 12; i++) {
      const cx = Math.floor(rnd() * 64), cy = Math.floor(rnd() * 64), r = rnd() * 1.6
      for (let y = 0; y < 64; y++) for (let x = 0; x < 64; x++) if ((x - cx) ** 2 + (y - cy) ** 2 <= r * r) m[y * 64 + x] = 255
    }
    if (open(m, 64, 64, 3)) bad++
  }
  check('200 blobby maps with small holes: every body edge-manifold', bad === 0, `${bad} with open edges`)
}

console.log('\n--- size: Width and Height (#72) ---')
{
  // The model's real size: the welded vertices' box, as the 3MF and STL write them.
  const meshBox = (m: PipelineResult) => {
    let [x0, x1, y0, y1] = [Infinity, -Infinity, Infinity, -Infinity]
    for (const body of m.bodies) {
      const v = weld(body, m.frame).vertices
      for (let i = 0; i < v.length; i += 3) {
        x0 = Math.min(x0, v[i])
        x1 = Math.max(x1, v[i])
        y0 = Math.min(y0, v[i + 1])
        y1 = Math.max(y1, v[i + 1])
      }
    }
    return { w: x1 - x0, h: y1 - y0 }
  }
  const within = (a: number, b: number, tol = 0.01) => Math.abs(a - b) <= tol
  const solid = (w: number, h: number, art?: { x0: number; y0: number; x1: number; y1: number }): RawImage => {
    const data = new Uint8ClampedArray(w * h * 4)
    for (let p = 0; p < w * h; p++) {
      const x = p % w
      const y = Math.floor(p / w)
      const on = !art || (x >= art.x0 && x < art.x1 && y >= art.y0 && y < art.y1)
      data.set(on ? (x < w / 2 ? [200, 40, 40, 255] : [40, 40, 200, 255]) : [0, 0, 0, 0], p * 4)
    }
    return { width: w, height: h, data }
  }
  const sz = (patch: Partial<Settings['size']>, more: Partial<Settings> = {}): Settings => ({
    ...settings,
    mode: '3d',
    resolution: 256,
    backing: { ...settings.backing, enabled: false },
    ...more,
    size: { ...settings.size, widthMm: 80, ...patch },
  })
  const box = (r: PipelineResult) => `${meshBox(r).w.toFixed(3)} x ${meshBox(r).h.toFixed(3)} mm, bounds ${r.bounds.x.toFixed(3)} x ${r.bounds.y.toFixed(3)}`

  // Transparent padding no longer shrinks the print.
  const padded = runPipeline({ a: solid(400, 400, { x0: 100, y0: 150, x1: 300, y1: 250 }), b: null, settings: sz({}) })
  check('a padded PNG prints Width wide, Height from its printed part', within(meshBox(padded).w, 80) && within(meshBox(padded).h, 40) && within(padded.bounds.y, 40), box(padded))
  // A background made transparent counts as clear too.
  const onWhite = solid(400, 400)
  for (let p = 0; p < 400 * 400; p++) if (p % 400 < 100 || p % 400 >= 300) onWhite.data.set([255, 255, 255, 255], p * 4)
  const white0 = runImageStage({ a: onWhite, b: null, settings: sz({}) })
  const whiteKey = white0.palette.find((p) => p.rgb.r > 240 && p.rgb.g > 240)!.center
  const keyed = runPipeline({ a: onWhite, b: null, settings: sz({}, { transparent: [whiteKey] }) })
  check('a background made transparent is cut off too', within(meshBox(keyed).w, 80) && within(meshBox(keyed).h, 160) && within(keyed.bounds.y, 160), box(keyed))
  // Height is the exact aspect, not the grid's rounding.
  const r32 = runPipeline({ a: solid(300, 200), b: null, settings: sz({}) })
  check('linked: an opaque 300 x 200 image is 80 x 53.333 mm', within(r32.bounds.y, 160 / 3, 1e-9) && within(meshBox(r32).h, 160 / 3), box(r32))
  // Unlinked: exactly W x H, the image stretched.
  const free = runPipeline({ a: solid(300, 200), b: null, settings: sz({ linked: false, heightMm: 30 }) })
  check('unlinked: exactly Width x Height', within(meshBox(free).w, 80) && within(meshBox(free).h, 30) && free.bounds.y === 30, box(free))
  // A Shape keeps its Height at every Mesh grid step.
  const rect = { ...settings.shape, kind: 'rect' as const }
  const tags = [128, 384, 1024].map((resolution) => runPipeline({ a: solid(300, 200), b: null, settings: sz({ heightMm: 37 }, { resolution, shape: rect }) }))
  check('a rect Shape is Width x Height at every Mesh grid', tags.every((t) => within(meshBox(t).w, 80) && within(meshBox(t).h, 37)), tags.map(box).join('; '))
  // Linked, a circle is round; unlinked, an ellipse.
  const circle = { ...settings.shape, kind: 'circle' as const }
  const round = runImageStage({ a: solid(300, 200), b: null, settings: sz({ heightMm: 30 }, { shape: circle }) })
  const oval = runImageStage({ a: solid(300, 200), b: null, settings: sz({ linked: false, heightMm: 40 }, { shape: circle }) })
  const ovalArea = shapeMask(circle, oval.faceA, 80, 40).reduce((n, v) => n + v, 0) * (80 / oval.faceA.width) * (40 / oval.faceA.height)
  check(
    'a circle is round linked, an ellipse unlinked',
    round.bounds.y === 80 && oval.bounds.y === 40 && Math.abs(ovalArea - shapeAreaMm2(circle, 80, 40)) / ovalArea < 0.01,
    `${round.bounds.y} mm; ellipse ${ovalArea.toFixed(1)} mm²`,
  )
  // The SVG says the same size.
  const svgOf = (r: ImageResult) => svgDocument(traceSvg(r.faceA.index, r.faceA.width, r.faceA.height, r.palette, r.bounds.x, r.bounds.y))
  check('the SVG is Width x Height', svgOf(r32).includes('width="80mm" height="53.333mm"') && svgOf(free).includes('height="30mm"'))
  // A flip pair in padded canvases still locks as each other's reverse.
  const half = (mirror: boolean): RawImage => {
    const img = solid(200, 200)
    for (let p = 0; p < 200 * 200; p++) {
      const x = mirror ? 199 - (p % 200) : p % 200
      const y = Math.floor(p / 200)
      // An L of art: asymmetric, so only its mirror matches.
      if (!(x >= 40 && x < 160 && y >= 60 && y < 140 && (x < 80 || y >= 110))) img.data[p * 4 + 3] = 0
    }
    return img
  }
  const pair = runImageStage({ a: half(false), b: half(true), settings: sz({}, { secondary: { ...settings.secondary, placement: 'merge' } }) })
  check('a padded flip pair still locks as the reverse', pair.bReverse === true && pair.placement === 'back', `${pair.placement}`)
  const stretched = runImageStage({ a: half(false), b: half(true), settings: sz({ linked: false, heightMm: 87 }, { secondary: { ...settings.secondary, placement: 'merge' } }) })
  check('unlinked, the flip pair still locks (B is stretched with A)', stretched.bReverse === true, `${stretched.placement}`)
  // A layer drawn on A's very canvas stays registered with A when A is cut to its printed part.
  const layer = solid(400, 400, { x0: 0, y0: 0, x1: 0, y1: 0 })
  for (let p = 0; p < 400 * 400; p++) {
    const x = p % 400
    const y = Math.floor(p / 400)
    if (x >= 110 && x < 130 && y >= 160 && y < 180) layer.data.set([30, 200, 60, 255], p * 4)
  }
  const reg = runImageStage({ a: solid(400, 400, { x0: 100, y0: 150, x1: 300, y1: 250 }), b: layer, settings: sz({}, { secondary: { ...settings.secondary, placement: 'merge' } }) })
  const k = reg.faceA.width / 200
  const hexAt = (x: number, y: number) => reg.palette.find((p) => p.index === reg.faceA.index[Math.floor(y * k) * reg.faceA.width + Math.floor(x * k)])?.hex ?? 'clear'
  const green = (h: string) => parseInt(h.slice(3, 5), 16) > 150
  check('a layer on the canvas of A stays registered with it', green(hexAt(20, 20)) && !green(hexAt(60, 20)) && !green(hexAt(20, 60)), `${hexAt(20, 20)} at the layer, ${hexAt(60, 20)} beside it; ${reg.placement}`)
  // Older projects: a Shape's height moves into Size.
  const old = JSON.parse(buildProject({ name: 'h', settings: DEFAULT_SETTINGS, overrides: {}, images: { a: { name: 'a.png', bytes: new Uint8Array([1]) }, b: null } }))
  delete old.settings.size.heightMm
  delete old.settings.size.linked
  old.settings.shape.heightMm = 37
  old.settings.shape.kind = 'rect'
  const opened = parseProject(JSON.stringify(old), 'h.scproj').settings
  check('an older shaped project keeps its height, linked', opened.size.heightMm === 37 && opened.size.linked === true && !('heightMm' in opened.shape), JSON.stringify(opened.size))
  check('opening it leaves the defaults alone', DEFAULT_SETTINGS.size.heightMm === 50)
}

console.log('\n--- SVG mode (#9) ---')
{
  const near = (x: number, y: number) => Math.abs(x - y) < 1e-9
  const svgSettings: Settings = { ...settings, mode: 'svg' }
  const img = runImageStage({ a: makeImage(), b: null, settings: svgSettings })
  const art = traceSvg(img.faceA.index, img.faceA.width, img.faceA.height, img.palette, img.bounds.x, img.bounds.y)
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
  const heightMm = img.bounds.y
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
  const rough = { contrast: 0, noise: 0, sharpen: 0, regions: 0, smoothing: 0, straighten: 0, detail: 100, lineWidth: 0, transparent: [] as string[], backgroundOnly: false }
  const smooth = { contrast: 0, noise: 0, sharpen: 0, regions: 0, smoothing: 100, straighten: 0, detail: 0, lineWidth: 0, transparent: [] as string[], backgroundOnly: false }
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
  const base: Settings = { ...settings, maxColors: 3, size: { widthMm: 10, heightMm: 50, linked: true, slabMm: 2 } }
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
  const art = traceSvg(svgKeyed.faceA.index, svgKeyed.faceA.width, svgKeyed.faceA.height, svgKeyed.palette, svgKeyed.bounds.x, svgKeyed.bounds.y)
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

  // A logo on a checker baked into the pixels, as in a JPG (#53): one checker
  // color made clear and the other removed with × must clear the checker as
  // keying both does, not fill the removed squares with a kept color.
  const checker = (inner = false) => {
    const w = 96
    const data = new Uint8ClampedArray(w * w * 4)
    for (let p = 0; p < w * w; p++) {
      const x = p % w
      const y = Math.floor(p / w)
      const d = Math.hypot(x - w / 2, y - w / 2)
      const c = inner && d < 8 ? [252, 252, 252] : d < 20 ? [230, 110, 40] : d < 24 ? [40, 44, 50] : (Math.floor(x / 12) + Math.floor(y / 12)) % 2 ? [204, 204, 204] : [252, 252, 252]
      data.set([...c, 255], p * 4)
    }
    return { width: w, height: w, data }
  }
  const ck = { ...settings, maxColors: 6, resolution: 96 }
  const ckPlain = runImageStage({ a: checker(), b: null, settings: ck })
  const greys = ckPlain.palette.filter((p) => p.rgb.r === p.rgb.g && p.rgb.g === p.rgb.b).sort((x, y) => y.rgb.r - x.rgb.r)
  const [ckWhite, ckGrey] = greys
  const clearCells = (r: ImageResult) => r.faceA.index.filter((v) => v === 255).length
  const ckBoth = clearCells(runImageStage({ a: checker(), b: null, settings: { ...ck, transparent: [ckWhite.center, ckGrey.center] } }))
  const ckMixed = [
    runImageStage({ a: checker(), b: null, settings: { ...ck, transparent: [ckWhite.center], removedColors: [ckGrey.index] } }),
    runImageStage({ a: checker(), b: null, settings: { ...ck, transparent: [ckGrey.center], removedColors: [ckWhite.index] } }),
  ].map(clearCells)
  check(
    'one checker color clear, the other removed: the checker still clears',
    ckMixed.every((n) => n >= ckBoth * 0.99),
    `${ckMixed.join(' / ')} clear cells, ${ckBoth} with both clear`,
  )
  // Background only (#55): the keys clear what connects to the border, so a
  // checker shade enclosed in the logo (a white middle) stays solid.
  // Cleared, the checker is cut off the model (#72): the face is the logo's 48 px box, centred.
  const srcDist = (r: ImageResult, p: number) => {
    const n = r.faceA.width
    return Math.hypot((p % n) + 0.5 - n / 2, Math.floor(p / n) + 0.5 - n / 2) * (48 / n)
  }
  const inside = (r: ImageResult) => r.faceA.index.filter((v, p) => v !== 255 && srcDist(r, p) < 6).length
  const ring = (r: ImageResult) => r.faceA.index.filter((v, p) => v === 255 && srcDist(r, p) > 26).length
  const count = (r: ImageResult, f: (d: number) => boolean) => r.faceA.index.reduce((n, _, p) => n + (f(srcDist(r, p)) ? 1 : 0), 0)
  const bothKeys = [ckWhite.center, ckGrey.center]
  const bgOn = runImageStage({ a: checker(true), b: null, settings: { ...ck, transparent: bothKeys, backgroundOnly: true } })
  const bgOff = runImageStage({ a: checker(true), b: null, settings: { ...ck, transparent: bothKeys, backgroundOnly: false } })
  const discCells = count(bgOn, (d) => d < 6)
  const outer = count(bgOn, (d) => d > 26)
  check('background only: the checker clears, an enclosed checker shade stays solid', bgOn.faceA.width === bgOn.faceA.height && inside(bgOn) === discCells && ring(bgOn) >= outer * 0.99, `${inside(bgOn)}/${discCells} solid inside, ${ring(bgOn)}/${outer} clear outside, face ${bgOn.faceA.width}`)
  check('background only off: the enclosed shade clears too', inside(bgOff) === 0, `${inside(bgOff)} solid inside`)
  const { backgroundOnly: _bo, ...beforeBg } = { ...ck, transparent: bothKeys }
  const today = runImageStage({ a: checker(true), b: null, settings: beforeBg as Settings })
  check('background only off: identical to settings without it', today.faceA.index.every((v, i) => v === bgOff.faceA.index[i]))
  const bgMixed = runImageStage({ a: checker(true), b: null, settings: { ...ck, transparent: [ckWhite.center], removedColors: [ckGrey.index], backgroundOnly: true } })
  check('background only, one shade clear and the other removed: the checker still clears, the middle stays', inside(bgMixed) === discCells && ring(bgMixed) >= outer * 0.99, `${inside(bgMixed)}/${discCells} solid inside, ${ring(bgMixed)}/${outer} clear outside`)
  // Removing the art's rings (not on the border) must not let the flood into the middle.
  const ringIds = ckPlain.palette.filter((p) => p.rgb.r !== p.rgb.g || p.rgb.r < 100).map((p) => p.index)
  const bgRings = runImageStage({ a: checker(true), b: null, settings: { ...ck, transparent: bothKeys, removedColors: ringIds, backgroundOnly: true } })
  check('background only, the rings removed: the middle stays solid', ringIds.length >= 2 && inside(bgRings) === discCells && ring(bgRings) >= outer * 0.99, `${ringIds.length} removed, ${inside(bgRings)}/${discCells} solid inside, ${ring(bgRings)}/${outer} clear outside`)
  const flagged = parseProject(
    buildProject({ name: 'f', settings: { ...DEFAULT_SETTINGS, backgroundOnly: true }, overrides: {}, images: { a: { name: 'a.png', bytes: new Uint8Array([1]) }, b: null } }),
    'f.scproj',
  )
  const { backgroundOnly: _o, ...preBg } = DEFAULT_SETTINGS
  const preOpened = parseProject(buildProject({ name: 'p', settings: preBg as Settings, overrides: {}, images: { a: { name: 'a.png', bytes: new Uint8Array([1]) }, b: null } }), 'p.scproj')
  check('background only: a project keeps it per image, older ones open with it off', flagged.settings.backgroundOnly && !flagged.settings.secondary.cleanup.backgroundOnly && !preOpened.settings.backgroundOnly)
  // B's flag is its own: A keeps its middle, a back-face B with it off loses it to the back fill.
  // An orange back fill, so a white middle on B is not mistaken for it.
  const ckOrange = ckPlain.palette.find((p) => p.rgb.r > 200 && p.rgb.b < 100)!.index
  const bothSides = (aOn: boolean, bOn: boolean, aKeys = bothKeys) =>
    runImageStage({
      a: checker(true),
      b: checker(true),
      settings: { ...ck, mode: '3d', backing: { ...ck.backing, colorIndex: ckOrange }, transparent: aKeys, backgroundOnly: aOn, secondary: { ...ck.secondary, placement: 'back', mirror: 'none', cleanup: { ...DEFAULT_CLEANUP, transparent: bothKeys, backgroundOnly: bOn } } },
    })
  const mid = 48 * 96 + 48
  const aOnB = bothSides(true, false)
  const bOnly = bothSides(true, true, [])
  check(
    "background only: B's flag is independent of A's",
    aOnB.faceA.index[mid] !== 255 && aOnB.faceB!.index[mid] === aOnB.backFill && bOnly.faceB!.index[mid] !== bOnly.backFill && bOnly.faceB!.index[mid] !== 255,
    `on/off: A ${aOnB.faceA.index[mid]} B ${aOnB.faceB?.index[mid]} fill ${aOnB.backFill}; B on: B ${bOnly.faceB?.index[mid]} fill ${bOnly.backFill}`,
  )
  // Only key-cleared cells count as clear there: an outline ring on a PNG's own
  // alpha, removed while an unrelated dot is clear, still folds into the fill.
  const ringed = () => {
    const w = 96
    const data = new Uint8ClampedArray(w * w * 4)
    for (let p = 0; p < w * w; p++) {
      const d = Math.hypot((p % w) - w / 2, Math.floor(p / w) - w / 2)
      if (d < 40) data.set([...(d < 6 ? [40, 110, 200] : d < 34 ? [245, 100, 27] : [30, 30, 35]), 255], p * 4)
    }
    return { width: w, height: w, data }
  }
  const rg = { ...settings, maxColors: 3, resolution: 96 }
  const rgPal = runImageStage({ a: ringed(), b: null, settings: rg }).palette
  const rgDark = rgPal.reduce((x, y) => (y.rgb.r + y.rgb.g + y.rgb.b < x.rgb.r + x.rgb.g + x.rgb.b ? y : x))
  const rgBlue = rgPal.find((p) => p.rgb.b > 150)!
  const rgKeyed = clearCells(runImageStage({ a: ringed(), b: null, settings: { ...rg, transparent: [rgBlue.center] } }))
  const rgBoth = clearCells(runImageStage({ a: ringed(), b: null, settings: { ...rg, transparent: [rgBlue.center], removedColors: [rgDark.index] } }))
  check('removing an outline on real alpha with another color clear keeps the outline', rgBoth === rgKeyed, `${rgBoth} clear cells, ${rgKeyed} with the dot clear alone`)

  // A cleared color's edge blends are not the user's removal: a soft rim
  // between a disc and a cleared background still folds into the disc.
  const soft = () => {
    const w = 96
    const data = new Uint8ClampedArray(w * w * 4)
    for (let p = 0; p < w * w; p++) {
      const t = Math.min(1, Math.max(0, (Math.hypot((p % w) - w / 2, Math.floor(p / w) - w / 2) - 28) / 4))
      data.set([245 + (20 - 245) * t, 100 + (40 - 100) * t, 27 + (90 - 27) * t, 255].map(Math.round), p * 4)
    }
    return { width: w, height: w, data }
  }
  const sf = { ...settings, maxColors: 6, mergeDE: 0, resolution: 96 }
  const sfNavy = runImageStage({ a: soft(), b: null, settings: sf }).palette.find((p) => p.rgb.b > p.rgb.r)!
  const sfSolid = 96 * 96 - clearCells(runImageStage({ a: soft(), b: null, settings: { ...sf, transparent: [sfNavy.center] } }))
  check('a cleared background: its edge blend folds into the disc, not the hole', sfSolid >= Math.PI * 30 * 30 * 0.97, `${sfSolid} solid cells, disc to the rim's middle ${Math.round(Math.PI * 900)}`)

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
  // #44: the Original pane is the image as loaded, cleared colors and all.
  const samePx = (x: Uint8ClampedArray | null, y: Uint8ClampedArray | null) => !!x && !!y && x.length === y.length && x.every((v, i) => v === y[i])
  const plainA = runImageStage({ a: makeImage(), b: null, settings })
  const keyedA = runImageStage({ a: makeImage(), b: null, settings: { ...settings, transparent: [KEY] } })
  check('Original pane: A untouched by a transparent color', samePx(plainA.view.sourceA, keyedA.view.sourceA) && !samePx(plainA.view.a, keyedA.view.a))
  check('Original pane: a merged B untouched by a transparent color', samePx(plainB.view.sourceB, mergedKeyed.view.sourceB) && samePx(plainB.view.sourceA, mergedKeyed.view.sourceA))
}

console.log('\n--- Minimum line width (#15) ---')
{
  // 200 px over 40 mm: a cell is 0.2 mm. White, an orange square with a 1px
  // black outline, and at the bottom a 1px mid-gray seam (a mix of the two)
  // between a dark gray and a white band.
  const w = 200
  const ring = (lineWidth: number) => {
    const data = new Uint8ClampedArray(w * w * 4)
    for (let y = 0; y < w; y++)
      for (let x = 0; x < w; x++) {
        const inside = x > 40 && x < 160 && y > 20 && y < 140
        const onRing = !inside && x >= 40 && x <= 160 && y >= 20 && y <= 140
        let c = onRing ? [20, 20, 20] : inside ? [238, 134, 64] : [250, 250, 250]
        if (y >= 160) c = x < 100 ? [70, 70, 70] : x === 100 ? [160, 160, 160] : [250, 250, 250]
        data.set([...c, 255], (y * w + x) * 4)
      }
    return runImageStage({
      a: { width: w, height: w, data },
      b: null,
      settings: { ...DEFAULT_SETTINGS, mode: '3d', maxColors: 6, mergeDE: 0, smoothing: 0, resolution: w, size: { widthMm: 40, heightMm: 50, linked: true, slabMm: 2 }, lineWidth },
    })
  }
  // Cells of the outline's color across its left side, on row 80.
  const blackRun = (r: ReturnType<typeof ring>) => {
    const idx = r.faceA.index
    const black = idx[80 * w + 40]
    let n = 0
    for (let x = 20; x < 60; x++) if (idx[80 * w + x] === black) n++
    return n
  }
  const seam = (r: ReturnType<typeof ring>) => {
    const idx = r.faceA.index
    return idx[180 * w + 100] !== idx[180 * w + 80] && idx[180 * w + 100] !== idx[180 * w + 120]
  }
  const off = ring(0)
  const thick = ring(0.4)
  check('Minimum line width is off by default', DEFAULT_SETTINGS.lineWidth === 0 && DEFAULT_CLEANUP.lineWidth === 0)
  check('off: a 1px ring stays 1 cell (0.2 mm) and a 1px blend seam stays', blackRun(off) === 1 && seam(off), `${blackRun(off)} cells`)
  check('at 0.4 mm a 1px line is thickened to at least 0.4 mm', blackRun(thick) * 0.2 >= 0.4 - 1e-9, `${(blackRun(thick) * 0.2).toFixed(1)} mm`)
  check('at 0.4 mm a 1px blend seam is removed, not thickened', !seam(thick))
  // Each 0.05 mm step changes only a few % of the cells.
  const steps: number[] = []
  let prev = off.faceA.index
  for (let step = 1; step <= 24; step++) {
    const next = ring(step * 0.05).faceA.index
    let d = 0
    for (let i = 0; i < next.length; i++) if (next[i] !== prev[i]) d++
    steps.push(d / next.length)
    prev = next
  }
  const worst = Math.max(...steps)
  check('each 0.05 mm step changes only a few % of the cells', worst <= 0.03, `worst step ${(worst * 100).toFixed(1)}%: ${steps.map((d) => (d * 100).toFixed(1)).join(' ')}`)
  const { lineWidth: _l, ...olderSettings } = DEFAULT_SETTINGS
  const older = parseProject(
    buildProject({ name: 'l', settings: olderSettings as Settings, overrides: {}, images: { a: { name: 'a.png', bytes: new Uint8Array([1]) }, b: null } }),
    'l.scproj',
  )
  check('an older project opens with Minimum line width off', older.settings.lineWidth === 0 && older.settings.secondary.cleanup.lineWidth === 0)
}

console.log('\n--- Sharpen: soft edges leave no blend colors (#17) ---')
{
  const W = 96
  const s3 = { ...DEFAULT_SETTINGS, mode: '3d' as const, maxColors: 16, resolution: W * 2 }
  // Navy | white, blended over `soft` source pixels: wider than the thin-band fold.
  const NAVY = [20, 30, 50]
  const WHITE = [240, 240, 240]
  const step = (soft: number): RawImage => {
    const d = new Uint8ClampedArray(W * W * 4)
    for (let y = 0; y < W; y++)
      for (let x = 0; x < W; x++) {
        const t = Math.max(0, Math.min(1, (x - 48) / soft + 0.5))
        d.set([...NAVY.map((v, i) => v + (WHITE[i] - v) * t), 255], (y * W + x) * 4)
      }
    return { width: W, height: W, data: d }
  }
  const soft = step(6)
  const at = (sharpen: number, img = soft) => runPipeline({ a: img, b: null, settings: { ...s3, sharpen } })
  const hexes = (r: PipelineResult) => r.palette.map((p) => `${p.hex} ${(p.coverage * 100).toFixed(1)}%`).join(' ')
  const { sharpen: _off, ...old } = s3
  const r0 = at(0)
  const legacy = runPipeline({ a: soft, b: null, settings: old as Settings })
  check('Sharpen off (or absent, an older project) leaves the result unchanged', r0.faceA.index.every((v, i) => v === legacy.faceA.index[i]) && hexes(r0) === hexes(legacy))
  check('without Sharpen a 6px soft edge keeps blend colors (the case it is for)', r0.palette.length > 2, hexes(r0))
  const r50 = at(50)
  check('Sharpen 50: the soft navy|white step is two colors', r50.palette.length === 2, hexes(r50))
  const rgbOf = (hex: string) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16))
  const off = (hex: string, want: number[]) => Math.max(...rgbOf(hex).map((v, i) => Math.abs(v - want[i])))
  const drift = Math.max(...r50.palette.map((p) => Math.min(off(p.hex, NAVY), off(p.hex, WHITE))))
  // Exact: OpenCV's 8-bit Lab round trip alone moves the sharpened colors a level.
  check('Sharpen: the printed colors are the source colors, not sharpened ones', drift === 0, `max ${drift} levels off`)
  // A hard step: no light or dark halo, at full strength.
  const hard = step(1)
  const sharp = sharpen(hard, 100)
  let lo = Infinity
  let hi = -Infinity
  for (let p = 0; p < W * W; p++) {
    const l = lightness(sharp.data[p * 4], sharp.data[p * 4 + 1], sharp.data[p * 4 + 2])
    lo = Math.min(lo, l)
    hi = Math.max(hi, l)
  }
  const navyL = lightness(NAVY[0], NAVY[1], NAVY[2])
  const whiteL = lightness(WHITE[0], WHITE[1], WHITE[2])
  check('Sharpen 100: no halo along a hard edge (lightness stays within navy..white)', lo >= navyL - 1 && hi <= whiteL + 1, `L ${lo.toFixed(1)}..${hi.toFixed(1)} vs ${navyL.toFixed(1)}..${whiteL.toFixed(1)}`)
  const rh = at(100, hard)
  check('Sharpen 100: a hard navy|white step stays two colors', rh.palette.length === 2, hexes(rh))
  // Icon.jpg's arcs, wider: an orange band on navy with a 4px tan chroma-bleed
  // rim each side, too wide for the thin-band fold alone.
  const bleed = new Uint8ClampedArray(W * W * 4)
  for (let y = 0; y < W; y++)
    for (let x = 0; x < W; x++) {
      const c = (y >= 36 && y < 40) || (y >= 56 && y < 60) ? [218, 126, 79] : y >= 40 && y < 56 ? [246, 117, 48] : [17, 33, 51]
      bleed.set([...c, 255], (y * W + x) * 4)
    }
  const tanAt = (level: number) => at(level, { width: W, height: W, data: bleed }).palette.some((p) => off(p.hex, [218, 126, 79]) < 20)
  check('a 4px tan rim is its own color without Sharpen, gone at 100', tanAt(0) && !tanAt(100))
  // Per-step sweep: each step of 5 moves only a few cells, and the colors never come back.
  let prev = r0
  let worst = 0
  let regrow = false
  for (let level = 5; level <= 100; level += 5) {
    const r = at(level)
    let moved = 0
    // By color: a blend color going renumbers the cluster ids.
    const x = r.faceA.preview
    const y = prev.faceA.preview
    for (let o = 0; o < x.length; o += 4) if (Math.abs(x[o] - y[o]) + Math.abs(x[o + 1] - y[o + 1]) + Math.abs(x[o + 2] - y[o + 2]) > 24) moved++
    worst = Math.max(worst, moved / r.faceA.index.length)
    if (r.palette.length > prev.palette.length) regrow = true
    prev = r
  }
  check('Sharpen: each slider step changes the result a little', worst < 0.03 && !regrow, `at most ${(worst * 100).toFixed(2)}% of cells per step`)
}

console.log(`\n${failures === 0 ? 'ALL CHECKS PASSED' : `${failures} CHECK(S) FAILED`}`)
process.exit(failures === 0 ? 0 : 1)
