import { useEffect } from 'react'
import { IconFolder, IconPanel, IconPlus } from './Icons'
import { Button } from './primitives'
import { useApp } from '../state/store'

/**
 * Column 1: projects and nothing else (ProjectList README) — New project,
 * Open project and the recent list. Collapsible to a 48px icon rail, which is
 * how it starts. Save lives with Export in column 2; images in column 3.
 */

function Row(props: {
  name: string
  meta: string
  thumb?: string
  selected?: boolean
  title?: string
  onActivate(): void
}) {
  const { onActivate } = props
  return (
    <div
      className="sp-item"
      role="option"
      aria-selected={props.selected ?? false}
      tabIndex={0}
      title={props.title}
      onClick={onActivate}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault()
          onActivate()
        }
      }}
    >
      <div className="sp-thumb">
        {props.thumb && (
          <img src={props.thumb} alt="" width={32} height={32} style={{ width: '100%', height: '100%', objectFit: 'cover' }} />
        )}
      </div>
      <div style={{ minWidth: 0 }}>
        <div className="sp-name">{props.name}</div>
        <div className="sp-meta">{props.meta}</div>
      </div>
      <span />
    </div>
  )
}

const dateOf = (t: number): string =>
  new Date(t).toLocaleDateString(undefined, { month: 'short', day: 'numeric', year: 'numeric' })

export function LibraryColumn() {
  const projectPath = useApp((s) => s.projectPath)
  const recent = useApp((s) => s.recent)
  const open = useApp((s) => s.libraryOpen)
  const toggleLibrary = useApp((s) => s.toggleLibrary)
  const newProject = useApp((s) => s.newProject)
  const openProject = useApp((s) => s.openProject)
  const openRecent = useApp((s) => s.openRecent)
  const loadRecent = useApp((s) => s.loadRecent)

  useEffect(() => {
    void loadRecent()
    // Ctrl+S saves, as everywhere else on Windows.
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
        e.preventDefault()
        void useApp.getState().saveProject()
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [loadRecent])

  const toggle = (
    <Button
      variant="ghost"
      icon={<IconPanel open={open} />}
      ariaLabel={open ? 'Collapse projects' : 'Expand projects'}
      title={open ? 'Collapse projects' : 'Expand projects'}
      onClick={toggleLibrary}
    />
  )

  return (
    <section className="sp-col sp-col--library">
      <header>
        <span className="sp-colhead sp-rail-hide">Projects</span>
        {toggle}
      </header>

      {/* Collapsed: the two actions as icon buttons. */}
      {/* Not sp-body: the column's .sp-body rule would outrank .sp-rail-only. */}
      <div className="sp-rail-only" style={{ flexDirection: 'column', alignItems: 'center', gap: 'var(--space-2)', padding: 'var(--space-2) 0' }}>
        <Button variant="ghost" icon={<IconPlus />} ariaLabel="New project" title="New project" onClick={newProject} />
        <Button
          variant="ghost"
          icon={<IconFolder />}
          ariaLabel="Open project"
          title="Open project…"
          onClick={() => void openProject()}
        />
      </div>

      <div className="sp-body sp-rail-hide" style={{ gap: 12 }}>
        <div className="sp-list" role="listbox" aria-label="Projects">
          {/* While the open project has never been saved, it is this row. */}
          <Row name="New project" meta="Start an empty one" selected={!projectPath} onActivate={newProject} />
          <Row name="Open project…" meta="A .scproj file" onActivate={() => void openProject()} />
        </div>

        <span className="sp-colhead">Recent</span>
        {recent.length === 0 ? (
          <div className="sp-meta" style={{ padding: 'var(--space-2)' }}>
            No saved projects yet.
          </div>
        ) : (
          <div className="sp-list" role="listbox" aria-label="Recent projects">
            {recent.map((r) => (
              <Row
                key={r.path}
                name={r.name}
                meta={dateOf(r.savedAt)}
                thumb={r.thumb}
                title={r.path}
                selected={r.path === projectPath}
                onActivate={() => void openRecent(r.path)}
              />
            ))}
          </div>
        )}
      </div>
    </section>
  )
}
