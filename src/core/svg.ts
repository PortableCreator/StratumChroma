import { traceLabels } from './mesh'
import type { PaletteEntry } from './types'

/**
 * Color-separated SVG (#9), for a slicer's emboss / SVG tool to lay onto a
 * model: one group per palette color, traced with the mesh's own polygons
 * (holes included, stair corners cut where two colors meet), so neighbouring
 * colors share their edges exactly. Coordinates are the mesh's half-pixel
 * lattice; the document's width and height in mm make it import at Size.
 */
export interface SvgArt {
  /** viewBox size, in half-pixels */
  width: number
  height: number
  widthMm: number
  /** exactly the model's height (#72), not the grid's rounded aspect */
  heightMm: number
  /** by filament order, T1 first */
  groups: SvgGroup[]
}

export interface SvgGroup {
  /** filament and color, e.g. T1-3D5A80 */
  id: string
  fill: string
  /** every region of the color as closed subpaths, for fill-rule evenodd */
  d: string
}

export function traceSvg(labels: Uint8Array, w: number, h: number, palette: PaletteEntry[], widthMm: number, heightMm: number): SvgArt {
  const paths = new Map<number, string[]>()
  traceLabels(labels, w, h, (label, polys) => {
    let list = paths.get(label)
    if (!list) paths.set(label, (list = []))
    for (const p of polys) {
      let s = `M${p[0]} ${p[1]}`
      for (let i = 2; i < p.length; i += 2) s += `L${p[i]} ${p[i + 1]}`
      list.push(s + 'Z')
    }
  })
  const groups = [...palette]
    .sort((x, y) => x.slot - y.slot)
    .filter((p) => paths.has(p.index))
    .map((p) => ({ id: `T${p.slot}-${p.hex.slice(1).toUpperCase()}`, fill: p.hex, d: paths.get(p.index)!.join('') }))
  return { width: 2 * w, height: 2 * h, widthMm, heightMm, groups }
}

/** The SVG file: all groups, or only those given (one file per color). */
export function svgDocument(art: SvgArt, groups: SvgGroup[] = art.groups): string {
  const mm = (v: number) => +v.toFixed(3)
  return (
    `<?xml version="1.0" encoding="UTF-8"?>\n` +
    `<svg xmlns="http://www.w3.org/2000/svg" width="${mm(art.widthMm)}mm" height="${mm(art.heightMm)}mm" viewBox="0 0 ${art.width} ${art.height}" preserveAspectRatio="none">\n` + // the grid's aspect is rounded; each axis maps on its own (#94)
    groups.map((g) => `<g id="${g.id}" fill="${g.fill}" fill-rule="evenodd"><path d="${g.d}"/></g>\n`).join('') +
    `</svg>\n`
  )
}
