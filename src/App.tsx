import { useEffect, useRef, useState } from 'react'
import { LibraryColumn } from './ui/LibraryColumn'
import { ModelSettingsColumn } from './ui/ModelSettingsColumn'
import { ImageViewport } from './ui/ImageViewport'
import { ModelViewport } from './ui/ModelViewport'
import { SvgViewport } from './ui/SvgViewport'
import { Button } from './ui/primitives'
import { IconRedo, IconSettings, IconUndo } from './ui/Icons'
import { SettingsFlyout } from './ui/SettingsFlyout'
import { Tour, TOUR_SEEN } from './ui/Tour'
import { Dialog } from './ui/Dialog'
import { MAX_ADDED, isDirty, useApp } from './state/store'

/** The window: a title bar over four fixed-order columns. */

const IMAGE_EXT = /\.(png|jpe?g|webp|gif|bmp)$/i

export default function App() {
  const projectName = useApp((s) => s.projectName)
  const hasImage = useApp((s) => s.images.a !== null)
  const projectPath = useApp((s) => s.projectPath)
  const dirty = useApp(isDirty)
  const libraryOpen = useApp((s) => s.libraryOpen)
  const outputOpen = useApp((s) => s.outputOpen)
  const svgMode = useApp((s) => s.settings.mode === 'svg')
  const importFromBytes = useApp((s) => s.importFromBytes)
  const setStatus = useApp((s) => s.setStatus)
  const [dropping, setDropping] = useState(false)
  // The first launch shows the tour; Take the tour starts it again (#62).
  const [touring, setTouring] = useState(() => !localStorage.getItem(TOUR_SEEN))
  // Take the tour while it is open starts it again, from step 1.
  const [tourRun, setTourRun] = useState(0)
  // Settings (#123): app settings and help, under the title bar's gear.
  const settingsAt = useRef<HTMLSpanElement>(null)
  const [settingsOpen, setSettingsOpen] = useState(false)
  const canUndo = useApp((s) => s.past.length > 0)
  const canRedo = useApp((s) => s.future.length > 0)
  const undo = useApp((s) => s.undo)
  const redo = useApp((s) => s.redo)

  // Ctrl+Z undoes a model edit, Ctrl+Y or Ctrl+Shift+Z redoes it; in a text
  // field they stay the field's own.
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (!(e.ctrlKey || e.metaKey) || e.altKey) return
      const t = e.target as HTMLElement
      if (t.isContentEditable || t.tagName === 'TEXTAREA' || (t instanceof HTMLInputElement && !['range', 'checkbox', 'radio', 'button'].includes(t.type))) return
      const key = e.key.toLowerCase()
      if (key === 'z' && !e.shiftKey) undo()
      else if (key === 'y' || (key === 'z' && e.shiftKey)) redo()
      else return
      e.preventDefault()
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [undo, redo])

  // Drag-and-drop anywhere on the window imports into the open project.
  useEffect(() => {
    let depth = 0

    const onEnter = (e: DragEvent) => {
      if (!e.dataTransfer?.types.includes('Files')) return
      depth++
      setDropping(true)
    }
    const onLeave = () => {
      depth = Math.max(0, depth - 1)
      if (depth === 0) setDropping(false)
    }
    const onOver = (e: DragEvent) => {
      if (e.dataTransfer?.types.includes('Files')) e.preventDefault()
    }
    const onDrop = (e: DragEvent) => {
      e.preventDefault()
      depth = 0
      setDropping(false)

      // Every dropped file, in order, until the project is full; none is dropped silently (#74).
      const files = [...(e.dataTransfer?.files ?? [])]
      if (files.length === 0) return
      void (async () => {
        const unreadable = files.filter((f) => !IMAGE_EXT.test(f.name)).map((f) => f.name)
        const left: string[] = []
        for (const file of files.filter((f) => IMAGE_EXT.test(f.name))) {
          const { images } = useApp.getState()
          if (images.a && images.added.length >= MAX_ADDED) {
            left.push(file.name)
            continue
          }
          await importFromBytes(new Uint8Array(await file.arrayBuffer()), file.name, null)
        }
        if (unreadable.length) setStatus({ kind: 'danger', text: `Couldn't read ${unreadable.join(', ')}. Export ${unreadable.length > 1 ? 'them' : 'it'} as PNG and try again.` })
        else if (left.length) setStatus({ kind: 'warning', text: `${left.join(', ')} ${left.length > 1 ? "weren't" : "wasn't"} added. A project holds ${MAX_ADDED + 1} images. Remove one to add another.` })
      })()
    }

    window.addEventListener('dragenter', onEnter)
    window.addEventListener('dragleave', onLeave)
    window.addEventListener('dragover', onOver)
    window.addEventListener('drop', onDrop)
    return () => {
      window.removeEventListener('dragenter', onEnter)
      window.removeEventListener('dragleave', onLeave)
      window.removeEventListener('dragover', onOver)
      window.removeEventListener('drop', onDrop)
    }
  }, [importFromBytes, setStatus])

  return (
    <div className={`sp-shell${dropping ? ' sp-dropping' : ''}`}>
      <div className="sp-titlebar">
        <span className="sp-title">
          StratumChroma
          {(hasImage || projectPath) && (
            <em>
              {' '}
              — {projectName}
              {dirty && projectPath ? ' · unsaved' : ''}
            </em>
          )}
        </span>
        <span className="sp-row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          <span ref={settingsAt} style={{ display: 'inline-flex' }}>
            <Button variant="ghost" icon={<IconSettings />} ariaLabel="Settings" title="Settings and help" onClick={() => setSettingsOpen((o) => !o)} />
          </span>
          <span data-tour="history" className="sp-row" style={{ gap: 2, flexWrap: 'nowrap' }}>
          <Button variant="ghost" icon={<IconUndo />} ariaLabel="Undo" title="Undo (Ctrl+Z)" disabled={!canUndo} onClick={undo} />
          <Button variant="ghost" icon={<IconRedo />} ariaLabel="Redo" title="Redo (Ctrl+Y)" disabled={!canRedo} onClick={redo} />
          </span>
        </span>
      </div>

      <div className={`sp-cols${libraryOpen ? '' : ' sp-cols--rail'}${outputOpen ? '' : ' sp-cols--nomodel'}`}>
        <LibraryColumn />
        <ModelSettingsColumn />
        <ImageViewport />
        {outputOpen && (svgMode ? <SvgViewport /> : <ModelViewport />)}
      </div>
      {settingsOpen && settingsAt.current && (
        <SettingsFlyout
          anchor={settingsAt.current}
          onClose={() => setSettingsOpen(false)}
          onTour={() => {
            setSettingsOpen(false)
            setTouring(true)
            setTourRun((n) => n + 1)
          }}
        />
      )}
      {touring && <Tour key={tourRun} onClose={() => setTouring(false)} />}
      <Dialog />
    </div>
  )
}
