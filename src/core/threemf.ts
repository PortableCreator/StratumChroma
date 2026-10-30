import { weld, type LatticeBody, type LatticeFrame } from './mesh'
import type { LayerPlan, PaletteEntry } from './types'

/**
 * 3MF writer: one `<object>` per color, each bound to its own base material,
 * all placed by the `<build>` section. That is what a multi-material slicer
 * reads as "one body per filament".
 *
 * The package itself (an OPC zip) is assembled in the main process, which has
 * zlib; this module only produces the three part files.
 */

export const MODEL_PART = '3D/3dmodel.model'

export interface PackagePart {
  path: string
  text: string
}

const CF_NS = 'https://stratumchroma.app/3mf/2026/01'

function num(v: number): string {
  // 4 decimals is well inside a printer's resolution and keeps files small.
  const s = v.toFixed(4)
  return s.replace(/\.?0+$/, '') || '0'
}

function xmlEscape(s: string): string {
  return s
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

export function contentTypesPart(): PackagePart {
  return {
    path: '[Content_Types].xml',
    text:
      '<?xml version="1.0" encoding="UTF-8"?>\n' +
      '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' +
      '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>' +
      '<Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/>' +
      '<Default Extension="config" ContentType="application/xml"/>' +
      '</Types>\n',
  }
}

export function relsPart(): PackagePart {
  return {
    path: '_rels/.rels',
    text:
      '<?xml version="1.0" encoding="UTF-8"?>\n' +
      '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
      `<Relationship Id="rel0" Target="/${MODEL_PART}" ` +
      'Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/>' +
      '</Relationships>\n',
  }
}

export interface ModelPartOptions {
  bodies: LatticeBody[]
  frame: LatticeFrame
  palette: PaletteEntry[]
  plan: LayerPlan | null
  title: string
  appVersion: string
}

export function modelPart(opts: ModelPartOptions): PackagePart {
  const { bodies, frame, palette, plan, title, appVersion } = opts
  const byIndex = new Map(palette.map((p) => [p.index, p]))

  const out: string[] = []
  out.push('<?xml version="1.0" encoding="UTF-8"?>\n')
  out.push(
    '<model unit="millimeter" xml:lang="en-US" ' +
      'xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02" ' +
      `xmlns:cf="${CF_NS}">`,
  )
  out.push(`<metadata name="Application">StratumChroma ${xmlEscape(appVersion)}</metadata>`)
  out.push(`<metadata name="Title">${xmlEscape(title)}</metadata>`)

  if (plan) {
    out.push(
      `<metadata name="Description">${xmlEscape(
        `Depth mode, ${plan.totalLayers} layers at ${plan.layerHeight} mm. ` +
          plan.swaps.join('. '),
      )}</metadata>`,
    )
    out.push(`<metadata name="cf:LayerHeight">${num(plan.layerHeight)}</metadata>`)
    out.push(`<metadata name="cf:BaseThickness">${num(plan.baseThickness)}</metadata>`)
    out.push(
      `<metadata name="cf:FilamentSwaps">${xmlEscape(plan.swaps.join(' | '))}</metadata>`,
    )
  }

  out.push('<resources>')

  // One base material per body, in body order, so pindex == body ordinal.
  out.push('<basematerials id="1">')
  for (const body of bodies) {
    const entry = byIndex.get(body.colorIndex)
    const hex = (entry?.hex ?? '#808080').replace('#', '').toUpperCase()
    const name = (entry ? `T${entry.slot} #${hex}` : `#${hex}`) + (body.back ? ' back' : '')
    out.push(`<base name="${xmlEscape(name)}" displaycolor="#${hex}FF"/>`)
  }
  out.push('</basematerials>')

  const firstObjectId = 2
  bodies.forEach((body, i) => {
    const { vertices, triangles } = weld(body, frame)

    out.push(
      `<object id="${firstObjectId + i}" type="model" pid="1" pindex="${i}">`,
      '<mesh><vertices>',
    )
    for (let v = 0; v < vertices.length; v += 3) {
      out.push(
        `<vertex x="${num(vertices[v])}" y="${num(vertices[v + 1])}" z="${num(
          vertices[v + 2],
        )}"/>`,
      )
    }
    out.push('</vertices><triangles>')
    for (let t = 0; t < triangles.length; t += 3) {
      out.push(
        `<triangle v1="${triangles[t]}" v2="${triangles[t + 1]}" v3="${triangles[t + 2]}"/>`,
      )
    }
    out.push('</triangles></mesh></object>')
  })

  // One build item: a parent whose components are the bodies. Separate items
  // load as separate objects, which slicers spread across the plate.
  const parentId = firstObjectId + bodies.length
  out.push(`<object id="${parentId}" type="model"><components>`)
  bodies.forEach((_, i) => out.push(`<component objectid="${firstObjectId + i}"/>`))
  out.push('</components></object>')
  out.push(`</resources><build><item objectid="${parentId}"/></build></model>\n`)

  return { path: MODEL_PART, text: out.join('') }
}

/**
 * Per-part filament for Orca/Bambu Studio, which ignore core basematerials:
 * each body (a component of the parent object) is named after its color and
 * set to its own extruder, T1 -> 1. Other slicers ignore the file.
 */
export function slicerSettingsPart(opts: ModelPartOptions): PackagePart {
  const byIndex = new Map(opts.palette.map((p) => [p.index, p]))
  const parentId = 2 + opts.bodies.length
  const out = [
    '<?xml version="1.0" encoding="UTF-8"?>\n<config>',
    `<object id="${parentId}">`,
    `<metadata key="name" value="${xmlEscape(opts.title)}"/>`,
    '<metadata key="extruder" value="1"/>',
  ]
  opts.bodies.forEach((body, i) => {
    const entry = byIndex.get(body.colorIndex)
    const name = (entry ? `T${entry.slot} ${entry.hex.toUpperCase()}` : `body ${i + 1}`) + (body.back ? ' back' : '')
    out.push(
      `<part id="${2 + i}" subtype="normal_part">`,
      `<metadata key="name" value="${xmlEscape(name)}"/>`,
      `<metadata key="extruder" value="${entry?.slot ?? 1}"/>`,
      '</part>',
    )
  })
  out.push('</object>', '</config>\n')
  return { path: 'Metadata/model_settings.config', text: out.join('') }
}

export function buildPackage(opts: ModelPartOptions): PackagePart[] {
  return [contentTypesPart(), relsPart(), modelPart(opts), slicerSettingsPart(opts)]
}
