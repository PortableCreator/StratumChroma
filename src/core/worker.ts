/// <reference lib="webworker" />
import { buildModel, runImageStage, suggestColors, type BuiltModel, type ImageResult } from './pipeline'
import { writeBinaryStl } from './stl'
import { traceSvg, type SvgArt } from './svg'
import { buildPackage, type PackagePart } from './threemf'
import * as opencv from '@techstark/opencv-js'
import { loadCv } from './cv'
import type { RawImage, Settings, Side } from './types'

/**
 * The pipeline worker.
 *
 * It owns the decoded source images so a settings change only ships the
 * settings, never the pixels. Export runs here too: welding and XML
 * generation are the slowest part of a big model and have no business on the
 * UI thread.
 */

export type WorkerRequest =
  | { type: 'setImage'; side: Side; image: RawImage | null }
  | { type: 'run'; runId: number; settings: Settings; overrides: Record<number, string>; draft: boolean; withModel: boolean; withSvg: boolean }
  /** the model stage on the last run's image stage (#26) */
  | { type: 'model'; runId: number }
  | { type: 'export3mf'; runId: number; title: string; appVersion: string }
  | { type: 'exportStl'; runId: number; title: string }
  /** Max colors for side A as just loaded (#68) */
  | { type: 'suggest'; runId: number; settings: Settings }

export type WorkerResponse =
  | { type: 'result'; runId: number; result: ImageResult; model: BuiltModel | null; svg: SvgArt | null }
  | { type: 'model'; runId: number; model: BuiltModel }
  | { type: 'parts'; runId: number; parts: PackagePart[] }
  | { type: 'stl'; runId: number; buffer: ArrayBuffer }
  | { type: 'suggest'; runId: number; colors: number }
  | { type: 'error'; runId: number; message: string }

const images: { a: RawImage | null; b: RawImage | null } = { a: null, b: null }
// OpenCV loads once, while the first image is still being decoded.
const cvReady = loadCv(opencv)

/** The last run's image stage and settings, for a model built on demand. */
let lastImage: ImageResult | null = null
let lastSettings: Settings | null = null
/** The last model built, for Export. */
let lastModel: BuiltModel | null = null

/** Buffers we can hand back by reference instead of copying. Never the index
 *  maps: the worker keeps them for the model stage. */
function transfersFor(result: ImageResult): Transferable[] {
  const list: Transferable[] = [result.faceA.preview.buffer, result.view.a.buffer, result.view.sourceA.buffer]
  if (result.faceB) list.push(result.faceB.preview.buffer)
  const { view } = result
  if (view.b) list.push(view.b.buffer)
  if (view.sourceB) list.push(view.sourceB.buffer)
  if (view.outline) list.push(view.outline.buffer)
  // Never the bodies or frame.zLevels: the worker keeps them for Export, and a
  // transferred buffer is emptied here, which wrote every vertex as NaN.
  return [...new Set(list)]
}

self.onmessage = async (event: MessageEvent<WorkerRequest>) => {
  const msg = event.data

  if (msg.type === 'setImage') {
    images[msg.side] = msg.image
    return
  }

  try {
    if (msg.type === 'run') {
      if (!images.a) throw new Error('No image loaded')
      await cvReady

      const result = runImageStage({
        a: images.a,
        b: images.b,
        settings: msg.settings,
        overrides: msg.overrides,
        draft: msg.draft,
      })
      lastImage = result
      lastSettings = msg.settings
      const model = msg.withModel ? buildModel(result, msg.settings) : null
      if (model) lastModel = model

      const svg = msg.withSvg
        ? traceSvg(result.faceA.index, result.faceA.width, result.faceA.height, result.palette, result.bounds.x, result.bounds.y)
        : null

      const response: WorkerResponse = { type: 'result', runId: msg.runId, result, model, svg }
      ;(self as unknown as Worker).postMessage(response, transfersFor(result))
      return
    }

    if (msg.type === 'suggest') {
      if (!images.a) throw new Error('No image loaded')
      await cvReady
      const response: WorkerResponse = { type: 'suggest', runId: msg.runId, colors: suggestColors(images.a, msg.settings) }
      ;(self as unknown as Worker).postMessage(response)
      return
    }

    if (msg.type === 'model') {
      if (!lastImage || !lastSettings) throw new Error('No image loaded')
      lastModel = buildModel(lastImage, lastSettings)
      const response: WorkerResponse = { type: 'model', runId: msg.runId, model: lastModel }
      ;(self as unknown as Worker).postMessage(response)
      return
    }

    if (msg.type === 'export3mf') {
      if (!lastModel || !lastImage) throw new Error('Nothing to export yet')
      const parts = buildPackage({
        bodies: lastModel.bodies,
        frame: lastModel.frame,
        palette: lastModel.palette,
        plan: lastImage.plan,
        title: msg.title,
        appVersion: msg.appVersion,
      })
      const response: WorkerResponse = { type: 'parts', runId: msg.runId, parts }
      ;(self as unknown as Worker).postMessage(response)
      return
    }

    if (msg.type === 'exportStl') {
      if (!lastModel) throw new Error('Nothing to export yet')
      const buffer = writeBinaryStl(lastModel.bodies, lastModel.frame, msg.title)
      const response: WorkerResponse = { type: 'stl', runId: msg.runId, buffer }
      ;(self as unknown as Worker).postMessage(response, [buffer])
      return
    }
  } catch (err) {
    const response: WorkerResponse = {
      type: 'error',
      runId: msg.runId,
      message: err instanceof Error ? err.message : String(err),
    }
    ;(self as unknown as Worker).postMessage(response)
  }
}
