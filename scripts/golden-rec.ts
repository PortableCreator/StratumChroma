// Golden fixtures for the Java port (#162): every call scripts/verify.ts makes into src/core (and
// electron/zip), with its arguments, its result and any argument it changed in place, written as
// one gzipped JSON file per function when verify exits. scripts/golden.mjs wraps the imports.
import { gzipSync } from 'node:zlib'
import { mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

type Encoded = unknown
interface Call { args: Encoded[]; result?: Encoded; threw?: string; changed?: Record<number, Encoded> }

const OUT = process.env.GOLDEN_OUT ?? 'java/golden/fixtures'
/** Calls kept per function: the fixtures are committed, and a few verify loops call thousands of times. */
const MAX_CALLS = Number(process.env.GOLDEN_MAX_CALLS ?? 64)
const calls = new Map<string, Call[]>()
let depth = 0

/** Fields that differ on every run (a run's own timing): left out, and ignored by the Java comparison. */
const VOLATILE = new Set(['elapsedMs'])

/** Arguments a function defaults from the clock, pinned so the fixtures are the same on every run (golden.mjs also sets TZ=UTC). */
const PIN: Record<string, (args: unknown[]) => unknown[]> = {
  'zip.makeZip': (a) => (a.length < 2 ? [...a, new Date(Date.UTC(2026, 0, 1, 12, 0, 0))] : a),
}

const TYPED: Record<string, true> = {
  Uint8Array: true, Uint8ClampedArray: true, Int8Array: true, Uint16Array: true, Int16Array: true,
  Uint32Array: true, Int32Array: true, Float32Array: true, Float64Array: true,
}

/**
 * JSON with what JSON lacks: typed arrays as { $t, b64 } (little-endian bytes), undefined, NaN and
 * the infinities as { $n }, Map and Set as { $map } / { $set }, functions as { $fn }. A repeated
 * object is written again (no references); a cycle throws, so it can't pass unnoticed.
 */
function encode(v: unknown, seen: Set<object> = new Set()): Encoded {
  if (v === undefined) return { $n: 'undefined' }
  if (typeof v === 'number') return Number.isFinite(v) ? v : { $n: String(v) }
  if (typeof v === 'bigint') return { $n: 'bigint', v: v.toString() }
  if (typeof v === 'function') return { $fn: v.name || 'anonymous' }
  if (v instanceof Date) return { $date: v.toISOString() }
  if (v === null || typeof v !== 'object') return v
  if (seen.has(v)) throw new Error('cycle in a golden value')
  seen.add(v)
  try {
    const kind = v.constructor?.name ?? 'Object'
    if (TYPED[kind] || Buffer.isBuffer(v)) { // a Node Buffer is a Uint8Array
      const a = v as unknown as ArrayBufferView
      return { $t: TYPED[kind] ? kind : 'Uint8Array', b64: Buffer.from(a.buffer, a.byteOffset, a.byteLength).toString('base64') }
    }
    if (v instanceof ArrayBuffer) return { $t: 'ArrayBuffer', b64: Buffer.from(v).toString('base64') }
    if (Array.isArray(v)) return v.map((x) => encode(x, seen))
    if (v instanceof Map) return { $map: [...v].map(([k, x]) => [encode(k, seen), encode(x, seen)]) }
    if (v instanceof Set) return { $set: [...v].map((x) => encode(x, seen)) }
    const o: Record<string, Encoded> = {}
    if (kind !== 'Object') o.$class = kind
    for (const [k, x] of Object.entries(v)) if (!VOLATILE.has(k)) o[k] = encode(x, seen)
    return o
  } finally {
    seen.delete(v)
  }
}

/** Wraps a core function so verify's own calls are recorded; calls it makes internally are not. */
export function rec<T>(module: string, name: string, value: T): T {
  if (typeof value !== 'function') return value
  const fn = value as unknown as (...a: unknown[]) => unknown
  const wrapped = function (this: unknown, ...args: unknown[]) {
    if (depth > 0) return fn.apply(this, args) // a recorded function called through another
    if (PIN[`${module}.${name}`]) args = PIN[`${module}.${name}`](args)
    const before = args.map((a) => JSON.stringify(encode(a)))
    const call: Call = { args: before.map((s) => JSON.parse(s)) }
    depth++
    try {
      const result = fn.apply(this, args)
      if (result instanceof Promise) throw new Error(`${module}.${name} is async; golden.mjs must leave it unwrapped`)
      call.result = encode(result)
      return result
    } catch (e) {
      call.threw = String((e as Error)?.message ?? e)
      throw e
    } finally {
      depth--
      args.forEach((a, i) => {
        const after = JSON.stringify(encode(a))
        if (after !== before[i]) (call.changed ??= {})[i] = JSON.parse(after)
      })
      const key = `${module}.${name}`
      if (!calls.has(key)) calls.set(key, [])
      calls.get(key)!.push(call)
    }
  }
  Object.defineProperty(wrapped, 'name', { value: name })
  return wrapped as unknown as T
}

process.on('exit', (code) => {
  rmSync(OUT, { recursive: true, force: true })
  mkdirSync(OUT, { recursive: true })
  const index: Record<string, { recorded: number; kept: number }> = {}
  for (const [key, list] of [...calls].sort(([a], [b]) => a.localeCompare(b))) {
    // Evenly spaced across the run, so every verify section that calls it keeps some calls.
    const kept = list.length <= MAX_CALLS ? list : Array.from({ length: MAX_CALLS }, (_, i) => list[Math.floor((i * list.length) / MAX_CALLS)])
    writeFileSync(join(OUT, `${key}.json.gz`), gzipSync(JSON.stringify({ fn: key, calls: kept }), { level: 9 }))
    index[key] = { recorded: list.length, kept: kept.length }
  }
  writeFileSync(join(OUT, 'index.json'), JSON.stringify({ verifyExit: code, maxCalls: MAX_CALLS, functions: index }, null, 1) + '\n')
  const sum = (k: 'recorded' | 'kept') => Object.values(index).reduce((a, b) => a + b[k], 0)
  console.log(`golden: ${sum('kept')} of ${sum('recorded')} calls, ${Object.keys(index).length} functions -> ${OUT}`)
})
