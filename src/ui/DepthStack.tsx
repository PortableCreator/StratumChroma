import { useState } from 'react'
import type { LayerPlan, PaletteEntry } from '../core/types'
import { NumberField } from './primitives'
import { useApp } from '../state/store'

/**
 * Layered relief for single-color printers: each color becomes a height
 * band, and the export carries the filament swap list.
 *
 * Front face only. When side B is on the back face the whole group is
 * disabled rather than hidden, with the reason shown above it. Unchecked,
 * only the heading and checkbox show.
 */

export function DepthStack(props: {
  plan: LayerPlan | null
  palette: PaletteEntry[]
  disabled: boolean
}) {
  const settings = useApp((s) => s.settings)
  const patchSettings = useApp((s) => s.patchSettings)
  const setBandLayers = useApp((s) => s.setBandLayers)
  const reorderBand = useApp((s) => s.reorderBand)

  const [dragFrom, setDragFrom] = useState<number | null>(null)
  const [dragOver, setDragOver] = useState<number | null>(null)

  const byIndex = new Map(props.palette.map((p) => [p.index, p]))
  const depth = settings.depth

  const setDepth = (patch: Partial<typeof depth>) =>
    patchSettings({ depth: { ...depth, ...patch } })

  return (
    <div className="sp-stack" style={{ gap: 12 }}>
      <div className="sp-label" style={{ display: 'flex', justifyContent: 'space-between' }}>
        <span>Depth · single-color printer</span>
        <span className="sp-value">{props.plan ? `${props.plan.totalLayers} layers` : '—'}</span>
      </div>

      <label className="sp-row" style={{ gap: 'var(--space-2)' }}>
        <input
          type="checkbox"
          checked={depth.enabled}
          disabled={props.disabled}
          onChange={(e) => setDepth({ enabled: e.target.checked })}
        />
        <span className="sp-label" style={{ color: props.disabled ? 'var(--ink-faint)' : undefined }}>
          Build a height band per color
        </span>
      </label>

      {/* Unchecked, the group is only its heading and checkbox. */}
      {depth.enabled && (
        <>
        <div className="sp-depth" aria-disabled={props.disabled || !props.plan ? 'true' : undefined}>
          <div className="sp-layers" aria-label="Layer stack, bottom to top">
            {props.plan?.bands.map((band) => (
              <div
                key={band.colorIndex}
                style={
                  {
                    '--h': band.layers,
                    background: byIndex.get(band.colorIndex)?.hex ?? '#808080',
                  } as React.CSSProperties
                }
              />
            ))}
          </div>

          <div className="sp-depthrows">
            {props.plan?.bands.map((band, i) => {
              const entry = byIndex.get(band.colorIndex)
              return (
                <div
                  key={band.colorIndex}
                  className={`sp-depthrow${dragOver === i ? ' is-dragover' : ''}`}
                  draggable={!props.disabled}
                  onDragStart={() => setDragFrom(i)}
                  onDragOver={(e) => {
                    e.preventDefault()
                    setDragOver(i)
                  }}
                  onDragLeave={() => setDragOver((v) => (v === i ? null : v))}
                  onDrop={(e) => {
                    e.preventDefault()
                    if (dragFrom !== null) reorderBand(dragFrom, i)
                    setDragFrom(null)
                    setDragOver(null)
                  }}
                  onDragEnd={() => {
                    setDragFrom(null)
                    setDragOver(null)
                  }}
                >
                  <span className="sp-chip" style={{ background: entry?.hex ?? '#808080' }} />
                  <span className="sp-hex">{entry?.hex ?? '—'}</span>
                  <span className="sp-value" style={{ color: 'var(--ink-muted)' }}>
                    {i === 0 ? 'Base' : `L${band.startLayer}`}
                  </span>
                  <span className="sp-value">{band.startMm.toFixed(2)} mm</span>
                  <span className="sp-step">
                    <button
                      type="button"
                      aria-label={`Fewer layers for ${entry?.hex ?? 'band'}`}
                      disabled={props.disabled || i === 0 || band.layers <= 1}
                      onClick={() => setBandLayers(i, band.layers - 1)}
                    >
                      −
                    </button>
                    <button
                      type="button"
                      aria-label={`More layers for ${entry?.hex ?? 'band'}`}
                      disabled={props.disabled || i === 0}
                      onClick={() => setBandLayers(i, band.layers + 1)}
                    >
                      +
                    </button>
                  </span>
                </div>
              )
            })}
          </div>
        </div>

        <div className="sp-row" style={{ gap: 16 }}>
          <label className="sp-stack" style={{ gap: 8 }}>
            <span className="sp-label">Base</span>
            <NumberField
              value={depth.baseThickness}
              unit="mm"
              ariaLabel="Base thickness"
              step={depth.layerHeight}
              min={depth.layerHeight}
              disabled={props.disabled}
              onCommit={(v) => setDepth({ baseThickness: v })}
            />
          </label>
          <label className="sp-stack" style={{ gap: 8 }}>
            <span className="sp-label">Layer height</span>
            <NumberField
              value={depth.layerHeight}
              unit="mm"
              ariaLabel="Layer height"
              step={0.02}
              min={0.04}
              max={0.4}
              disabled={props.disabled}
              onCommit={(v) => setDepth({ layerHeight: v })}
            />
          </label>
        </div>

        {props.plan && props.plan.swaps.length > 0 && (
          <>
            <span className="sp-label">Filament swaps</span>
            <div className="sp-swaps">
              {props.plan.swaps.map((s) => (
                <code key={s}>{s}</code>
              ))}
            </div>
          </>
        )}
        </>
      )}
    </div>
  )
}
