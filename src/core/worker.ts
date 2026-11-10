/// <reference lib="webworker" />
import { buildModel, runImageStage, suggestColors, type BuiltModel, type ImageResult } from './pipeline'
import { writeBinaryStl } from './stl'
import { traceSvg, type SvgArt } from './svg'
import { buildPackage, type PackagePart } from './threemf'
import * as opencv from '@techstark/opencv-js'
import { loadCv } from './cv'
import { askedPlacements, cleanupOf, type NoiseMethod, type RawImage, type Settings } from './types'
import { bleedEdgesCached } from './compose'
import { denoiseCached, denoiseIsCached, primeDenoise } from './denoise'
import { primeSharpen, sharpenIsCached } from './sharpen'
import { stitch, stripsOf } from './strips'
import { gpuDenoise, warmGpu } from './gpuDenoise'
import type { FilterKind, FilterRequest, FilterResponse } from './filterWorker'

/**
 * The pipeline worker.
 *
 * It owns the decoded source images so a settings change only ships the
 * settings, never the pixels. Export runs here too: welding and XML
 * generation are the slowest part of a big model and have no business on the
 * UI thread.
 */

export type WorkerRequest =
  /** `id` is 'a' for the base, else an added image's id (#74) */
  | { type: 'setImage'; id: string; image: RawImage | null }
  | { type: 'run'; runId: number; settings: Settings; overrides: Record<number, string>; draft: boolean; withModel: boolean; withSvg: boolean; viewMax?: number }
  /** the model stage on the last run's image stage (#26) */
  | { type: 'model'; runId: number }
  | { type: 'export3mf'; runId: number; title: string; appVersion: string }
  | { type: 'exportStl'; runId: number; title: string }
  /** Max colors for side A as just loaded (#68) */
  | { type: 'suggest'; runId: number; settings: Settings }
  /** how many filter workers Settings > Image processing allows (#123) */
  | { type: 'pool'; size: number }

export type WorkerResponse =
  | { type: 'result'; runId: number; result: ImageResult; model: BuiltModel | null; svg: SvgArt | null }
  /** a run's result at the Mesh grid's resolution, before its view pass (#118); the run's `result` follows */
  | { type: 'early'; runId: number; result: ImageResult }
  | { type: 'model'; runId: number; model: BuiltModel }
  | { type: 'parts'; runId: number; parts: PackagePart[] }
  | { type: 'stl'; runId: number; buffer: ArrayBuffer }
  | { type: 'suggest'; runId: number; colors: number }
  | { type: 'error'; runId: number; message: string }

const images: { a: RawImage | null; added: Record<string, RawImage> } = { a: null, added: {} }

// --- Noise reduction and Sharpen across cores (#118) ------------------------
// Both only look at nearby pixels, so a pool of filter workers takes one
// strip each (strips.ts), and the result goes into the caches the pipeline
// reads, before its synchronous run. Any input not prepared here (Local
// contrast's or a cleared image's) is filtered by the pipeline as before.

/** The most filter workers: leaves cores for the UI and this worker. */
const MAX_POOL = Math.max(0, Math.min(6, (navigator.hardwareConcurrency || 2) - 2))
/** What Settings > Image processing asks for (#123); fewer than 2 is no pool, as 1 is no gain over running here. */
let poolTarget = 0
const poolWanted = () => (poolTarget < 2 ? 0 : Math.min(poolTarget, MAX_POOL))
/** Below this, the strips' round trip costs about what it saves. */
const MIN_PARALLEL_PIXELS = 512 * 512
let pool: Worker[] | null = null
/** the pool's workers that have loaded OpenCV; a run never waits for one that hasn't */
const warm: Worker[] = []
let nextFilterId = 1
const filtering = new Map<number, { resolve(img: RawImage): void; reject(err: Error): void }>()

/** The pool at its wanted size. Shrinking waits until no strip is out, so a run
 *  never waits on a worker that was stopped; each stopped worker frees its OpenCV. */
function filterPool(): Worker[] {
  pool ??= []
  const want = poolWanted()
  if (pool.length > want && filtering.size === 0) {
    for (const w of pool.splice(want)) {
      w.terminate()
      const i = warm.indexOf(w)
      if (i >= 0) warm.splice(i, 1)
    }
  }
  while (pool.length < want) {
    const w = new Worker(new URL('./filterWorker.ts', import.meta.url), { type: 'module' })
    w.onmessage = (event: MessageEvent<FilterResponse>) => {
      const m = event.data
      if ('ready' in m) return void warm.push(w)
      const p = filtering.get(m.id)
      if (!p) return
      filtering.delete(m.id)
      if ('error' in m) p.reject(new Error(m.error))
      else p.resolve(m.img)
    }
    // A crashed filter worker must not leave a run waiting on its strip.
    w.onerror = () => {
      for (const p of filtering.values()) p.reject(new Error('A filter worker failed'))
      filtering.clear()
    }
    pool.push(w)
  }
  return pool
}

async function inStrips(kind: FilterKind, src: RawImage, level: number, method?: NoiseMethod): Promise<RawImage> {
  const workers = [...warm]
  const strips = stripsOf(src, workers.length)
  const filtered = await Promise.all(
    strips.map(
      (s, i) =>
        new Promise<RawImage>((resolve, reject) => {
          const id = nextFilterId++
          filtering.set(id, { resolve, reject })
          const request: FilterRequest = { id, kind, level, method, img: s.img }
          workers[i].postMessage(request, [s.img.data.buffer])
        }),
    ),
  )
  filterPool() // a shrink asked for while these were out
  return stitch(src, strips, filtered)
}

/** Noise reduction, then Sharpen on its output, for each image the run cleans up.
 *  A failure here only costs the speed-up: the pipeline filters what is missing. */
async function prepareFilters(settings: Settings, a: RawImage | null, added: Record<string, RawImage>): Promise<void> {
  // A, and every added image the run places (#74): one not placed, or on the back in SVG mode, is out of it.
  const asked = askedPlacements(settings)
  const runs = [
    { img: a, c: cleanupOf(settings, 'a') },
    ...settings.added.flatMap((e, i) =>
      asked[i] === 'none' || (settings.mode === 'svg' && asked[i] === 'back') ? [] : [{ img: added[e.id] ?? null, c: e.cleanup }],
    ),
  ]
  if (runs.every(({ c }) => c.noise === 0 && c.sharpen === 0)) return
  if (poolWanted() >= 2) filterPool() // usually started already, after the first result
  const strips = warm.length >= 2
  try {
    for (const { img, c } of runs) {
      if (!img) continue
      const big = img.width * img.height >= MIN_PARALLEL_PIXELS
      const base = bleedEdgesCached(img) // the pipeline's own object, so its cache lookups hit
      let quiet = base
      if (c.noise > 0) {
        // The GPU first (#127), at any size so a result never depends on it; else the strips.
        // shortcut: only bilateral has a GPU path (#142); guided and median run in strips. Port them if a large scan lags.
        const { noise: level, noiseMethod: method } = c
        if (!denoiseIsCached(base, level, method)) {
          const gpu = method === 'bilateral' ? await gpuDenoise(base, level) : null
          const out = gpu ?? (strips && big ? await inStrips('denoise', base, level, method) : null)
          if (out) primeDenoise(base, level, method, out)
        }
        quiet = denoiseCached(base, level, method)
      }
      if (c.sharpen > 0 && strips && big && !sharpenIsCached(quiet, c.sharpen)) primeSharpen(quiet, c.sharpen, await inStrips('sharpen', quiet, c.sharpen))
    }
  } catch {
    // shortcut: a failed strip falls back to the pipeline's own filtering; no retry or report.
  }
}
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
  for (const px of Object.values(view.layers)) list.push(px.buffer)
  for (const px of Object.values(view.keyed)) list.push(px.buffer)
  if (view.outline) list.push(view.outline.buffer)
  // Never the bodies or frame.zLevels: the worker keeps them for Export, and a
  // transferred buffer is emptied here, which wrote every vertex as NaN.
  return [...new Set(list)]
}

self.onmessage = async (event: MessageEvent<WorkerRequest>) => {
  const msg = event.data

  if (msg.type === 'setImage') {
    if (msg.id === 'a') images.a = msg.image
    else if (msg.image) images.added = { ...images.added, [msg.id]: msg.image }
    else images.added = Object.fromEntries(Object.entries(images.added).filter(([id]) => id !== msg.id))
    return
  }
  if (msg.type === 'pool') {
    poolTarget = msg.size
    if (pool) filterPool() // grows or shrinks a pool already started; else it starts at that size
    return
  }

  try {
    if (msg.type === 'run') {
      if (!images.a) throw new Error('No image loaded')
      await cvReady
      // This run's images: a setImage can arrive while the filters below are awaited.
      const { a, added } = images
      await prepareFilters(msg.settings, a, added)

      const result = runImageStage(
        {
          a,
          added,
          settings: msg.settings,
          overrides: msg.overrides,
          draft: msg.draft,
          viewMax: msg.viewMax,
        },
        (early) => {
          const response: WorkerResponse = { type: 'early', runId: msg.runId, result: early }
          ;(self as unknown as Worker).postMessage(response, transfersFor(early))
        },
      )
      lastImage = result
      lastSettings = msg.settings
      const model = msg.withModel ? buildModel(result, msg.settings) : null
      if (model) lastModel = model

      const svg = msg.withSvg
        ? traceSvg(result.faceA.index, result.faceA.width, result.faceA.height, result.palette, result.bounds.x, result.bounds.y)
        : null

      const response: WorkerResponse = { type: 'result', runId: msg.runId, result, model, svg }
      ;(self as unknown as Worker).postMessage(response, transfersFor(result))
      // The filter workers start once the first picture is out, so loading never
      // shares the cores with their OpenCV start-ups, and are warm by the first filter step.
      if (!pool && poolWanted() >= 2) setTimeout(filterPool, 300)
      setTimeout(warmGpu, 300)
      return
    }

    if (msg.type === 'suggest') {
      if (!images.a) throw new Error('No image loaded')
      await cvReady
      const a = images.a
      // The placed layers count too (#74); a helper worker holds only A, so this is A's alone there.
      await prepareFilters(msg.settings, a, images.added)
      const response: WorkerResponse = { type: 'suggest', runId: msg.runId, colors: suggestColors(a, msg.settings, images.added) }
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
