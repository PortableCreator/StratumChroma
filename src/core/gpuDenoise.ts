import type { RawImage } from './types'

/**
 * Noise reduction on the GPU (#127, measured in #126): OpenCV's 8-bit
 * bilateral filter as a WebGPU compute shader, for the pipeline worker. It
 * builds OpenCV's own tables (radius cvRound(1.5 x sigmaSpace), the disc
 * window, the colour weight indexed by the sum of absolute RGB differences,
 * REFLECT_101 borders, round half to even), so it matches denoise() to
 * within 1 in a few pixels of an image. Alpha is untouched.
 *
 * `gpuDenoise` resolves to null when there is no adapter, the device is lost
 * or anything fails; the caller then filters on the CPU as before.
 */

// The few WebGPU pieces used here: the project carries no WebGPU types.
/* eslint-disable @typescript-eslint/no-explicit-any */
type Device = any

const WGSL = /* wgsl */ `
struct P { w: i32, h: i32, maxk: i32, pad: i32 }
@group(0) @binding(0) var<uniform> p: P;
@group(0) @binding(1) var<storage, read> src: array<u32>;
@group(0) @binding(2) var<storage, read_write> dst: array<u32>;
@group(0) @binding(3) var<storage, read> cw: array<f32>;
@group(0) @binding(4) var<storage, read> sw: array<f32>;
@group(0) @binding(5) var<storage, read> ofs: array<vec2<i32>>;
fn refl(i: i32, n: i32) -> i32 { var j = i; if (j < 0) { j = -j; } if (j >= n) { j = 2 * n - 2 - j; } return j; }
@compute @workgroup_size(16, 16)
fn main(@builtin(global_invocation_id) g: vec3<u32>) {
  let x = i32(g.x); let y = i32(g.y);
  if (x >= p.w || y >= p.h) { return; }
  let c0 = src[y * p.w + x];
  let r0 = i32(c0 & 255u); let g0 = i32((c0 >> 8u) & 255u); let b0 = i32((c0 >> 16u) & 255u);
  var sr = 0.0; var sg = 0.0; var sb = 0.0; var ws = 0.0;
  for (var k = 0; k < p.maxk; k++) {
    let o = ofs[k];
    let c = src[refl(y + o.y, p.h) * p.w + refl(x + o.x, p.w)];
    let r = i32(c & 255u); let gg = i32((c >> 8u) & 255u); let b = i32((c >> 16u) & 255u);
    let wt = sw[k] * cw[abs(b - b0) + abs(gg - g0) + abs(r - r0)];
    sb += f32(b) * wt; sg += f32(gg) * wt; sr += f32(r) * wt; ws += wt;
  }
  let inv = 1.0 / ws;
  let R = u32(clamp(round(sr * inv), 0.0, 255.0));
  let G = u32(clamp(round(sg * inv), 0.0, 255.0));
  let B = u32(clamp(round(sb * inv), 0.0, 255.0));
  dst[y * p.w + x] = R | (G << 8u) | (B << 16u) | (c0 & 0xff000000u);
}`

/** OpenCV's cvRound: halves go to the even neighbour (level 50: 4.5 -> 4). */
const cvRound = (v: number) => (Math.abs(v % 1) === 0.5 ? 2 * Math.round(v / 2) : Math.round(v))

/** The weights OpenCV's bilateralFilter builds for denoise()'s parameters at `level`. */
export function bilateralTables(level: number): { cw: Float32Array; sw: Float32Array; ofs: Int32Array; maxk: number } {
  const sigmaColor = 0.3 * level
  const sigmaSpace = 1 + level / 25
  const radius = Math.max(1, cvRound(sigmaSpace * 1.5))
  const gc = -0.5 / (sigmaColor * sigmaColor)
  const gs = -0.5 / (sigmaSpace * sigmaSpace)
  const cw = new Float32Array(768)
  for (let i = 0; i < 768; i++) cw[i] = Math.exp(i * i * gc)
  const sw: number[] = []
  const ofs: number[] = []
  for (let i = -radius; i <= radius; i++)
    for (let j = -radius; j <= radius; j++) {
      const r = Math.sqrt(i * i + j * j)
      if (r > radius) continue
      sw.push(Math.exp(r * r * gs))
      ofs.push(j, i)
    }
  return { cw, sw: new Float32Array(sw), ofs: new Int32Array(ofs), maxk: sw.length }
}

let device: Promise<{ dev: Device; pipe: any } | null> | null = null

function gpu(): Promise<{ dev: Device; pipe: any } | null> {
  if (device) return device
  device = (async () => {
    const nav = (globalThis as any).navigator?.gpu
    const adapter = nav && (await nav.requestAdapter({ powerPreference: 'high-performance' }))
    if (!adapter) return null
    const dev = await adapter.requestDevice()
    // A lost device (driver reset, sleep) turns the GPU path off for good: the CPU path takes over.
    void dev.lost.then(() => (device = Promise.resolve(null)))
    const module = dev.createShaderModule({ code: WGSL })
    const pipe = dev.createComputePipeline({ layout: 'auto', compute: { module, entryPoint: 'main' } })
    return { dev, pipe }
  })().catch(() => null)
  return device
}

/** Start the device early (it takes a moment), so the first Noise reduction step finds it. */
export function warmGpu(): void {
  void gpu()
}

export async function gpuDenoise(src: RawImage, level: number): Promise<RawImage | null> {
  try {
    const g = await gpu()
    if (!g || src.data.byteLength % 4) return null
    const { dev, pipe } = g
    const U = (globalThis as any).GPUBufferUsage
    const n = src.width * src.height
    const t = bilateralTables(level)
    const buffer = (data: ArrayBufferView | null, size: number, usage: number) => {
      const b = dev.createBuffer({ size: Math.max(16, (size + 3) & ~3), usage })
      if (data) dev.queue.writeBuffer(b, 0, data.buffer, data.byteOffset, data.byteLength)
      return b
    }
    const params = new Int32Array([src.width, src.height, t.maxk, 0])
    const buffers = [
      buffer(params, params.byteLength, U.UNIFORM | U.COPY_DST),
      buffer(src.data, n * 4, U.STORAGE | U.COPY_DST),
      buffer(null, n * 4, U.STORAGE | U.COPY_SRC),
      buffer(t.cw, t.cw.byteLength, U.STORAGE | U.COPY_DST),
      buffer(t.sw, t.sw.byteLength, U.STORAGE | U.COPY_DST),
      buffer(t.ofs, t.ofs.byteLength, U.STORAGE | U.COPY_DST),
    ]
    const read = buffer(null, n * 4, U.MAP_READ | U.COPY_DST)
    try {
      const group = dev.createBindGroup({ layout: pipe.getBindGroupLayout(0), entries: buffers.map((b, binding) => ({ binding, resource: { buffer: b } })) })
      const enc = dev.createCommandEncoder()
      const pass = enc.beginComputePass()
      pass.setPipeline(pipe)
      pass.setBindGroup(0, group)
      pass.dispatchWorkgroups(Math.ceil(src.width / 16), Math.ceil(src.height / 16))
      pass.end()
      enc.copyBufferToBuffer(buffers[2], 0, read, 0, n * 4)
      dev.queue.submit([enc.finish()])
      await read.mapAsync((globalThis as any).GPUMapMode.READ)
      const data = new Uint8ClampedArray(read.getMappedRange().slice(0))
      read.unmap()
      return { width: src.width, height: src.height, data }
    } finally {
      for (const b of [...buffers, read]) b.destroy()
    }
  } catch {
    return null
  }
}
