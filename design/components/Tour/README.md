A short guided tour (#62): one step at a time, a dimmed window with a cut-out over the step's target and a callout beside it. Shown on the first launch and again from **Take the tour** in the title bar's Settings flyout (#123).

## Parts
- `sp-tour`: the layer, fixed over the window. It never takes a click itself (`pointer-events: none`), so the app works the same under it; only the callout does.
- `sp-tour-spot`: the cut-out, a box round the target (4px larger each side, `radius-md`) with a 2px `focus` ring; everything outside it is dimmed by its own shadow (`rgba(0,0,0,.55)`). `aria-hidden`.
- `sp-tour-card`: the callout, 320px, `bg-200`, 1px `line-strong`, `radius-lg`, `shadow-flyout`, `space-4` padding. Beside the cut-out where it fits (below, else above, else to the side), never off the window. `role="dialog"`, `aria-modal="false"` (the app stays usable, and a screen reader can leave it), labelled by its title.
  - `sp-tour-title`: 14px `display` 600.
  - Body: one or two plain sentences in `ink`.
  - `sp-tour-foot`: the step count ("3 of 8", `value` style, `ink-muted`) on the left; **Skip tour** (ghost), **Back** and **Next** (primary; **Done** on the last step) on the right.

## Behaviour
- Focus moves into the callout (onto Next) when it opens and on every step, and goes back to where it was when the tour ends.
- Esc skips; ← and → step back and on. Tab stays free: the callout is not a focus trap.
- Targets are found by `data-tour="…"` attributes, never class names. A step whose target is not on screen (no image yet, an image row in Edit mode, the model column closed) is skipped. Each step scrolls its target into view.
- The first step offers **Use a sample image** while no image is loaded, so the image steps have something to point at; the sample is the app icon in flat colors (`src/assets/sample.svg`: eleven solid colors, no gradients or shading, so it reduces cleanly), never a user's or a ChessKids image.
- Finishing or skipping is remembered (`localStorage`, in the app's userData), so the tour does not come back until **Take the tour** starts it.

## Copy
1. **Add an image.** Click Add image, or drop a PNG, JPG or WebP anywhere on the window. A project holds two images, A and B.
2. **Original and Result.** Each image shows what you loaded and what will print. Drag the box on the Result to move, scale or rotate it: it snaps to the center and edges (hold Alt to place freely). Edit opens the image's own clean-up.
3. **Colors.** Max colors is the most filaments the print uses. It is set from the image when you load it: the sample has 11 colors, so it starts at 11. Merge similar joins near shades, so noise does not take a filament.
4. **The palette.** One row per color and filament. × removes a color, the drop makes it transparent, and the eyedropper copies an exact color from the image; colors set to the same hex become one.
5. **Image settings.** Edit holds the clean-up sliders and Transparent colors. Background only clears a transparent color only where it reaches the image's edge, so pick a transparent color first.
6. **Shape.** A shape is a solid base in its own color, with an optional ring hole. Image A then sits on it and moves like image B.
7. **Make it.** Choose SVG or 3D model, then Generate: the preview opens on the right with Save. With the model open the button reads Render model.
8. **Undo and projects.** Undo and Redo are here (Ctrl+Z, Ctrl+Y). Save project keeps both images and every setting in one .scproj file; recent projects are in the Projects rail.
