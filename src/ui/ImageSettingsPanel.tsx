import { useEffect } from 'react'
import { IconSwap, IconTrash } from './Icons'
import { Button, InlineNotice, NumberField, SegmentedControl, Select, Slider } from './primitives'
import { letterOf, slotOf, useApp } from '../state/store'
import { isIdentity } from '../core/pipeline'
import { toHex } from '../core/color'
import {
  IDENTITY_TRANSFORM,
  DEFAULT_ADDED,
  cleanupOf,
  layerOf,
  withAdded,
  type AddedImage,
  type ImageKey,
  type Mirror,
  type NoiseMethod,
  type PaletteEntry,
  type Placement,
  type Transform,
} from '../core/types'

/**
 * Image settings: one image's own settings, opened with Edit on its row in
 * the image preview. While open the image preview shows only that image, with
 * this editor under it (#25). Order fixed by the design system: the clean-up
 * sliders, then (side B) where it goes and how it is placed, or (side A on a
 * Shape, #52) how it is placed, then Make primary and Remove.
 */

/** `k` converts stored -> shown, e.g. scale 1 is shown as 100%. */
const TRANSFORM_FIELDS: {
  key: keyof Transform
  label: string
  unit: string
  k: number
  step: number
  min: number
  max: number
}[] = [
  { key: 'xMm', label: 'X', unit: 'mm', k: 1, step: 0.5, min: -400, max: 400 },
  { key: 'yMm', label: 'Y', unit: 'mm', k: 1, step: 0.5, min: -400, max: 400 },
  { key: 'scale', label: 'Scale', unit: '%', k: 100, step: 5, min: 5, max: 2000 },
  { key: 'rotationDeg', label: 'Rotation', unit: '°', k: 1, step: 5, min: -360, max: 360 },
]

const PLACEMENTS: { value: Placement; label: string }[] = [
  { value: 'none', label: 'Not placed (preview only)' },
  { value: 'merge', label: 'Merge onto front' },
  { value: 'back', label: 'Back face' },
]

const MIRRORS: { value: Mirror; label: string }[] = [
  { value: 'none', label: 'None' },
  { value: 'horizontal', label: 'Horizontal' },
  { value: 'vertical', label: 'Vertical' },
]

const NOISE_METHODS: { value: NoiseMethod; label: string }[] = [
  { value: 'bilateral', label: 'Bilateral' },
  { value: 'guided', label: 'Guided' },
  { value: 'median', label: 'Median' },
]

export function ImageSettingsPanel(props: { side: ImageKey }) {
  const { side } = props
  const settings = useApp((s) => s.settings)
  const patchSettings = useApp((s) => s.patchSettings)
  const patchCleanup = useApp((s) => s.patchCleanup)
  const toggleTransparent = useApp((s) => s.toggleTransparent)
  const setFocusColor = useApp((s) => s.setFocusColor)
  // A chip gone under the pointer (cleared, or the panel closed) must not leave the image faded (#63).
  useEffect(() => () => setFocusColor(null), [setFocusColor])
  const setPlacement = useApp((s) => s.setPlacement)
  const setMirror = useApp((s) => s.setMirror)
  const result = useApp((s) => s.result)
  const images = useApp((s) => s.images)
  const removeImage = useApp((s) => s.removeImage)
  const makePrimary = useApp((s) => s.makePrimary)
  const moveLayer = useApp((s) => s.moveLayer)

  const palette = result?.palette ?? []
  // Color pickers keep a fixed order: the palette itself is sorted by
  // coverage, and picking a fill changes coverage, which would move the chip
  // out from under the pointer.
  const chipOrder = [...palette].sort((x, y) => x.index - y.index)
  // This image's own colors (#74): the palette is the whole model's, shared by every image.
  const own = new Set((side === 'a' ? result?.aColors : result?.layers[layerOf(settings, side)?.id ?? '']?.colors) ?? [])
  // An added image (#74): its entry, its letter and what the run applied to it.
  const layer = side === 'a' ? undefined : layerOf(settings, side)
  const b = layer ?? DEFAULT_ADDED
  const at = layer ? settings.added.indexOf(layer) : -1
  const letter = letterOf(settings, side)
  const info = layer ? result?.layers[layer.id] : undefined
  const { transform } = b
  // On a Shape's base, A is a facepaint too and can be moved like B (#52).
  const shaped = settings.shape.kind !== 'image'
  const setShapeTransform = (t: Transform) => patchSettings({ shape: { ...settings.shape, transform: t } })
  const bLocked = info?.reverse === true
  // A detected reverse overrides the settings, so show what was applied.
  const placement = info?.placement ?? b.placement
  const mirror = info?.mirror ?? b.mirror
  const setSecondary = (patch: Partial<AddedImage>) => patchSettings({ added: withAdded(settings, at, patch) })

  const image = slotOf(images, settings, side)
  if (!image) return null
  // This image's own sliders (#36).
  const c = cleanupOf(settings, side)
  // A merged row (#56) is one chip for all its clusters' hexes.
  const hexesOf = (p: PaletteEntry) => (p.members && result ? p.members.map((m) => toHex(result.printed[m].r, result.printed[m].g, result.printed[m].b)) : [p.center])
  // Background only (#63): a chip's highlight is what it would clear, reaching the edge through the
  // colors already clear here (still in the palette, as the artwork keeps them).
  const edgeOnly = c.backgroundOnly ? chipOrder.filter((p) => !p.base && hexesOf(p).some((x) => c.transparent.includes(x))).map((p) => p.rgb) : null

  return (
    <div className="sp-editor" aria-label={`Settings for image ${side.toUpperCase()}, ${image.name}`}>
      <div className="sp-editor-body">
        {/* How the reduction is cleaned up */}
        <div className="sp-group">
          <Slider
            label="Local contrast"
            min={0}
            max={100}
            value={c.contrast}
            readout={c.contrast === 0 ? 'off' : `${c.contrast}%`}
            ends={['Off', 'Strong']}
            onChange={(v) => patchCleanup(side, { contrast: v })}
          />
          <Slider
            label="Noise reduction"
            min={0}
            max={100}
            value={c.noise}
            readout={c.noise === 0 ? 'off' : `${c.noise}%`}
            ends={['Off', 'Smooth']}
            help="Smooths JPG noise and grain before the colors are chosen; edges stay. Bilateral evens out soft noise and grain; Guided does the same with no halo along edges; Median removes specks and dust and keeps edges straight. With Flatten shading on, it mainly affects edges, since Flatten already evens out each area."
            lead={<Select ariaLabel="Noise reduction method" value={c.noiseMethod} options={NOISE_METHODS} onChange={(v) => patchCleanup(side, { noiseMethod: v })} />}
            onChange={(v) => patchCleanup(side, { noise: v })}
          />
          <Slider
            label="Sharpen"
            min={0}
            max={100}
            value={c.sharpen}
            readout={c.sharpen === 0 ? 'off' : `${c.sharpen}%`}
            ends={['Off', 'Crisp']}
            onChange={(v) => patchCleanup(side, { sharpen: v })}
          />
          <Slider
            label="Flatten shading"
            min={0}
            max={20}
            value={c.regions}
            readout={c.regions === 0 ? 'off' : `ΔE ${c.regions}`}
            ends={['Off', 'Flat']}
            onChange={(v) => patchCleanup(side, { regions: v })}
          />
          <Slider
            label="Edge smoothing"
            min={0}
            max={100}
            value={c.smoothing}
            readout={c.smoothing === 0 ? 'off' : `${c.smoothing}%`}
            ends={['Raw', 'Straight']}
            onChange={(v) => patchCleanup(side, { smoothing: v })}
          />
          <Slider
            label="Straighten outlines"
            min={0}
            max={100}
            value={c.straighten}
            readout={c.straighten === 0 ? 'off' : `${c.straighten}%`}
            ends={['Off', 'Vector']}
            onChange={(v) => patchCleanup(side, { straighten: v })}
          />
          <Slider
            label="Detail"
            min={0}
            max={100}
            value={c.detail}
            readout={`${c.detail}%`}
            ends={['Smooth', 'Fine']}
            onChange={(v) => patchCleanup(side, { detail: v })}
          />
          <Slider
            label="Minimum line width"
            min={0}
            max={1.2}
            step={0.05}
            value={c.lineWidth}
            readout={c.lineWidth === 0 ? 'off' : `${c.lineWidth.toFixed(2)} mm`}
            ends={['Off', '1.2 mm']}
            onChange={(v) => patchCleanup(side, { lineWidth: v })}
          />
        </div>

        {/* Colors made clear in this image only (#38). */}
        <div className="sp-group">
          <span className="sp-colhead">Transparent colors</span>
          <div className="sp-row" style={{ gap: 'var(--space-1)' }}>
            {[
              ...chipOrder
                .filter((p) => !p.base && (p.members ?? [p.index]).some((m) => own.has(m)))
                .map((p) => ({ hex: p.center, rgb: p.rgb, hexes: hexesOf(p) }))
                .filter(({ hexes }) => !hexes.every((h) => c.transparent.includes(h))),
              ...c.transparent.map((hex) => ({ hex, rgb: null, hexes: [hex] })),
            ].map(({ hex, rgb, hexes }) => {
              const clear = hexes.every((h) => c.transparent.includes(h))
              return (
                <button
                  key={(clear ? 'x' : '') + hexes.join()}
                  type="button"
                  className={`sp-chip-pick${clear ? ' sp-chip--clear' : ''}`}
                  aria-pressed={clear}
                  aria-label={clear ? `Bring back ${hex}` : `Make ${hex} transparent in this image`}
                  title={clear ? `${hex}: transparent. Click to bring it back.` : `Make ${hex} transparent in this image`}
                  style={{ background: hex }}
                  onClick={() => {
                    setFocusColor(null)
                    toggleTransparent(side, hexes)
                  }}
                  // Like a palette row (#42): its color stands out in the image (with Background only, just what
                  // would clear); a cleared one has none left.
                  onMouseEnter={() => setFocusColor(clear ? null : rgb, edgeOnly)}
                  onMouseLeave={() => setFocusColor(null)}
                  onFocus={() => setFocusColor(clear ? null : rgb, edgeOnly)}
                  onBlur={() => setFocusColor(null)}
                />
              )
            })}
          </div>
          {own.size === 0 && (
            <div className="sp-meta">
              {side !== 'a' && (result?.layers[layerOf(settings, side)?.id ?? '']?.placement ?? 'none') === 'none'
                ? `Image ${letterOf(settings, side)} is not placed, so its colors are not in the palette yet. Place it to make one transparent.`
                : 'None of its colors show on the model.'}
            </div>
          )}
          <div className="sp-meta" style={{ color: 'var(--ink-faint)' }}>
            {side === 'a'
              ? shaped
                ? 'Where A is clear, the base shows.'
                : 'A clear color is a hole, like PNG transparency.'
              : `Where ${letter} is clear, what is under it shows through (or the back fill, on the back face).`}
          </div>
          {/* #55: a checker baked into a JPG shares its colors with the artwork. */}
          <label className="sp-row" style={{ gap: 'var(--space-2)' }}>
            <input type="checkbox" checked={c.backgroundOnly} onChange={(e) => patchCleanup(side, { backgroundOnly: e.target.checked })} />
            <span className="sp-label">Background only</span>
          </label>
          <div className="sp-meta" style={{ color: 'var(--ink-faint)' }}>
            Clear only where the color reaches the image's edge, so the same color inside the artwork stays. Changing it clears this image's transparent colors, to pick again.
          </div>
        </div>

        {layer && (
          <div className="sp-group">
            <span className="sp-colhead">Placement</span>
            <Select
              full
              ariaLabel={`Where image ${letter} goes`}
              value={placement}
              options={settings.mode === 'svg' ? PLACEMENTS.filter((p) => p.value !== 'back') : PLACEMENTS}
              disabled={bLocked}
              onChange={(v) => setPlacement(v, layer.id)}
            />
          {placement === 'none' ? (
            <div className="sp-meta">In the image preview only: it is not on the model and spends no color. Choose where it goes to place it.</div>
          ) : placement === 'back' ? (
              <>
                <span className="sp-label">Mirror</span>
                <SegmentedControl
                  tone="b"
                  ariaLabel="Mirror for the back face"
                  value={mirror}
                  segments={MIRRORS}
                  disabled={bLocked}
                  onChange={(v) => setMirror(v, layer.id)}
                />
                {/* The outline comes from A, so B's clear areas inside it are
                    filled rather than cut away. */}
                {palette.length > 0 && (
                  <>
                    <div className="sp-row" style={{ justifyContent: 'space-between' }}>
                      <span className="sp-label">Fill where {letter} is clear</span>
                      <span className="sp-value" style={{ color: 'var(--ink-muted)' }}>
                        {Math.round((result?.backFillShare ?? 0) * 100)}%
                      </span>
                    </div>
                    {/* Unticked: automatic, B's own base color. Ticked: the
                        picked color fills every part of the back B leaves
                        clear, all of it for a logo on transparency. */}
                    <label className="sp-row" style={{ gap: 'var(--space-2)' }}>
                      <input
                        type="checkbox"
                        checked={settings.backing.colorIndex !== null}
                        onChange={(e) =>
                          patchSettings({
                            backing: {
                              ...settings.backing,
                              // Start from the color in use, so ticking changes nothing yet.
                              colorIndex: e.target.checked ? (result?.backFill ?? palette[0].index) : null,
                            },
                          })
                        }
                      />
                      <span className="sp-label">Choose the back color</span>
                    </label>
                    {settings.backing.colorIndex !== null ? (
                      <div className="sp-row" style={{ gap: 'var(--space-1)' }}>
                        {chipOrder.map((p) => (
                          <button
                            key={p.index}
                            type="button"
                            className="sp-chip-pick"
                            aria-pressed={(result?.backFill ?? -1) === p.index}
                            aria-label={`Fill ${letter}'s clear areas with ${p.hex}`}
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
                    ) : (
                      result?.backFill != null && (
                        <div className="sp-row" style={{ gap: 'var(--space-2)' }}>
                          <span
                            className="sp-chip"
                            style={{ background: palette.find((p) => p.index === result.backFill)?.hex }}
                          />
                          <span className="sp-meta">
                            {result.backFillFrom === 'b-base'
                              ? `Auto: image ${letter}'s base color`
                              : shaped
                                ? 'Auto: the base color'
                                : 'Auto: the most used color'}
                          </span>
                        </div>
                      )
                    )}
                    <div className="sp-meta" style={{ color: 'var(--ink-faint)' }}>
                      {shaped
                        ? 'The Shape is the outline for both faces.'
                        : "Side A's transparency cuts the outline for both faces, so a flip design shares one silhouette."}
                    </div>
                  </>
                )}
              </>
            ) : (
              <Slider
                label="Merge strength"
                min={0}
                max={100}
                value={b.mergeOpacity}
                readout={`${b.mergeOpacity}%`}
                onChange={(v) => setSecondary({ mergeOpacity: v })}
              />
            )}

          {placement !== 'none' && (
            <>
              {/* Derived every run: a B shaped like the base's mirror is its
                  other side, so it goes on the back and cannot be moved. */}
              {bLocked && (
                <InlineNotice kind="warning" lead="Locked to Auto.">
                  Image {letter}'s outline mirrors A's, so it is the reverse side of the same object.
                  It goes on the back face, mirrored to line up, and cannot be moved.
                </InlineNotice>
              )}
              <TransformFields
                letter={letter}
                transform={transform}
                disabled={bLocked}
                onChange={(t) => setSecondary({ transform: t })}
              />
            </>
          )}
          </div>
        )}

        {side === 'a' && shaped && (
          <div className="sp-group">
            <span className="sp-colhead">Placement</span>
            <TransformFields
              letter="A"
              transform={settings.shape.transform}
              disabled={false}
              onChange={setShapeTransform}
            />
          </div>
        )}

        <div className="sp-group">
          {/* The layer order (#79): front is the end of the list, and A always stays the base. */}
          {layer && settings.added.length > 1 && (
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 'var(--space-2)' }}>
              <Button full disabled={at === settings.added.length - 1} title={`Paint image ${letter} over every other layer`} onClick={() => moveLayer(layer.id, settings.added.length - 1)}>
                Bring to front
              </Button>
              <Button full disabled={at === 0} title={`Put image ${letter} just above A, under the other layers`} onClick={() => moveLayer(layer.id, 0)}>
                Send to back
              </Button>
            </div>
          )}
          {images.a && images.added.length > 0 && (
            <Button
              icon={<IconSwap />}
              full
              title={layer ? `Make primary (swap A and ${letter})` : 'Make primary (swap A and B)'}
              onClick={() => makePrimary(layer?.id ?? settings.added[0].id)}
            >
              Make primary
            </Button>
          )}
          <Button icon={<IconTrash />} full onClick={() => removeImage(side)}>
            Remove image
          </Button>
        </div>
      </div>
    </div>
  )
}

/** X, Y, scale and rotation over the base, and Reset placement: B's, or A's on a Shape (#52). */
function TransformFields(props: { letter: string; transform: Transform; disabled: boolean; onChange(t: Transform): void }) {
  const { transform, disabled } = props
  return (
    <>
      <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: 'var(--space-2)' }}>
        {TRANSFORM_FIELDS.map((f) => (
          <label key={f.key} className="sp-stack" style={{ gap: 4 }}>
            <span className="sp-label">{f.label}</span>
            <NumberField
              value={transform[f.key] * f.k}
              unit={f.unit}
              ariaLabel={`Image ${props.letter} ${f.label.toLowerCase()}`}
              step={f.step}
              min={f.min}
              max={f.max}
              decimals={1}
              disabled={disabled}
              onCommit={(v) => props.onChange({ ...transform, [f.key]: v / f.k })}
            />
          </label>
        ))}
      </div>
      <Button variant="ghost" disabled={disabled || isIdentity(transform)} onClick={() => props.onChange(IDENTITY_TRANSFORM)}>
        Reset placement
      </Button>
    </>
  )
}
