import { useEffect, useRef, type KeyboardEvent } from 'react'
import { Button } from './primitives'
import { useApp } from '../state/store'

/** The themed question (#70, design/components/Dialog): the store's `ask`
 *  shows it, and the button pressed answers it. The last action is the
 *  primary; Esc is `cancel`. */
export function Dialog() {
  const q = useApp((s) => s.question)
  const box = useRef<HTMLDivElement>(null)

  // Focus the primary, and give it back where it was once answered.
  useEffect(() => {
    if (!q) return
    const back = document.activeElement as HTMLElement | null
    const buttons = box.current?.querySelectorAll('button')
    buttons?.[buttons.length - 1]?.focus()
    // Focus that reaches the app behind (#93) comes back, or Esc, Tab and the shortcuts would act there.
    const keep = (e: FocusEvent) => {
      if (box.current && !box.current.contains(e.target as Node)) buttons?.[buttons.length - 1]?.focus()
    }
    document.addEventListener('focusin', keep)
    return () => {
      document.removeEventListener('focusin', keep)
      back?.focus?.()
    }
  }, [q])

  if (!q) return null

  const onKey = (e: KeyboardEvent) => {
    // No app shortcut (undo, open, the eyedropper's keys) behind an open question.
    e.stopPropagation()
    if (e.key === 'Escape') {
      e.preventDefault()
      q.answer('cancel')
      return
    }
    if (e.key !== 'Tab') return
    // Keep Tab inside: the app behind cannot change while it is open.
    const buttons = [...(box.current?.querySelectorAll('button') ?? [])]
    const at = buttons.indexOf(document.activeElement as HTMLButtonElement)
    const next = (at + (e.shiftKey ? -1 : 1) + buttons.length) % buttons.length
    e.preventDefault()
    buttons[next]?.focus()
  }

  return (
    // A press anywhere but a button would move focus to the page (#93): keep it on the dialog's button.
    <div className="sp-dialog-scrim" onKeyDown={onKey} onMouseDown={(e) => e.preventDefault()}>
      <div ref={box} className="sp-dialog" role="alertdialog" aria-modal="true" aria-labelledby="sp-dialog-title" aria-describedby="sp-dialog-body">
        <div className="sp-dialog-title" id="sp-dialog-title">
          {q.title}
        </div>
        <div id="sp-dialog-body">{q.body}</div>
        <div className="sp-dialog-foot">
          {q.actions.map((a, i) => (
            <Button
              key={a.id}
              variant={i === q.actions.length - 1 ? 'primary' : a.id === 'cancel' ? 'ghost' : undefined}
              onClick={() => q.answer(a.id)}
            >
              {a.label}
            </Button>
          ))}
        </div>
      </div>
    </div>
  )
}
