import type { StratumChromaApi } from '../electron/preload'

declare global {
  interface Window {
    stratumchroma: StratumChromaApi
  }
}

export {}
