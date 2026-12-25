The Model preview (#150, #153), flex 1 on `bg-000`: the consolidated face as it will print over the output, SVG or 3D. It replaces the four-column layout's Result panes and its separate SVG and model columns.

## Anatomy
- **Header** (40px, 12px gaps): "MODEL PREVIEW" in `column-header`; **Front | Back** (small `SegmentedControl`; Back only when the slab has a back face); on the right **Rulers** (checkbox, #65) and the color count (`value`, `ink-muted`).
- **Row 1, the face** (flex 1, 12px margins, checker, `line` border, `radius-lg`):
  - the rulers on the top and left edges (16px, `bg-100`, #65, #81) and their guides;
  - "RESULT · FRONT FACE" in `column-header` at the top left;
  - the whole face as it will print (every merged layer and the Shape's base), with the selected layer's placement box (#59): a 1px border in its side color, four 8px corner handles, a rotation handle on a 17px stem; snapping, and Alt to place freely, as before;
  - `caption` chips 54px up: the selected layer's transform ("B  X 14.0  Y 0.0 mm · 100%") at the bottom left, the zoom at the bottom right;
  - the **bottom bar** (44px, `bg-100`, `line` above): **3D model | SVG** (the active segment on `side-a`; 3D model, the default in the Java build, first), **Auto-render**, the **Notice** while row 2 is closed (#235), then the one primary button, **Generate SVG** in SVG mode or **Render model** in 3D (disabled while up to date, #26).
- **Row 2, the output** (40% of the column's height, at least 240px, so it grows with the window; 12px margins, `bg-100`, `line` border, `radius-lg`): hidden until **Generate SVG** / **Render model** opens it (as column 4 was), closed by its ×; a new base image closes it too.
  - header (40px): the output's name ("3D model" or "SVG"), its state (`role="status"`: "Rendering…", "Out of date."), then × (close);
  - body on `canvas`: the SVG on the checker, or the model with **Front | Back | Iso** at the top left, its size ("80 × 26.6 × 3.0 mm") at the bottom left and the body count at the bottom right, in `caption` chips;
  - foot (44px min, `bg-100`, `line` above): the **Notice** (`InlineNotice`, only while there is one: what the last action did, "Done." / "Heads up." / "Failed." and its sentence, with **Show in folder** after a save or an export), then on the right the saves: **Save STL** and **Save 3MF** (primary), or **Save one per color** and **Save SVG** (primary). The notice shares the saves' box so nothing moves when it comes and goes. While row 2 is closed the notice (Save project's) sits in row 1's bottom bar instead, after Auto-render, for the same reason: under the face it pushed the face up and down (#235). Model settings has no status.

## States
- No 3D graphics (#182): where the system can't draw 3D (software rendering: a VM, Remote Desktop, a blocklisted driver), row 2's body holds a `warning` `InlineNotice` in place of the model: "**3D preview unavailable.** This computer's graphics can't draw the model here. Save 3MF and Save STL still work." The size and body chips stay. Render model still builds the model, so the chips and the saves follow it.
- Rendering: a 2px `side-a` bar sweeps along row 2's header and the model turns slowly; both stop under `prefers-reduced-motion`. When the render lands the model eases back to its orbit over `motion-move`, the short way round, rather than snapping (#235). Front / Back / Iso and the double-click reset move the view there over `motion-move` too; a drag or the wheel takes over at once. Under reduced motion both land at once.
- Recomputing (#230): the same bar sweeps along the Model preview header's bottom edge while the picture is recomputed: an image run, or a freshly loaded A's Max colors suggestion (#68) still to land. It shows once the recompute has lasted 150ms (`DEBOUNCE_MS`), so a fast run doesn't flicker, and not for the model's build or the SVG's trace, which are row 2's (row 2 shows "Rendering…" and its sweep for both; with Auto-render on, a run builds the model too, so row 2's stand for the whole run). Under `prefers-reduced-motion` it holds still at the header's left, a third of its width.
- Loading: between an import and its first picture, row 1 holds "Reading the image…" (`body`, `ink-muted`) in place of the empty state.
- Stale: the last result stays, dimmed, with "Out of date."
- No image: row 1 holds the empty state (Add image, Use a sample image); row 2 is hidden.

## Consumer provides
the face picture and its geometry, the selected layer's box and transform, the guides, the mode, Auto-render, the built model or SVG and its state, and the callbacks.
