Viewports show the work: the quantized images (column 3) and the 3D model (column 4).

## Image mode (column 3)
- The column header carries **Add image** (ghost `Button`, import icon) on the right. With two images it is disabled, and its tooltip says why: "A project holds two images. Remove one to add another." The empty state repeats it as a full button. Dropping a file anywhere still works.
- One `sp-vp sp-vp--grid` per image, stacked as rows: side A on top, side B below once it exists. Each row is a grid like the app's columns, split by 1px `line` gutters (`gap:1px` over a `line` background):
  - `sp-vp-head` (40px, `bg-100`, spans the row): the side's badge and file name in a pill (`sp-vp-name`), where the image goes (and its mirror) in `value` / `ink-muted`, and on the right **Edit** (a default `Button`; it reads **Done** while that image's settings are open under it) and fit. In edit mode the other row is hidden and the image's Image settings take a second row; a not-placed B reads "Preview only · Edit to place it", and its right pane **Not placed**.
  - Two `sp-vp-pane sp-vp--checker` cells side by side, each labelled top-left in `column-header` style: **Original** (the placed source) and **Result** (the image "as it will print", B already mirrored when it is on the back face). A merged B has no reduction of its own, so its right pane is labelled **As placed**; its colors are in A's result. The Result pane carries the zoom pill bottom-right.
  - There is no A | B switcher.
- Each row is selectable (`role="option"`, `aria-selected`): click the image, or press Enter. This is where an image is selected; nothing else selects one. The selected row reads as focused: its border turns `focus` and its name pill takes `side-a-soft`; unselected rows show a pointer. The selection decides which image the model view lets you move.
- A focused swatch fades every other color in the Result pane only.
- `sp-shape-edge`: when a `Shape` owns the outline, its edge is drawn over side A as a 1px `side-a` line, in both panes, so the user can see what the shape crops away before exporting.
- No placement gizmo here: images are placed on the model (below), or with the transform fields in Image settings while the model view is closed.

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
  - No model yet: the empty state says "No model yet." with a primary **Render model** `Button`.
  - Out of date (a change since the last render): the last model stays on screen and can still be orbited, dimmed to 45% opacity, with an `InlineNotice` in `warning` centred under the top bar: "Out of date." and a **Render model** `Button` beside it. The footer pills keep describing the model shown.
  - Export always writes an up-to-date model: when it is out of date, Export renders it first.
  - Dragging the placement gizmo renders live (draft quality) and leaves the model up to date on release, since the user is looking at the model.
- `sp-gizmo`: the placement gizmo for the **selected** image, lying on the face it lands on and shown while that face points at the camera. Side A is the base and holds the shape, so with A selected there is no gizmo; a pill in the top bar says "A holds the shape. Select B to move it." See the Placement rule and the Transform gizmo section in `design/README.md` for what it does; the parts are `sp-gizmo-box` (a perspective quad), `sp-gizmo-handle` (four corners, 8px squares in screen space), and `sp-gizmo-rot` (a round handle on a stem beyond the top edge).

## Rules
- Viewports are the only `canvas` surfaces and the only `radius-lg` boxes inside columns.
- Overlay controls sit on `bg-100` so they read over any artwork.
- Fit to view on double-click and with the fit button.

- The gizmo and the numeric placement fields are one value seen two ways; neither leads. A drag updates the fields live, not on release.
- A drag is cast onto the face's plane, so it is exact in millimetres at any zoom or orbit.
- The gizmo follows its face's mirror, so a drag right moves the artwork right on screen even when the stored X runs the other way.

## Consumer provides
the image(s) or mesh, side, mirror axis, zoom, view preset, the shape edge mask, and the added image's placed box.
