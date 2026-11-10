import { useEffect, useRef } from 'react'
import { Button, SegmentedControl } from './primitives'
import { APP_VERSION, useApp, type Processing } from '../state/store'

const COST: Record<Processing, string> = {
  // The graphics card still takes Noise reduction when there is one (#127): this is about cores.
  off: 'No extra cores or memory. Noise reduction still uses the graphics card when there is one.',
  balanced: 'Noise reduction and Sharpen use 2 more cores, about 110 MB more memory.',
  fast: 'Noise reduction and Sharpen use up to 6 more cores, about 330 MB more memory.',
}

/** design/components/Settings (#123): app settings and help, under the title bar's Settings button. */
export function SettingsFlyout(props: { anchor: HTMLElement; onClose(): void; onTour(): void }) {
  const processing = useApp((s) => s.processing)
  const setProcessing = useApp((s) => s.setProcessing)
  const box = useRef<HTMLDivElement>(null)

  // Esc or a press outside closes it; focus goes in, and back to the button after.
  useEffect(() => {
    box.current?.querySelector<HTMLElement>('button[aria-pressed=true], button')?.focus()
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') props.onClose()
    }
    const onDown = (e: PointerEvent) => {
      const t = e.target as Node
      if (!box.current?.contains(t) && !props.anchor.contains(t)) props.onClose()
    }
    window.addEventListener('keydown', onKey)
    window.addEventListener('pointerdown', onDown, true)
    const anchor = props.anchor
    return () => {
      window.removeEventListener('keydown', onKey)
      window.removeEventListener('pointerdown', onDown, true)
      anchor.focus()
    }
  }, [props.anchor])

  const r = props.anchor.getBoundingClientRect()
  return (
    <div ref={box} className="sp-flyout" role="dialog" aria-label="Settings" style={{ top: r.bottom + 4, left: Math.max(8, r.right - 320) }}>
      <div className="sp-group">
        <span className="sp-colhead">Performance</span>
        <span className="sp-label">Image processing</span>
        <SegmentedControl
          ariaLabel="Image processing"
          value={processing}
          segments={[
            { value: 'off', label: 'Off' },
            { value: 'balanced', label: 'Balanced' },
            { value: 'fast', label: 'Fast' },
          ]}
          onChange={setProcessing}
        />
        <div className="sp-meta">{COST[processing]}</div>
      </div>
      <div className="sp-group">
        <span className="sp-colhead">Help</span>
        <Button onClick={props.onTour}>Take the tour</Button>
        <div className="sp-meta" style={{ color: 'var(--ink-faint)' }}>
          Version {APP_VERSION}
        </div>
      </div>
    </div>
  )
}
