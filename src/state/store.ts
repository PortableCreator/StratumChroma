import { create } from 'zustand'
import { PipelineClient, decodeImage } from '../core/client'
import { depthIsBlocked, type BuiltModel, type ImageResult } from '../core/pipeline'
import { DEFAULT_BAND_LAYERS } from '../core/depth'
import { buildProject, parseProject } from '../core/project'
import { svgDocument, type SvgArt } from '../core/svg'
import type { OpenedProject, RecentProject } from '../../electron/preload'
import { DEFAULT_CLEANUP, DEFAULT_SETTINGS, cleanupOf, type Cleanup, type RGB, type Mirror, type Placement, type Settings, type Side } from '../core/types'
import { toHex } from '../core/color'
import { shapeHeightMm } from '../core/shapes'

export const APP_VERSION = '0.3.0'

/** A question for the Dialog (#70); the last action is the primary. */
export interface Question {
  title: string
  body: string
  actions: { id: string; label: string }[]
}

export interface ImageSlot {
  name: string
  path: string | null
  width: number
  height: number
  byteSize: number
  url: string
}

export type ModelView = 'front' | 'back' | 'iso'

export interface Status {
  kind: 'success' | 'warning' | 'danger'
  text: string
  /** path to reveal, when an export just wrote a file */
  path?: string
}

interface AppState {
  projectName: string
  /** where the project was last saved or opened from; null = a new project */
  projectPath: string | null
  recent: RecentProject[]
  /** what the project looked like at the last new / open / save; compared by
   *  reference, so any edit since then counts as unsaved */
  clean: Pick<AppState, 'images' | 'settings' | 'overrides'>
  images: { a: ImageSlot | null; b: ImageSlot | null }
  settings: Settings
  overrides: Record<number, string>
  /** model edits to step back to and forward again (#28), newest last */
  past: Edit[]
  future: Edit[]

  result: ImageResult | null
  /** the last model built; runs build it only on demand (#26) */
  model: BuiltModel | null
  /** something changed since `model` was built */
  modelStale: boolean
  /** rebuild the model on every change, as before #26 */
  autoRender: boolean
  /** column 4 is shown: Generate opens it, its close hides it; it holds the
   *  SVG preview or the model, by settings.mode */
  outputOpen: boolean
  /** the traced SVG, built with each run while the SVG preview is open (#9) */
  svg: SvgArt | null
  running: boolean
  status: Status | null
  exporting: boolean

  modelView: ModelView
  /** column 1 expanded; it starts as the collapsed icon rail */
  libraryOpen: boolean
  /** mm rulers and their guides on the image panes (#65); remembered */
  rulers: boolean
  /** swatch under the pointer or focus; the image view fades every other color */
  focusColor: RGB | null
  /** a Background only chip (#63): only its part reaching the edge, through these keyed colors */
  focusEdge: RGB[] | null
  selectedSide: Side
  /** the image whose settings are open in place of the model view (#25) */
  editing: Side | null
  /** the eyedropper is armed for a palette row or the Shape's base (#56) */
  picking: { index: number } | { base: true } | null
  /** Alt is held (#56): every eyedropper shows, and Alt + click arms one */
  altHeld: boolean
  /** the question the Dialog is showing (#70), answered through `ask` */
  question: (Question & { answer(id: string): void }) | null
  /** show a themed dialog and wait for the button pressed (`cancel` on Esc) */
  ask(q: Question): Promise<string>
  /** the window's close button with unsaved changes: ask, then close */
  requestClose(): Promise<void>
  /** Max colors as set from the image when side A was loaded (#68), until a
   *  new or opened project; the slider shows a note while it still holds */
  autoColors: number | null
  /** while Alt is held, the row hex under the pointer in an image pane */
  altHex: string | null

  importImage(): Promise<void>
  importFromBytes(bytes: Uint8Array, name: string, path: string | null): Promise<void>
  removeImage(side: Side): void
  swapSides(): void
  selectSide(side: Side): void
  /** open an image's settings in place of the model view; it also selects it */
  editImage(side: Side): void
  stopEditing(): void

  patchSettings(patch: Partial<Settings>): void
  /** one image's clean-up sliders (#36) */
  patchCleanup(side: Side, patch: Partial<Cleanup>): void
  /** Width, Height or the link between them (#72) */
  setSize(patch: Partial<Pick<Settings['size'], 'widthMm' | 'heightMm' | 'linked'>>): void
  /** make a palette color clear, in A and in a merged B (#38) */
  makeTransparent(index: number): void
  /** make a color clear in one image, or bring it back (#38) */
  toggleTransparent(side: Side, hexes: string[]): void
  /** bring a transparent color back in every image */
  restoreTransparent(hex: string): void
  setPlacement(placement: Placement): void
  setMirror(mirror: Mirror): void
  setDepthEnabled(enabled: boolean): void
  setBandLayers(at: number, layers: number): void
  reorderBand(from: number, to: number): void
  overrideColor(index: number, hex: string): void
  removeColor(index: number): void
  restoreColors(): void
  undo(): void
  /** build the model for the current state; resolves once it is up to date (or failed) */
  renderModel(): Promise<void>
  setAutoRender(on: boolean): void
  setRulers(on: boolean): void
  /** ruler guides (#65): undoable and saved, but display only, so no run */
  setGuides(guides: Settings['guides']): void
  /** open column 4 and build what the mode makes: the SVG or the model */
  generate(): Promise<void>
  exportSvg(): Promise<void>
  exportSvgFiles(): Promise<void>
  closeOutput(): void
  redo(): void

  setModelView(v: ModelView): void
  toggleLibrary(): void
  /** a placement box started or ended a drag; ending one runs at full quality */
  setFocusColor(c: RGB | null, edge?: RGB[] | null): void
  setPicking(p: { index: number } | { base: true } | null): void
  /** the armed eyedropper's pick: one override (or base color) write, then disarm */
  pickColor(hex: string): void
  setStatus(s: Status | null): void

  newProject(): Promise<void>
  openProject(): Promise<void>
  openRecent(path: string): Promise<void>
  saveProject(): Promise<void>
  loadRecent(): Promise<void>

  export3mf(): Promise<void>
  exportStl(): Promise<void>
}

/** What one undo step restores: the settings and the color overrides. Images
 *  are not in it; adding, removing or swapping one clears the history. */
type Edit = Pick<AppState, 'settings' | 'overrides'>

const UNDO_LIMIT = 100
/** localStorage key for the rulers toggle (#65) */
const RULERS = 'stratumchroma.rulers'
/** changes closer together than this are one step, so a slider drag undoes at once */
const UNDO_BURST_MS = 500
let lastEdit = 0
let restoring = false

const client = new PipelineClient()

/** Two settings that differ in the ruler guides alone (#65): display only, so no run. */
const onlyGuides = (a: Settings, b: Settings) => a.guides !== b.guides && JSON.stringify({ ...a, guides: 0 }) === JSON.stringify({ ...b, guides: 0 })

/** Debounced regenerate. The slider README asks for ~150ms. */
let runTimer: ReturnType<typeof setTimeout> | null = null
let inFlight = false
let again = false
/** a model was asked for (Render model, Export, a drag ending) and not built yet */
let wantModel = false
let modelWaiters: (() => void)[] = []

/** A small PNG of side A for the recent list. */
async function thumbnail(url: string): Promise<string | undefined> {
  try {
    const img = new Image()
    img.src = url
    await img.decode()
    const c = document.createElement('canvas')
    c.width = 64
    c.height = 64
    const k = Math.max(64 / img.width, 64 / img.height)
    c.getContext('2d')?.drawImage(img, (64 - img.width * k) / 2, (64 - img.height * k) / 2, img.width * k, img.height * k)
    return c.toDataURL('image/png')
  } catch {
    return undefined
  }
}

function projectNameFrom(fileName: string): string {
  return fileName.replace(/\.[^.]+$/, '') || 'untitled'
}

export const useApp = create<AppState>((set, get) => {
  function schedule(delay = 150): void {
    if (runTimer) clearTimeout(runTimer)
    runTimer = setTimeout(() => {
      runTimer = null
      void regenerate()
    }, delay)
  }

  /**
   * One run in flight at a time. A request that arrives meanwhile only marks
   * that another is needed, and that one reads the latest state when it
   * starts — so the worker never queues stale runs behind a busy one, which
   * is what made dragging lag ever further behind the pointer.
   */
  async function regenerate(): Promise<void> {
    if (inFlight) {
      again = true
      return
    }
    const { images, settings, overrides, autoRender, outputOpen } = get()
    if (!images.a) {
      set({ result: null, model: null, modelStale: false, running: false })
      modelArrived(true)
      return
    }

    inFlight = true
    set({ running: true })
    try {
      const svgOpen = outputOpen && settings.mode === 'svg'
      const withModel = (autoRender && outputOpen && settings.mode === '3d') || wantModel
      const { result, model, svg } = await client.run(settings, overrides, false, withModel, svgOpen).done
      set(model ? { result, model, modelStale: false } : { result, modelStale: true })
      if (svg) set({ svg })
      if (model) modelArrived()
    } catch (err) {
      set({ status: { kind: 'danger', text: err instanceof Error ? err.message : String(err) } })
      modelArrived(true)
    } finally {
      inFlight = false
      if (again) {
        again = false
        void regenerate()
      } else {
        set({ running: false })
        if (wantModel) void buildModelNow()
      }
    }
  }

  /** The model stage alone, on the worker's last image stage. */
  async function buildModelNow(): Promise<void> {
    if (inFlight || runTimer) return // that run's end builds it
    if (!get().result) return modelArrived(true)
    inFlight = true
    set({ running: true })
    let failed = false
    try {
      set({ model: await client.model(), modelStale: false })
    } catch (err) {
      failed = true
      set({ status: { kind: 'danger', text: err instanceof Error ? err.message : String(err) } })
    } finally {
      inFlight = false
      modelArrived(failed)
      if (again) {
        again = false
        void regenerate()
      } else {
        set({ running: false })
      }
    }
  }

  /** Release whoever waits for a model, unless a newer change is still to run:
   *  then wantModel stays set and that run builds it. `failed` releases anyway. */
  function modelArrived(failed = false): void {
    if (!failed && (again || runTimer)) return
    wantModel = false
    const waiters = modelWaiters
    modelWaiters = []
    for (const w of waiters) w()
  }

  /** Re-decode a slot's file into the worker under a different side. The
   *  worker takes ownership of pixel buffers, so a side swap has to hand it
   *  fresh ones rather than shuffling what it already holds. */
  async function reloadInto(side: Side, slot: ImageSlot): Promise<void> {
    const response = await fetch(slot.url)
    const bytes = new Uint8Array(await response.arrayBuffer())
    const decoded = await decodeImage(bytes, slot.name)
    URL.revokeObjectURL(decoded.url)
    client.setImage(side, decoded.raw)
  }

  /** Only unsaved changes are worth a question; a fresh or just-saved project
   *  isn't. Save goes on only once the project is saved (#70). */
  async function confirmDiscard(): Promise<boolean> {
    if (!isDirty(get())) return true
    const canSave = get().images.a !== null
    const answer = await get().ask({
      title: `Save changes to ${get().projectName}?`,
      body: "Your changes will be lost if you don't save them.",
      actions: [
        { id: 'cancel', label: 'Cancel' },
        { id: 'discard', label: "Don't save" },
        ...(canSave ? [{ id: 'save', label: 'Save' }] : []),
      ],
    })
    if (answer === 'save') {
      await get().saveProject()
      return !isDirty(get())
    }
    return answer === 'discard'
  }

  function clearImages(): void {
    const { images } = get()
    for (const side of ['a', 'b'] as const) {
      const slot = images[side]
      if (slot) URL.revokeObjectURL(slot.url)
      client.setImage(side, null)
    }
    set({ images: { a: null, b: null } })
  }

  /** Load an opened .scproj into the app, or report why it couldn't be. */
  async function applyOpened(opened: OpenedProject): Promise<void> {
    if ('error' in opened) {
      set({ status: { kind: 'danger', text: opened.error } })
      void get().loadRecent()
      return
    }
    const fileName = opened.path.split(/[\\/]/).pop() ?? opened.path
    try {
      const project = parseProject(opened.text, fileName)
      const slots: Record<Side, ImageSlot | null> = { a: null, b: null }
      const raws: Partial<Record<Side, Awaited<ReturnType<typeof decodeImage>>['raw']>> = {}
      for (const side of ['a', 'b'] as const) {
        const img = project.images[side]
        if (!img) continue
        const { raw, url } = await decodeImage(img.bytes, img.name)
        raws[side] = raw
        slots[side] = { name: img.name, path: null, width: raw.width, height: raw.height, byteSize: img.bytes.byteLength, url }
      }
      clearImages()
      client.setImage('a', raws.a ?? null)
      client.setImage('b', raws.b ?? null)
      const loaded = { images: slots, settings: project.settings, overrides: project.overrides }
      set({
        ...loaded,
        // A project just opened has nothing unsaved.
        clean: loaded,
        projectName: projectNameFrom(fileName),
        projectPath: opened.path,
        selectedSide: slots.b ? 'b' : 'a',
        autoColors: null,
        editing: null,
        status: null,
      })
      await window.stratumchroma.rememberProject({
        path: opened.path,
        name: projectNameFrom(fileName),
        savedAt: Date.now(),
        thumb: slots.a ? await thumbnail(slots.a.url) : undefined,
      })
      void get().loadRecent()
      schedule(0)
    } catch (err) {
      set({ status: { kind: 'danger', text: err instanceof Error ? err.message : String(err) } })
    }
  }

  const blank: AppState['clean'] = { images: { a: null, b: null }, settings: DEFAULT_SETTINGS, overrides: {} }

  return {
    projectName: 'untitled',
    projectPath: null,
    recent: [],
    // A fresh app starts clean: the same references as the snapshot.
    ...blank,
    clean: blank,
    past: [],
    future: [],

    result: null,
    model: null,
    modelStale: false,
    autoRender: false,
    outputOpen: false,
    svg: null,
    running: false,
    status: null,
    exporting: false,

    modelView: 'iso',
    libraryOpen: false,
    rulers: localStorage.getItem(RULERS) === '1',
    focusColor: null,
    focusEdge: null,
    selectedSide: 'a',
    editing: null,
    picking: null,
    altHeld: false,
    question: null,

    ask(q) {
      return new Promise<string>((resolve) =>
        set({
          question: {
            ...q,
            answer: (id) => {
              set({ question: null })
              resolve(id)
            },
          },
        }),
      )
    },

    async requestClose() {
      if (await confirmDiscard()) window.stratumchroma.closeWindow()
    },
    autoColors: null,
    altHex: null,

    async importImage() {
      const picked = await window.stratumchroma.openImage()
      if (!picked) return
      await get().importFromBytes(picked.bytes, picked.name, picked.path)
    },

    async importFromBytes(bytes, name, path) {
      try {
        const { raw, url } = await decodeImage(bytes, name)
        const slot: ImageSlot = {
          name,
          path,
          width: raw.width,
          height: raw.height,
          byteSize: bytes.byteLength,
          url,
        }

        const state = get()
        // First import is side A, the second becomes side B (design README, side A and side B).
        const side: Side = state.images.a ? 'b' : 'a'
        const previous = state.images[side]
        if (previous) URL.revokeObjectURL(previous.url)
        const shapedB = side === 'b' && state.settings.shape.kind !== 'image'

        client.setImage(side, raw)
        // A fresh side A sets Max colors from the image (#68); opening a
        // project keeps its own, and a new B leaves the shared value alone.
        const suggested = side === 'a' ? await client.suggestColors(state.settings).catch(() => null) : null

        set({
          images: { ...state.images, [side]: slot },
          // A saved project keeps its own name; a new one is named after A.
          projectName: side === 'a' && !state.projectPath ? projectNameFrom(name) : state.projectName,
          selectedSide: side,
          // A fresh palette invalidates the depth order, the removals and the
          // color overrides — all three are keyed by cluster id.
          // An added B is in the image preview only until the user places it
          // (#25), so it does not touch the palette yet; on a Shape's base it
          // starts on the front (#52), which renumbers the clusters like A.
          settings:
            side === 'a' || shapedB
              ? {
                  ...state.settings,
                  ...(suggested !== null && { maxColors: suggested }),
                  removedColors: [],
                  depth: { ...state.settings.depth, order: [], bandLayers: [] },
                  ...(shapedB && { secondary: { ...state.settings.secondary, placement: 'merge' as const, cleanup: DEFAULT_CLEANUP } }),
                }
              : // A new B is not placed yet (#25), and starts at the default clean-up (#36).
                { ...state.settings, secondary: { ...state.settings.secondary, placement: 'none', cleanup: DEFAULT_CLEANUP } },
          overrides: side === 'a' || shapedB ? {} : state.overrides,
          ...(side === 'a' && { autoColors: suggested }),
          status: null,
        })
        schedule(0)
      } catch (err) {
        set({
          status: { kind: 'danger', text: err instanceof Error ? err.message : String(err) },
        })
      }
    },

    removeImage(side) {
      const state = get()
      const slot = state.images[side]
      if (!slot) return
      URL.revokeObjectURL(slot.url)
      client.setImage(side, null)
      // Its settings would describe an image that is gone, or moved to A.
      set({ editing: null })

      if (side === 'a') {
        // Dropping A promotes B rather than leaving an empty primary.
        const b = state.images.b
        if (b) {
          // B becomes the base, with its own clean-up.
          const s = get().settings
          set({
            images: { a: b, b: null },
            selectedSide: 'a',
            settings: { ...s, ...s.secondary.cleanup, secondary: { ...s.secondary, cleanup: DEFAULT_CLEANUP } },
          })
          void reloadInto('a', b).then(() => {
            client.setImage('b', null)
            schedule(0)
          })
        } else {
          set({ images: { a: null, b: null }, result: null, model: null, modelStale: false })
        }
      } else {
        set({
          images: { ...state.images, b: null },
          selectedSide: 'a',
        })
        schedule(0)
      }
    },

    swapSides() {
      const { images } = get()
      if (!images.a || !images.b) return
      const a = images.a
      const b = images.b
      // The panel follows the image it was editing to its new side.
      const editing = get().editing
      // Each image keeps its clean-up across the swap.
      const s = get().settings
      set({
        images: { a: b, b: a },
        editing: editing && (editing === 'a' ? 'b' : 'a'),
        // Under a Shape each keeps its placement too (#52).
        settings:
          s.shape.kind === 'image'
            ? { ...s, ...s.secondary.cleanup, secondary: { ...s.secondary, cleanup: cleanupOf(s, 'a') } }
            : {
                ...s,
                ...s.secondary.cleanup,
                shape: { ...s.shape, transform: s.secondary.transform },
                secondary: { ...s.secondary, cleanup: cleanupOf(s, 'a'), transform: s.shape.transform },
              },
      })
      void (async () => {
        await reloadInto('a', b)
        await reloadInto('b', a)
        schedule(0)
      })()
    },

    selectSide(side) {
      set({ selectedSide: side })
    },
    editImage(side) {
      if (get().images[side]) set({ editing: side, selectedSide: side })
    },
    stopEditing() {
      set({ editing: null })
    },

    patchSettings(patch) {
      const current = get().settings
      const next = { ...current, ...patch }

      // Removals and color overrides are keyed by cluster id. Re-running the
      // reduction at a different k or merge distance renumbers the clusters,
      // so both have to go or they would land on unrelated colors.
      if (
        (patch.maxColors !== undefined && patch.maxColors !== current.maxColors) ||
        (patch.mergeDE !== undefined && patch.mergeDE !== current.mergeDE) ||
        (patch.regions !== undefined && patch.regions !== current.regions) ||
        (patch.contrast !== undefined && patch.contrast !== current.contrast) ||
        (patch.noise !== undefined && patch.noise !== current.noise) ||
        (patch.sharpen !== undefined && patch.sharpen !== current.sharpen) ||
        (patch.secondary !== undefined &&
          (patch.secondary.cleanup.contrast !== current.secondary.cleanup.contrast ||
            patch.secondary.cleanup.noise !== current.secondary.cleanup.noise ||
            patch.secondary.cleanup.sharpen !== current.secondary.cleanup.sharpen ||
            patch.secondary.cleanup.regions !== current.secondary.cleanup.regions))
      ) {
        next.removedColors = []
        next.depth = { ...next.depth, order: [], bandLayers: [] }
        set({ settings: next, overrides: {} })
        schedule()
        return
      }

      set({ settings: next })
      schedule()
    },

    setSize(patch) {
      const { settings, result } = get()
      const size = settings.size
      // A size is positive and finite, or nothing changes (#87).
      const ok = (v: number | undefined) => v === undefined || (Number.isFinite(v) && v > 0)
      if (!ok(patch.widthMm) || !ok(patch.heightMm)) return
      // The face as it shows: A's printed part (from the last run), a circle's or hexagon's own aspect, or the stored Height.
      const shaped = settings.shape.kind !== 'image'
      const raw = shaped ? shapeHeightMm(settings.shape, size) / size.widthMm : result ? result.aAspect : size.heightMm / size.widthMm
      // A stored size that went bad (an older build's) must not spread: square until it is set again.
      const aspect = Number.isFinite(raw) && raw > 0 ? raw : 1
      const shown = { w: size.widthMm, h: size.linked ? size.widthMm * aspect : size.heightMm }
      const r2 = (v: number) => Math.round(v * 100) / 100
      const next = { ...size, ...patch }
      // Unlinking keeps the size on screen; linked, one field moves the other by the aspect.
      if (patch.linked === false) next.heightMm = r2(shown.h)
      // Not clamped: fields commit per keystroke, and a clamped "6" of "60" would lose a rect's proportions.
      else if (size.linked && patch.widthMm !== undefined) next.heightMm = r2(patch.widthMm * aspect)
      else if (size.linked && patch.heightMm !== undefined) next.widthMm = r2(patch.heightMm / aspect)
      get().patchSettings({ size: next })
    },

    patchCleanup(side, patch) {
      const s = get().settings
      if (side === 'a') get().patchSettings(patch)
      else get().patchSettings({ secondary: { ...s.secondary, cleanup: { ...s.secondary.cleanup, ...patch } } })
    },

    makeTransparent(index) {
      const { settings, result, images } = get()
      if ((result?.palette.filter((p) => !p.base).length ?? 0) <= 1) return
      const entry = result?.palette.find((p) => p.index === index)
      // A Shape's base is not in the image, so it cannot be cleared (#52).
      if (!entry || entry.base) return
      // Every cluster printing as this row's hex (#56).
      const centers = [...new Set((entry.members ?? [entry.index]).map((c) => result!.printed[c]).map((rgb) => toHex(rgb.r, rgb.g, rgb.b)))]
      // Clear in A and in a merged B: the color as it shows on the face (#38).
      const add = (list: string[]) => [...list, ...centers.filter((c) => !list.includes(c))]
      const bToo = images.b !== null && result?.placement === 'merge'
      const cleanup = settings.secondary.cleanup
      get().patchSettings({
        transparent: add(settings.transparent),
        secondary: bToo ? { ...settings.secondary, cleanup: { ...cleanup, transparent: add(cleanup.transparent) } } : settings.secondary,
      })
    },

    toggleTransparent(side, hexes) {
      // A merged row (#56) passes every member's hex: all go clear, or all come back.
      const list = cleanupOf(get().settings, side).transparent
      const clear = hexes.every((h) => list.includes(h))
      get().patchCleanup(side, { transparent: clear ? list.filter((h) => !hexes.includes(h)) : [...list, ...hexes.filter((h) => !list.includes(h))] })
    },

    restoreTransparent(hex) {
      const s = get().settings
      get().patchSettings({
        transparent: s.transparent.filter((h) => h !== hex),
        secondary: { ...s.secondary, cleanup: { ...s.secondary.cleanup, transparent: s.secondary.cleanup.transparent.filter((h) => h !== hex) } },
      })
    },

    setPlacement(placement) {
      const s = get().settings
      const secondary = { ...s.secondary, placement }
      // Placing B, or taking it off the model, adds or drops its colors from
      // the palette and renumbers the clusters: removals and overrides go.
      if ((placement === 'none') !== (s.secondary.placement === 'none')) {
        set({
          settings: { ...s, secondary, removedColors: [], depth: { ...s.depth, order: [], bandLayers: [] } },
          overrides: {},
        })
      } else {
        set({ settings: { ...s, secondary } })
      }
      schedule()
    },

    setMirror(mirror) {
      const s = get().settings
      set({ settings: { ...s, secondary: { ...s.secondary, mirror } } })
      schedule()
    },

    setDepthEnabled(enabled) {
      const s = get().settings
      set({ settings: { ...s, depth: { ...s.depth, enabled } } })
      schedule(0)
    },

    setBandLayers(at, layers) {
      const s = get().settings
      const bandLayers = [...s.depth.bandLayers]
      while (bandLayers.length <= at) bandLayers.push(DEFAULT_BAND_LAYERS)
      bandLayers[at] = Math.max(1, Math.min(60, layers))
      set({ settings: { ...s, depth: { ...s.depth, bandLayers } } })
      schedule(0)
    },

    reorderBand(from, to) {
      const s = get().settings
      const order = [...s.depth.order]
      const layers = [...s.depth.bandLayers]
      if (from < 0 || from >= order.length || to < 0 || to >= order.length || from === to) return

      const [movedColor] = order.splice(from, 1)
      order.splice(to, 0, movedColor)
      const [movedLayers] = layers.splice(from, 1)
      layers.splice(to, 0, movedLayers ?? DEFAULT_BAND_LAYERS)

      set({ settings: { ...s, depth: { ...s.depth, order, bandLayers: layers } } })
      schedule(0)
    },

    overrideColor(index, hex) {
      // A merged row (#56) recolors as one: writing only its own cluster left the
      // others on their old override, so a second merge brought one back as a row.
      const members = get().result?.palette.find((p) => p.index === index)?.members ?? [index]
      set({ overrides: { ...get().overrides, ...Object.fromEntries(members.map((m) => [m, hex])) } })
      schedule(0)
    },

    removeColor(index) {
      const { settings, result } = get()
      if (settings.removedColors.includes(index)) return
      const entry = result?.palette.find((p) => p.index === index)
      if (entry?.base) return
      // Never let the last color go; a Shape's base is not one (#52).
      if ((result?.palette.filter((p) => !p.base).length ?? 0) <= 1) return
      set({
        settings: {
          ...settings,
          // A merged row (#56) goes with all its clusters.
          removedColors: [...settings.removedColors, ...(entry?.members ?? [index])],
          // The depth stack is rebuilt from the surviving palette.
          depth: { ...settings.depth, order: [], bandLayers: [] },
        },
      })
      schedule(0)
    },

    restoreColors() {
      const s = get().settings
      if (s.removedColors.length === 0 && s.transparent.length === 0 && s.secondary.cleanup.transparent.length === 0) return
      // Removed and transparent colors alike (#38).
      get().patchSettings({
        removedColors: [],
        depth: { ...s.depth, order: [], bandLayers: [] },
        transparent: [],
        secondary: { ...s.secondary, cleanup: { ...s.secondary.cleanup, transparent: [] } },
      })
    },

    undo() {
      const { past, future, settings, overrides } = get()
      const to = past.at(-1)
      if (!to) return
      restoring = true
      set({ ...to, past: past.slice(0, -1), future: [...future, { settings, overrides }] })
      restoring = false
      lastEdit = 0
      if (!onlyGuides(settings, to.settings) || overrides !== to.overrides) schedule(0)
    },

    redo() {
      const { past, future, settings, overrides } = get()
      const to = future.at(-1)
      if (!to) return
      restoring = true
      set({ ...to, future: future.slice(0, -1), past: [...past, { settings, overrides }] })
      restoring = false
      lastEdit = 0
      if (!onlyGuides(settings, to.settings) || overrides !== to.overrides) schedule(0)
    },

    setModelView(v) {
      set({ modelView: v })
    },
    renderModel() {
      const { result, model, modelStale } = get()
      if (!result || (model && !modelStale && !inFlight && !runTimer)) return Promise.resolve()
      return new Promise<void>((resolve) => {
        modelWaiters.push(resolve)
        wantModel = true
        void buildModelNow()
      })
    },

    generate() {
      set({ outputOpen: true })
      if (get().settings.mode === '3d') return get().renderModel()
      // The SVG comes with the next run, now that its preview is open.
      schedule(0)
      return Promise.resolve()
    },

    async exportSvg() {
      const { svg, projectName, running } = get()
      if (!svg || running) return
      try {
        const saved = await window.stratumchroma.exportSvg({ suggestedName: `${projectName}.svg`, text: svgDocument(svg) })
        if (saved.saved) set({ status: { kind: 'success', text: `Saved an SVG with ${svg.groups.length} colors.`, path: saved.path } })
      } catch (err) {
        set({ status: { kind: 'danger', text: err instanceof Error ? err.message : String(err) } })
      }
    },

    async exportSvgFiles() {
      const { svg, projectName, running } = get()
      if (!svg || running) return
      try {
        const files = svg.groups.map((g) => ({ name: `${projectName}-${g.id}.svg`, text: svgDocument(svg, [g]) }))
        const saved = await window.stratumchroma.exportSvgFiles({ files })
        if (saved.saved) set({ status: { kind: 'success', text: `Saved ${files.length} SVG files, one per color.`, path: saved.path } })
      } catch (err) {
        set({ status: { kind: 'danger', text: err instanceof Error ? err.message : String(err) } })
      }
    },

    closeOutput() {
      set({ outputOpen: false })
    },

    setAutoRender(on) {
      set({ autoRender: on })
      if (on && get().modelStale) void get().renderModel()
    },
    setRulers(on) {
      localStorage.setItem(RULERS, on ? '1' : '0')
      set({ rulers: on })
    },
    setGuides(guides) {
      set({ settings: { ...get().settings, guides } })
    },
    toggleLibrary() {
      set({ libraryOpen: !get().libraryOpen })
    },
    setFocusColor(c, edge = null) {
      set({ focusColor: c, focusEdge: edge })
    },
    setPicking(p) {
      set({ picking: p })
    },
    pickColor(hex) {
      const { picking, settings, result } = get()
      if (!picking) return
      const own = 'base' in picking ? settings.shape.baseHex : result?.palette.find((p) => p.index === picking.index)?.hex
      // Picking a row's own color does nothing; it stays armed.
      if (hex.toLowerCase() === own?.toLowerCase()) return
      set({ picking: null })
      if ('base' in picking) get().patchSettings({ shape: { ...settings.shape, baseHex: hex } })
      else get().overrideColor(picking.index, hex)
    },
    setStatus(s) {
      set({ status: s })
    },

    async newProject() {
      if (!(await confirmDiscard())) return
      clearImages()
      const empty = { images: { a: null, b: null }, settings: DEFAULT_SETTINGS, overrides: {} }
      set({
        ...empty,
        clean: empty,
        projectName: 'untitled',
        projectPath: null,
        result: null,
        status: null,
        selectedSide: 'a',
        editing: null,
        autoColors: null,
      })
    },

    async openProject() {
      if (!(await confirmDiscard())) return
      const opened = await window.stratumchroma.openProject()
      if (opened) await applyOpened(opened)
    },

    async openRecent(path) {
      if (!(await confirmDiscard())) return
      await applyOpened(await window.stratumchroma.openProjectPath(path))
    },

    async saveProject() {
      const { images, settings, overrides, projectName, projectPath } = get()
      if (!images.a) return
      try {
        const bytesOf = async (slot: ImageSlot) => new Uint8Array(await (await fetch(slot.url)).arrayBuffer())
        const text = buildProject({
          name: projectName,
          settings,
          overrides,
          images: {
            a: { name: images.a.name, bytes: await bytesOf(images.a) },
            b: images.b ? { name: images.b.name, bytes: await bytesOf(images.b) } : null,
          },
        })
        const saved = await window.stratumchroma.saveProject({
          path: projectPath,
          suggestedName: `${projectName}.scproj`,
          text,
          thumb: await thumbnail(images.a.url),
        })
        if (!saved.saved || !saved.path) return
        set({
          clean: { images, settings, overrides },
          projectPath: saved.path,
          projectName: projectNameFrom(saved.path.split(/[\\/]/).pop() ?? projectName),
          status: { kind: 'success', text: 'Project saved.', path: saved.path },
        })
        void get().loadRecent()
      } catch (err) {
        set({ status: { kind: 'danger', text: err instanceof Error ? err.message : String(err) } })
      }
    },

    async loadRecent() {
      set({ recent: await window.stratumchroma.recentProjects() })
    },

    async export3mf() {
      if (!get().result || get().exporting) return
      set({ exporting: true, status: null })
      try {
        // Never a stale model: build it first if it is out of date.
        await get().renderModel()
        const { model, modelStale, projectName } = get()
        if (!model || modelStale) throw new Error("The model couldn't be built, so nothing was exported.")
        const parts = await client.export3mf(projectName, APP_VERSION)
        const saved = await window.stratumchroma.export3mf({
          suggestedName: `${projectName}.3mf`,
          parts,
        })
        set({
          exporting: false,
          status: saved.saved
            ? { kind: 'success', text: `Exported ${model.bodies.length} bodies.`, path: saved.path }
            : null,
        })
      } catch (err) {
        set({
          exporting: false,
          status: { kind: 'danger', text: err instanceof Error ? err.message : String(err) },
        })
      }
    },

    async exportStl() {
      if (!get().result || get().exporting) return
      set({ exporting: true, status: null })
      try {
        // Never a stale model: build it first if it is out of date.
        await get().renderModel()
        const { model, modelStale, projectName } = get()
        if (!model || modelStale) throw new Error("The model couldn't be built, so nothing was exported.")
        const buffer = await client.exportStl(projectName)
        const saved = await window.stratumchroma.exportStl({
          suggestedName: `${projectName}.stl`,
          buffer,
        })
        set({
          exporting: false,
          status: saved.saved
            ? { kind: 'success', text: 'Exported STL.', path: saved.path }
            : null,
        })
      } catch (err) {
        set({
          exporting: false,
          status: { kind: 'danger', text: err instanceof Error ? err.message : String(err) },
        })
      }
    },
  }
})

// Every settings or overrides change is recorded here rather than in each
// action, so a new action cannot forget to be undoable.
useApp.subscribe((s, prev) => {
  if (s.images !== prev.images) {
    // A model of another base image is not this project's, out of date or not.
    if (s.images.a !== prev.images.a && (s.model || s.svg || s.outputOpen)) useApp.setState({ model: null, svg: null, outputOpen: false })
    // Undo steps hold cluster ids and placements for the images they were made on.
    if (s.past.length || s.future.length) useApp.setState({ past: [], future: [] })
    // So does an armed eyedropper: its row index names a cluster of the old palette.
    if (s.picking) useApp.setState({ picking: null })
    return
  }
  if (restoring || (s.settings === prev.settings && s.overrides === prev.overrides)) return
  const now = Date.now()
  const burst = now - lastEdit < UNDO_BURST_MS
  lastEdit = now
  if (burst) return
  useApp.setState({
    past: [...s.past, { settings: prev.settings, overrides: prev.overrides }].slice(-UNDO_LIMIT),
    future: [],
  })
})

/** Derived: anything changed since the last new / open / save? */
export function isDirty(s: Pick<AppState, 'images' | 'settings' | 'overrides' | 'clean'>): boolean {
  return s.images !== s.clean.images || s.settings !== s.clean.settings || s.overrides !== s.clean.overrides
}

/** Derived: is depth vetoed by the back-face rule right now? The last result
 *  knows best, since a detected reverse moves B to the back on its own. */
export function useDepthBlocked(): boolean {
  return useApp((s) => s.result?.depthBlocked ?? depthIsBlocked(s.settings, s.images.b !== null))
}

// The main process asks before closing only while there are unsaved changes (#70).
let lastDirty = false
useApp.subscribe((s) => {
  const d = isDirty(s)
  if (d === lastDirty) return
  lastDirty = d
  window.stratumchroma.setDirty(d)
})
window.stratumchroma.onCloseRequested(() => void useApp.getState().requestClose())
