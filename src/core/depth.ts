import { lightness } from './color'
import type { DepthSettings, LayerPlan, PaletteEntry } from './types'

/**
 * HueForge-style layered relief for single-color printers.
 *
 * Every color becomes a height band. Band i is printed across every pixel
 * whose color ranks at or above i, from the top of band i-1 upward, so each
 * band rests on the one below and nothing can float. That is also why depth
 * is front-face only (design/README.md, "Depth rule: single side only").
 */

/** Default order is dark to light: darker filament underneath. */
export function defaultOrder(palette: PaletteEntry[]): number[] {
  return palette
    .map((p) => ({ i: p.index, l: lightness(p.rgb.r, p.rgb.g, p.rgb.b) }))
    .sort((a, b) => a.l - b.l)
    .map((p) => p.i)
}

export const DEFAULT_BAND_LAYERS = 2

/** Keep order/bandLayers consistent with the palette after a requantize.
 *  `baseId`: a Shape's base color (#52), always the bottom band, so the art
 *  rises from a full-footprint base. */
export function reconcileDepth(depth: DepthSettings, palette: PaletteEntry[], baseId: number | null = null): DepthSettings {
  const valid = new Set(palette.map((p) => p.index))
  const kept = depth.order.filter((i) => valid.has(i))
  const kept2 = kept.map((i) => depth.order.indexOf(i))
  const layers = kept2.map((at) => depth.bandLayers[at] ?? DEFAULT_BAND_LAYERS)

  for (const p of palette) {
    if (!kept.includes(p.index)) {
      kept.push(p.index)
      layers.push(DEFAULT_BAND_LAYERS)
    }
  }
  const at = baseId === null ? 0 : kept.indexOf(baseId)
  if (at > 0) {
    kept.unshift(...kept.splice(at, 1))
    layers.unshift(...layers.splice(at, 1))
  }

  if (kept.length !== depth.order.length || kept.some((v, i) => v !== depth.order[i])) {
    return { ...depth, order: kept, bandLayers: layers }
  }
  return { ...depth, bandLayers: layers }
}

export function buildLayerPlan(
  depth: DepthSettings,
  palette: PaletteEntry[],
): LayerPlan | null {
  if (!depth.enabled || palette.length === 0) return null

  const lh = Math.max(0.01, depth.layerHeight)
  const baseLayers = Math.max(1, Math.round(depth.baseThickness / lh))
  const order = depth.order.length ? depth.order : defaultOrder(palette)
  const byIndex = new Map(palette.map((p) => [p.index, p]))

  const bands: LayerPlan['bands'] = []
  const swaps: string[] = []
  let layer = 0

  for (let i = 0; i < order.length; i++) {
    const colorIndex = order[i]
    const entry = byIndex.get(colorIndex)
    if (!entry) continue

    const layers = i === 0 ? baseLayers : Math.max(1, depth.bandLayers[i] ?? DEFAULT_BAND_LAYERS)
    const startLayer = layer + 1
    const startMm = layer * lh

    bands.push({
      colorIndex,
      startLayer,
      startMm,
      layers,
      thicknessMm: layers * lh,
    })

    if (i > 0) {
      swaps.push(`Change to ${entry.hex.toUpperCase()} at layer ${startLayer}`)
    }
    layer += layers
  }

  return {
    layerHeight: lh,
    baseThickness: baseLayers * lh,
    baseLayers,
    bands,
    totalLayers: layer,
    totalMm: layer * lh,
    swaps,
  }
}

/** Rank of each palette index in the stack, bottom = 0. Pixels of rank r are
 *  covered by every band up to and including r. */
export function rankMap(plan: LayerPlan): Map<number, number> {
  const m = new Map<number, number>()
  plan.bands.forEach((b, i) => m.set(b.colorIndex, i))
  return m
}
