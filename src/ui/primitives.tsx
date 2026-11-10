import { useEffect, useId, useState, type ReactNode } from 'react'
import { IconCheck, IconDanger, IconHelp, IconWarning } from './Icons'

/** design/components/HelpTip (#120): a help button whose text floats over the layout. */
export function HelpTip(props: { label: string; text: ReactNode }) {
  const id = useId()
  return (
    <span className="sp-help">
      <button type="button" className="sp-help-btn" aria-label={`About ${props.label}`} aria-describedby={id}>
        <IconHelp />
      </button>
      <span className="sp-help-tip" role="tooltip" id={id}>
        {props.text}
      </span>
    </span>
  )
}

/** The small, stateless pieces of the design system: Button, Slider,
 *  NumberField, SegmentedControl, InlineNotice and the A/B badge. */

type ButtonVariant = 'default' | 'primary' | 'ghost'

export function Button(props: {
  children?: ReactNode
  icon?: ReactNode
  variant?: ButtonVariant
  full?: boolean
  disabled?: boolean
  title?: string
  ariaLabel?: string
  onClick?: () => void
}) {
  const variant = props.variant ?? 'default'
  const cls = [
    'sp-btn',
    variant === 'primary' ? 'sp-btn--primary' : '',
    variant === 'ghost' ? 'sp-btn--ghost' : '',
    props.children === undefined ? 'sp-btn--icon' : '',
  ]
    .filter(Boolean)
    .join(' ')

  return (
    <button
      type="button"
      className={cls}
      style={props.full ? { width: '100%', justifyContent: 'center' } : undefined}
      disabled={props.disabled}
      title={props.title}
      aria-label={props.ariaLabel}
      onClick={props.onClick}
    >
      {props.icon}
      {props.children}
    </button>
  )
}

export function Slider(props: {
  label: string
  value: number
  min: number
  max: number
  step?: number
  /** right-hand readout, already formatted with its unit */
  readout: string
  /** shown under the track instead of numbers, e.g. Smooth / Fine */
  ends?: [string, string]
  ticks?: number[]
  disabled?: boolean
  /** behind a help button by the label, so it never moves the layout (#120) */
  help?: ReactNode
  /** a control before the track, on its row (`sp-slider--lead`), e.g. Noise reduction's method */
  lead?: ReactNode
  onChange(value: number): void
}) {
  return (
    <div className={`sp-slider${props.lead ? ' sp-slider--lead' : ''}`}>
      <div className="sp-label">
        <span>
          {props.label}
          {props.help && <HelpTip label={props.label} text={props.help} />}
        </span>
        <span className="sp-value">{props.readout}</span>
      </div>
      {props.lead}
      <input
        type="range"
        min={props.min}
        max={props.max}
        step={props.step ?? 1}
        value={props.value}
        disabled={props.disabled}
        aria-label={props.label}
        onChange={(e) => props.onChange(Number(e.target.value))}
      />
      {props.ends && (
        <div className="sp-ticks">
          <span>{props.ends[0]}</span>
          <span>{props.ends[1]}</span>
        </div>
      )}
      {props.ticks && (
        <div className="sp-ticks">
          {props.ticks.map((t) => (
            <span key={t}>{t}</span>
          ))}
        </div>
      )}
    </div>
  )
}

export function NumberField(props: {
  value: number
  unit: string
  ariaLabel: string
  step?: number
  min?: number
  max?: number
  disabled?: boolean
  decimals?: number
  onCommit(value: number): void
}) {
  const decimals = props.decimals ?? 2
  const shown = Number(props.value.toFixed(decimals))
  // What is typed, while it is typed: an empty or out-of-range entry is not
  // committed (an empty Width made a linked Height infinite, #87), yet it
  // stays in the field until the next keystroke or blur.
  const [text, setText] = useState<string | null>(null)
  // Changed from elsewhere (undo, a linked field): show the new value.
  useEffect(() => setText((t) => (t !== null && Number(t) !== shown ? null : t)), [shown])
  return (
    <span className="sp-field" aria-disabled={props.disabled ? 'true' : undefined}>
      <input
        type="number"
        value={text ?? shown}
        step={props.step ?? 0.01}
        min={props.min}
        max={props.max}
        disabled={props.disabled}
        aria-label={props.ariaLabel}
        onChange={(e) => {
          const raw = e.target.value
          setText(raw)
          const v = Number(raw)
          if (raw.trim() === '' || !Number.isFinite(v)) return
          if ((props.min !== undefined && v < props.min) || (props.max !== undefined && v > props.max)) return
          props.onCommit(v)
        }}
        onBlur={() => setText(null)}
      />
      <span className="sp-unit">{props.unit}</span>
    </span>
  )
}

export interface Segment<T extends string> {
  value: T
  label: ReactNode
  title?: string
}

export function SegmentedControl<T extends string>(props: {
  value: T
  segments: Segment<T>[]
  /** `b` tints the active segment with side-b, for secondary-image settings */
  tone?: 'a' | 'b'
  disabled?: boolean
  ariaLabel?: string
  onChange(value: T): void
}) {
  return (
    <div
      className={`sp-seg${props.tone === 'b' ? ' sp-seg--b' : ''}`}
      role="group"
      aria-label={props.ariaLabel}
    >
      {props.segments.map((s) => (
        <button
          key={s.value}
          type="button"
          title={s.title}
          aria-pressed={props.value === s.value}
          disabled={props.disabled}
          onClick={() => props.onChange(s.value)}
        >
          {s.label}
        </button>
      ))}
    </div>
  )
}

/**
 * Dropdown. The design system has no Select component — SegmentedControl's
 * README says to reach for a dropdown past four options — so this is built
 * from the same tokens as the other controls: `control-h`, `bg-200` fill,
 * `line-strong` border, `radius-md`.
 */
export function Select<T extends string>(props: {
  value: T
  options: { value: T; label: string }[]
  ariaLabel: string
  disabled?: boolean
  full?: boolean
  onChange(value: T): void
}) {
  return (
    <span className={`sp-selectwrap${props.full ? ' sp-selectwrap--full' : ''}`}>
      <select
        className="sp-select"
        value={props.value}
        disabled={props.disabled}
        aria-label={props.ariaLabel}
        onChange={(e) => props.onChange(e.target.value as T)}
      >
        {props.options.map((o) => (
          <option key={o.value} value={o.value}>
            {o.label}
          </option>
        ))}
      </select>
      <svg viewBox="0 0 16 16" aria-hidden="true">
        <path d="m4.5 6.5 3.5 3.5 3.5-3.5" />
      </svg>
    </span>
  )
}

export type NoticeKind = 'warning' | 'danger' | 'success'

export function InlineNotice(props: { kind: NoticeKind; lead: string; children?: ReactNode }) {
  const Icon =
    props.kind === 'success' ? IconCheck : props.kind === 'danger' ? IconDanger : IconWarning

  return (
    <div className={`sp-notice sp-notice--${props.kind}`} role="status">
      <Icon />
      <div>
        <strong>{props.lead}</strong> {props.children}
      </div>
    </div>
  )
}

/** Never identify a side by color alone — the letter always travels with it. */
/** An image's letter (#74): A and B in their side colors, C onward neutral. */
export function SideBadge(props: { letter: string }) {
  const tone = props.letter === 'A' ? 'a' : props.letter === 'B' ? 'b' : 'n'
  return <span className={`sp-badge sp-badge--${tone}`}>{props.letter}</span>
}
