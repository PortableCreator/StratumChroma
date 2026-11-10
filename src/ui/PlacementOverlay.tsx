import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent as ReactKeyboardEvent,
  type PointerEvent as ReactPointerEvent,
} from 'react'
import { useApp } from '../state/store'
import type { Transform } from '../core/types'
import { shapeMask } from '../core/shapes'
import { displayBox, dragTo, labelY, SNAP_PX, snapTransform, type DragMode, type Guides, type Placement } from './placement'

/** The selected image's placement box over its Result pane (#59): where
 *  images are moved, scaled and rotated, with snapping, in either mode; the
 *  model and SVG previews only show the result. `size` is the picture's
 *  on-screen size; everything is drawn in the face's grid pixels times k.
 *  A drag runs no pipeline: the pane draws the image itself (`url`) where the
 *  box is, on the Shape's base and cut to it, with the stale result hidden
 *  (`onLive`), and the transform is stored once, on release. */
export function PlacementOverlay(props: { p: Placement; url: string; size: { width: number; height: number }; onLive(on: boolean): void }) {
  const [live, setLive] = useState<Transform | null>(null)
  // After release the drawing stays until the run with the new transform has
  // replaced the result, or the old picture flashes back for a moment.
  const [held, setHeld] = useState<{ t: Transform; result: unknown } | null>(null)
  const shown = live ?? held?.t ?? null
  const p = shown ? { ...props.p, transform: shown } : props.p
  const result = useApp((s) => s.result)
  const running = useApp((s) => s.running)
  useEffect(() => {
    if (!held) return
    const release = () => {
      setHeld(null)
      props.onLive(false)
    }
    if (!running && result !== held.result) return release()
    // shortcut: a release that starts no run (or a failed one) would hold forever; let go after 5 s, track the run id if that bites.
    const t = setTimeout(release, 5000)
    return () => clearTimeout(t)
  }, [held, running, result])
  // Unmounted mid-drag or before the run lands (another row selected), the pane would stay hidden (#92).
  const onLive = useRef(props.onLive)
  onLive.current = props.onLive
  useEffect(() => () => onLive.current(false), [])
  const k = props.size.width / p.gw
  const cell = p.W / p.gw
  const svg = useRef<SVGSVGElement>(null)
  const drag = useRef<{
    mode: DragMode
    from: { x: number; y: number }
    t0: Transform
  } | null>(null)
  // Armed eyedropper or Alt held: clicks go through to the pane's pick (#56).
  const passive = useApp((s) => s.picking !== null || s.altHeld)
  const [guides, setGuides] = useState<Guides | null>(null)
  const shape = useApp((s) => s.settings.shape)
  const shaped = useApp((s) => !!s.result?.aFit)
  const img = useMemo(() => Object.assign(new Image(), { src: props.url }), [props.url])
  const canvas = useRef<HTMLCanvasElement>(null)

  const toGrid = (e: { clientX: number; clientY: number }) => {
    const r = svg.current!.getBoundingClientRect()
    return { x: (e.clientX - r.left) / k, y: (e.clientY - r.top) / k }
  }
  const start = (mode: DragMode) => (e: ReactPointerEvent<SVGElement>) => {
    if (e.button !== 0 || e.altKey || !svg.current) return
    e.stopPropagation()
    e.currentTarget.setPointerCapture(e.pointerId)
    drag.current = { mode, from: toGrid(e), t0: p.transform }
  }
  const move = (e: ReactPointerEvent<SVGElement>) => {
    const d = drag.current
    if (!d) return
    const t = dragTo(p, d.mode, d.from, toGrid(e), d.t0)
    // Alt turns snapping off; the reach is SNAP_PX on screen, in mm.
    const snapped = e.altKey ? { t, guides: null } : snapTransform(p, d.mode, t, (SNAP_PX / k) * cell)
    setGuides(snapped.guides)
    if (!shown) props.onLive(true)
    setLive(snapped.t)
  }
  const end = () => {
    const d = drag.current
    if (!d) return
    drag.current = null
    setGuides(null)
    // One run, at full quality, for the whole drag; a plain click stores nothing.
    if (!live) return
    setHeld({ t: live, result: useApp.getState().result })
    setLive(null)
    p.onChange(live)
  }
  const onKey = (e: ReactKeyboardEvent) => {
    const v = (
      {
        ArrowLeft: [-1, 0],
        ArrowRight: [1, 0],
        ArrowUp: [0, -1],
        ArrowDown: [0, 1],
      } as Record<string, [number, number]>
    )[e.key]
    if (!v) return
    e.preventDefault()
    // 0.5 mm per press, 5 with Shift, as on the model.
    const step = (e.shiftKey ? 5 : 0.5) / cell
    p.onChange(dragTo(p, 'move', { x: 0, y: 0 }, { x: v[0] * step, y: v[1] * step }, p.transform))
  }

  const b = displayBox(p)
  const W = Math.round(props.size.width)
  const H = Math.round(props.size.height)
  // The Shape at this size, ring hole cut, as the drag's clip (and base).
  const mask = useMemo(() => (shown && shaped ? shapeMask(shape, { width: W, height: H }, p.W, p.H) : null), [!!shown, shaped, shape, W, H, p.W, p.H])
  useLayoutEffect(() => {
    const ctx = canvas.current?.getContext('2d')
    if (!ctx || !shown) return
    ctx.clearRect(0, 0, W, H)
    // A, and a back-face B, lie on the base; a merged B's own pane is B alone.
    const onBase = p.side === 'a' || p.zFace === 0
    if (mask) {
      const px = new ImageData(W, H)
      const rgb = parseInt(shape.baseHex.slice(1), 16)
      for (let i = 0; i < mask.length; i++) if (mask[i]) px.data.set([rgb >> 16, (rgb >> 8) & 255, rgb & 255, 255], i * 4)
      ctx.putImageData(px, 0, 0)
      // Draw the image only where the shape is: over the base, or cut by it.
      ctx.globalCompositeOperation = onBase ? 'source-atop' : 'source-in'
    }
    ctx.save()
    ctx.translate(b.cx * k, b.cy * k)
    ctx.rotate(Math.atan2(b.pt(1, 0).y - b.cy, b.pt(1, 0).x - b.cx))
    ctx.scale(b.hflip ? -1 : 1, b.vflip ? -1 : 1)
    ctx.drawImage(img, (-b.w / 2) * k, (-b.h / 2) * k, b.w * k, b.h * k)
    ctx.restore()
    ctx.globalCompositeOperation = 'source-over'
  })
  const at = (u: number, v: number) => {
    const g = b.pt(u, v)
    return { x: g.x * k, y: g.y * k }
  }
  const corners = [
    [-1, -1],
    [1, -1],
    [1, 1],
    [-1, 1],
  ].map(([u, v]) => at((u * b.w) / 2, (v * b.h) / 2))
  const mid = at(0, -b.h / 2)
  const centre = at(0, 0)
  const len = Math.hypot(mid.x - centre.x, mid.y - centre.y) || 1
  const tip = {
    x: mid.x + ((mid.x - centre.x) / len) * 16,
    y: mid.y + ((mid.y - centre.y) / len) * 16,
  }
  // A guide line in mm from the face's centre, across the whole picture.
  const gx = guides?.x != null ? (guides.x / cell + p.gw / 2) * k : null
  const gy = guides?.y != null ? (guides.y / cell + p.gh / 2) * k : null

  return (
    <>
      {shown && (
        <canvas
          ref={canvas}
          width={W}
          height={H}
          style={{
            position: 'absolute',
            inset: 0,
            width: '100%',
            height: '100%',
          }}
        />
      )}
      <svg
        ref={svg}
        className={`sp-gizmo${p.side === 'a' ? ' sp-gizmo--a' : ''}${passive && !drag.current ? ' sp-gizmo--passive' : ''}`}
        width="100%"
        height="100%"
        onPointerMove={move}
        onPointerUp={end}
        onPointerCancel={end}
        onLostPointerCapture={end}
        onClick={(e) => e.stopPropagation()}
      >
        {gx !== null && <line className="sp-gizmo-guide" x1={gx} y1={0} x2={gx} y2={props.size.height} />}
        {gy !== null && <line className="sp-gizmo-guide" x1={0} y1={gy} x2={props.size.width} y2={gy} />}
        <polygon
          className="sp-gizmo-box"
          points={corners.map((c) => `${c.x},${c.y}`).join(' ')}
          tabIndex={0}
          role="slider"
          aria-label={`Image ${p.letter} placement. Drag to move; arrow keys move it 0.5 mm, Shift for 5 mm steps; Alt while dragging turns snapping off`}
          aria-valuetext={`${p.transform.xMm} mm, ${p.transform.yMm} mm`}
          onPointerDown={start('move')}
          onKeyDown={onKey}
        />
        <line className="sp-gizmo-stem" x1={mid.x} y1={mid.y} x2={tip.x} y2={tip.y} />
        <circle className="sp-gizmo-rot" cx={tip.x} cy={tip.y} r={5} onPointerDown={start('rotate')} />
        {corners.map((c, i) => (
          <rect
            key={i}
            className="sp-gizmo-handle"
           
            x={c.x - 4}
            y={c.y - 4}
            width={8}
            height={8}
            onPointerDown={start('scale')}
          />
        ))}
        {guides?.label && (
          <text className="sp-gizmo-label" x={centre.x} y={labelY(corners, props.size.height)}>
            {guides.label}
          </text>
        )}
      </svg>
    </>
  )
}
