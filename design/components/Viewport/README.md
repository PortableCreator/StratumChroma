Viewports show the work: the quantized images (column 3) and the 3D model (column 4).

## Image mode (column 3)
- The column header carries **Add image** (ghost `Button`, import icon) on the right. With two images it is disabled, and its tooltip says why: "A project holds two images. Remove one to add another." The empty state repeats it as a full button. Dropping a file anywhere still works.
- One `sp-vp sp-vp--grid` per image, stacked as rows: side A on top, side B below once it exists. Each row is a grid like the app's columns, split by 1px `line` gutters (`gap:1px` over a `line` background):
  - `sp-vp-head` (40px, `bg-100`, spans the row): the side's badge and file name in a pill (`sp-vp-name`), where the image goes (and its mirror) in `value` / `ink-muted`, and on the right **Edit** (a default `Button`; it reads **Done** while that image's settings are open under it) and fit. In edit mode the other row is hidden and the image's Image settings take a second row; a not-placed B reads "Preview only · Edit to place it", and its right pane **Not placed**.
  - Two `sp-vp-pane sp-vp--checker` cells side by side, each labelled top-left in `column-header` style: **Original** (the placed source) and **Result** (the image "as it will print", B already mirrored when it is on the back face). A merged B has no reduction of its own, so its right pane is labelled **As placed**; its colors are in A's result. The Result pane carries the zoom pill bottom-right.
  - There is no A | B switcher.
- **Rows are layers (#79), top of the list = front.** The added images are listed front first, and A, the base, is always the last row: it holds the outline and the size, so nothing goes under it; Make primary changes the base. Each image keeps its letter wherever it moves (B is always the first image added after A, L1). With three or more images, each added row's header starts with a grip (`sp-vp-grip`: a 16x24 ghost button with six `ink-faint` dots, `ink` on `bg-300` on hover, `cursor: grab`); dragging it moves the row, which dims (`sp-vp--dragging`, 50%), and the row it would land above shows a 4px `focus` line along its top (`sp-vp--drop`; A's row too, for just above the base). Alt+Up / Alt+Down on a focused row moves it one step, keeping focus; Image settings has **Bring to front** and **Send to back**. A move is one undo step and changes no color.
- Each row is selectable (`role="option"`, `aria-selected`): click the image, or press Enter. This is where an image is selected; nothing else selects one. The selected row reads as focused: its border turns `focus` and its name pill takes `side-a-soft`; unselected rows show a pointer. The selection decides which image the model view lets you move.
- A focused swatch fades every other color in the Result pane only, except while a swatch's eyedropper is armed (#56): then both panes show a crosshair and a click picks the color under it (the Result's row color exactly, the Original's pixel); see SwatchList. With Alt held, the pointer over either pane marks the row of the color under it and Alt + click arms that row's eyedropper (#56).
- **Loupe** (`sp-loupe`, #56): while an eyedropper is armed and the pointer is over a pane's picture, a 120px circle (`sp-loupe-zoom`, a 2px `focus` ring drawn as a box-shadow so the 120px stays the picture, on `canvas`, `shadow-flyout`) magnifies the pane's own pixels round the pointer, 13 cells across with no smoothing, the cell a click picks outlined black and white in the middle; under it a pill (`sp-loupe-hex`: `bg-200`, 1px `line`, 11px `font-mono`) reads the hex the click would pick, or **Clear**. It sits 16px plus one shown cell below right of the pointer, flipped left or up where it would leave the window (`loupeAt`), so it never hides the target. One element, `pointer-events: none`, display only: hidden off the picture, when the pointer leaves, and when the eyedropper disarms.
- `sp-shape-edge`: when a `Shape` owns the outline, its edge is drawn over side A as a 1px `side-a` line, in both panes, so the user can see what the shape crops away before exporting.
- `sp-gizmo`: the **placement box** for the selected image lies over its Result pane (As placed, for a merged B): the one place images are moved, scaled and rotated. See the Placement box section in `design/README.md`; the parts are `sp-gizmo-box`, `sp-gizmo-handle` (four corners, 8px squares), `sp-gizmo-rot` (a round handle on a stem beyond the top edge), and while a drag is snapped `sp-gizmo-guide` (a dashed `focus` line across the picture; a move has no label) and, for a scale snap, `sp-gizmo-label` (mono, centred under the box). `sp-gizmo--passive` lets clicks through while an eyedropper is armed or Alt is held.
- `sp-ruler` (#65, #81): with Rulers on, a 16px `bg-100` strip fixed along the top (`sp-ruler--top`, under the pane's label) and the left (`sp-ruler--left`) edge of each row's Result pane (not the Original), the whole pane long and meeting in a 16px `sp-ruler-corner`, inside an `sp-rulers` layer over the pane; they do not move with the picture, and their ticks run past the model into the pane's margin. `ink-muted` ticks and 9px mono labels in mm from the face's centre, a `focus` pointer mark (`sp-ruler-ptr`) and a `focus` triangle per guide (`sp-ruler-mark`; pressing it grabs the guide). The cursor says which way the guide moves: the top ruler and its vertical guides `col-resize`, the left ruler and its horizontal guides `row-resize`. `sp-vp-stage--rulers` makes room for them. Guides (`sp-ruler-guides`, the pane below and right of the rulers; `sp-ruler-guide`: a solid 1px `focus` line across it; `sp-ruler-hit`, a 7px transparent grab line) and, while one is dragged, `sp-ruler-value` (mono, "X 20.0 mm"); double-click opens `sp-ruler-input`, an `sp-field` in mm. Rulers and guides are `z-index: 1`, under `sp-gizmo` at 2. See Rulers and guides in `design/README.md`.

## Zoom and pan (#135, the #150 layout's face)
- The face (Model preview row 1) zooms from **Fit** to 8x the artwork's own pixels (1:1 is 100%), about the pointer for the wheel and pinch, about the centre for the slider and keys.
- **Zoom:** Ctrl + wheel, the trackpad pinch, Ctrl + `+` / `-`, or the zoom chip's slider (logarithmic, so Fit to 200% gets as much travel as 200% up). **Ctrl + 0**, a double-click on the picture's margin or the chip's **Fit** button returns to the fit.
- **Pan:** the wheel (Shift for sideways), a drag with the middle button, or Space + drag. The picture never leaves the face entirely: its edge stays at least 48px inside.
- **Zoom chip** (bottom right, 54px up like the transform chip, `bg-100`, 1px `line`, `radius-sm`): **Fit** (ghost), the slider (96px), the real percentage in `value` ("250%"; screen pixels per artwork pixel). Accessible name "Zoom", value text the percentage.
- Everything on the face follows: the placement box, the snap guides, the rulers' ticks (they stay pinned to the edges) and guides, the eyedropper's cell. Snap reach stays in screen pixels.
- The Image column's small pane stays fitted.

## SVG mode (column 4, #9)
- Header: **SVG preview**, the color count, close (×).
- `sp-vp sp-vp--checker` showing the saved SVG itself, fitted; footer pills: its size in mm, "one group per color".
- At the bottom: **Save SVG** (primary, one file with a group per color, `T1-3D5A80`…) and **Save one per color** (a folder of single-color files, for slicers that make one part per SVG).
- Rebuilt with every change while open; it is cheap next to a mesh, so there is no out-of-date state.

## Model mode (column 4)
- `sp-vp` on plain `canvas`. Orbit with left drag, pan with right drag, zoom with wheel. View presets Front | Back | Iso.
- Axis gizmo bottom-left (X `danger`-ish red, Y green, Z blue are the 3D convention, not UI status).
- A focused swatch fades every other color in the Result pane only.
- Footer pills: bounding size in mm and body count.
- **On demand (#26).** The model is built when asked for, not on every change, so image clean-up stays fast:
  - Header, right: the body count, then an **Auto-render** checkbox (off by default). On, every change rebuilds the model as it used to.
  - **Render model** is not in this viewport: while the model is open in 3D mode, the image preview's **Generate 3D model** button reads **Render model** (disabled, "The model is up to date", while it is), so there is one button for it.
  - No model yet: the empty state says "No model yet." alone.
  - Out of date (a change since the last render): the last model stays on screen and can still be orbited, dimmed to 45% opacity, with an `InlineNotice` in `warning` centred under the top bar: "Out of date." alone. The footer pills keep describing the model shown.
  - Export always writes an up-to-date model: when it is out of date, Export renders it first.
- The model is view only: images are placed on the image preview's Result pane, and a placement drag runs nothing until it ends (one run on release, and the model then only with Auto-render).

## Rules
- Viewports are the only `canvas` surfaces and the only `radius-lg` boxes inside columns.
- Overlay controls sit on `bg-100` so they read over any artwork.
- Fit to view on double-click and with the fit button.

- The placement box and the numeric placement fields are one value seen two ways; neither leads. A drag updates the fields live, not on release.
- The box follows its face's mirror, so a drag right moves the artwork right on screen even when the stored X runs the other way.

## Consumer provides
the image(s) or mesh, side, mirror axis, zoom, view preset, the shape edge mask, and the added image's placed box.
