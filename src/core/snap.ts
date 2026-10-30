/** Smart guides for the placement gizmo (#59): pure math on the face plane in mm. */

/** A snap target on one axis: a line at `at` mm, and what it is. */
export interface SnapLine {
  at: number
  name: string
}

/** An axis-aligned box on the face, in mm. */
export interface Box {
  x0: number
  x1: number
  y0: number
  y1: number
}

export interface AxisSnap {
  /** move the box by this much to land on the line */
  d: number
  line: SnapLine
}

/** The nearest of the box's middle, start and end to a target line, within
 *  `tol` mm; null when nothing is that close. Ties go to the first: the
 *  middle, then the earlier line (a box filling the face is "centered"). */
export function snapAxis(lo: number, hi: number, lines: SnapLine[], tol: number): AxisSnap | null {
  let best: AxisSnap | null = null
  for (const v of [(lo + hi) / 2, lo, hi])
    for (const line of lines) {
      const d = line.at - v
      if (Math.abs(d) <= tol && (!best || Math.abs(d) < Math.abs(best.d) - 1e-6)) best = { d, line }
    }
  return best
}

export function snapBox(box: Box, xs: SnapLine[], ys: SnapLine[], tol: number) {
  return { x: snapAxis(box.x0, box.x1, xs, tol), y: snapAxis(box.y0, box.y1, ys, tol) }
}

/** The start, middle and end of a box as targets. */
export function boxLines(lo: number, hi: number, name: string): SnapLine[] {
  return [
    { at: lo, name: `${name} edge` },
    { at: (lo + hi) / 2, name: `${name} center` },
    { at: hi, name: `${name} edge` },
  ]
}

/** Rotation in 15° steps, when within `tolDeg` of one. */
export function snapAngle(deg: number, tolDeg = 3): number {
  const s = Math.round(deg / 15) * 15
  return Math.abs(s - deg) <= tolDeg ? s : deg
}
