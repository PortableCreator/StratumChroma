/// <reference lib="webworker" />
import * as opencv from '@techstark/opencv-js'
import { loadCv } from './cv'
import { denoise } from './denoise'
import { sharpen } from './sharpen'
import type { NoiseMethod, RawImage } from './types'

/** One strip of Noise reduction or Sharpen, for the pipeline worker's pool (#118). */
export type FilterKind = 'denoise' | 'sharpen'
export type FilterRequest = { id: number; kind: FilterKind; level: number; method?: NoiseMethod; img: RawImage }
export type FilterResponse = { id: number; img: RawImage } | { id: number; error: string } | { ready: true }

const ready = loadCv(opencv)
// Loading OpenCV takes a while; the pool only hands strips to workers that have.
// One tiny pass of each first, so a worker's first real strip isn't also its warm-up.
void ready.then(() => {
  const dummy: RawImage = { width: 16, height: 16, data: new Uint8ClampedArray(16 * 16 * 4).fill(128) }
  denoise(dummy, 50)
  sharpen(dummy, 50)
  ;(self as unknown as Worker).postMessage({ ready: true } satisfies FilterResponse)
})

self.onmessage = async (event: MessageEvent<FilterRequest>) => {
  const { id, kind, level, method, img } = event.data
  try {
    await ready
    const out = kind === 'denoise' ? denoise(img, level, method) : sharpen(img, level)
    const response: FilterResponse = { id, img: out }
    ;(self as unknown as Worker).postMessage(response, [out.data.buffer])
  } catch (err) {
    const response: FilterResponse = { id, error: err instanceof Error ? err.message : String(err) }
    ;(self as unknown as Worker).postMessage(response)
  }
}
