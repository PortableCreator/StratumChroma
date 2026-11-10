import { useRef } from 'react'
import { Button, InlineNotice, NumberField, SegmentedControl, Select, Slider } from './primitives'
import { EyedropperButton, SwatchList } from './SwatchList'
import { DepthStack } from './DepthStack'
import { useApp, useDepthBlocked } from '../state/store'
import { IDENTITY_TRANSFORM, letterOfId, type Edge, type ShapeKind, type ShapeSettings } from '../core/types'
import { isIdentity } from '../core/pipeline'
import { IconLink } from './Icons'
import { shapeHeightMm } from '../core/shapes'

/**
 * Column 2, Model settings. The order is fixed by the design system and must
 * not change: Max colors, Merge similar and the palette (the filaments),
 * Depth, Shape, Size, Mesh grid, then Save project and Export pinned at the
 * bottom. Each image's own settings open in place of the model view
 * (ImageSettingsPanel, #25).
 */

const SHAPES: { value: ShapeKind; label: string }[] = [
  { value: 'image', label: "Image A's outline" },
  { value: 'rect', label: 'Rectangle' },
  { value: 'rounded-rect', label: 'Rounded rectangle' },
  { value: 'circle', label: 'Circle' },
  { value: 'hexagon', label: 'Hexagon' },
  { value: 'tag', label: 'Tag' },
]
const HAS_CORNER: ShapeKind[] = ['rounded-rect', 'tag']

const EDGES: { value: Edge; label: string }[] = [
  { value: 'left', label: 'Left edge' },
  { value: 'right', label: 'Right edge' },
  { value: 'top', label: 'Top edge' },
  { value: 'bottom', label: 'Bottom edge' },
]

export function ModelSettingsColumn() {
  const settings = useApp((s) => s.settings)
  const patchSettings = useApp((s) => s.patchSettings)
  const result = useApp((s) => s.result)
  const images = useApp((s) => s.images)
  const hasB = images.added.length > 0
  const hasA = images.a !== null
  const running = useApp((s) => s.running)
  const status = useApp((s) => s.status)
  const saveProject = useApp((s) => s.saveProject)
  const restoreColors = useApp((s) => s.restoreColors)
  const depthBlocked = useDepthBlocked()
  // The image on the back face (#74), by its letter.
  const backAt = settings.added.findIndex((e) => result?.layers[e.id]?.placement === 'back')
  const backLetter = backAt < 0 ? 'B' : letterOfId(settings.added[backAt].id)
  const svgMode = settings.mode === 'svg'

  const removedCount = settings.removedColors.length
  // Every image's transparent colors, once each.
  const clearKeys = [...new Set([...settings.transparent, ...settings.added.flatMap((e) => e.cleanup.transparent)])]
  const palette = result?.palette ?? []
  // Color pickers keep a fixed order: the palette itself is sorted by
  // coverage, and picking a fill changes coverage, which would move the chip
  // out from under the pointer.
  const chipOrder = [...palette].sort((x, y) => x.index - y.index)
  // From the settings, not the last result, so a field being typed in never
  // snaps back while a run is pending; only A's aspect comes from the result.
  const { size } = settings
  const heightMm =
    settings.shape.kind !== 'image'
      ? shapeHeightMm(settings.shape, size)
      : size.linked && result
        ? size.widthMm * result.aAspect
        : size.heightMm
  const setSize = useApp((s) => s.setSize)
  const depthActive = settings.depth.enabled && !depthBlocked
  const { shape } = settings
  const autoColors = useApp((s) => s.autoColors)
  const setShape = (patch: Partial<ShapeSettings>) => patchSettings({ shape: { ...shape, ...patch } })
  const baseInput = useRef<HTMLInputElement>(null)
  const setHole = (patch: Partial<ShapeSettings['hole']>) => setShape({ hole: { ...shape.hole, ...patch } })

  return (
    <section className="sp-col sp-col--settings">
      <header>
        <span className="sp-colhead">Model settings</span>
        {running && <span className="sp-spin" aria-label="Regenerating" />}
      </header>

      <div className="sp-body">
        {/* Max colors is the filament count, one T number per color. */}
        <div className="sp-group" data-tour="max-colors">
          <Slider
            label="Max colors"
            min={2}
            max={16}
            value={settings.maxColors}
            readout={`${settings.maxColors} colors`}
            ticks={[2, 4, 8, 12, 16]}
            help={`${autoColors !== null && settings.maxColors === autoColors ? `Set to ${autoColors} from the image. ` : ''}The most filament colors the image is reduced to; colors closer than Merge similar join, so it can use fewer.`}
            onChange={(v) => patchSettings({ maxColors: v })}
          />
          {/* Shared like Max colors: both images print from one palette. */}
          <Slider
            label="Merge similar"
            min={0}
            max={20}
            value={settings.mergeDE}
            readout={settings.mergeDE === 0 ? 'off' : `ΔE ${settings.mergeDE}`}
            ends={['Keep shades', 'Merge']}
            onChange={(v) => patchSettings({ mergeDE: v })}
          />
        </div>

        {/* The filaments: one swatch per color, its share and its T slot. */}
        <div className="sp-group" data-tour={palette.length > 0 ? 'palette' : undefined}>
          {/* A transparent color keeps its row, in place (#38). */}
          <SwatchList palette={palette} cleared={result?.cleared} />
          {removedCount + clearKeys.length > 0 && (
            <div className="sp-row" style={{ justifyContent: 'space-between' }}>
              <span className="sp-label">
                {removedCount + clearKeys.length} color{removedCount + clearKeys.length === 1 ? '' : 's'} removed
              </span>
              <Button variant="ghost" onClick={restoreColors}>
                Restore all
              </Button>
            </div>
          )}
        </div>

        {/* Depth: a 3D-model feature, hidden in SVG mode (#9) */}
        {!svgMode && (
        <div className="sp-group">
          {depthBlocked && (
            <InlineNotice kind="warning" lead="Depth unavailable.">
              Depth works on one face only, so no detail ends up floating. Switch image {backLetter} to
              Merge to use depth.
            </InlineNotice>
          )}
          <DepthStack plan={result?.plan ?? null} palette={palette} disabled={depthBlocked} />
        </div>
        )}

        {/* Shape: the model outline, so it sits with Size */}
        <div className="sp-group" data-tour="shape">
          <span className="sp-colhead">Shape</span>
          <Select
            full
            ariaLabel="Outline shape"
            value={shape.kind}
            options={SHAPES}
            onChange={(kind) => setShape({ kind })}
          />
          {shape.kind !== 'image' && (
            <>
              <div className="sp-row" style={{ justifyContent: 'space-between' }}>
                <span className="sp-label">Fit image A</span>
                <SegmentedControl
                  ariaLabel="How image A fits the shape"
                  value={isIdentity(shape.transform) ? shape.fit : 'custom'}
                  segments={[
                    { value: 'cover', label: 'Cover', title: 'Crop to fill the shape, centred' },
                    { value: 'contain', label: 'Contain', title: 'Fit inside, centred; the base shows round it' },
                    { value: 'custom', label: 'Custom', title: 'Moved, scaled or rotated by you: drag image A or use its placement fields' },
                  ]}
                  // Cover and Contain place A afresh; Custom is what a move or resize makes.
                  onChange={(fit) => fit !== 'custom' && setShape({ fit, transform: IDENTITY_TRANSFORM })}
                />
              </div>
              {/* The base's color (#52): an image color's chip, or any color. */}
              <span className="sp-label">Base color</span>
              <div className="sp-row" style={{ gap: 'var(--space-1)' }}>
                {chipOrder
                  .filter((p) => !p.base)
                  .map((p) => (
                    <button
                      key={p.index}
                      type="button"
                      className="sp-chip-pick"
                      aria-pressed={p.hex.toLowerCase() === shape.baseHex.toLowerCase()}
                      aria-label={`Base in ${p.hex}`}
                      title={p.hex}
                      style={{ background: p.hex }}
                      onClick={() => setShape({ baseHex: p.hex })}
                    />
                  ))}
                <EyedropperButton target={{ base: true }} hex={shape.baseHex} shown />
                <button
                  type="button"
                  className="sp-chip-btn"
                  style={{ position: 'relative' }}
                  aria-label={`Base in ${shape.baseHex}. Choose another color`}
                  title="Choose any color"
                  onClick={() => baseInput.current?.click()}
                >
                  <span className="sp-chip" style={{ background: shape.baseHex }} />
                  <input
                    ref={baseInput}
                    type="color"
                    value={shape.baseHex.toLowerCase()}
                    tabIndex={-1}
                    onChange={(e) => setShape({ baseHex: e.target.value })}
                  />
                </button>
                <span className="sp-hex">{shape.baseHex}</span>
              </div>
              <div className="sp-row" style={{ gap: 16 }}>
                {HAS_CORNER.includes(shape.kind) && (
                  <label className="sp-stack" style={{ gap: 8 }}>
                    <span className="sp-label">Corner</span>
                    <NumberField
                      value={shape.cornerMm}
                      unit="mm"
                      ariaLabel="Corner radius"
                      step={0.5}
                      min={0}
                      max={200}
                      decimals={1}
                      onCommit={(cornerMm) => setShape({ cornerMm })}
                    />
                  </label>
                )}
              </div>
              <label className="sp-row" style={{ gap: 'var(--space-2)' }}>
                <input
                  type="checkbox"
                  checked={shape.hole.enabled}
                  onChange={(e) => setHole({ enabled: e.target.checked })}
                />
                <span className="sp-label">Ring hole</span>
              </label>
              {shape.hole.enabled && (
                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 'var(--space-2)' }}>
                  <label className="sp-stack" style={{ gap: 4 }}>
                    <span className="sp-label">Diameter</span>
                    <NumberField
                      value={shape.hole.diameterMm}
                      unit="mm"
                      ariaLabel="Hole diameter"
                      step={0.5}
                      min={1}
                      max={100}
                      decimals={1}
                      onCommit={(diameterMm) => setHole({ diameterMm })}
                    />
                  </label>
                  <label className="sp-stack" style={{ gap: 4 }}>
                    <span className="sp-label">From edge</span>
                    <NumberField
                      value={shape.hole.insetMm}
                      unit="mm"
                      ariaLabel="Hole centre distance from its edge"
                      step={0.5}
                      min={0}
                      max={200}
                      decimals={1}
                      onCommit={(insetMm) => setHole({ insetMm })}
                    />
                  </label>
                  <Select
                    full
                    ariaLabel="Which edge the hole sits on"
                    value={shape.hole.edge}
                    options={EDGES}
                    onChange={(edge) => setHole({ edge })}
                  />
                </div>
              )}
              <div className="sp-meta" style={{ color: 'var(--ink-faint)' }}>
                The shape is a solid base in this color; images are painted on its front. A base
                color not in the images adds one filament.
              </div>
            </>
          )}
        </div>

        {/* Size */}
        <div className="sp-group">
          <span className="sp-colhead">Size</span>
          <div className="sp-row" style={{ gap: 16 }}>
            <label className="sp-stack" style={{ gap: 8 }}>
              <span className="sp-label">Width</span>
              <NumberField
                value={settings.size.widthMm}
                unit="mm"
                ariaLabel="Model width"
                step={1}
                min={5}
                max={400}
                decimals={1}
                onCommit={(widthMm) => setSize({ widthMm })}
              />
            </label>
            {/* Linked, Width and Height keep the face's aspect: image A's printed
                part, or the shape's (#72); unlinked, each is set alone. */}
            <button
              type="button"
              className="sp-btn sp-btn--ghost sp-btn--icon sp-size-link"
              aria-pressed={settings.size.linked}
              aria-label="Link width and height"
              title={settings.size.linked ? 'Linked: width and height keep their proportions. Click to set them separately' : 'Unlinked: width and height are set separately (image A is stretched to fit). Click to link them'}
              onClick={() => setSize({ linked: !settings.size.linked })}
            >
              <IconLink />
            </button>
            <label className="sp-stack" style={{ gap: 8 }}>
              <span className="sp-label">Height</span>
              <NumberField
                value={Math.round(heightMm * 100) / 100}
                unit="mm"
                ariaLabel="Model height"
                step={1}
                min={5}
                max={400}
                decimals={1}
                onCommit={(heightMm) => setSize({ heightMm })}
              />
            </label>
          </div>
          <div className="sp-row" style={{ gap: 16 }}>
            {!svgMode && (
            <label className="sp-stack" style={{ gap: 8 }}>
              <span className="sp-label">Thickness</span>
              <NumberField
                value={settings.size.slabMm}
                unit="mm"
                ariaLabel="Slab thickness"
                step={0.2}
                min={0.4}
                max={20}
                decimals={2}
                disabled={depthActive}
                onCommit={(v) => patchSettings({ size: { ...settings.size, slabMm: v } })}
              />
            </label>
            )}
          </div>
          {/* A single image would otherwise show mirrored on the reverse, so
              the back is laid down blank in one color. */}
          {!hasB && !depthActive && !svgMode && (
            <>
              <div className="sp-row" style={{ justifyContent: 'space-between' }}>
                <label className="sp-row" style={{ gap: 'var(--space-2)' }}>
                  <input
                    type="checkbox"
                    checked={settings.backing.enabled}
                    onChange={(e) =>
                      patchSettings({
                        backing: { ...settings.backing, enabled: e.target.checked },
                      })
                    }
                  />
                  <span className="sp-label">Blank back face</span>
                </label>
                <NumberField
                  value={settings.backing.thicknessMm}
                  unit="mm"
                  ariaLabel="Back face thickness"
                  step={0.1}
                  min={0.04}
                  max={settings.size.slabMm * 0.9}
                  decimals={2}
                  disabled={!settings.backing.enabled}
                  onCommit={(v) =>
                    patchSettings({ backing: { ...settings.backing, thicknessMm: v } })
                  }
                />
              </div>
              {settings.backing.enabled && palette.length > 0 && (
                <div className="sp-row" style={{ gap: 'var(--space-1)' }}>
                  <span className="sp-label" style={{ marginRight: 'var(--space-1)' }}>
                    Color
                  </span>
                  {chipOrder.map((p) => (
                    <button
                      key={p.index}
                      type="button"
                      className="sp-chip-pick"
                      aria-pressed={(result?.backing?.colorIndex ?? -1) === p.index}
                      aria-label={`Back face in ${p.hex}`}
                      title={p.hex}
                      style={{ background: p.hex }}
                      onClick={() =>
                        patchSettings({
                          backing: { ...settings.backing, colorIndex: p.index },
                        })
                      }
                    />
                  ))}
                </div>
              )}
            </>
          )}

          {/* The grid only shapes the mesh; the image view keeps the
              artwork's own resolution. The cell size is what a printer sees. */}
          <Slider
            label="Mesh grid"
            min={128}
            max={2048}
            step={128}
            value={settings.resolution}
            readout={`${settings.resolution} px · ${(
              Math.max(settings.size.widthMm, heightMm) / settings.resolution
            ).toFixed(2)} mm`}
            ends={['Coarse', 'Fine']}
            onChange={(v) => patchSettings({ resolution: v })}
          />
        </div>

        {/* Status and Save project; the file exports sit in the model column (#26) */}
        <div className="sp-pin-bottom sp-stack" style={{ gap: 8 }}>
          {status && (
            <InlineNotice
              kind={status.kind}
              lead={status.kind === 'success' ? 'Done.' : status.kind === 'warning' ? 'Heads up.' : 'Failed.'}
            >
              {status.text}
              {status.path && (
                <>
                  {' '}
                  <a
                    href="#"
                    style={{ color: 'var(--ink-muted)' }}
                    onClick={(e) => {
                      e.preventDefault()
                      void window.stratumchroma.showItemInFolder(status.path!)
                    }}
                  >
                    Show in folder
                  </a>
                </>
              )}
            </InlineNotice>
          )}
          <Button full disabled={!hasA} title="Save project (Ctrl+S)" onClick={() => void saveProject()}>
            Save project
          </Button>
        </div>
      </div>
    </section>
  )
}
