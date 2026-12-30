Viewports show the work: the face as it will print (Model preview row 1) and the output under it, the SVG or the 3D model (row 2).

## The face (Model preview row 1)
The face is where images are placed; its frame, header and bottom bar are in `ModelPreview`, the layer rows in `LayerPanel`, and the Image column's read-only Original / As placed in `ImageColumn`.
- A hovered palette row fades every other color on the face (#42), except while a swatch's eyedropper is armed (#56): then the face and the Image column's picture show a crosshair and a click picks the color under it (the face's row color exactly, the picture's pixel); see SwatchList. With Alt held, the pointer over either marks the row of the color under it and Alt + click arms that row's eyedropper (#56).
- **Loupe** (`sp-loupe`, #56; not in the app yet, #57): while an eyedropper is armed and the pointer is over a pane's picture, a 120px circle (`sp-loupe-zoom`, a 2px `focus` ring drawn as a box-shadow so the 120px stays the picture, on `canvas`, `shadow-flyout`) magnifies the picture's own pixels round the pointer, 13 cells across with no smoothing, the cell a click picks outlined black and white in the middle; under it a pill (`sp-loupe-hex`: `bg-200`, 1px `line`, 11px `font-mono`) reads the hex the click would pick, or **Clear**. It sits 16px plus one shown cell below right of the pointer, flipped left or up where it would leave the window (`loupeAt`), so it never hides the target. One element, `pointer-events: none`, display only: hidden off the picture, when the pointer leaves, and when the eyedropper disarms.
- `sp-gizmo`: the **placement box** for the selected image lies over the face: the one place images are moved, scaled and rotated. See the Placement box section in `design/README.md`; the parts are `sp-gizmo-box`, `sp-gizmo-handle` (four corners, 8px squares), `sp-gizmo-rot` (a round handle on a stem beyond the top edge), and while a drag is snapped `sp-gizmo-guide` (a dashed `focus` line across the face; a move has no label) and, for a scale snap, `sp-gizmo-label` (mono, centred under the box). `sp-gizmo--passive` lets clicks through while an eyedropper is armed or Alt is held.
- `sp-ruler` (#65, #81): with Rulers on, a 16px `bg-100` strip fixed along the top (`sp-ruler--top`, under the pane's label) and the left (`sp-ruler--left`) edge of the face (not the Image column), the whole face long and meeting in a 16px `sp-ruler-corner`, inside an `sp-rulers` layer over it; they do not move with the picture, and their ticks run past the model into the face's margin. `ink-muted` ticks and 9px mono labels in mm from the face's centre, a `focus` pointer mark (`sp-ruler-ptr`) and a `focus` triangle per guide (`sp-ruler-mark`; pressing it grabs the guide). The cursor says which way the guide moves: the top ruler and its vertical guides `col-resize`, the left ruler and its horizontal guides `row-resize`. `sp-vp-stage--rulers` makes room for them. Guides (`sp-ruler-guides`, the face below and right of the rulers; `sp-ruler-guide`: a solid 1px `focus` line across it; `sp-ruler-hit`, a 7px transparent grab line) and, while one is dragged, `sp-ruler-value` (mono, "X 20.0 mm"); double-click opens `sp-ruler-input`, an `sp-field` in mm. Rulers and guides are `z-index: 1`, under `sp-gizmo` at 2. See Rulers and guides in `design/README.md`.

## Zoom and pan (#135, the #150 layout's face)
- The face (Model preview row 1) zooms from **Fit** to 8x the artwork's own pixels (1:1 is 100%), about the pointer for the wheel and pinch, about the centre for the slider and keys.
- **Zoom:** Ctrl + wheel, the trackpad pinch, Ctrl + `+` / `-`, or the zoom chip's slider (logarithmic, so Fit to 200% gets as much travel as 200% up). **Ctrl + 0**, a double-click on the picture's margin or the chip's **Fit** button returns to the fit.
- **Pan:** the wheel (Shift for sideways), a drag with the middle button, or Space + drag. The picture never leaves the face entirely: its edge stays at least 48px inside.
- **Zoom chip** (bottom right, 54px up like the transform chip, `bg-100`, 1px `line`, `radius-sm`): **Fit** (ghost), the slider (96px), the real percentage in `value` ("250%"; screen pixels per artwork pixel). Accessible name "Zoom", value text the percentage.
- Everything on the face follows: the placement box, the snap guides, the rulers' ticks (they stay pinned to the edges) and guides, the eyedropper's cell. Snap reach stays in screen pixels.
- The Image column's small pane stays fitted.

## SVG mode (row 2, #9)
- Header: **SVG preview**, the color count, close (×).
- `sp-vp sp-vp--checker` showing the saved SVG itself, fitted; footer pills: its size in mm, "one group per color".
- At the bottom: **Save SVG** (primary, one file with a group per color, `T1-3D5A80`…) and **Save one per color** (a folder of single-color files, for slicers that make one part per SVG).
- Traced again after every run while open; it is cheap next to a mesh, so there is no out-of-date state. Closed, nothing is traced (#229).

## Model mode (row 2)
- `sp-vp` on plain `canvas`. Orbit with left drag, pan with right drag, zoom with wheel. View presets Front | Back | Iso.
- Axis gizmo bottom-left (X `danger`-ish red, Y green, Z blue are the 3D convention, not UI status).
- Footer pills: bounding size in mm and body count.
- **On demand (#26).** The model is built when asked for, not on every change, so image clean-up stays fast:
  - **Auto-render** (off by default) and **Render model** are in the face's bottom bar, not in this viewport (`ModelPreview`): Auto-render on, every change rebuilds the model; Render model is disabled while the model is up to date, so there is one button for it.
  - No model yet: the empty state says "No model yet." alone.
  - Out of date (a change since the last render): the last model stays on screen and can still be orbited, dimmed to 45% opacity, with an `InlineNotice` in `warning` centred under the top bar: "Out of date." alone. The footer pills keep describing the model shown.
  - Export always writes an up-to-date model: when it is out of date, Export renders it first.
- The model is view only: images are placed on the face, and a placement drag runs nothing until it ends (one run on release, and the model then only with Auto-render).

## Rules
- Viewports are the only `canvas` surfaces and the only `radius-lg` boxes inside columns.
- Overlay controls sit on `bg-100` so they read over any artwork.
- Fit to view on double-click and with the fit button.

- The placement box and the numeric placement fields are one value seen two ways; neither leads. A drag updates the fields live, not on release.
- The box follows its face's mirror, so a drag right moves the artwork right on screen even when the stored X runs the other way.

## Consumer provides
the image(s) or mesh, side, mirror axis, zoom, view preset, the shape edge mask, and the added image's placed box.
