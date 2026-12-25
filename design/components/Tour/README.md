A short guided tour (#62): one step at a time, a dimmed window with a cut-out over the step's target and a callout beside it. Shown on the first launch and again from **Take the tour** in the title bar's Settings flyout (#123).

## Parts
- `sp-tour`: the layer, fixed over the window. It never takes a click itself (`pointer-events: none`), so the app works the same under it; only the callout does.
- `sp-tour-spot`: the cut-out, a box round the target (4px larger each side, `radius-md`) with a 2px `focus` ring; everything outside it is dimmed by its own shadow (`rgba(0,0,0,.55)`). `aria-hidden`.
- `sp-tour-card`: the callout, 320px, `bg-200`, 1px `line-strong`, `radius-lg`, `shadow-flyout`, `space-4` padding. Beside the cut-out where it fits (below, else above, else to the side), never off the window. `role="dialog"`, `aria-modal="false"` (the app stays usable, and a screen reader can leave it), labelled by its title.
  - `sp-tour-title`: 14px `display` 600.
  - Body: one or two plain sentences in `ink`.
  - `sp-tour-foot`: the step count ("3 of 9", `value` style, `ink-muted`) on the left; **Skip tour** (ghost), **Back** and **Next** (primary; **Done** on the last step) on the right.

## Behaviour
- Focus moves into the callout (onto Next) when it opens and on every step, and goes back to where it was when the tour ends.
- On a step change the cut-out glides from the last target to the next over `motion-move` (150ms ease-out, #235); the callout goes straight to its new place. At once under reduced motion.
- Esc skips; ← and → step back and on. Tab stays free: the callout is not a focus trap.
- Targets are found by `data-tour="…"` attributes, never class names. A step whose target is not on screen (no image yet, an image row in Edit mode, the model column closed) is skipped. Each step scrolls its target into view.
- The first step offers **Use a sample image** while no image is loaded, so the image steps have something to point at; the sample is the app icon in flat colors (`java/chroma-app/icons/sample.svg`: eleven solid colors, no gradients or shading, so it reduces cleanly), never a user's or a ChessKids image.
- Finishing or skipping is remembered (the app's preferences), so the tour does not come back until **Take the tour** starts it.

## Copy
The #150 layout (the JavaFX app). Each step's target is in brackets.
1. **Add an image.** [Add image, in the Layers header] Click Add image, or drop a PNG, JPG or WebP anywhere on the window; pick several at once. A is the base, and B, C and the rest are layers over it.
2. **Layers.** [the layer list] Front first, with A locked at the bottom. The eye places or hides a layer, the grip reorders it, and the bar below brings it to the front or sends it back, makes it primary or removes it.
3. **The face.** [Model preview, row 1] The whole face as it will print. Drag an added layer's box (or A's, on a Shape) to move it, a corner to scale it and the top handle to rotate it; it snaps to the center and edges (hold Alt to place freely).
4. **Colors.** [Max colors] Max colors is the most filaments the print uses. It is set from the image when you load it: the sample has 11 colors, so it starts at 11. Merge similar joins near shades, so noise does not take a filament.
5. **The palette.** [the palette] One row per color and filament. Point at a row for its × (removes the color) and eyedropper (copies an exact color from the image); colors set to the same hex become one.
6. **Properties.** [Properties] Where an added layer goes (merged onto the front, the back face or not placed), its opacity or mirror, and its position, size and rotation. A holds the outline and stays put unless a Shape is set.
7. **Edit pixels.** [Edit pixels, under the image] Opens the selected image in the image editor: paint, fill, select and move its pixels, apply effects and set its clean-up. Done keeps it all as one step you can undo.
8. **Make it.** [the face's bottom bar] Choose SVG or 3D model, then Generate SVG or Render model (or tick Auto-render); Save is on the output below.
9. **Undo and projects.** [Undo and Redo] Undo and Redo are here (Ctrl+Z, Ctrl+Y). Save project (Ctrl+S) keeps every image and setting in one .scproj file; recent projects are in the Projects rail, and the gear brings this tour back.
