import { useEffect, useState } from 'react'
import { LibraryColumn } from './ui/LibraryColumn'
import { ModelSettingsColumn } from './ui/ModelSettingsColumn'
import { ImageViewport } from './ui/ImageViewport'
import { ModelViewport } from './ui/ModelViewport'
import { SvgViewport } from './ui/SvgViewport'
import { Button } from './ui/primitives'
import { IconRedo, IconUndo } from './ui/Icons'
import { isDirty, useApp } from './state/store'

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

      const file = e.dataTransfer?.files?.[0]
      if (!file) return
      if (!IMAGE_EXT.test(file.name)) {
        setStatus({
          kind: 'danger',
          text: `Couldn't read ${file.name}. Export it as PNG and try again.`,
        })
        return
      }
      void file.arrayBuffer().then((buffer) => {
        void importFromBytes(new Uint8Array(buffer), file.name, null)
      })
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
          <Button variant="ghost" icon={<IconUndo />} ariaLabel="Undo" title="Undo (Ctrl+Z)" disabled={!canUndo} onClick={undo} />
          <Button variant="ghost" icon={<IconRedo />} ariaLabel="Redo" title="Redo (Ctrl+Y)" disabled={!canRedo} onClick={redo} />
        </span>
      </div>

      <div className={`sp-cols${libraryOpen ? '' : ' sp-cols--rail'}${outputOpen ? '' : ' sp-cols--nomodel'}`}>
        <LibraryColumn />
        <ModelSettingsColumn />
        <ImageViewport />
        {outputOpen && (svgMode ? <SvgViewport /> : <ModelViewport />)}
      </div>
    </div>
  )
}
