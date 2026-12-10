The bottom of the Image + Properties column (#150, #154): the selected layer's settings, under its picture. It replaces Edit mode's Image settings; nothing has to be opened to reach them.

## Anatomy
- **Header** (40px, `line` above and under it): "PROPERTIES · IMAGE B" in `column-header`.
- **Body** (12px padding, 12px gaps, scrolls):
  - **Placement grid** (label column 72px, `ink-muted` labels): Placement (Merge onto front, Back face, Not placed; Back face hidden in SVG mode), Opacity (`Slider` with its `value`), Mirror while on the back face.
  - **Transform** (two columns): X and Y in mm, Scale in %, Rotation in ° (`NumberField`), and Reset placement. For A only while a `Shape` is set.
  - **Clean-up**, collapsible, closed by default; its summary names the current values ("Clean-up · Detail 50% · Edge 50%"): Local contrast, Noise reduction (with its Method), Sharpen, Flatten shading, Edge smoothing, Straighten outlines, Detail, Minimum line width.
  - **Transparent colors** (`line` rule above): the image's own colors as 22px chips. A cleared one is `aria-pressed` with a 2px `ink` border and the label "Bring back #101E30"; the others read "Make #33506C transparent". Then **Background only**. While the layer is not placed, a note in their place says why there are none.
- A's Properties hold its clean-up and transparent colors, and its transform only with a `Shape`.

## Rules
- Every change is live and one undo step (a slider drag is one burst).
- Placing or unplacing renumbers the clusters, so it clears removals and overrides, as before.

## Consumer provides
the selected layer's settings, its colors, the mode, whether a `Shape` is set, and the setters.
