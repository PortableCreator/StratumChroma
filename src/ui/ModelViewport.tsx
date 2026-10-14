import {
  useCallback,
  useEffect,
  useRef,
  type KeyboardEvent as ReactKeyboardEvent,
  type PointerEvent as ReactPointerEvent,
} from 'react'
import * as THREE from 'three'
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js'
import { toRenderArrays } from '../core/mesh'
import { placedFrom } from '../core/pipeline'
import type { Mirror, Transform } from '../core/types'
import { IconClose, IconExport, IconFit, IconLayers } from './Icons'
import { Button, InlineNotice, SegmentedControl } from './primitives'
import { useApp, type ModelView } from '../state/store'

/** Column 4: the orbitable model. Left drag orbits, right drag pans, wheel
 *  zooms; Front / Back / Iso jump to a preset. The model is built on demand
 *  (#26): after a change the last one stays, dimmed, until Render model. */

const VIEW_DIRECTIONS: Record<ModelView, THREE.Vector3> = {
  front: new THREE.Vector3(0, 0, 1),
  back: new THREE.Vector3(0, 0, -1),
  iso: new THREE.Vector3(0.6, 0.5, 0.65).normalize(),
}

interface Stage {
  renderer: THREE.WebGLRenderer
  scene: THREE.Scene
  camera: THREE.PerspectiveCamera
  controls: OrbitControls
  group: THREE.Group
  radius: number
}

export function ModelViewport() {
  const result = useApp((s) => s.result)
  const model = useApp((s) => s.model)
  const stale = useApp((s) => s.modelStale)
  const running = useApp((s) => s.running)
  const autoRender = useApp((s) => s.autoRender)
  const setAutoRender = useApp((s) => s.setAutoRender)
  const renderModel = useApp((s) => s.renderModel)
  const closeOutput = useApp((s) => s.closeOutput)
  const exporting = useApp((s) => s.exporting)
  const export3mf = useApp((s) => s.export3mf)
  const exportStl = useApp((s) => s.exportStl)
  const modelView = useApp((s) => s.modelView)
  const setModelView = useApp((s) => s.setModelView)

  const host = useRef<HTMLDivElement>(null)
  const stage = useRef<Stage | null>(null)
  const gizmo = useRef<SVGGElement>(null)
  const frame = useRef(0)
  const framedSize = useRef('')
  // Lets the imperative handlers below read the current preset without
  // tearing down the scene every time it changes.
  const modelViewRef = useRef<ModelView>(modelView)
  modelViewRef.current = modelView

  // Placement gizmo for the selected image, lying on the face it lands on.
  // Only B moves: A is the base and holds the shape. Hidden while B is locked
  // to the base's reverse (the settings column says why).
  const images = useApp((s) => s.images)
  const selectedSide = useApp((s) => s.selectedSide)
  const settings = useApp((s) => s.settings)
  const patchSettings = useApp((s) => s.patchSettings)
  const parts = useRef<GizmoParts>({ svg: null, box: null, stem: null, rot: null, handles: [] })
  const placement = useRef<Placement | null>(null)
  placement.current =
    result?.bFit && images.b && selectedSide === 'b' && !result.bReverse
      ? {
          fit: result.bFit,
          transform: settings.secondary.transform,
          mirror: result.placement === 'back' ? result.mirror : 'none',
          zFace: result.placement === 'back' ? 0 : result.bounds.z,
          W: result.bounds.x,
          H: result.bounds.y,
          gw: result.faceA.width,
          gh: result.faceA.height,
          onChange: (transform) =>
            patchSettings({ secondary: { ...useApp.getState().settings.secondary, transform } }),
        }
      : null
  const drag = useRef<{ mode: DragMode; from: { x: number; y: number }; t0: Transform } | null>(null)

  const requestRender = useCallback(() => {
    if (frame.current) return
    frame.current = requestAnimationFrame(() => {
      frame.current = 0
      const s = stage.current
      if (!s) return
      s.renderer.render(s.scene, s.camera)
      drawGizmo(s.camera, gizmo.current)
      layoutPlacement(s, parts.current, placement.current)
    })
  }, [])

  // The fields and the gizmo are one value: relayout whenever it changes.
  useEffect(requestRender, [settings.secondary.transform, result, selectedSide, requestRender])

  const startDrag = (mode: DragMode) => (e: ReactPointerEvent<SVGElement>) => {
    const s = stage.current
    const p = placement.current
    if (e.button !== 0 || !s || !p) return
    const from = pickGrid(s, p, e)
    if (!from) return
    e.stopPropagation()
    e.currentTarget.setPointerCapture(e.pointerId)
    drag.current = { mode, from, t0: p.transform }
    useApp.getState().setDragging(true)
  }
  const onDrag = (e: ReactPointerEvent<SVGElement>) => {
    const s = stage.current
    const p = placement.current
    const d = drag.current
    if (!s || !p || !d) return
    const to = pickGrid(s, p, e)
    if (to) p.onChange(dragTo(p, d.mode, d.from, to, d.t0))
  }
  const endDrag = () => {
    if (!drag.current) return
    drag.current = null
    // Letting go runs once more at full quality.
    useApp.getState().setDragging(false)
  }
  const onKey = (e: ReactKeyboardEvent) => {
    const p = placement.current
    const dir: Record<string, [number, number]> = {
      ArrowLeft: [-1, 0],
      ArrowRight: [1, 0],
      ArrowUp: [0, -1],
      ArrowDown: [0, 1],
    }
    const v = dir[e.key]
    if (!p || !v) return
    e.preventDefault()
    // 1 mm per press, 5 with Shift, in the direction seen on the face.
    const step = (e.shiftKey ? 5 : 1) / (p.W / p.gw)
    p.onChange(dragTo(p, 'move', { x: 0, y: 0 }, { x: v[0] * step, y: v[1] * step }, p.transform))
  }

  // One-time scene setup.
  useEffect(() => {
    const el = host.current
    if (!el) return

    const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true })
    renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2))
    renderer.outputColorSpace = THREE.SRGBColorSpace
    el.appendChild(renderer.domElement)

    const scene = new THREE.Scene()
    const camera = new THREE.PerspectiveCamera(38, 1, 0.1, 5000)
    camera.up.set(0, 1, 0)

    scene.add(new THREE.HemisphereLight(0xffffff, 0x2a2d33, 1.5))
    const key = new THREE.DirectionalLight(0xffffff, 2.2)
    key.position.set(0.8, 1.2, 1.4)
    scene.add(key)
    const rim = new THREE.DirectionalLight(0xffffff, 0.7)
    rim.position.set(-1, -0.6, -0.9)
    scene.add(rim)

    const group = new THREE.Group()
    scene.add(group)

    const controls = new OrbitControls(camera, renderer.domElement)
    controls.enableDamping = true
    controls.dampingFactor = 0.12
    controls.mouseButtons = {
      LEFT: THREE.MOUSE.ROTATE,
      MIDDLE: THREE.MOUSE.DOLLY,
      RIGHT: THREE.MOUSE.PAN,
    }

    stage.current = { renderer, scene, camera, controls, group, radius: 50 }

    // Damping needs a few frames after each interaction, then the loop idles.
    let settling = 1
    let raf = 0
    const tick = () => {
      const s = stage.current
      if (s && settling > 0) {
        settling--
        s.controls.update()
        s.renderer.render(s.scene, s.camera)
        drawGizmo(s.camera, gizmo.current)
        layoutPlacement(s, parts.current, placement.current)
      }
      raf = requestAnimationFrame(tick)
    }
    raf = requestAnimationFrame(tick)
    controls.addEventListener('change', () => {
      settling = 30
    })

    const resize = () => {
      const w = el.clientWidth
      const h = el.clientHeight
      if (w === 0 || h === 0) return
      renderer.setSize(w, h, false)
      camera.aspect = w / h
      camera.updateProjectionMatrix()
      settling = 1
    }
    resize()
    const ro = new ResizeObserver(resize)
    ro.observe(el)

    const onDoubleClick = () => fitView(stage.current, modelViewRef.current)
    renderer.domElement.addEventListener('dblclick', onDoubleClick)

    return () => {
      cancelAnimationFrame(raf)
      ro.disconnect()
      renderer.domElement.removeEventListener('dblclick', onDoubleClick)
      controls.dispose()
      disposeGroup(group)
      renderer.dispose()
      el.removeChild(renderer.domElement)
      stage.current = null
    }
  }, [])

  // Rebuild the meshes whenever a model is built; an out-of-date one stays.
  useEffect(() => {
    const s = stage.current
    if (!s) return

    disposeGroup(s.group)
    if (!model) {
      requestRender()
      return
    }

    const hexOf = new Map(model.palette.map((p) => [p.index, p.hex]))

    for (const body of model.bodies) {
      const { positions, normals } = toRenderArrays(body, model.frame)
      const geometry = new THREE.BufferGeometry()
      geometry.setAttribute('position', new THREE.BufferAttribute(positions, 3))
      geometry.setAttribute('normal', new THREE.BufferAttribute(normals, 3))

      const material = new THREE.MeshStandardMaterial({
        color: new THREE.Color().setStyle(hexOf.get(body.colorIndex) ?? '#808080'),
        roughness: 0.78,
        metalness: 0.0,
      })
      s.group.add(new THREE.Mesh(geometry, material))
    }

    // Model sits on z = 0; orbit around its middle. Re-frame only when the
    // size changes, so placing an image or recoloring keeps the user's orbit.
    const { x, y, z } = model.bounds
    const size = `${x}|${y}|${z}`
    if (size !== framedSize.current) {
      framedSize.current = size
      s.controls.target.set(0, 0, z / 2)
      s.radius = 0.5 * Math.hypot(x, y, z) || 50
      fitView(s, modelViewRef.current)
    }
    requestRender()
  }, [model, requestRender])

  // Jump to a preset when the user picks one.
  useEffect(() => {
    fitView(stage.current, modelView)
    requestRender()
  }, [modelView, requestRender])

  return (
    <section className="sp-col sp-col--preview">
      <header>
        <span className="sp-colhead">Model preview</span>
        <span className="sp-row" style={{ gap: 'var(--space-3)', flexWrap: 'nowrap' }}>
          <span className="sp-value" style={{ color: 'var(--ink-muted)' }}>
            {model ? `${model.bodies.length} bodies` : ''}
          </span>
          <label className="sp-row" style={{ gap: 'var(--space-2)', flexWrap: 'nowrap' }} title="Rebuild the model on every change">
            <input type="checkbox" checked={autoRender} onChange={(e) => setAutoRender(e.target.checked)} />
            <span className="sp-label">Auto-render</span>
          </label>
          <Button variant="ghost" icon={<IconClose />} ariaLabel="Close the model preview" title="Close the model preview" onClick={closeOutput} />
        </span>
      </header>

      <div className="sp-body">
        <div className="sp-vp" style={{ flex: 1 }}>
          <div ref={host} style={{ position: 'absolute', inset: 0, opacity: model && stale ? 0.45 : 1 }} />

          {!model && (
            <div className="sp-empty">
              <IconLayers />
              <div>No model yet.</div>
              {result ? (
                <Button variant="primary" disabled={running} onClick={() => void renderModel()}>
                  Render model
                </Button>
              ) : (
                <div className="sp-meta">Add an image, then render its model here.</div>
              )}
            </div>
          )}

          {model && result && (
            <>
              {stale && (
                <div className="sp-vp-bar" style={{ top: 48, justifyContent: 'center', gap: 'var(--space-2)' }}>
                  <InlineNotice kind="warning" lead="Out of date." />
                  <Button variant="primary" disabled={running} onClick={() => void renderModel()}>
                    Render model
                  </Button>
                </div>
              )}
              <div className="sp-vp-bar">
                <SegmentedControl
                  ariaLabel="View preset"
                  value={modelView}
                  segments={[
                    { value: 'front', label: 'Front' },
                    { value: 'back', label: 'Back' },
                    { value: 'iso', label: 'Iso' },
                  ]}
                  onChange={setModelView}
                />
                {images.b && selectedSide === 'a' && (
                  <span className="sp-pill">A holds the shape. Select B to move it.</span>
                )}
                <Button
                  variant="ghost"
                  icon={<IconFit />}
                  ariaLabel="Fit to view"
                  title="Fit to view (or double-click)"
                  onClick={() => {
                    fitView(stage.current, modelViewRef.current)
                    requestRender()
                  }}
                />
              </div>

              {/* Laid out imperatively each frame by layoutPlacement. */}
              <svg
                ref={(el) => void (parts.current.svg = el)}
                className="sp-gizmo"
                width="100%"
                height="100%"
                onPointerMove={onDrag}
                onPointerUp={endDrag}
                onPointerCancel={endDrag}
              >
                <polygon
                  ref={(el) => void (parts.current.box = el)}
                  className="sp-gizmo-box"
                  tabIndex={0}
                  role="slider"
                  aria-label="Image B placement. Drag to move; arrow keys move it, Shift for 5 mm steps"
                  aria-valuetext={`${settings.secondary.transform.xMm} mm, ${settings.secondary.transform.yMm} mm`}
                  onPointerDown={startDrag('move')}
                  onKeyDown={onKey}
                />
                <line ref={(el) => void (parts.current.stem = el)} className="sp-gizmo-stem" />
                <circle
                  ref={(el) => void (parts.current.rot = el)}
                  className="sp-gizmo-rot"
                  r={5}
                  onPointerDown={startDrag('rotate')}
                />
                {[0, 1, 2, 3].map((i) => (
                  <rect
                    key={i}
                    ref={(el) => void (parts.current.handles[i] = el)}
                    className="sp-gizmo-handle"
                    width={8}
                    height={8}
                    onPointerDown={startDrag('scale')}
                  />
                ))}
              </svg>

              {/* Axis gizmo: X red, Y green, Z blue — the 3D convention, not
                  UI status colors. */}
              <svg
                width="56"
                height="56"
                viewBox="-28 -28 56 56"
                style={{ position: 'absolute', left: 8, bottom: 26 }}
                aria-hidden="true"
              >
                <g ref={gizmo} strokeWidth="1.5" fill="none" strokeLinecap="round" />
              </svg>

              <div className="sp-vp-foot">
                <span className="sp-pill">
                  {model.bounds.x.toFixed(1)} × {model.bounds.y.toFixed(1)} ×{' '}
                  {model.bounds.z.toFixed(2)} mm
                </span>
                <span className="sp-pill">
                  {model.triangleCount.toLocaleString()} tris
                </span>
              </div>
            </>
          )}
        </div>
        {/* Save writes the files; an out-of-date model is rendered first. */}
        <div className="sp-row" style={{ gap: 'var(--space-2)', flex: '0 0 auto' }}>
          <Button variant="primary" icon={<IconExport />} disabled={!result || running || exporting} onClick={() => void export3mf()}>
            {exporting ? 'Saving…' : 'Save 3MF'}
          </Button>
          <Button
            disabled={!result || running || exporting}
            onClick={() => void exportStl()}
            title="Single-color convenience export; 3MF carries the colors"
          >
            Save STL
          </Button>
        </div>
      </div>
    </section>
  )
}

/** What the placement gizmo needs, refreshed every React render. */
interface Placement {
  fit: { w: number; h: number }
  transform: Transform
  mirror: Mirror
  /** z of the face B lands on: the top for Merge, 0 for the back face */
  zFace: number
  /** model width / height in mm, and the grid they are cut into */
  W: number
  H: number
  gw: number
  gh: number
  onChange(t: Transform): void
}

interface GizmoParts {
  svg: SVGSVGElement | null
  box: SVGPolygonElement | null
  stem: SVGLineElement | null
  rot: SVGCircleElement | null
  handles: (SVGRectElement | null)[]
}

const clamp = (v: number, lo: number, hi: number) => Math.min(hi, Math.max(lo, v))
const round = (v: number, k: number) => Math.round(v * k) / k
const wrapDeg = (d: number) => ((((d + 180) % 360) + 360) % 360) - 180

/** The placed box on the face, in grid pixels (y down), mirror applied. */
function displayBox(p: Placement) {
  const hflip = p.mirror === 'horizontal'
  const vflip = p.mirror === 'vertical'
  const at = placedFrom(p.transform, p.fit, { width: p.gw, height: p.gh }, p.W)
  const cx = hflip ? p.gw - at.cx : at.cx
  const cy = vflip ? p.gh - at.cy : at.cy
  const rad = ((hflip || vflip ? -at.rotationDeg : at.rotationDeg) * Math.PI) / 180
  const cos = Math.cos(rad)
  const sin = Math.sin(rad)
  /** local box offset -> grid point */
  const pt = (u: number, v: number) => ({ x: cx + u * cos - v * sin, y: cy + u * sin + v * cos })
  return { cx, cy, w: at.w, h: at.h, pt, hflip, vflip }
}

const toWorld = (p: Placement, gx: number, gy: number) => {
  const cell = p.W / p.gw
  return new THREE.Vector3(gx * cell - p.W / 2, p.H / 2 - gy * cell, p.zFace)
}

/** Lay the SVG gizmo over the model: project the box from its face. */
function layoutPlacement(s: Stage, parts: GizmoParts, p: Placement | null): void {
  const { svg, box, stem, rot, handles } = parts
  if (!svg || !box || !stem || !rot) return
  const camera = s.camera
  // Only while the face points at the camera.
  const facing = p && (p.zFace > 0 ? camera.position.z > p.zFace : camera.position.z < 0)
  svg.style.display = p && facing ? '' : 'none'
  if (!p || !facing) return

  const cw = s.renderer.domElement.clientWidth
  const ch = s.renderer.domElement.clientHeight
  const screen = (g: { x: number; y: number }) => {
    const v = toWorld(p, g.x, g.y).project(camera)
    return { x: ((v.x + 1) / 2) * cw, y: ((1 - v.y) / 2) * ch }
  }
  const b = displayBox(p)
  const corners = [
    [-1, -1],
    [1, -1],
    [1, 1],
    [-1, 1],
  ].map(([u, v]) => screen(b.pt((u * b.w) / 2, (v * b.h) / 2)))
  box.setAttribute('points', corners.map((c) => `${c.x},${c.y}`).join(' '))
  corners.forEach((c, i) => {
    handles[i]?.setAttribute('x', String(c.x - 4))
    handles[i]?.setAttribute('y', String(c.y - 4))
  })

  // The stem carries on outward from the top edge, 16px on screen.
  const mid = screen(b.pt(0, -b.h / 2))
  const centre = screen(b.pt(0, 0))
  const len = Math.hypot(mid.x - centre.x, mid.y - centre.y) || 1
  const tip = { x: mid.x + ((mid.x - centre.x) / len) * 16, y: mid.y + ((mid.y - centre.y) / len) * 16 }
  stem.setAttribute('x1', String(mid.x))
  stem.setAttribute('y1', String(mid.y))
  stem.setAttribute('x2', String(tip.x))
  stem.setAttribute('y2', String(tip.y))
  rot.setAttribute('cx', String(tip.x))
  rot.setAttribute('cy', String(tip.y))
}

const raycaster = new THREE.Raycaster()

/** Pointer -> grid pixel on the face's plane: exact, at any zoom or angle. */
function pickGrid(s: Stage, p: Placement, e: { clientX: number; clientY: number }) {
  const r = s.renderer.domElement.getBoundingClientRect()
  const ndc = new THREE.Vector2(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1)
  raycaster.setFromCamera(ndc, s.camera)
  const hit = raycaster.ray.intersectPlane(new THREE.Plane(new THREE.Vector3(0, 0, 1), -p.zFace), new THREE.Vector3())
  if (!hit) return null
  const cell = p.W / p.gw
  return { x: (hit.x + p.W / 2) / cell, y: (p.H / 2 - hit.y) / cell }
}

type DragMode = 'move' | 'scale' | 'rotate'

/** A drag on the face, in grid pixels, as a new stored transform. */
function dragTo(p: Placement, mode: DragMode, from: { x: number; y: number }, to: { x: number; y: number }, t0: Transform): Transform {
  const b = displayBox({ ...p, transform: t0 })
  const cell = p.W / p.gw
  if (mode === 'move') {
    const dx = to.x - from.x
    const dy = to.y - from.y
    return {
      ...t0,
      xMm: round(t0.xMm + (b.hflip ? -dx : dx) * cell, 10),
      yMm: round(t0.yMm + (b.vflip ? -dy : dy) * cell, 10),
    }
  }
  if (mode === 'scale') {
    const r0 = Math.hypot(from.x - b.cx, from.y - b.cy) || 1
    const r1 = Math.hypot(to.x - b.cx, to.y - b.cy)
    return { ...t0, scale: round(clamp(t0.scale * (r1 / r0), 0.05, 20), 1000) }
  }
  const a0 = Math.atan2(from.y - b.cy, from.x - b.cx)
  const a1 = Math.atan2(to.y - b.cy, to.x - b.cx)
  const delta = ((a1 - a0) * 180) / Math.PI
  return { ...t0, rotationDeg: round(wrapDeg(t0.rotationDeg + (b.hflip || b.vflip ? -delta : delta)), 10) }
}

function disposeGroup(group: THREE.Group): void {
  for (const child of [...group.children]) {
    group.remove(child)
    if (child instanceof THREE.Mesh) {
      child.geometry.dispose()
      const material = child.material
      if (Array.isArray(material)) material.forEach((m) => m.dispose())
      else material.dispose()
    }
  }
}

/** Frame the model from `view`, far enough back that it all fits. */
function fitView(stage: Stage | null, view: ModelView): void {
  if (!stage) return
  const { camera, controls, radius } = stage
  const fov = (camera.fov * Math.PI) / 180
  const fitH = radius / Math.sin(fov / 2)
  const fitW = radius / Math.sin(Math.atan(Math.tan(fov / 2) * camera.aspect))
  const distance = Math.max(fitH, fitW) * 1.15

  const dir = VIEW_DIRECTIONS[view]
  camera.position.copy(controls.target).addScaledVector(dir, distance)
  camera.near = Math.max(0.05, distance - radius * 4)
  camera.far = distance + radius * 8
  camera.updateProjectionMatrix()
  controls.update()
}

const AXIS_COLORS = ['#e06c5a', '#5fc790', '#5cb8ec']
const AXIS_LABELS = ['X', 'Y', 'Z']
const AXIS_VECTORS = [
  new THREE.Vector3(1, 0, 0),
  new THREE.Vector3(0, 1, 0),
  new THREE.Vector3(0, 0, 1),
]
const SVG_NS = 'http://www.w3.org/2000/svg'
const scratch = new THREE.Vector3()

/** Project the three unit axes into camera space and redraw the gizmo. */
function drawGizmo(camera: THREE.PerspectiveCamera, g: SVGGElement | null): void {
  if (!g) return
  while (g.firstChild) g.removeChild(g.firstChild)

  const basis = new THREE.Matrix4().extractRotation(camera.matrixWorldInverse)
  const drawn = AXIS_VECTORS.map((axis, i) => {
    scratch.copy(axis).applyMatrix4(basis)
    return { x: scratch.x * 20, y: -scratch.y * 20, depth: scratch.z, i }
  })
  // Painter's algorithm so the axis pointing at the viewer lands on top.
  drawn.sort((a, b) => a.depth - b.depth)

  for (const axis of drawn) {
    const line = document.createElementNS(SVG_NS, 'path')
    line.setAttribute('d', `M0 0 ${axis.x.toFixed(2)} ${axis.y.toFixed(2)}`)
    line.setAttribute('stroke', AXIS_COLORS[axis.i])
    g.appendChild(line)

    const label = document.createElementNS(SVG_NS, 'text')
    label.setAttribute('x', (axis.x * 1.3).toFixed(2))
    label.setAttribute('y', (axis.y * 1.3 + 3).toFixed(2))
    label.setAttribute('fill', AXIS_COLORS[axis.i])
    label.setAttribute('stroke', 'none')
    label.setAttribute('font-size', '8')
    label.setAttribute('text-anchor', 'middle')
    label.textContent = AXIS_LABELS[axis.i]
    g.appendChild(label)
  }
}
