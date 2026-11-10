StratumChroma is a Windows desktop tool that turns an image (PNG first) into a multicolor 3MF: it quantizes the picture into a few flat colors, one body per color, ready for a multi-material slicer. A second image can be merged onto the same face or placed on the mirrored back face, and a depth mode builds HueForge-style layered relief for single-color printers. The interface is a quiet workbench; the user's artwork and model are the only loud things on screen.

The system is named StratumChroma, after the sibling Stratum project.

## Layout: four columns, left to right

The window is the `AppShell`: a `titlebar-h` title bar, then four columns separated by `line` hairlines, flowing in the order of the work.

| # | Column | Width | Holds |
| --- | --- | --- | --- |
| 1 | Projects | `col-library`, collapsible | Projects only (`ProjectList`): New project, Open project, recent projects. Collapsed to a 48px icon rail by default |
| 2 | Model settings | `col-settings`, scrolls | Max colors and Merge similar (`Slider`), the palette (`SwatchList`), Depth (`DepthStack`), the outline `Shape`, model size (`NumberField`), Mesh grid, then Save project |
| 3 | Image preview(s) | flex 1 | **Add image** in the column header (and in the empty state); `Viewport` in image mode, one per image, stacked as rows: side A on top, side B under it, each with **Edit** in its header bar. In edit mode only that image's row shows, with its Image settings under it. No tabs. At the bottom, the export bar: an **SVG | 3D model** `SegmentedControl` (what the project makes; SVG is the default) and **Generate SVG** / **Generate 3D model** (primary), which opens column 4 |
| 4 | SVG preview or Model preview | 2fr, **hidden until Generate** | By the mode. **SVG:** the saved file itself on the checker, size in mm; at the bottom **Save SVG** (primary) and **Save one per color** (into a folder). **3D:** `Viewport` in model mode: orbitable 3D result, view only (images are placed on the Result pane); header: body count, **Auto-render**; at the bottom **Save 3MF** (primary) and **Save STL**. Both have a close (×) in the header. Closing it hides the column and column 3 takes its width; nothing 3D runs while it is hidden |

- **SVG mode hides what only a mesh has** (#9): Depth, Thickness, Blank back face, and Back face in B's placement. Hidden, not disabled: they do not exist in that output, and the 3D model switch is right there to bring them back. A B on the back face is out of the SVG (treated as not placed) until 3D mode.
- Columns 1 and 2 sit on `bg-100`; columns 3 and 4 put a `canvas` viewport inside `bg-100` chrome with `space-3` padding.
- Every column starts with a header in `column-header` style, uppercase, `ink-muted`, 40px tall, with a `line` rule under it.
- Settings in column 2 are grouped by a `column-header` subheading and separated by `space-4`. Order is fixed: Max colors and Merge similar (both images print from one palette, so they are shared), the palette, Depth, Shape, Size, Mesh grid, then Save project and Export pinned to the column's bottom. Shape sits with Size because both describe the model's outline rather than its colors.
- **Edit mode.** An image's own settings open with **Edit** on its row in column 3. The column then shows only that image's row, with its Image settings in a second row under it: the clean-up sliders (Local contrast, Noise reduction, Sharpen, Flatten shading, Edge smoothing, Straighten outlines, Detail, Minimum line width); for side B where it goes, its mirror and transform; for side A on a `Shape`, its transform (X, Y, Scale, Rotation and Reset placement, as B's); then Make primary and Remove. The groups sit side by side, on `bg-100` inside a `line` border, `space-3` padding, at most half the column's height. The row's button reads **Done** while it is open and brings the other row back. No column changes width.
- **Adding an image does not place it.** A new side B is **Not placed**: it shows as a row in column 3 only, is not on the model and takes no palette color, until the user chooses Merge onto front or Back face in its Image settings. The exception is a `Shape`: there the base is the shape, so a new B starts on the front (Merge onto front).
- Column 1 is collapsible and starts collapsed: a 48px icon rail with expand, New project and Open project. Its header toggles it. Below 1280px window width it is always the rail. Never collapse the settings or either preview. Minimum window is `window-min`.

## Side A and side B

Two images, two colors, used everywhere they appear:

- `side-a` (orange) is the primary image and the front face. It is also the primary-action color, because Export acts on side A's project.
- `side-b` (blue) is the secondary image, whether merged onto the front or mirrored onto the back.
- Mark each image with a letter badge, "A" or "B", on `side-a-soft` / `side-b-soft`. Never identify a side by color alone.
- **More layers (#74).** Images added after B are C, D, … in layer order, up to H. Their badge is neutral (`sp-badge--n`: `bg-300` with a `line-strong` edge), and their controls use the `side-b` tint like B's: every added image is a secondary one. A row, its Image settings and its placement box name the image by its letter.
- The user's extracted palette is data, never tokens. Never tint UI with a swatch color.

## Depth rule: single side only

Depth (layered relief) is only allowed on the front face. When a secondary image is set to the back face, disable the Depth group and show an `InlineNotice` in `warning` that says why: "Depth works on one face only, so no detail ends up floating. Switch side B to Merge to use depth." Do not hide the group; a disabled control with a reason beats a missing one.

## Outline rule: one silhouette owns every face

The base holds the shape: side A's PNG alpha, a `Shape`, or an imported mesh. A `Shape` overrides the image: it is a solid base in its own **Base color**, and side A is a facepaint on its front like any added image, fitted inside it by default (Contain) and movable with its own transform. Image A's clear areas, Contain's bars and colors made transparent show the base color; only the ring hole is open. Every image after the base is a facepaint: it never grows or shrinks the outline, it can be moved, and it is clipped to the outline. Wherever it leaves the inside of the outline clear, that area is filled with one solid color instead of becoming a hole: the added image's own base color (its most common color) unless the user picks another. Picking is a checkbox, "Choose the back color": unticked shows the automatic color as a chip with "Auto: image B's base color" (or "Auto: the most used color" for a one-color logo, which has no base; "Auto: the base color" on a `Shape`); ticked shows the palette chips, and the chosen color fills every part B leaves clear — all of the back around a logo on transparency. Moving an added image never changes the palette or that fill; the colors come from the images, not from where they sit. This is printability, not taste: a front half carrying material the back half lacks would be hanging in the air.

Say so where the user can see it, in `meta` under the control that would otherwise look broken — "Side A's transparency cuts the outline for both faces, so a flip design shares one silhouette." (on a `Shape`: "The Shape is the outline for both faces.")

**Base color.** The `Shape` group has a Base color row: the palette's chips and one custom chip that opens a color picker, then the hex; default white. Its `meta` reads "The shape is a solid base in this color; images are painted on its front. A base color not in the images adds one filament." A base within Merge similar of a color on screen is that color, so no filament is added; otherwise it is one more swatch, marked **Base** (see `SwatchList`), and Max colors + 1 filaments can print. Contain's segment title is "Fit inside; the base shows round it". Changing the base color keeps removals and overrides; it renumbers nothing. In Depth the base is always the bottom band.

## Resolution rule: the grid shapes the mesh, never the picture

The image view always shows the artwork at its own resolution (up to 2560 px on the longest edge), reduced to the same palette the mesh uses. The `Mesh grid` decides only the mesh: a `Slider` from 128 to 2048 px, Coarse to Fine, whose readout gives both the grid and the cell it cuts, e.g. `1024 px · 0.18 mm`. It is real for every image: a small image is scaled up smoothly to reach it. Outlines are traced and their stair corners cut to diagonals, so the printer follows slopes, not steps; a finer grid makes the remaining straight runs shorter. Detail is measured in mm² on the model, so it means the same at both resolutions.

## Placement rule: an added image is decoration, and decoration can be placed

An added image carries its own position, scale and rotation in millimetres over the base. Two exceptions, both stated rather than hidden:

- **The base's reverse is locked.** When an added image's own silhouette is a mirror of the base's outline, it is not decoration — it is the other side of the same object. It goes on the back face automatically, with the mirror that registers it, in `Auto`: the placement, mirror and transform controls are disabled (never hidden) with the reason shown, and it cannot be moved. Whatever numbers were last set are kept. The lock is derived from the shapes every run, so swapping the image releases it. There is no override. An image with no transparency of its own never counts, since a rectangle is its own mirror.
- **An imported mesh takes skins only.** When the base is an imported mesh rather than an image, every image is a skin projected onto it; Merge and Back face do not apply and the placement dropdown shows `Skin` alone, disabled.

## Placement box

On the selected image's **Result** pane in the image preview (As placed, for a merged B): the one place images are moved, in either mode. The model and SVG previews only show the result. The box is drawn flat over the picture, in the face's own millimetres, and follows the face's mirror, so a back-face B's box sits on the artwork as the pane shows it.

- A 1px `side-b` outline around the image's placed box, with four 8px square corner handles and one round rotation handle on a short stem beyond the top edge. Handles are `bg-100` filled with a `side-b` edge so they read over any artwork.
- Only the selected image has a box, handles included; with one image it is always selected, so its handles always show.
- Left-drag the box to move, a corner to scale uniformly, the stem to rotate. The numeric fields and the box are one value seen two ways and must never disagree.
- It belongs to the selected image, chosen by clicking that image's row. Side A holds the outline and is not moved, so without a `Shape` A has no box; on a `Shape` side A is a facepaint, and its box is drawn in `side-a` (`sp-gizmo--a`). A B that is not placed has none until it is.
- Absent, not greyed, while the image is locked to the base's reverse — the disabled fields and their notice carry the explanation.
- A drag runs no pipeline until it ends, so it keeps up with the pointer: the pane hides its result and draws the image itself where the box is, as loaded, on the Shape's base color and cut to the shape (a merged B's pane: cut to it, no base). Letting go stores the transform and reprocesses once; the drawing stays until the new result is in, then the reduced colors replace it, so the old placement never flashes back.
- While an eyedropper is armed or Alt is held the box lets clicks through (`sp-gizmo--passive`), so picking works inside it.
- **Snap guides** (#59): a move snaps the box's edges or centre to the face's edges and centre, the other image's box on the same face, and a Shape's ring hole, within 6 screen px; a dashed `focus` line (`sp-gizmo-guide`) crosses the picture through each snapped line while it holds, with no label (the lines and the X / Y fields say where it is). A rotation snap has no label either (the Rotation field shows the angle); a scale snap shows a mono label (`sp-gizmo-label`: "Scale fits the width") under the box, or over it when the pane is too short. Rotation snaps to 15° steps, scale to where the box fits the face's width or height. Alt held while dragging turns snapping off. Arrow keys move 0.5 mm, Shift 5 mm.
- **The Original pane is read only.** It shows the image as loaded and never any edit (no placement box, rulers, guides, clean-up or transparent colors), so the user can always compare the original with the latest result. Every edit happens on the Result pane.
- **Rulers and guides** (#65): the image preview header's **Rulers** checkbox (off by default, remembered in localStorage) puts a 16px mm ruler along the top and left edges of each image row's Result pane (As placed for a merged B: the pane images are placed on; the Original pane has none), fixed to the pane rather than the picture, so it stays put while the picture's size changes and its ticks run on into the margin (#81), in millimetres on the model from the face's centre (the transform fields' origin), y down. Ticks every 1, 5, 10, 50… mm, the finest at least 5px apart; labels at least 40px apart. A `focus` mark on each ruler follows the pointer over the pane. Drag from the top ruler for a vertical guide, from the left for a horizontal one: it shows its value ("X 20.0 mm") while dragging and snaps to whole mm, 0.1 mm with Shift; let go over the pane to place it (off the model too), back on a ruler or off the pane to remove it. Each guide has a `focus` triangle on its ruler (`sp-ruler-mark`), and pressing the ruler on that mark grabs the guide, so one lying inside the placement box (which takes the clicks there) can still be moved, removed or (double-click the mark) typed; double-click a guide to type its value. A moved guide keeps its offset from the pointer, and a click under 3px of movement changes nothing. A guide is focusable (Tab): arrow keys move it 1 mm, Shift 0.1 mm; Delete removes it; Enter types its value. Guides outside the pane are kept but not drawn. Guides are solid 1px `focus` lines across each Result pane (one set per project, as each pane shows its face), saved in the project and undoable; **Clear guides** in the header removes them all. They are snap targets for the placement box while the rulers show. The rulers and guides lie under the placement box, so its handles win where they meet.

## Content and voice

- Plain, short, imperative. Sentence case everywhere except `column-header`.
- Name things by what the user sees: "Max colors", "Detail", "Mirror", "Depth", "Layer height". Avoid "quantization", "k-means", "posterize" in the UI.
- Units always shown, in `value` style: `0.08 mm`, `42%`, `8 colors`. Millimetres are the only length unit.
- Errors say what happened and what to do: "Couldn't read photo.webp. Export it as PNG and try again."
- No emoji, no exclamation marks.

## Visual foundations

- **Color.** Dark is the primary theme; Light mirrors it. Surfaces step `bg-000` → `bg-300` by lightness only; there are no tinted surfaces except the two `-soft` badges. `canvas` is reserved for viewports.
- **Type.** Native Windows faces: Segoe UI Variable for interface (`sans`, `display`), Cascadia Mono for numbers (`mono`). Both ship with Windows 11, so the app bundles no fonts; other platforms fall back to their system UI and monospace faces. Every changing number is set in `value` so columns of digits don't jitter.
- **Spacing.** 4px grid: `space-1` to `space-6`. Controls are `control-h`; list rows `row-h`.
- **Radii.** `radius-md` on controls, `radius-lg` on viewports and flyouts, `radius-sm` on swatch chips. No pills.
- **Borders, not shadows.** Structure comes from `line` hairlines. Only flyouts, menus and dialogs take `shadow-flyout`.
- **States.** Hover: `bg-300`. Selected: `side-a-soft` fill plus a check or badge (no colored edge bars). Disabled: `ink-faint` text, no border change, `not-allowed` cursor. Focus: 2px solid `focus` outline, 2px offset, on every control.
- **Status.** `success`, `warning`, `danger` always travel with an icon and a word. Never rely on hue.
- **Motion.** 120ms ease-out on hover and segment changes. The model viewport may auto-rotate once after a regenerate, then stops. Respect reduced motion.
- **Transparency.** PNG alpha renders over a 12px checkerboard of `canvas` and `checker`.

## Iconography

Use Segoe Fluent Icons, the Windows 11 system icon font, at 16px in `ink` or `ink-muted`. No icon pack is bundled; previews in this system draw simple 1.5px stroke stand-ins. Icons that carry meaning (status, the A/B badge letters) meet 3:1 on their ground.
