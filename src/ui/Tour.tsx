import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { Button } from './primitives'
import { useApp } from '../state/store'
import sampleUrl from '../assets/sample.svg?url'

/** The first-run tour (#62, design/components/Tour): one step at a time, a
 *  cut-out over the step's `data-tour` target and a callout beside it. Steps
 *  whose target is not on screen are skipped. */

/** Set once the tour is finished or skipped; localStorage lives in userData. */
export const TOUR_SEEN = 'stratumchroma.tourSeen'

const STEPS: { target: string; title: string; body: string }[] = [
  { target: 'add-image', title: 'Add an image', body: 'Click Add image, or drop a PNG, JPG or WebP anywhere on the window. A project holds up to eight images: A is the base, and B, C and the rest are layers over it.' },
  {
    target: 'image-row',
    title: 'Original and Result',
    body: 'Each image shows what you loaded and what will print. Drag the box on the Result to move, scale or rotate it: it snaps to the center and edges (hold Alt to place freely). Edit opens the image’s own clean-up.',
  },
  { target: 'max-colors', title: 'Colors', body: 'Max colors is the most filaments the print uses. It is set from the image when you load it: the sample has 11 colors, so it starts at 11. Merge similar joins near shades, so noise does not take a filament.' },
  {
    target: 'palette',
    title: 'The palette',
    body: 'One row per color and filament. × removes a color, the drop makes it transparent, and the eyedropper copies an exact color from the image; colors set to the same hex become one.',
  },
  {
    target: 'edit',
    title: 'Image settings',
    body: 'Edit holds the clean-up sliders and Transparent colors. Background only clears a transparent color only where it reaches the image’s edge, so pick a transparent color first.',
  },
  { target: 'shape', title: 'Shape', body: 'A shape is a solid base in its own color, with an optional ring hole. Image A then sits on it and moves like image B.' },
  {
    target: 'export',
    title: 'Make it',
    body: 'Choose SVG or 3D model, then Generate: the preview opens on the right with Save. With the model open the button reads Render model.',
  },
  {
    target: 'history',
    title: 'Undo and projects',
    body: 'Undo and Redo are here (Ctrl+Z, Ctrl+Y). Save project keeps both images and every setting in one .scproj file; recent projects are in the Projects rail.',
  },
]

const target = (i: number) => document.querySelector<HTMLElement>(`[data-tour="${STEPS[i].target}"]`)
const GAP = 12
const PAD = 4

export function Tour(props: { onClose(): void }) {
  const hasImage = useApp((s) => s.images.a !== null)
  const importFromBytes = useApp((s) => s.importFromBytes)
  const [at, setAt] = useState(0)
  const [rect, setRect] = useState<DOMRect | null>(null)
  const card = useRef<HTMLDivElement>(null)
  const [cardH, setCardH] = useState(200)

  // The steps whose target is on screen, kept fresh by the frame loop below.
  const onScreen = () => STEPS.map((_, i) => i).filter((i) => target(i))
  const [shown, setShown] = useState<number[]>(onScreen)
  // The step on screen: this one, or the next one that has a target.
  const step = shown.find((i) => i >= at) ?? shown[shown.length - 1] ?? 0
  const pos = shown.indexOf(step)

  const close = () => {
    localStorage.setItem(TOUR_SEEN, '1')
    props.onClose()
  }
  const go = (d: 1 | -1) => {
    const now = onScreen()
    const n = d === 1 ? now.find((i) => i > step) : now.filter((i) => i < step).pop()
    if (n === undefined) return d === 1 ? close() : undefined
    setAt(n)
  }

  // Follow the target as the window lays out, scrolls or resizes.
  useEffect(() => {
    target(step)?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
    let raf = 0
    const tick = () => {
      const r = target(step)?.getBoundingClientRect() ?? null
      setRect((old) => (old && r && old.x === r.x && old.y === r.y && old.width === r.width && old.height === r.height ? old : r))
      const now = onScreen()
      setShown((old) => (old.join() === now.join() ? old : now))
      raf = requestAnimationFrame(tick)
    }
    tick()
    return () => cancelAnimationFrame(raf)
  }, [step])

  useLayoutEffect(() => {
    if (card.current) setCardH(card.current.offsetHeight)
  })

  // Focus into the callout on every step, and back where it was at the end.
  useEffect(() => {
    const back = document.activeElement as HTMLElement | null
    return () => back?.focus?.()
  }, [])
  const focusNext = () => {
    const buttons = card.current?.querySelectorAll('button')
    buttons?.[buttons.length - 1]?.focus()
  }
  // On a new step, unless the user is working elsewhere in the app (a step
  // can change under them when its target appears or goes).
  const opened = useRef(false)
  useEffect(() => {
    const a = document.activeElement
    if (!opened.current || !a || a === document.body || card.current?.contains(a)) focusNext()
    opened.current = true
  }, [step])

  useEffect(() => {
    // Capture, so it runs before the app's own keys and sees their state:
    // a field or the placement box keeps its arrows, and Esc that cancels
    // an armed eyedropper is not a skip.
    const key = (e: KeyboardEvent) => {
      const own = e.target instanceof Element && e.target.matches('input, select, textarea, [role="slider"]')
      if (own || e.ctrlKey || e.altKey || e.metaKey || useApp.getState().question) return
      if (e.key === 'Escape' && useApp.getState().picking === null) close()
      else if (e.key === 'ArrowRight') go(1)
      else if (e.key === 'ArrowLeft') go(-1)
      else return
      e.preventDefault()
    }
    window.addEventListener('keydown', key, true)
    return () => window.removeEventListener('keydown', key, true)
  })

  const useSample = async () => {
    try {
      // The app icon in flat colors (src/assets/sample.svg) as a PNG: never a user's or a ChessKids image.
      const img = new Image()
      img.src = sampleUrl
      await img.decode()
      const c = document.createElement('canvas')
      c.width = c.height = 512
      c.getContext('2d')!.drawImage(img, 0, 0, 512, 512)
      const blob = await new Promise<Blob | null>((ok) => c.toBlob(ok, 'image/png'))
      if (!blob) throw new Error('the sample could not be drawn')
      await importFromBytes(new Uint8Array(await blob.arrayBuffer()), 'sample.png', null)
    } catch (err) {
      useApp.getState().setStatus({ kind: 'danger', text: `Couldn't load the sample image: ${err instanceof Error ? err.message : String(err)}` })
    }
    // Its button is gone now; keep focus in the callout.
    focusNext()
  }

  // Below the target, else above, else beside it; always inside the window.
  const vw = window.innerWidth
  const vh = window.innerHeight
  let left = GAP
  let top = GAP
  if (rect) {
    left = Math.min(Math.max(GAP, rect.left), vw - 320 - GAP)
    if (rect.bottom + PAD + GAP + cardH + GAP <= vh) top = rect.bottom + GAP + PAD
    else if (rect.top - PAD - GAP - cardH - GAP >= 0) top = rect.top - GAP - PAD - cardH
    else {
      top = Math.min(Math.max(GAP, rect.top), vh - cardH - GAP)
      left = rect.right + GAP + 320 <= vw ? rect.right + GAP + PAD : Math.max(GAP, rect.left - GAP - PAD - 320)
    }
  }
  const s = STEPS[step]
  const last = pos === shown.length - 1

  return (
    <div className="sp-tour">
      {rect && (
        <div
          className="sp-tour-spot"
          aria-hidden="true"
          style={{ left: rect.left - PAD, top: rect.top - PAD, width: rect.width + 2 * PAD, height: rect.height + 2 * PAD }}
        />
      )}
      <div ref={card} className="sp-tour-card" role="dialog" aria-modal="false" aria-labelledby="sp-tour-title" style={{ left, top }}>
        <div className="sp-tour-title" id="sp-tour-title">
          {s.title}
        </div>
        <div>{s.body}</div>
        {s.target === 'add-image' && !hasImage && <Button onClick={() => void useSample()}>Use a sample image</Button>}
        <div className="sp-tour-foot">
          <span className="sp-value">
            {pos + 1} of {shown.length}
          </span>
          <span className="sp-row" style={{ gap: 'var(--space-1)', flexWrap: 'nowrap' }}>
            <Button variant="ghost" onClick={close}>
              Skip tour
            </Button>
            <Button disabled={pos === 0} onClick={() => go(-1)}>
              Back
            </Button>
            <Button variant="primary" onClick={() => go(1)}>
              {last ? 'Done' : 'Next'}
            </Button>
          </span>
        </div>
      </div>
    </div>
  )
}
