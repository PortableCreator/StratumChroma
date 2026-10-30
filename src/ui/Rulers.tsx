import { useEffect, useRef, useState, type KeyboardEvent as ReactKeyboardEvent, type PointerEvent as ReactPointerEvent } from 'react'
import { useApp } from '../state/store'

/** mm rulers on a pane's top and left edges, and the guides dragged out of
 *  them (#65, #81, design/components/Viewport). Millimetres on the model,
 *  from the face's centre like the transform fields, y down. Everything is in
 *  the pane's own pixels: `pic` is the picture's box in it, `pane` its size;
 *  the rulers stay put while the picture moves and scales. Display only. */

const STEPS = [1, 5, 10, 50, 100, 500, 1000]

/** The ruler strip's thickness, and the top ruler's offset under the pane's
 *  label: `.sp-ruler--top` and `.sp-ruler-corner` in bundle.css. */
const S = 16
const TOP = 28

/** Tick spacing in mm: the finest step at least 5 px apart, and labels at
 *  least 40 px apart (every step a multiple of the one before). */
export function rulerSteps(pxPerMm: number) {
  const tick = STEPS.find((s) => s * pxPerMm >= 5) ?? 1000
  const label = STEPS.find((s) => s >= tick && s * pxPerMm >= 40) ?? 1000
  return { tick, label }
}

type Axis = 'x' | 'y'
type Rect = { left: number; top: number; width: number; height: number }

export function Rulers(props: { W: number; H: number; pic: Rect; pane: { width: number; height: number } }) {
  const { W, H, pic } = props
  const pw = props.pane.width
  const ph = props.pane.height
  const k = pic.width / W
  const guides = useApp((s) => s.settings.guides)
  const setGuides = useApp((s) => s.setGuides)
  // Armed eyedropper or Alt held: clicks go through to the pane, as on the box.
  const passive = useApp((s) => s.picking !== null || s.altHeld)
  const root = useRef<HTMLDivElement>(null)
  const [ptr, setPtr] = useState<{ x: number; y: number } | null>(null)
  // `from`: a moved guide's own value, which the drag offsets; `c0`: where it began, on screen.
  const [drag, setDrag] = useState<{ axis: Axis; i: number | null; from: number | null; c0: { x: number; y: number }; mm: number; inside: boolean; moved: boolean } | null>(null)
  // Esc (or Enter) unmounts the input, and its blur must not then commit.
  const cancelled = useRef(false)
  const [edit, setEdit] = useState<{ axis: Axis; i: number } | null>(null)

  /** A mm value's pixel in the pane, and back. */
  const px = (axis: Axis, mm: number) => (axis === 'x' ? pic.left + (mm + W / 2) * k : pic.top + (mm + H / 2) * k)
  const mmAt = (axis: Axis, c: number) => (axis === 'x' ? (c - pic.left) / k - W / 2 : (c - pic.top) / k - H / 2)
  const list = (axis: Axis) => (axis === 'x' ? guides.xs : guides.ys)
  const save = (axis: Axis, next: number[]) => setGuides(axis === 'x' ? { ...guides, xs: next } : { ...guides, ys: next })
  // The area guides cross: the pane below and right of the rulers.
  const inArea = (x: number, y: number) => x >= S && x <= pw && y >= TOP + S && y <= ph
  /** a guide lies across the area (it may be off the model) */
  const shown = (axis: Axis, mm: number) => (axis === 'x' ? px('x', mm) >= S && px('x', mm) <= pw : px('y', mm) >= TOP + S && px('y', mm) <= ph)

  // The pointer's spot on each ruler, from anywhere over the pane.
  useEffect(() => {
    const pane = root.current?.parentElement
    if (!pane) return
    const move = (e: PointerEvent) => {
      const r = root.current!.getBoundingClientRect()
      setPtr({ x: e.clientX - r.left, y: e.clientY - r.top })
    }
    const leave = () => setPtr(null)
    pane.addEventListener('pointermove', move)
    pane.addEventListener('pointerleave', leave)
    return () => {
      pane.removeEventListener('pointermove', move)
      pane.removeEventListener('pointerleave', leave)
    }
  }, [])

  const at = (axis: Axis, from: number | null, c0: { x: number; y: number }, e: { clientX: number; clientY: number; shiftKey: boolean }) => {
    const r = root.current!.getBoundingClientRect()
    const x = e.clientX - r.left
    const y = e.clientY - r.top
    const d = axis === 'x' ? e.clientX - c0.x : e.clientY - c0.y
    // A new guide is where the pointer is; a moved one keeps its offset from it.
    const raw = from !== null ? from + d / k : mmAt(axis, axis === 'x' ? x : y)
    // Whole mm, or 0.1 mm with Shift.
    const mm = e.shiftKey ? Math.round(raw * 10) / 10 : Math.round(raw)
    return { mm, inside: inArea(x, y) && shown(axis, mm), moved: Math.hypot(e.clientX - c0.x, e.clientY - c0.y) >= 3 }
  }
  /** the guide whose ruler mark is under the pointer, or -1 */
  const markAt = (axis: Axis, e: { clientX: number; clientY: number }) => {
    const r = root.current!.getBoundingClientRect()
    const c = axis === 'x' ? e.clientX - r.left : e.clientY - r.top
    return list(axis).findIndex((g) => shown(axis, g) && Math.abs(px(axis, g) - c) <= 4)
  }
  const start = (axis: Axis, i: number | null) => (e: ReactPointerEvent<Element>) => {
    if (e.button !== 0 || passive) return
    e.stopPropagation()
    e.currentTarget.setPointerCapture(e.pointerId)
    // On a ruler, a guide's mark grabs that guide: inside the placement box
    // the box takes the clicks, so this is where such a guide is reached.
    if (i === null && markAt(axis, e) >= 0) i = markAt(axis, e)
    const from = i === null ? null : list(axis)[i]
    const c0 = { x: e.clientX, y: e.clientY }
    setDrag({ axis, i, from, c0, ...at(axis, from, c0, e) })
  }
  const move = (e: ReactPointerEvent<Element>) => {
    if (drag) setDrag({ ...drag, ...at(drag.axis, drag.from, drag.c0, e) })
  }
  const end = (e: ReactPointerEvent<Element>) => {
    if (!drag) return
    setDrag(null)
    // From the release itself: the last move's state may not have rendered yet.
    const d = { ...drag, ...at(drag.axis, drag.from, drag.c0, e) }
    // A click (or a double-click's first) is no move.
    if (!d.moved) return
    const old = list(d.axis)
    // Let go over the pane to place it; back on a ruler or off the pane removes it.
    if (d.i === null) {
      if (d.inside) save(d.axis, [...old, d.mm])
    } else save(d.axis, d.inside ? old.map((g, j) => (j === d.i ? d.mm : g)) : old.filter((_, j) => j !== d.i))
  }
  const type = (axis: Axis, i: number, text: string) => {
    setEdit(null)
    // Once: Enter commits, then the unmounted input's blur comes too.
    if (cancelled.current) return
    cancelled.current = true
    const v = Number.parseFloat(text)
    if (!Number.isFinite(v)) return
    // Within what the pane shows, so it is drawn and can be reached again.
    const [lo, hi] = axis === 'x' ? [mmAt('x', S), mmAt('x', pw)] : [mmAt('y', TOP + S), mmAt('y', ph)]
    const mm = Math.max(Math.ceil(lo * 10) / 10, Math.min(Math.floor(hi * 10) / 10, Math.round(v * 10) / 10))
    if (mm !== list(axis)[i]) save(axis, list(axis).map((g, j) => (j === i ? mm : g)))
  }
  const onKey = (axis: Axis, i: number) => (e: ReactKeyboardEvent) => {
    const g = list(axis)[i]
    const d = { ArrowLeft: -1, ArrowUp: -1, ArrowRight: 1, ArrowDown: 1 }[e.key]
    if (d !== undefined) {
      const mm = Math.round((g + d * (e.shiftKey ? 0.1 : 1)) * 10) / 10
      if (shown(axis, mm)) save(axis, list(axis).map((v, j) => (j === i ? mm : v)))
    } else if (e.key === 'Delete' || e.key === 'Backspace') save(axis, list(axis).filter((_, j) => j !== i))
    else if (e.key === 'Enter') openEdit(axis, i)
    else return
    e.preventDefault()
    e.stopPropagation()
  }
  const openEdit = (axis: Axis, i: number) => {
    cancelled.current = false
    setEdit({ axis, i })
  }

  // A picture with no size yet has no scale (the tick loop would never end).
  if (!(k > 0 && Number.isFinite(k))) return null
  // Ticks over the whole strip, past the model's edges into the pane's margin.
  const { tick, label } = rulerSteps(k)
  const ticks = (axis: Axis) => {
    const out = []
    const [c0, c1] = axis === 'x' ? [S, pw] : [TOP + S, ph]
    for (let mm = Math.ceil(mmAt(axis, c0) / tick) * tick; mm <= mmAt(axis, c1) + 1e-9; mm += tick) {
      const p = px(axis, mm)
      const big = Math.abs(mm % label) < 1e-9
      out.push(
        axis === 'x' ? (
          <line key={mm} x1={p} x2={p} y1={big ? 4 : 11} y2={16} />
        ) : (
          <line key={mm} y1={p} y2={p} x1={big ? 4 : 11} x2={16} />
        ),
      )
      if (big)
        out.push(
          axis === 'x' ? (
            <text key={`t${mm}`} x={p + 2} y={9}>
              {Math.round(mm)}
            </text>
          ) : (
            <text key={`t${mm}`} x={9} y={p - 2} transform={`rotate(-90 9 ${p - 2})`}>
              {Math.round(mm)}
            </text>
          ),
        )
    }
    return out
  }
  const lineOf = (axis: Axis, p: number, cls: string, key: string, i: number | null) => (
    <g key={key}>
      {axis === 'x' ? <line className={cls} x1={p} x2={p} y1={TOP + S} y2={ph} /> : <line className={cls} y1={p} y2={p} x1={S} x2={pw} />}
      {i !== null &&
        (axis === 'x' ? (
          <line className="sp-ruler-hit" x1={p} x2={p} y1={TOP + S} y2={ph} style={{ cursor: 'col-resize' }} onPointerDown={start(axis, i)} onDoubleClick={() => openEdit(axis, i)} {...focus(axis, i)} />
        ) : (
          <line className="sp-ruler-hit" y1={p} y2={p} x1={S} x2={pw} style={{ cursor: 'row-resize' }} onPointerDown={start(axis, i)} onDoubleClick={() => openEdit(axis, i)} {...focus(axis, i)} />
        ))}
    </g>
  )
  // Off the area a dragged guide is about to go.
  const guideCls = drag?.inside ? 'sp-ruler-guide' : 'sp-ruler-guide sp-ruler-guide--off'
  const handlers = { onPointerMove: move, onPointerUp: end, onPointerCancel: () => setDrag(null) }
  const focus = (axis: Axis, i: number) => ({
    tabIndex: 0,
    role: 'slider',
    'aria-label': `${axis === 'x' ? 'Vertical' : 'Horizontal'} guide. Arrow keys move it 1 mm, Shift 0.1 mm; Delete removes it; Enter types its value`,
    'aria-valuenow': list(axis)[i],
    'aria-valuetext': `${list(axis)[i]} mm`,
    onKeyDown: onKey(axis, i),
  })
  const pointing = ptr && inArea(ptr.x, ptr.y)
  // Each svg draws in pane pixels: its viewBox starts where it sits.
  const box = (x: number, y: number, w: number, h: number) => ({ width: Math.max(0, w), height: Math.max(0, h), viewBox: `${x} ${y} ${Math.max(0, w)} ${Math.max(0, h)}` })

  return (
    <div ref={root} className={`sp-rulers${passive ? ' sp-rulers--passive' : ''}`} onClick={(e) => e.stopPropagation()}>
      <div className="sp-ruler-corner" />
      <svg className="sp-ruler sp-ruler--top" {...box(S, 0, pw - S, S)} onPointerDown={start('x', null)} onDoubleClick={(e) => markAt('x', e) >= 0 && openEdit('x', markAt('x', e))} {...handlers}>
        <title>Drag down to add a vertical guide; drag a guide's mark to move it, or off to remove it</title>
        {ticks('x')}
        {guides.xs.filter((g) => shown('x', g)).map((g, j) => (
          <path key={j} className="sp-ruler-mark" d={`M${px('x', g) - 4} 8 h8 l-4 8 z`} />
        ))}
        {pointing && <line className="sp-ruler-ptr" x1={ptr.x} x2={ptr.x} y1={0} y2={16} />}
      </svg>
      <svg className="sp-ruler sp-ruler--left" {...box(0, TOP + S, S, ph - TOP - S)} onPointerDown={start('y', null)} onDoubleClick={(e) => markAt('y', e) >= 0 && openEdit('y', markAt('y', e))} {...handlers}>
        <title>Drag right to add a horizontal guide; drag a guide's mark to move it, or off to remove it</title>
        {ticks('y')}
        {guides.ys.filter((g) => shown('y', g)).map((g, j) => (
          <path key={j} className="sp-ruler-mark" d={`M8 ${px('y', g) - 4} v8 l8 -4 z`} />
        ))}
        {pointing && <line className="sp-ruler-ptr" y1={ptr.y} y2={ptr.y} x1={0} x2={16} />}
      </svg>
      <svg className="sp-ruler-guides" {...box(S, TOP + S, pw - S, ph - TOP - S)} {...handlers}>
        {/* The dragged guide stays the same element: it holds the pointer capture. */}
        {guides.xs.map((g, i) => !shown('x', g) && !(drag?.axis === 'x' && drag.i === i) ? null : (drag?.axis === 'x' && drag.i === i ? lineOf('x', px('x', drag.mm), guideCls, `x${i}`, i) : lineOf('x', px('x', g), 'sp-ruler-guide', `x${i}`, i)))}
        {guides.ys.map((g, i) => !shown('y', g) && !(drag?.axis === 'y' && drag.i === i) ? null : (drag?.axis === 'y' && drag.i === i ? lineOf('y', px('y', drag.mm), guideCls, `y${i}`, i) : lineOf('y', px('y', g), 'sp-ruler-guide', `y${i}`, i)))}
        {drag && drag.i === null && drag.inside && lineOf(drag.axis, px(drag.axis, drag.mm), 'sp-ruler-guide', 'drag', null)}
      </svg>
      {drag && drag.inside && (
        <span className="sp-ruler-value" style={drag.axis === 'x' ? { left: px('x', drag.mm) + 4, top: TOP + S + 4 } : { left: S + 4, top: px('y', drag.mm) + 4 }}>
          {drag.axis === 'x' ? 'X' : 'Y'} {drag.mm.toFixed(1)} mm
        </span>
      )}
      {edit && (
        <span className="sp-field sp-ruler-input" style={edit.axis === 'x' ? { left: px('x', list('x')[edit.i]) + 4, top: TOP + S + 4 } : { left: S + 4, top: px('y', list('y')[edit.i]) + 4 }}>
        <input
          type="number"
          step="0.1"
          aria-label={`${edit.axis === 'x' ? 'Vertical' : 'Horizontal'} guide position, mm from the centre`}
          defaultValue={list(edit.axis)[edit.i]}
          autoFocus
          onKeyDown={(e) => {
            e.stopPropagation()
            if (e.key === 'Enter') type(edit.axis, edit.i, e.currentTarget.value)
            else if (e.key === 'Escape') {
              cancelled.current = true
              setEdit(null)
            }
          }}
          onBlur={(e) => edit && type(edit.axis, edit.i, e.currentTarget.value)}
        />
          <span className="sp-unit">mm</span>
        </span>
      )}
    </div>
  )
}
