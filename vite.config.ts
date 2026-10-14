import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import electron from 'vite-plugin-electron/simple'
import path from 'node:path'

export default defineConfig({
  resolve: {
    alias: { '@': path.resolve(__dirname, 'src') },
  },
  plugins: [
    react(),
    electron({
      main: {
        entry: 'electron/main.ts',
        vite: {
          build: {
            outDir: 'dist-electron',
            rollupOptions: { output: { format: 'cjs', entryFileNames: 'main.js' } },
          },
        },
      },
      preload: {
        input: 'electron/preload.ts',
        vite: {
          build: {
            outDir: 'dist-electron',
            rollupOptions: { output: { format: 'cjs', entryFileNames: 'preload.js' } },
          },
        },
      },
      renderer: {},
    }),
  ],
  // graphify rewrites graph.html; watching it would reload the app and drop
  // the loaded images.
  server: { watch: { ignored: ['**/graphify-out/**'] } },
  build: {
    outDir: 'dist',
    chunkSizeWarningLimit: 2000,
  },
  worker: {
    format: 'es',
  },
})
