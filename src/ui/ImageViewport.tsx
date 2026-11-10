import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import type { Grid } from '../core/compose'
import { IconFit, IconGrip, IconImage, IconImport, IconLayers } from './Icons'
import { Button, SegmentedControl, SideBadge } from './primitives'
import { MAX_ADDED, layerSlot, useApp } from '../state/store'
import { dropIndex, letterOfId } from '../core/types'
import { ImageSettingsPanel } from './ImageSettingsPanel'
import { cellAt, edgeCells, loupeAt, pickOriginal, pickResult, rowOf } from '../core/pick'
import { placementOf, type Placement } from './placement'
import { PlacementOverlay } from './PlacementOverlay'
import { Rulers } from './Rulers'

/** Column 3: one viewport per image, stacked as rows, each split into the
 *  placed original and the reduced-color result side by side. Edit on a row
 *  shows only that image, with its settings under it (#25). The selected
 *  image moves on its Result pane (#59), or with its transform fields. */

interface Box {
  left: number
  top: number
  width: number
  height: number
}

/** The armed eyedropper's loupe (#56): one element for every pane, magnifying
 *  the pane's own pixels round the cell a click would pick. Display only. */
const LOUPE = 120
const LOUPE_CELLS = 13
let loupe: { root: HTMLDivElement; zoom: HTMLCanvasElement; hex: HTMLSpanElement } | null = null
let loupeFrame = 0
function hideLoupe() {
  cancelAnimationFrame(loupeFrame)
  if (loupe) loupe.root.style.display = 'none'
}
function showLoupe(canvas: HTMLCanvasElement, grid: Grid, cell: number, hex: string | null, x: number, y: number) {
  cancelAnimationFrame(loupeFrame)
  loupeFrame = requestAnimationFrame(() => {
    if (!loupe) {
      const root = document.createElement('div')
      root.className = 'sp-loupe'
      root.setAttribute('aria-hidden', 'true')
      root.innerHTML = '<canvas class="sp-loupe-zoom"></canvas><span class="sp-loupe-hex"></span>'
      document.body.append(root)
      loupe = { root, zoom: root.querySelector('canvas')!, hex: root.querySelector('span')! }
    }
    const { root, zoom } = loupe
    const dpr = window.devicePixelRatio || 1
    // Setting a canvas's size reallocates it even when unchanged.
    const size = Math.round(LOUPE * dpr)
    if (zoom.width !== size) zoom.width = zoom.height = size
    const ctx = zoom.getContext('2d')!
    const z = zoom.width / LOUPE_CELLS
    const h = (LOUPE_CELLS - 1) / 2
    ctx.imageSmoothingEnabled = false
    ctx.clearRect(0, 0, zoom.width, zoom.width)
    ctx.drawImage(canvas, (cell % grid.width) - h, Math.floor(cell / grid.width) - h, LOUPE_CELLS, LOUPE_CELLS, 0, 0, zoom.width, zoom.width)
    // The cell a click picks, outlined dark and light so it shows on any color.
    ctx.lineWidth = dpr
    ctx.strokeStyle = '#000'
    ctx.strokeRect(h * z - dpr / 2, h * z - dpr / 2, z + dpr, z + dpr)
    ctx.strokeStyle = '#fff'
    ctx.strokeRect(h * z + dpr / 2, h * z + dpr / 2, z - dpr, z - dpr)
    loupe.hex.textContent = hex ?? 'Clear'
    // Off the pointer by a shown cell or more, so the target stays visible.
    const k = Math.min(canvas.clientWidth / grid.width, canvas.clientHeight / grid.height)
    const at = loupeAt(x, y, LOUPE, 16 + k, window.innerWidth, window.innerHeight - 24)
    root.style.left = `${at.left}px`
    root.style.top = `${at.top}px`
    root.style.display = ''
  })
}

function FaceCanvas(props: {
  grid: Grid
  pixels: Uint8ClampedArray<ArrayBuffer>
  onScale(percent: number): void
  onBox(box: Box): void
  /** the armed eyedropper's color for a cell, or null to stay armed (#56) */
  pick(cell: number): string | null
}) {
  const ref = useRef<HTMLCanvasElement>(null)
  const { grid, pixels, onScale, onBox } = props
  const picking = useApp((s) => s.picking !== null)
  const pickColor = useApp((s) => s.pickColor)
  const setPicking = useApp((s) => s.setPicking)
  // The pane's color under a pointer event, as the eyedropper reads it.
  const hexAt = (e: { currentTarget: Element; clientX: number; clientY: number }) => {
    const r = e.currentTarget.getBoundingClientRect()
    const cell = cellAt(e.clientX - r.left, e.clientY - r.top, r.width, r.height, grid.width, grid.height)
    return cell === null ? null : props.pick(cell)
  }
  const rowAt = (e: { currentTarget: Element; clientX: number; clientY: number }) => {
    const hex = hexAt(e)
    return rowOf(useApp.getState().result?.palette ?? [], hex) && hex
  }
  // The pointer's last spot over this pane, so pressing Alt with the pointer
  // at rest still lights its row.
  const last = useRef<{ clientX: number; clientY: number } | null>(null)
  useEffect(() => {
    const key = (e: KeyboardEvent) => {
      if (e.key !== 'Alt' || e.repeat || !last.current || !ref.current) return
      useApp.setState({ altHex: rowAt({ currentTarget: ref.current, ...last.current }) })
    }
    window.addEventListener('keydown', key)
    return () => window.removeEventListener('keydown', key)
  })
  useEffect(() => {
    if (!picking) return hideLoupe()
    // Armed with the pointer at rest (Alt + click): show the loupe now.
    const canvas = ref.current
    if (!canvas || !last.current) return hideLoupe
    const { clientX, clientY } = last.current
    const r = canvas.getBoundingClientRect()
    const cell = cellAt(clientX - r.left, clientY - r.top, r.width, r.height, grid.width, grid.height)
    if (cell !== null) showLoupe(canvas, grid, cell, props.pick(cell), clientX, clientY)
    return hideLoupe
  }, [picking])

  useLayoutEffect(() => {
    const canvas = ref.current
    if (!canvas) return
    canvas.width = grid.width
    canvas.height = grid.height
    canvas.getContext('2d')?.putImageData(new ImageData(pixels, grid.width, grid.height), 0, 0)
  }, [grid.width, grid.height, pixels])

  useEffect(() => {
    const canvas = ref.current
    if (!canvas) return
    // The canvas fills its cell and letterboxes (object-fit: contain), so the
    // picture's own box is computed for the overlay to sit on.
    const report = () => {
      const k = Math.min(canvas.clientWidth / grid.width, canvas.clientHeight / grid.height)
      const width = grid.width * k
      const height = grid.height * k
      onScale(Math.round(k * 100))
      onBox({
        left: canvas.offsetLeft + (canvas.clientWidth - width) / 2,
        top: canvas.offsetTop + (canvas.clientHeight - height) / 2,
        width,
        height,
      })
    }
    report()
    const ro = new ResizeObserver(report)
    ro.observe(canvas)
    return () => ro.disconnect()
  }, [grid.width, grid.height, onScale, onBox])

  return (
    <canvas
      ref={ref}
      style={{ width: '100%', height: '100%', objectFit: 'contain' }}
      // Held Alt finds the row under the pointer; Alt + click arms it (#56).
      onPointerMove={(e) => {
        last.current = { clientX: e.clientX, clientY: e.clientY }
        const altHex = e.altKey ? rowAt(e) : null
        if (altHex !== useApp.getState().altHex) useApp.setState({ altHex })
        if (!picking) return
        const r = e.currentTarget.getBoundingClientRect()
        const cell = cellAt(e.clientX - r.left, e.clientY - r.top, r.width, r.height, grid.width, grid.height)
        if (cell === null) hideLoupe()
        else showLoupe(e.currentTarget, grid, cell, props.pick(cell), e.clientX, e.clientY)
      }}
      onPointerLeave={() => {
        hideLoupe()
        last.current = null
        useApp.setState({ altHex: null })
      }}
      onClick={(e) => {
        // The loupe's own point: a click's coordinates can be rounded where a
        // pointermove's are not (scaled displays), so it could pick the next cell.
        const at = last.current ? { ...last.current, currentTarget: e.currentTarget } : e
        if (e.altKey) {
          e.stopPropagation()
          const row = rowOf(useApp.getState().result?.palette ?? [], hexAt(at))
          if (row) setPicking(row)
          return
        }
        if (!picking) return
        e.stopPropagation()
        const hex = hexAt(at)
        if (hex) pickColor(hex)
      }}
    />
  )
}

/** The Shape's edge as a 1px side-a line, so the crop is visible before export. */
function ShapeEdge(props: { grid: Grid; outline: Uint8Array }) {
  const ref = useRef<HTMLCanvasElement>(null)
  const { grid, outline } = props

  useLayoutEffect(() => {
    const canvas = ref.current
    const ctx = canvas?.getContext('2d')
    if (!canvas || !ctx) return
    canvas.width = grid.width
    canvas.height = grid.height
    ctx.fillStyle = getComputedStyle(canvas).getPropertyValue('--side-a')
    for (let p = 0; p < outline.length; p++) {
      if (outline[p]) ctx.fillRect(p % grid.width, Math.floor(p / grid.width), 1, 1)
    }
  }, [grid.width, grid.height, outline])

  return <canvas ref={ref} className="sp-shape-edge" style={{ inset: 0, width: '100%', height: '100%' }} />
}

/** One cell of a row: its label, a picture, and the shape's edge over it. */
function Pane(props: {
  label: string
  grid: Grid
  pixels: Uint8ClampedArray<ArrayBuffer>
  outline: Uint8Array | null
  zoom?: number
  onScale(percent: number): void
  pick(cell: number): string | null
  /** the selected image's placement box, drawn over this pane (#59), and
   *  the image itself, which follows it during a drag */
  place?: { p: Placement; url: string } | null
  /** the face's size in mm, while rulers are shown (#65) */
  rulers?: { W: number; H: number } | null
}) {
  const [box, setBox] = useState<Box | null>(null)
  // The view is drawn as fine as it shows here (#118): tell the store this pane's size in device px.
  useEffect(() => {
    if (box) useApp.getState().showViewAt(Math.max(box.width, box.height) * (window.devicePixelRatio || 1))
  }, [box?.width, box?.height])
  // A placement drag draws the image itself; the stale result hides meanwhile.
  const [live, setLive] = useState(false)
  // The rulers sit on the pane's edges (#81): the picture's box in the pane, and the pane's size.
  const paneRef = useRef<HTMLDivElement>(null)
  const picRef = useRef<HTMLDivElement>(null)
  const [frame, setFrame] = useState<{ pic: Box; pane: { width: number; height: number } } | null>(null)
  useLayoutEffect(() => {
    const pane = paneRef.current
    if (!props.rulers || !pane) return setFrame(null)
    const measure = () => {
      const p = pane.getBoundingClientRect()
      const r = picRef.current?.getBoundingClientRect()
      if (!r) return setFrame(null)
      const next = { pic: { left: r.left - p.left, top: r.top - p.top, width: r.width, height: r.height }, pane: { width: p.width, height: p.height } }
      setFrame((f) => (f && JSON.stringify(f) === JSON.stringify(next) ? f : next))
    }
    measure()
    const ro = new ResizeObserver(measure)
    ro.observe(pane)
    return () => ro.disconnect()
  }, [!!props.rulers, box])
  return (
    <div ref={paneRef} className="sp-vp-pane sp-vp--checker">
      <span className="sp-colhead">{props.label}</span>
      <div className={`sp-vp-stage sp-vp-stage--one${props.rulers ? ' sp-vp-stage--rulers' : ''}`}>
        <div className="sp-vp-face">
          <div style={{ display: 'contents', visibility: live ? 'hidden' : undefined }}>
            <FaceCanvas grid={props.grid} pixels={props.pixels} onScale={props.onScale} onBox={setBox} pick={props.pick} />
          </div>
          {box && (props.outline || props.place || props.rulers) && (
            <div ref={picRef} style={{ position: 'absolute', left: box.left, top: box.top, width: box.width, height: box.height, pointerEvents: 'none' }}>
              {props.outline && <ShapeEdge grid={props.grid} outline={props.outline} />}
              {props.place && <PlacementOverlay p={props.place.p} url={props.place.url} size={box} onLive={setLive} />}
            </div>
          )}
        </div>
      </div>
      {props.rulers && frame && <Rulers W={props.rulers.W} H={props.rulers.H} pic={frame.pic} pane={frame.pane} />}
      {props.zoom !== undefined && (
        <div className="sp-vp-foot">
          <span className="sp-pill">{props.zoom}%</span>
        </div>
      )}
    </div>
  )
}

const ignoreScale = (): void => {}

/** A row's part in reordering the layers (#79). */
interface Reorder {
  /** a layer's id; undefined on A's row, which only takes drops */
  id?: string
  /** a layer, with another layer to move past */
  canMove: boolean
  dragging: boolean
  dropHere: boolean
  onStart(e: React.DragEvent): void
  onEnd(): void
  onOver(e: React.DragEvent): void
  onDrop(e: React.DragEvent): void
  onMove(dir: 1 | -1): void
}

/** One image's row: original | result, with badge, file name, placement and zoom. */
function FaceRow(props: {
  /** its letter badge: A, B, C, … (#74) */
  letter: string
  name: string
  grid: Grid
  preview: Uint8ClampedArray<ArrayBuffer>
  source: Uint8ClampedArray<ArrayBuffer>
  /** what the right half is: the reduction, or B as placed when merged */
  previewCaption: string
  outline: Uint8Array | null
  where: string
  /** the clicked image; the model view moves the selected one */
  selected: boolean
  onSelect(): void
  /** its settings are open in place of the model view */
  editing: boolean
  onEdit(): void
  /** where it sits on its face, when it is selected and can move */
  place: { p: Placement; url: string } | null
  /** on the right pane only, where images are placed (#65) */
  rulers: { W: number; H: number } | null
  /** moving it in the layer list (#79): the grip (layers only, with two or more), and dropping a row above it */
  layer?: Reorder
}) {
  const { layer } = props
  const [zoom, setZoom] = useState(100)
  // Not while the eyedropper is armed: it would sample a faded image.
  const focusColor = useApp((s) => (s.picking ? null : s.focusColor))
  const focusEdge = useApp((s) => s.focusEdge)
  const palette = useApp((s) => s.result?.palette)
  // The Result is drawn in the rows' own colors, so a cell names its row
  // exactly; an Original pixel (or B as placed) snaps within ΔE 1.
  const fromSource = (px: Uint8ClampedArray) => (cell: number) => pickOriginal(px, cell, (palette ?? []).map((p) => p.hex))
  const fromResult = (cell: number) => pickResult(props.preview, cell, palette ?? [])
  // A focused swatch fades every other color to 15%, so its pixels stand out.
  const pixels = useMemo(() => {
    if (!focusColor) return props.preview
    const out = new Uint8ClampedArray(props.preview)
    const { r, g, b } = focusColor
    // Background only: the same color inside the artwork stays, so it fades too.
    const edge = focusEdge ? edgeCells(props.preview, props.grid.width, focusColor, focusEdge) : null
    for (let i = 0; i < out.length; i += 4) {
      if (out[i] !== r || out[i + 1] !== g || out[i + 2] !== b || (edge && !edge[i / 4])) out[i + 3] = out[i + 3] * 0.15
    }
    return out
  }, [props.preview, props.grid.width, focusColor, focusEdge])

  return (
    <div
      style={{ flex: 1 }}
      role="option"
      tabIndex={0}
      aria-selected={props.selected}
      aria-label={`Image ${props.letter}, ${props.name}`}
      data-tour={props.letter === 'A' ? 'image-row' : undefined}
      data-layer={layer?.id}
      className={`sp-vp sp-vp--grid${layer?.dragging ? ' sp-vp--dragging' : ''}${layer?.dropHere ? ' sp-vp--drop' : ''}`}
      onClick={props.onSelect}
      onKeyDown={(e) => {
        if (e.key === 'Enter') props.onSelect()
        // Alt+Up / Alt+Down move a layer one step toward the front or the back (#79).
        if (layer?.canMove && e.altKey && (e.key === 'ArrowUp' || e.key === 'ArrowDown') && e.target === e.currentTarget) {
          e.preventDefault()
          layer.onMove(e.key === 'ArrowUp' ? 1 : -1)
        }
      }}
      onDragOver={layer?.onOver}
      onDrop={layer?.onDrop}
    >
      <div className="sp-vp-head">
        <span className="sp-row" style={{ minWidth: 0, flexWrap: 'nowrap' }}>
          {layer?.canMove && (
            <button
              type="button"
              className="sp-vp-grip"
              draggable
              aria-label={`Move image ${props.letter}: drag, or Alt+Up / Alt+Down on its row`}
              title="Drag to move this layer; Alt+Up / Alt+Down on the row move it a step"
              onClick={(e) => e.stopPropagation()}
              onDragStart={layer.onStart}
              onDragEnd={layer.onEnd}
            >
              <IconGrip />
            </button>
          )}
          <span className="sp-pill sp-vp-name" title={props.name}>
            <SideBadge letter={props.letter} /> {props.name}
          </span>
          <span className="sp-value">{props.where}</span>
        </span>
        <span className="sp-row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          <span data-tour="edit" style={{ display: 'inline-flex' }}>
            <Button
              title={props.editing ? 'Close its settings and show the model' : "Open this image's settings in place of the model view"}
              onClick={props.onEdit}
            >
              {props.editing ? 'Done' : 'Edit'}
            </Button>
          </span>
          <Button variant="ghost" icon={<IconFit />} ariaLabel="Fit to view" title="Fit to view" />
        </span>
      </div>
      <Pane label="Original" grid={props.grid} pixels={props.source} outline={props.outline} onScale={ignoreScale} pick={fromSource(props.source)} />
      <Pane label={props.previewCaption} grid={props.grid} pixels={pixels} outline={props.outline} zoom={zoom} onScale={setZoom} pick={props.previewCaption === 'Result' ? fromResult : fromSource(props.preview)} place={props.place} rulers={props.rulers} />
    </div>
  )
}

export function ImageViewport() {
  const result = useApp((s) => s.result)
  const images = useApp((s) => s.images)
  const settings = useApp((s) => s.settings)
  const importImage = useApp((s) => s.importImage)
  const full = images.a !== null && images.added.length >= MAX_ADDED
  const selectedSide = useApp((s) => s.selectedSide)
  const selectSide = useApp((s) => s.selectSide)
  const editing = useApp((s) => s.editing)
  const editImage = useApp((s) => s.editImage)
  const stopEditing = useApp((s) => s.stopEditing)
  const generate = useApp((s) => s.generate)
  const patchSettings = useApp((s) => s.patchSettings)
  const outputOpen = useApp((s) => s.outputOpen)
  const upToDate = useApp((s) => s.model !== null && !s.modelStale)
  // With the model already open, Generate is Render model: one button, not a
  // second one in the model column.
  const rerender = outputOpen && settings.mode === '3d'
  const toggleEdit = (key: string) => (editing === key ? stopEditing() : editImage(key))
  // The selected image moves on its Result pane (#59): the one place images
  // are placed; the model and SVG previews only show the result.
  const place = placementOf(selectedSide, result, settings, patchSettings)
  const showRulers = useApp((s) => s.rulers)
  const setRulers = useApp((s) => s.setRulers)
  const setGuides = useApp((s) => s.setGuides)
  const rulers = showRulers && result ? { W: result.bounds.x, H: result.bounds.y } : null
  const hasGuides = settings.guides.xs.length + settings.guides.ys.length > 0

  // Every added image is a layer with a row (#74), lettered B, C, … in layer
  // order; a detected reverse overrides its settings, so rows show what was applied.
  const layers = settings.added.flatMap((e) => {
    const slot = layerSlot(images, e.id)
    const placed = result?.view.layers[e.id]
    if (!slot || !placed) return []
    const info = result?.layers[e.id]
    // As placed with its own transparent colors cleared; the Original pane shows it as loaded.
    const keyed = result?.view.keyed[e.id] ?? placed
    return [{ e, slot, placed, keyed, letter: letterOfId(e.id), placement: info?.placement ?? e.placement, mirror: info?.mirror ?? e.mirror }]
  })
  const merged = layers.filter((l) => l.placement === 'merge')
  const moveLayer = useApp((s) => s.moveLayer)
  // A row drag (#79): the layer moving and the row it would land above.
  const [drag, setDrag] = useState<{ id: string; over: string | null } | null>(null)
  const order = settings.added.map((e) => e.id)
  const movable = layers.length >= 2
  const reorder = (key: string): Reorder => ({
    id: key === 'a' ? undefined : key,
    canMove: movable && key !== 'a',
    dragging: drag?.id === key,
    dropHere: !!drag && drag.over === key,
    onStart: (e) => {
      e.dataTransfer.setData('text/x-sc-layer', key)
      e.dataTransfer.effectAllowed = 'move'
      setDrag({ id: key, over: null })
    },
    onEnd: () => setDrag(null),
    onOver: (e) => {
      if (!drag) return
      const ok = dropIndex(order, drag.id, key) !== null
      if (ok) {
        e.preventDefault()
        e.dataTransfer.dropEffect = 'move'
      }
      const over = ok ? key : null
      if (drag.over !== over) setDrag({ ...drag, over })
    },
    onDrop: (e) => {
      if (!drag) return
      e.preventDefault()
      const to = dropIndex(order, drag.id, key)
      if (to !== null) moveLayer(drag.id, to)
      setDrag(null)
    },
    onMove: (dir) => {
      const to = order.indexOf(key) + dir
      if (to < 0 || to >= order.length) return
      moveLayer(key, to)
      // React moves the row's element, which drops its focus: give it back.
      requestAnimationFrame(() => document.querySelector<HTMLElement>(`[role="option"][data-layer="${key}"]`)?.focus())
    },
  })
  const show = (key: string) => editing === null || editing === key

  return (
    <section className="sp-col sp-col--preview">
      <header>
        <span className="sp-colhead">Image preview</span>
        <span className="sp-row" style={{ gap: 'var(--space-2)' }}>
          <span className="sp-value" style={{ color: 'var(--ink-muted)' }}>
            {result ? `${result.palette.length} colors` : ''}
          </span>
          {showRulers && hasGuides && (
            <Button variant="ghost" title="Remove every ruler guide" onClick={() => setGuides({ xs: [], ys: [] })}>
              Clear guides
            </Button>
          )}
          <label className="sp-row" style={{ gap: 'var(--space-2)', flexWrap: 'nowrap' }} title="mm rulers on the panes; drag from one to add a guide that placement snaps to">
            <input type="checkbox" checked={showRulers} onChange={(e) => setRulers(e.target.checked)} />
            <span className="sp-label">Rulers</span>
          </label>
          <span data-tour="add-image" style={{ display: 'inline-flex' }}>
          <Button
            variant="ghost"
            icon={<IconImport />}
            disabled={full}
            title={full ? `A project holds ${MAX_ADDED + 1} images. Remove one to add another.` : 'Add an image (PNG preferred)'}
            onClick={() => void importImage()}
          >
            Add image
          </Button>
          </span>
        </span>
      </header>

      <div className="sp-body" role="listbox" aria-label="Images; select one to move it on its Result pane">
        {!result ? (
          <div className="sp-vp sp-vp--checker" style={{ flex: 1 }}>
            <div className="sp-empty">
              <IconImage />
              <div>Add an image to begin.</div>
              <div className="sp-meta">Or drop a PNG, JPG or WebP anywhere.</div>
              <Button icon={<IconImport />} onClick={() => void importImage()}>
                Add image
              </Button>
            </div>
          </div>
        ) : (
          <>
            {/* The rows scroll once there are too many to show at a useful size (#74). */}
            <div className="sp-vp-rows">
            {/* Layers, front first (#79); A, the base, is always the last row. */}
            {/* A merged layer has no face of its own, so its row shows it as
                placed, before reduction; its colors are in A's row. */}
            {[...layers].reverse().map(
              (l) =>
                show(l.e.id) && (
                  <FaceRow
                    key={l.e.id}
                    letter={l.letter}
                    name={l.slot.name}
                    grid={result.view}
                    preview={l.placement === 'back' && result.view.b ? result.view.b : l.keyed}
                    source={l.placed}
                    previewCaption={l.placement === 'back' && result.view.b ? 'Result' : l.placement === 'none' ? 'Not placed' : 'As placed'}
                    outline={null}
                    selected={selectedSide === l.e.id}
                    onSelect={() => selectSide(l.e.id)}
                    editing={editing === l.e.id}
                    onEdit={() => toggleEdit(l.e.id)}
                    rulers={rulers}
                    layer={reorder(l.e.id)}
                    place={selectedSide === l.e.id && place ? { p: place, url: l.slot.url } : null}
                    where={
                      l.placement === 'none'
                        ? 'Preview only · Edit to place it'
                        : l.placement === 'back'
                          ? `Back face · mirror ${l.mirror}`
                          : 'Merged onto front · as placed'
                    }
                  />
                ),
            )}
            {show('a') && (
            <FaceRow
              letter="A"
              name={images.a?.name ?? ''}
              grid={result.view}
              preview={result.view.a}
              source={result.view.sourceA}
              previewCaption="Result"
              outline={result.view.outline}
              selected={selectedSide === 'a'}
              onSelect={() => selectSide('a')}
              editing={editing === 'a'}
              onEdit={() => toggleEdit('a')}
              rulers={rulers}
              layer={reorder('a')}
              place={selectedSide === 'a' && place && images.a ? { p: place, url: images.a.url } : null}
              where={
                merged.length === 1
                  ? `Front face · ${merged[0].letter} merged ${merged[0].e.mergeOpacity}%`
                  : merged.length > 1
                    ? `Front face · ${merged.map((l) => l.letter).join(', ')} merged`
                    : 'Front face'
              }
            />
            )}
            </div>
            {/* Edit mode: the edited image on top, its settings under it (#25). */}
            {editing && <ImageSettingsPanel side={editing} />}
            {/* Export bar: what to make (#9), and Generate, which opens column 4
                where the files are saved (#26). */}
            <div className="sp-row" style={{ justifyContent: 'flex-end', gap: 'var(--space-2)', flex: '0 0 auto' }}>
              <span data-tour="export" className="sp-row" style={{ gap: 'var(--space-2)', flexWrap: 'nowrap' }}>
              <SegmentedControl
                ariaLabel="Output"
                value={settings.mode}
                segments={[
                  { value: 'svg', label: 'SVG' },
                  { value: '3d', label: '3D model' },
                ]}
                onChange={(mode) => patchSettings({ mode })}
              />
              <Button
                variant="primary"
                icon={<IconLayers />}
                // Clickable while the image regenerates: it waits for that run's result (#119).
                disabled={rerender && upToDate}
                title={rerender && upToDate ? 'The model is up to date' : undefined}
                onClick={() => void generate()}
              >
                {rerender ? 'Render model' : settings.mode === 'svg' ? 'Generate SVG' : 'Generate 3D model'}
              </Button>
              </span>
            </div>
          </>
        )}
      </div>
    </section>
  )
}
