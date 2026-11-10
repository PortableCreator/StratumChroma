/**
 * Simple 1.5px stroke stand-ins, matching the previews in design/.
 * The design system calls for Segoe Fluent Icons on Windows; nothing is
 * bundled, so these are the fallbacks used everywhere.
 */

type IconProps = { className?: string }

const box = (children: React.ReactNode, props: IconProps) => (
  <svg viewBox="0 0 16 16" className={props.className} aria-hidden="true">
    {children}
  </svg>
)

export const IconImport = (p: IconProps) =>
  box(<path d="M8 2v8M4.5 6.5 8 10l3.5-3.5M3 13h10" />, p)

export const IconExport = (p: IconProps) =>
  box(<path d="M8 10V2M4.5 5.5 8 2l3.5 3.5M3 13h10" />, p)

export const IconLink = (p: IconProps) =>
  box(<path d="M6.5 9.5 9.5 6.5M7 4.5l1.2-1.2a2.5 2.5 0 0 1 3.5 3.5L10.5 8M9 11.5l-1.2 1.2a2.5 2.5 0 0 1-3.5-3.5L5.5 8" />, p)

/** Six dots: a drag handle (#79), filled rather than stroked. */
export const IconGrip = () => (
  <svg viewBox="0 0 10 16" aria-hidden="true">
    {[3, 8, 13].flatMap((y) => [<circle key={`a${y}`} cx="3" cy={y} r="1.3" />, <circle key={`b${y}`} cx="7" cy={y} r="1.3" />])}
  </svg>
)

export const IconFit = (p: IconProps) =>
  box(<path d="M2 6V2h4M10 2h4v4M14 10v4h-4M6 14H2v-4" />, p)

export const IconWarning = (p: IconProps) =>
  box(
    <>
      <path d="M8 2 15 14H1z" />
      <path d="M8 6.5v3.5M8 11.8v.4" />
    </>,
    p,
  )

export const IconCheck = (p: IconProps) =>
  box(
    <>
      <circle cx="8" cy="8" r="6" />
      <path d="m5.5 8 1.8 1.8L10.5 6.5" />
    </>,
    p,
  )

export const IconDanger = (p: IconProps) =>
  box(
    <>
      <circle cx="8" cy="8" r="6" />
      <path d="M8 5v4M8 10.8v.4" />
    </>,
    p,
  )

export const IconImage = (p: IconProps) =>
  box(
    <>
      <rect x="2" y="3" width="12" height="10" rx="1" />
      <path d="m2 10.5 3-2.5 3 2.5 2.5-2 3.5 3" />
      <circle cx="6" cy="6" r="1" />
    </>,
    p,
  )

export const IconTrash = (p: IconProps) =>
  box(<path d="M3 4h10M6.5 4V2.5h3V4M4.5 4l.6 9h5.8l.6-9M6.8 6.5v4M9.2 6.5v4" />, p)

export const IconSwap = (p: IconProps) =>
  box(<path d="M3 5.5h8M8.5 3 11 5.5 8.5 8M13 10.5H5M7.5 8 5 10.5 7.5 13" />, p)

export const IconLayers = (p: IconProps) =>
  box(<path d="m8 2 6 3-6 3-6-3zM2 8l6 3 6-3M2 11l6 3 6-3" />, p)

export const IconFolder = (p: IconProps) =>
  box(<path d="M2 4.5h4l1.2 1.5H14v6.5H2z" />, p)

export const IconUndo = (p: IconProps) => box(<path d="M3 6h7a3 3 0 0 1 0 6H6M5.5 3.5 3 6l2.5 2.5" />, p)

export const IconRedo = (p: IconProps) => box(<path d="M13 6H6a3 3 0 0 0 0 6h4M10.5 3.5 13 6l-2.5 2.5" />, p)

/** Make transparent: a square struck through. */
export const IconClear = (p: IconProps) => box(<><rect x="3" y="3" width="10" height="10" rx="1.5" /><path d="M3.5 12.5 12.5 3.5" /></>, p)

/** An eyedropper (#56): a pipette, tip at the bottom left. */
export const IconEyedropper = (p: IconProps) => box(<path d="M10 3.5l2.5 2.5M11.2 2.3a1.4 1.4 0 0 1 2 2L12 5.5 10.5 4zM10.5 4 4 10.5 3 13l2.5-1L12 5.5" />, p)

export const IconClose = (p: IconProps) => box(<path d="M4 4l8 8M12 4l-8 8" />, p)

export const IconPlus = (p: IconProps) => box(<path d="M8 3v10M3 8h10" />, p)

/** Collapse / expand a side panel: a panel edge with a chevron. */
export const IconPanel = (p: IconProps & { open: boolean }) =>
  box(<path d={p.open ? 'M2.5 2.5v11M10 5 7 8l3 3' : 'M2.5 2.5v11M7 5l3 3-3 3'} />, p)

/** Settings (#123): a gear, its teeth a dashed ring. */
export const IconSettings = (p: IconProps) =>
  box(
    <>
      <circle cx="8" cy="8" r="2.2" />
      <circle cx="8" cy="8" r="4.6" />
      <circle cx="8" cy="8" r="5.9" strokeWidth="2.2" strokeDasharray="2.1 2.53" />
    </>,
    p,
  )

export const IconHelp = (p: IconProps) =>
  box(
    <>
      <circle cx="8" cy="8" r="6.5" />
      <path d="M6.2 6.2a1.9 1.9 0 1 1 2.6 1.8c-.5.2-.8.6-.8 1.1v.4M8 11.6v.2" />
    </>,
    p,
  )
