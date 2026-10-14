import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react'
import type { Grid } from '../core/compose'
import { IconFit, IconImage, IconImport, IconLayers } from './Icons'
import { Button, SegmentedControl, SideBadge } from './primitives'
import { useApp } from '../state/store'
import { ImageSettingsPanel } from './ImageSettingsPanel'

/** Column 3: one viewport per image, stacked as rows, each split into the
 *  placed original and the reduced-color result side by side. Edit on a row
 *  shows only that image, with its settings under it (#25); B moves on the
 *  model (column 4) or with the transform fields there. */

interface Box {
  left: number
  top: number
  width: number
  height: number
}

function FaceCanvas(props: {
  grid: Grid
  pixels: Uint8ClampedArray<ArrayBuffer>
  onScale(percent: number): void
  onBox(box: Box): void
}) {
  const ref = useRef<HTMLCanvasElement>(null)
  const { grid, pixels, onScale, onBox } = props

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

  return <canvas ref={ref} style={{ width: '100%', height: '100%', objectFit: 'contain' }} />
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
}) {
  const [box, setBox] = useState<Box | null>(null)
  return (
    <div className="sp-vp-pane sp-vp--checker">
      <span className="sp-colhead">{props.label}</span>
      <div className="sp-vp-stage sp-vp-stage--one">
        <div className="sp-vp-face">
          <FaceCanvas grid={props.grid} pixels={props.pixels} onScale={props.onScale} onBox={setBox} />
          {box && props.outline && (
            <div style={{ position: 'absolute', left: box.left, top: box.top, width: box.width, height: box.height }}>
              <ShapeEdge grid={props.grid} outline={props.outline} />
            </div>
          )}
        </div>
      </div>
      {props.zoom !== undefined && (
        <div className="sp-vp-foot">
          <span className="sp-pill">{props.zoom}%</span>
        </div>
      )}
    </div>
  )
}

const ignoreScale = (): void => {}

/** One image's row: original | result, with badge, file name, placement and zoom. */
function FaceRow(props: {
  side: 'a' | 'b'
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
}) {
  const [zoom, setZoom] = useState(100)
  const focusColor = useApp((s) => s.focusColor)
  // A focused swatch fades every other color to 15%, so its pixels stand out.
  const pixels = useMemo(() => {
    if (!focusColor) return props.preview
    const out = new Uint8ClampedArray(props.preview)
    const { r, g, b } = focusColor
    for (let i = 0; i < out.length; i += 4) {
      if (out[i] !== r || out[i + 1] !== g || out[i + 2] !== b) out[i + 3] = out[i + 3] * 0.15
    }
    return out
  }, [props.preview, focusColor])

  return (
    <div
      className="sp-vp sp-vp--grid"
      style={{ flex: 1 }}
      role="option"
      tabIndex={0}
      aria-selected={props.selected}
      aria-label={`Image ${props.side.toUpperCase()}, ${props.name}`}
      onClick={props.onSelect}
      onKeyDown={(e) => {
        if (e.key === 'Enter') props.onSelect()
      }}
    >
      <div className="sp-vp-head">
        <span className="sp-row" style={{ minWidth: 0, flexWrap: 'nowrap' }}>
          <span className="sp-pill sp-vp-name" title={props.name}>
            <SideBadge side={props.side} /> {props.name}
          </span>
          <span className="sp-value">{props.where}</span>
        </span>
        <span className="sp-row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          <Button
            title={props.editing ? 'Close its settings and show the model' : "Open this image's settings in place of the model view"}
            onClick={props.onEdit}
          >
            {props.editing ? 'Done' : 'Edit'}
          </Button>
          <Button variant="ghost" icon={<IconFit />} ariaLabel="Fit to view" title="Fit to view" />
        </span>
      </div>
      <Pane label="Original" grid={props.grid} pixels={props.source} outline={props.outline} onScale={ignoreScale} />
      <Pane label={props.previewCaption} grid={props.grid} pixels={pixels} outline={props.outline} zoom={zoom} onScale={setZoom} />
    </div>
  )
}

export function ImageViewport() {
  const result = useApp((s) => s.result)
  const images = useApp((s) => s.images)
  const settings = useApp((s) => s.settings)
  const importImage = useApp((s) => s.importImage)
  const full = images.a !== null && images.b !== null
  const selectedSide = useApp((s) => s.selectedSide)
  const selectSide = useApp((s) => s.selectSide)
  const editing = useApp((s) => s.editing)
  const editImage = useApp((s) => s.editImage)
  const stopEditing = useApp((s) => s.stopEditing)
  const generate = useApp((s) => s.generate)
  const patchSettings = useApp((s) => s.patchSettings)
  const running = useApp((s) => s.running)
  const toggleEdit = (side: 'a' | 'b') => (editing === side ? stopEditing() : editImage(side))

  // A detected reverse overrides the settings, so show what was applied.
  const placement = result?.placement ?? settings.secondary.placement
  const onBack = placement === 'back'
  const merged = placement === 'merge'
  const unplaced = placement === 'none'
  const mirror = result?.mirror ?? settings.secondary.mirror

  return (
    <section className="sp-col sp-col--preview">
      <header>
        <span className="sp-colhead">Image preview</span>
        <span className="sp-row" style={{ gap: 'var(--space-2)' }}>
          <span className="sp-value" style={{ color: 'var(--ink-muted)' }}>
            {result ? `${result.palette.length} colors` : ''}
          </span>
          <Button
            variant="ghost"
            icon={<IconImport />}
            disabled={full}
            title={full ? 'A project holds two images. Remove one to add another.' : 'Add an image (PNG preferred)'}
            onClick={() => void importImage()}
          >
            Add image
          </Button>
        </span>
      </header>

      <div className="sp-body" role="listbox" aria-label="Images; select one to move it in the model view">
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
            {editing !== 'b' && (
            <FaceRow
              side="a"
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
              where={images.b && merged ? `Front face · B merged ${settings.secondary.mergeOpacity}%` : 'Front face'}
            />
            )}
            {/* A merged B has no face of its own, so its row shows it as
                placed, before reduction; its colors are in A's row. */}
            {images.b && result.view.sourceB && editing !== 'a' && (
              <FaceRow
                side="b"
                name={images.b.name}
                grid={result.view}
                preview={result.view.b ?? result.view.sourceB}
                source={result.view.sourceB}
                previewCaption={result.view.b ? 'Result' : unplaced ? 'Not placed' : 'As placed'}
                outline={null}
                selected={selectedSide === 'b'}
                onSelect={() => selectSide('b')}
                editing={editing === 'b'}
                onEdit={() => toggleEdit('b')}
                where={unplaced ? 'Preview only · Edit to place it' : onBack ? `Back face · mirror ${mirror}` : 'Merged onto front · as placed'}
                />
            )}
            {/* Edit mode: the edited image on top, its settings under it (#25). */}
            {editing && <ImageSettingsPanel side={editing} />}
            {/* Export bar: what to make (#9), and Generate, which opens column 4
                where the files are saved (#26). */}
            <div className="sp-row" style={{ justifyContent: 'flex-end', gap: 'var(--space-2)', flex: '0 0 auto' }}>
              <SegmentedControl
                ariaLabel="Output"
                value={settings.mode}
                segments={[
                  { value: 'svg', label: 'SVG' },
                  { value: '3d', label: '3D model' },
                ]}
                onChange={(mode) => patchSettings({ mode })}
              />
              <Button variant="primary" icon={<IconLayers />} disabled={running} onClick={() => void generate()}>
                {settings.mode === 'svg' ? 'Generate SVG' : 'Generate 3D model'}
              </Button>
            </div>
          </>
        )}
      </div>
    </section>
  )
}
