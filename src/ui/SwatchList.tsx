import { useRef } from 'react'
import type { PaletteEntry } from '../core/types'
import { useApp } from '../state/store'
import { IconClear } from './Icons'

/**
 * One row per color body in the 3MF, sorted by coverage.
 *
 * The chip opens a picker so a color can be matched to a real filament. The
 * trailing buttons drop the color: made transparent (it leaves the SVG and the
 * model, #38), or removed (its pixels are repainted with the nearest color
 * still in the palette, which is how the palette gets down to the printer's
 * slot count).
 */

function Swatch(props: { entry: PaletteEntry; canRemove: boolean }) {
  const overrideColor = useApp((s) => s.overrideColor)
  const removeColor = useApp((s) => s.removeColor)
  const setFocusColor = useApp((s) => s.setFocusColor)
  const makeTransparent = useApp((s) => s.makeTransparent)
  const input = useRef<HTMLInputElement>(null)
  const { entry } = props

  return (
    // Hover or focus finds this color in the image view.
    <div
      className="sp-swatch"
      onMouseEnter={() => setFocusColor(entry.rgb)}
      onMouseLeave={() => setFocusColor(null)}
      onFocus={() => setFocusColor(entry.rgb)}
      onBlur={() => setFocusColor(null)}
    >
      <button
        type="button"
        className="sp-chip-btn"
        style={{ position: 'relative' }}
        aria-label={`Change ${entry.hex}`}
        title={entry.overridden ? 'Overridden colour' : 'Match a filament colour'}
        onClick={() => input.current?.click()}
      >
        <span className="sp-chip" style={{ background: entry.hex }} />
        <input
          ref={input}
          type="color"
          value={entry.hex}
          tabIndex={-1}
          onChange={(e) => overrideColor(entry.index, e.target.value)}
        />
      </button>
      <span className="sp-hex">{entry.hex}</span>
      <span className="sp-bar">
        <i style={{ width: `${Math.max(2, Math.round(entry.coverage * 100))}%` }} />
      </span>
      <span className="sp-pct">{Math.round(entry.coverage * 100)}%</span>
      <span className="sp-slot" title="Filament slot">
        T{entry.slot}
      </span>
      <button
        type="button"
        className="sp-swatch-drop"
        aria-label={`Make ${entry.hex} transparent`}
        title="Make this colour transparent: it leaves the SVG and the model"
        disabled={!props.canRemove}
        onClick={() => makeTransparent(entry.index)}
      >
        <IconClear />
      </button>
      <button
        type="button"
        className="sp-swatch-drop"
        aria-label={`Remove ${entry.hex}`}
        title="Remove this colour, folding it into the nearest one"
        disabled={!props.canRemove}
        onClick={() => removeColor(entry.index)}
      >
        ×
      </button>
    </div>
  )
}

/** A color made transparent (#38): its row stays where it was, as transparent. */
function ClearSwatch(props: { center: string; coverage: number }) {
  const restoreTransparent = useApp((s) => s.restoreTransparent)
  return (
    <div className="sp-swatch sp-swatch--clear">
      <span className="sp-chip" title="Transparent" />
      <span className="sp-hex">{props.center}</span>
      <span className="sp-label" style={{ color: 'var(--ink-faint)' }}>Transparent</span>
      <span className="sp-pct">{Math.round(props.coverage * 100)}%</span>
      <span className="sp-slot" title="Prints nothing" />
      <span />
      <button
        type="button"
        className="sp-swatch-drop"
        style={{ visibility: 'visible' }}
        aria-label={`Bring back ${props.center}`}
        title="Bring this colour back"
        onClick={() => restoreTransparent(props.center)}
      >
        ↺
      </button>
    </div>
  )
}

export function SwatchList(props: { palette: PaletteEntry[]; cleared?: { center: string; coverage: number; rank: number }[] }) {
  if (props.palette.length === 0 && !props.cleared?.length) return null
  // A cleared color goes back to the row it had before it was cleared.
  const rows: { entry: PaletteEntry | null; clear: { center: string; coverage: number } | null }[] = props.palette.map((entry) => ({ entry, clear: null }))
  for (const clear of [...(props.cleared ?? [])].sort((x, y) => x.rank - y.rank)) rows.splice(clear.rank, 0, { entry: null, clear })
  return (
    <div className="sp-swatches">
      {rows.map((row) =>
        row.entry ? (
          <Swatch key={row.entry.index} entry={row.entry} canRemove={props.palette.length > 1} />
        ) : (
          <ClearSwatch key={`clear-${row.clear!.center}`} center={row.clear!.center} coverage={row.clear!.coverage} />
        ),
      )}
    </div>
  )
}
