import type * as CV from '@techstark/opencv-js'
import type { RawImage } from './types'

/**
 * OpenCV (opencv.js, WebAssembly), loaded once per worker or verify run.
 *
 * Only the worker and verify import the package and hand it to `loadCv`:
 * the UI imports helpers from pipeline.ts, which reaches this file, and a
 * package import here put all 13 MB of OpenCV into the UI bundle too.
 *
 * Loading is asynchronous; everything that uses it runs synchronously after
 * `loadCv()` has resolved, so `runPipeline` stays synchronous. Every Mat lives
 * in the WebAssembly heap and must be freed with `.delete()`, or each run
 * leaks its images.
 */
export type Cv = typeof CV

let instance: Cv | null = null

export async function loadCv(opencv: unknown): Promise<void> {
  if (instance) return
  // Pass the static `import * as`: the package's CommonJS export is a Promise,
  // and a dynamic import wraps it in an object that inherits `then` without
  // being a Promise, which throws when awaited. The Promise itself is on
  // `default`; other builds export the module, which signals
  // onRuntimeInitialized.
  const mod = opencv as unknown as { default?: unknown }
  let cv = (mod.default ?? mod) as Cv & { then?: unknown; onRuntimeInitialized?: () => void }
  if (typeof cv.then === 'function') cv = await (cv as unknown as Promise<typeof cv>)
  else if (!cv.Mat) await new Promise<void>((resolve) => (cv.onRuntimeInitialized = resolve))
  instance = cv
}

export function cv(): Cv {
  if (!instance) throw new Error('OpenCV is not loaded yet')
  return instance
}

/** The image's RGB as a CV_8UC3 Mat; the caller deletes it. */
export function rgbMat(img: RawImage): CV.Mat {
  const c = cv()
  const n = img.width * img.height
  const m = new c.Mat(img.height, img.width, c.CV_8UC3)
  const out = m.data
  const src = img.data
  for (let p = 0, i = 0, o = 0; p < n; p++, i += 4, o += 3) {
    out[o] = src[i]
    out[o + 1] = src[i + 1]
    out[o + 2] = src[i + 2]
  }
  return m
}
