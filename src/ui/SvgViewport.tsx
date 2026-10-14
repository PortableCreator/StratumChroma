import { useEffect, useMemo } from 'react'
import { svgDocument } from '../core/svg'
import { IconClose, IconExport, IconImage } from './Icons'
import { Button } from './primitives'
import { useApp } from '../state/store'

/** Column 4 in SVG mode (#9): the color-separated SVG as it will be saved,
 *  rebuilt with every run while open, and its Save buttons. */
export function SvgViewport() {
  const svg = useApp((s) => s.svg)
  const running = useApp((s) => s.running)
  const closeOutput = useApp((s) => s.closeOutput)
  const exportSvg = useApp((s) => s.exportSvg)
  const exportSvgFiles = useApp((s) => s.exportSvgFiles)

  // The saved file itself, shown as an image: what you see is what the slicer gets.
  const url = useMemo(
    () => (svg ? URL.createObjectURL(new Blob([svgDocument(svg)], { type: 'image/svg+xml' })) : null),
    [svg],
  )
  useEffect(() => () => void (url && URL.revokeObjectURL(url)), [url])

  const heightMm = svg ? (svg.widthMm * svg.height) / svg.width : 0

  return (
    <section className="sp-col sp-col--preview">
      <header>
        <span className="sp-colhead">SVG preview</span>
        <span className="sp-row" style={{ gap: 'var(--space-3)', flexWrap: 'nowrap' }}>
          <span className="sp-value" style={{ color: 'var(--ink-muted)' }}>
            {svg ? `${svg.groups.length} colors` : ''}
          </span>
          <Button variant="ghost" icon={<IconClose />} ariaLabel="Close the SVG preview" title="Close the SVG preview" onClick={closeOutput} />
        </span>
      </header>

      <div className="sp-body">
        <div className="sp-vp sp-vp--checker" style={{ flex: 1 }}>
          {url ? (
            <>
              <div className="sp-vp-stage sp-vp-stage--one">
                <div className="sp-vp-face">
                  <img src={url} alt="The color-separated SVG" style={{ width: '100%', height: '100%', objectFit: 'contain' }} />
                </div>
              </div>
              <div className="sp-vp-foot">
                <span className="sp-pill">
                  {svg!.widthMm.toFixed(1)} × {heightMm.toFixed(1)} mm
                </span>
                <span className="sp-pill">one group per color</span>
              </div>
            </>
          ) : (
            <div className="sp-empty">
              <IconImage />
              <div>Tracing the SVG…</div>
            </div>
          )}
        </div>
        <div className="sp-row" style={{ gap: 'var(--space-2)', flex: '0 0 auto' }}>
          <Button variant="primary" icon={<IconExport />} disabled={!svg || running} onClick={() => void exportSvg()}>
            Save SVG
          </Button>
          <Button
            disabled={!svg || running}
            onClick={() => void exportSvgFiles()}
            title="One file per color into a folder, for a slicer that makes one part per SVG"
          >
            Save one per color
          </Button>
        </div>
      </div>
    </section>
  )
}
