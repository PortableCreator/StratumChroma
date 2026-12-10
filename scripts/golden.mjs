// npm run golden: runs scripts/verify.ts with each of its src/core (and electron/zip) imports
// wrapped by scripts/golden-rec.ts, so every call verify makes is recorded as a fixture for the
// Java port (#162). verify itself is unchanged and must still pass.
import { build } from 'esbuild'
import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { spawnSync } from 'node:child_process'

const root = resolve(dirname(new URL(import.meta.url).pathname.replace(/^\/(\w:)/, '$1')), '..')
const verify = resolve(root, 'scripts/verify.ts')
const recorder = resolve(root, 'scripts/golden-rec.ts')

// The names verify imports from each module, types left out.
const imports = new Map()
for (const m of readFileSync(verify, 'utf8').matchAll(/import\s*\{([^}]*)\}\s*from\s*'(\.\.\/(?:src\/core|electron)\/[\w]+)'/g)) {
  const names = m[1].split(',').map((s) => s.trim()).filter((s) => s && !s.startsWith('type '))
  imports.set(m[2], names)
}

const wrap = {
  name: 'golden',
  setup(b) {
    // Left as they are: cv.ts only loads OpenCV (async setup), and strips.ts is the Electron filter
    // pool's row split, which the Java build does not port (#160: OpenCV's own threads are faster).
    b.onResolve({ filter: /^\.\.\/(src\/core|electron)\/\w+$/ }, (args) =>
      args.importer === verify && !/\/(cv|strips)$/.test(args.path) ? { path: args.path, namespace: 'golden' } : undefined)
    b.onLoad({ filter: /.*/, namespace: 'golden' }, (args) => {
      // The native path with its extension, as the bundle's own imports resolve: a different
      // spelling makes esbuild bundle a second copy (cv.ts's loaded instance would not be shared).
      const real = resolve(root, 'scripts', args.path) + '.ts'
      const module = args.path.split('/').pop()
      const names = imports.get(args.path) ?? []
      return {
        resolveDir: root,
        loader: 'ts',
        contents: [
          `import * as m from ${JSON.stringify(real)}`,
          `import { rec } from ${JSON.stringify(recorder)}`,
          `export * from ${JSON.stringify(real)}`,
          ...names.map((n) => `export const ${n} = rec('${module}', '${n}', m.${n})`),
        ].join('\n'),
      }
    })
  },
}

const outfile = resolve(root, 'node_modules/.cache/golden.mjs')
await build({
  entryPoints: [verify], bundle: true, platform: 'node', format: 'esm', outfile,
  external: ['@techstark/opencv-js'], logLevel: 'warning', plugins: [wrap],
})
const run = spawnSync(process.execPath, [outfile], { cwd: root, env: { ...process.env, TZ: 'UTC' }, stdio: ['ignore', 'pipe', 'inherit'], encoding: 'utf8', maxBuffer: 1 << 28 })
const out = run.stdout ?? ''
process.stdout.write(out.split('\n').filter((l) => !l.startsWith('PASS')).join('\n'))
process.exit(run.status ?? 1)
