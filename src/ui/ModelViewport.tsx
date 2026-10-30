import { useCallback, useEffect, useRef } from 'react'
import * as THREE from 'three'
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js'
import { toRenderArrays } from '../core/mesh'
import { IconClose, IconExport, IconFit, IconLayers } from './Icons'
import { Button, InlineNotice, SegmentedControl } from './primitives'
import { useApp, type ModelView } from '../state/store'

/** Column 4: the orbitable model. Left drag orbits, right drag pans, wheel
 *  zooms; Front / Back / Iso jump to a preset. The model is built on demand
 *  (#26): after a change the last one stays, dimmed, until Render model (the
 *  image preview's export bar). */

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

  const requestRender = useCallback(() => {
    if (frame.current) return
    frame.current = requestAnimationFrame(() => {
      frame.current = 0
      const s = stage.current
      if (!s) return
      s.renderer.render(s.scene, s.camera)
      drawGizmo(s.camera, gizmo.current)
    })
  }, [])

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
              {!result && <div className="sp-meta">Add an image, then render its model here.</div>}
            </div>
          )}

          {model && result && (
            <>
              {stale && (
                <div className="sp-vp-bar" style={{ top: 48, justifyContent: 'center', gap: 'var(--space-2)' }}>
                  <InlineNotice kind="warning" lead="Out of date." />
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
