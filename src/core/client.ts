import type { BuiltModel, ImageResult } from './pipeline'
import type { SvgArt } from './svg'
import type { PackagePart } from './threemf'
import type { WorkerRequest, WorkerResponse } from './worker'
import type { RawImage, Settings } from './types'

/** Promise wrapper around the pipeline worker. */

type Pending = {
  resolve: (value: never) => void
  reject: (reason: Error) => void
  /** a run's coarse result, ahead of its own (#118) */
  early?: (result: ImageResult) => void
}

export class PipelineClient {
  private worker: Worker
  private nextId = 1
  private pending = new Map<number, Pending>()

  constructor() {
    this.worker = new Worker(new URL('./worker.ts', import.meta.url), { type: 'module' })
    this.worker.onmessage = (event: MessageEvent<WorkerResponse>) => {
      const msg = event.data
      const entry = this.pending.get(msg.runId)
      if (!entry) return
      if (msg.type === 'early') return entry.early?.(msg.result)
      this.pending.delete(msg.runId)

      if (msg.type === 'error') {
        entry.reject(new Error(msg.message))
        return
      }
      if (msg.type === 'result') entry.resolve({ result: msg.result, model: msg.model, svg: msg.svg } as never)
      else if (msg.type === 'model') entry.resolve(msg.model as never)
      else if (msg.type === 'parts') entry.resolve(msg.parts as never)
      else if (msg.type === 'stl') entry.resolve(msg.buffer as never)
      else if (msg.type === 'suggest') entry.resolve(msg.colors as never)
    }
    this.worker.onerror = (event) => {
      const err = new Error(event.message || 'Pipeline worker failed')
      for (const entry of this.pending.values()) entry.reject(err)
      this.pending.clear()
    }
  }

  /** Hand the worker a decoded image: 'a' for the base, else an added image's
   *  id (#74). It keeps it, so later runs ship only settings. The pixel buffer
   *  is transferred, not copied. */
  setImage(id: string, image: RawImage | null): void {
    const msg: WorkerRequest = { type: 'setImage', id, image }
    this.worker.postMessage(msg, image ? [image.data.buffer] : [])
  }

  private send<T>(msg: WorkerRequest & { runId: number }, early?: (result: ImageResult) => void): Promise<T> {
    return new Promise<T>((resolve, reject) => {
      this.pending.set(msg.runId, {
        resolve: resolve as (value: never) => void,
        reject,
        early,
      })
      this.worker.postMessage(msg)
    })
  }

  /** The image stage, and the model stage or the SVG too when asked; `early`
   *  gets the coarse result first on an image larger than the Mesh grid. */
  run(
    settings: Settings,
    overrides: Record<number, string>,
    draft = false,
    withModel = false,
    withSvg = false,
    early?: (result: ImageResult) => void,
    /** the Result pane's size on screen, device px (#118) */
    viewMax?: number,
  ): { runId: number; done: Promise<{ result: ImageResult; model: BuiltModel | null; svg: SvgArt | null }> } {
    const runId = this.nextId++
    return { runId, done: this.send({ type: 'run', runId, settings, overrides, draft, withModel, withSvg, viewMax }, early) }
  }

  /** The model stage on the last run's image stage. */
  model(): Promise<BuiltModel> {
    return this.send<BuiltModel>({ type: 'model', runId: this.nextId++ })
  }

  /** How many filter workers Settings > Image processing allows (#123). */
  setPool(size: number): void {
    const msg: WorkerRequest = { type: 'pool', size }
    this.worker.postMessage(msg)
  }

  /** Max colors for side A as just loaded (#68). */
  suggestColors(settings: Settings): Promise<number> {
    return this.send<number>({ type: 'suggest', runId: this.nextId++, settings })
  }

  export3mf(title: string, appVersion: string): Promise<PackagePart[]> {
    return this.send<PackagePart[]>({
      type: 'export3mf',
      runId: this.nextId++,
      title,
      appVersion,
    })
  }

  exportStl(title: string): Promise<ArrayBuffer> {
    return this.send<ArrayBuffer>({ type: 'exportStl', runId: this.nextId++, title })
  }

  dispose(): void {
    this.worker.terminate()
    this.pending.clear()
  }
}

const MIME: Record<string, string> = {
  png: 'image/png',
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  webp: 'image/webp',
  gif: 'image/gif',
  bmp: 'image/bmp',
}

export interface DecodedImage {
  raw: RawImage
  /** object URL of the original file, for saving and thumbnails */
  url: string
}

/** Decode a file's bytes to RGBA. Throws with the copy the design system
 *  asks for: what happened, and what to do. */
export async function decodeImage(bytes: Uint8Array, name: string): Promise<DecodedImage> {
  const ext = name.split('.').pop()?.toLowerCase() ?? ''
  const blob = new Blob([bytes as BlobPart], { type: MIME[ext] ?? 'application/octet-stream' })

  let bitmap: ImageBitmap
  try {
    bitmap = await createImageBitmap(blob)
  } catch {
    throw new Error(`Couldn't read ${name}. Export it as PNG and try again.`)
  }

  const canvas = new OffscreenCanvas(bitmap.width, bitmap.height)
  const ctx = canvas.getContext('2d', { willReadFrequently: true })
  if (!ctx) {
    bitmap.close()
    throw new Error(`Couldn't read ${name}. Export it as PNG and try again.`)
  }
  ctx.drawImage(bitmap, 0, 0)
  const pixels = ctx.getImageData(0, 0, bitmap.width, bitmap.height)
  const size = { width: bitmap.width, height: bitmap.height }
  bitmap.close()

  return {
    raw: { width: size.width, height: size.height, data: pixels.data },
    url: URL.createObjectURL(blob),
  }
}
