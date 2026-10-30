import { useEffect, useRef } from 'react'
import type { PaletteEntry } from '../core/types'
import { useApp } from '../state/store'
import { IconClear, IconEyedropper } from './Icons'

/**
 * One row per color body in the 3MF, sorted by coverage.
 *
 * The chip opens a picker so a color can be matched to a real filament. The
 * trailing buttons drop the color: made transparent (it leaves the SVG and the
 * model, #38), or removed (its pixels are repainted with the nearest color
 * still in the palette, which is how the palette gets down to the printer's
 * slot count). A Shape's base color (#52) is its own row: its chip edits the
 * base color, and it cannot be dropped, since it is not in the image.
 * Each row's eyedropper (#56) arms a pick from the image or the palette
 * (`EyedropperButton`, the store's `picking`); colors with one hex merge.
 */

/** Arms the eyedropper for a row or the base; pressed while armed. */
export function EyedropperButton(props: { target: { index: number } | { base: true }; hex: string; shown?: boolean }) {
  const picking = useApp((s) => s.picking)
  const setPicking = useApp((s) => s.setPicking)
  const t = props.target
  const altHeld = useApp((s) => s.altHeld)
  const armed = picking !== null && ('base' in t ? 'base' in picking : 'index' in picking && picking.index === t.index)
  const label = `Pick a color for ${props.hex} from the image. Alt + click a color in the image to pick for it`
  return (
    <button
      type="button"
      className="sp-swatch-drop sp-eyedrop"
      aria-label={label}
      title={label}
      aria-pressed={armed}
      style={props.shown || altHeld ? { visibility: 'visible' } : undefined}
      // Alt + click re-arms rather than toggling off (#56).
      onClick={(e) => setPicking(e.altKey || !armed ? t : null)}
    >
      <IconEyedropper />
    </button>
  )
}

/** While armed: crosshair, Esc or a click outside the image panes and the
 *  palette cancels. */
function usePickingCancel(): boolean {
  const picking = useApp((s) => s.picking)
  const setPicking = useApp((s) => s.setPicking)
  const armed = picking !== null
  useEffect(() => {
    if (!armed) return
    document.body.classList.add('sp-picking')
    const key = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setPicking(null)
    }
    const down = (e: PointerEvent) => {
      if (!(e.target as Element).closest?.('.sp-vp-face, .sp-swatch, .sp-eyedrop')) setPicking(null)
    }
    window.addEventListener('keydown', key)
    window.addEventListener('pointerdown', down, true)
    return () => {
      document.body.classList.remove('sp-picking')
      window.removeEventListener('keydown', key)
      window.removeEventListener('pointerdown', down, true)
    }
  }, [armed, setPicking])
  return armed
}

/** Alt (#56): held, it shows every eyedropper and Alt + click arms one. Its
 *  keydown and keyup are swallowed so Windows' menu mode does not take focus. */
function useAltHeld(): void {
  useEffect(() => {
    const set = (on: boolean) => useApp.setState(on ? { altHeld: true } : { altHeld: false, altHex: null })
    const key = (e: KeyboardEvent) => {
      if (e.key !== 'Alt') return
      e.preventDefault()
      set(e.type === 'keydown')
    }
    const blur = () => set(false)
    window.addEventListener('keydown', key)
    window.addEventListener('keyup', key)
    window.addEventListener('blur', blur)
    return () => {
      window.removeEventListener('keydown', key)
      window.removeEventListener('keyup', key)
      window.removeEventListener('blur', blur)
    }
  }, [])
}

function Swatch(props: { entry: PaletteEntry; canRemove: boolean }) {
  const overrideColor = useApp((s) => s.overrideColor)
  const removeColor = useApp((s) => s.removeColor)
  const setFocusColor = useApp((s) => s.setFocusColor)
  const makeTransparent = useApp((s) => s.makeTransparent)
  const patchSettings = useApp((s) => s.patchSettings)
  const shape = useApp((s) => s.settings.shape)
  const picking = useApp((s) => s.picking)
  const pickColor = useApp((s) => s.pickColor)
  const setPicking = useApp((s) => s.setPicking)
  const target = useApp((s) => s.altHex !== null && s.altHex.toLowerCase() === props.entry.hex.toLowerCase())
  const input = useRef<HTMLInputElement>(null)
  const { entry } = props
  const base = entry.base === true
  // A removed or cleared row is gone before its mouseleave fires, which left
  // the image faded on its color (#42).
  useEffect(() => () => setFocusColor(null), [setFocusColor])
  // A row that goes while armed for it takes the pick with it.
  useEffect(
    () => () => {
      const p = useApp.getState().picking
      if (p && 'index' in p && p.index === entry.index && !base) setPicking(null)
    },
    [entry.index, base, setPicking],
  )
  const setHex = (hex: string) => (base ? patchSettings({ shape: { ...shape, baseHex: hex } }) : overrideColor(entry.index, hex))

  return (
    // Hover or focus finds this color in the image view.
    <div
      className={target ? 'sp-swatch sp-swatch--target' : 'sp-swatch'}
      onMouseEnter={() => setFocusColor(entry.rgb)}
      onMouseLeave={() => setFocusColor(null)}
      onFocus={() => setFocusColor(entry.rgb)}
      onBlur={() => setFocusColor(null)}
      // Alt + click arms this row, armed or not; armed, a click on the row
      // picks its exact hex, and nothing else on it fires.
      onClickCapture={(e) => {
        if (e.altKey) {
          e.preventDefault()
          e.stopPropagation()
          setPicking(base ? { base: true } : { index: entry.index })
          return
        }
        if (!picking || (e.target as Element).closest('.sp-eyedrop')) return
        e.preventDefault()
        e.stopPropagation()
        pickColor(entry.hex)
      }}
    >
      <EyedropperButton target={base ? { base: true } : { index: entry.index }} hex={entry.hex} />
      <button
        type="button"
        className="sp-chip-btn"
        style={{ position: 'relative' }}
        aria-label={base ? `Change the base color, ${entry.hex}` : `Change ${entry.hex}`}
        title={base ? 'The base color' : entry.overridden ? 'Overridden colour' : 'Match a filament colour'}
        onClick={() => input.current?.click()}
      >
        <span className="sp-chip" style={{ background: entry.hex }} />
        <input
          ref={input}
          type="color"
          value={entry.hex}
          tabIndex={-1}
          onChange={(e) => setHex(e.target.value)}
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
      {base ? (
        // In place of the two drops: the base is not in the image, so it cannot go.
        <span className="sp-label" style={{ gridColumn: 'span 2', color: 'var(--ink-faint)' }} title="The Shape's base color">
          Base
        </span>
      ) : (
        <>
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
        </>
      )}
    </div>
  )
}

/** A color made transparent (#38): its row stays where it was, as transparent. */
function ClearSwatch(props: { center: string; coverage: number }) {
  const restoreTransparent = useApp((s) => s.restoreTransparent)
  const picking = useApp((s) => s.picking)
  return (
    // Armed: a cleared row prints nothing, so a click on it does nothing, like a clear cell.
    <div
      className="sp-swatch sp-swatch--clear"
      onClickCapture={(e) => {
        if (!picking) return
        e.preventDefault()
        e.stopPropagation()
      }}
    >
      <span />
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
  const armed = usePickingCancel()
  useAltHeld()
  if (props.palette.length === 0 && !props.cleared?.length) return null
  // A cleared color goes back to the row it had before it was cleared.
  const rows: { entry: PaletteEntry | null; clear: { center: string; coverage: number } | null }[] = props.palette.map((entry) => ({ entry, clear: null }))
  for (const clear of [...(props.cleared ?? [])].sort((x, y) => x.rank - y.rank)) rows.splice(clear.rank, 0, { entry: null, clear })
  return (
    <>
      <div className="sp-swatches">
        {rows.map((row) =>
          row.entry ? (
            <Swatch key={row.entry.index} entry={row.entry} canRemove={props.palette.filter((p) => !p.base).length > 1} />
          ) : (
            <ClearSwatch key={`clear-${row.clear!.center}`} center={row.clear!.center} coverage={row.clear!.coverage} />
          ),
        )}
      </div>
      {armed && (
        <div className="sp-meta" role="status">
          Click a color in the image or the palette. Esc cancels.
        </div>
      )}
    </>
  )
}
