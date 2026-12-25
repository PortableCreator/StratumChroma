The bottom of the Image + Properties column (#150, #154): the selected layer's settings, under its picture. It replaces Edit mode's Image settings; nothing has to be opened to reach them.

## Anatomy
- **Header** (40px, `line` above and under it): "PROPERTIES · IMAGE B" in `column-header`.
- **Body** (12px padding, 12px gaps, scrolls):
  - **Placement grid** (label column 72px, `ink-muted` labels): Placement (Merge onto front, Back face, Not placed; Back face hidden in SVG mode), Opacity (`Slider` with its `value`), Mirror while on the back face.
  - **Transform** (two columns): X and Y in mm, Scale in %, Rotation in ° (`NumberField`), and Reset placement. For A only while a `Shape` is set.
  - Last, a `meta` line: "Clean-up, effects and transparent colors are in Edit pixels."
- A's Properties hold its transform only with a `Shape`; without one, the `meta` line alone, after "Image A holds the outline, so it stays in place."
- The image's clean-up sliders and transparent colors moved to the image editor (#76 E8, `ToolStrip`): Local contrast, Noise reduction, Sharpen, Flatten shading and Make a color transparent are its Effects, Edge smoothing, Straighten outlines, Detail and Minimum line width its Clean-up.

## Rules
- Every change is live and one undo step (a slider drag is one burst).
- Placing or unplacing renumbers the clusters, so it clears removals and overrides, as before.

## Consumer provides
the selected layer's settings, its colors, the mode, whether a `Shape` is set, and the setters.
