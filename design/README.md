StratumChroma is a Windows desktop tool that turns an image (PNG first) into a multicolor 3MF: it quantizes the picture into a few flat colors, one body per color, ready for a multi-material slicer. A second image can be merged onto the same face or placed on the mirrored back face, and a depth mode builds HueForge-style layered relief for single-color printers. The interface is a quiet workbench; the user's artwork and model are the only loud things on screen.

The system is named StratumChroma, after the sibling Stratum project.

## Layout: four columns, left to right

The window is the `AppShell`: a `titlebar-h` title bar, then four columns separated by `line` hairlines, flowing in the order of the work.

| # | Column | Width | Holds |
| --- | --- | --- | --- |
| 1 | Projects | `col-library`, collapsible | Projects only (`ProjectList`): New project, Open project, recent projects. Collapsed to a 48px icon rail by default |
| 2 | Model settings | `col-settings`, scrolls | Max colors and Merge similar (`Slider`), the palette (`SwatchList`), Depth (`DepthStack`), the outline `Shape`, model size (`NumberField`), Mesh grid, then Save project |
| 3 | Image preview(s) | flex 1 | **Add image** in the column header (and in the empty state); `Viewport` in image mode, one per image, stacked as rows: side A on top, side B under it, each with **Edit** in its header bar. In edit mode only that image's row shows, with its Image settings under it. No tabs. At the bottom, the export bar: an **SVG | 3D model** `SegmentedControl` (what the project makes; SVG is the default) and **Generate SVG** / **Generate 3D model** (primary), which opens column 4 |
| 4 | SVG preview or Model preview | 2fr, **hidden until Generate** | By the mode. **SVG:** the saved file itself on the checker, size in mm; at the bottom **Save SVG** (primary) and **Save one per color** (into a folder). **3D:** `Viewport` in model mode: orbitable 3D result, and the placement gizmo for added images; header: body count, **Auto-render**; at the bottom **Save 3MF** (primary) and **Save STL**. Both have a close (×) in the header. Closing it hides the column and column 3 takes its width; nothing 3D runs while it is hidden |

- **SVG mode hides what only a mesh has** (#9): Depth, Thickness, Blank back face, and Back face in B's placement. Hidden, not disabled: they do not exist in that output, and the 3D model switch is right there to bring them back. A B on the back face is out of the SVG (treated as not placed) until 3D mode.
- Columns 1 and 2 sit on `bg-100`; columns 3 and 4 put a `canvas` viewport inside `bg-100` chrome with `space-3` padding.
- Every column starts with a header in `column-header` style, uppercase, `ink-muted`, 40px tall, with a `line` rule under it.
- Settings in column 2 are grouped by a `column-header` subheading and separated by `space-4`. Order is fixed: Max colors and Merge similar (both images print from one palette, so they are shared), the palette, Depth, Shape, Size, Mesh grid, then Save project and Export pinned to the column's bottom. Shape sits with Size because both describe the model's outline rather than its colors.
- **Edit mode.** An image's own settings open with **Edit** on its row in column 3. The column then shows only that image's row, with its Image settings in a second row under it: the clean-up sliders (Noise reduction, Flatten shading, Edge smoothing, Detail); for side B where it goes, its mirror and transform; then Make primary and Remove. The groups sit side by side, on `bg-100` inside a `line` border, `space-3` padding, at most half the column's height. The row's button reads **Done** while it is open and brings the other row back. No column changes width.
- **Adding an image does not place it.** A new side B is **Not placed**: it shows as a row in column 3 only, is not on the model and takes no palette color, until the user chooses Merge onto front or Back face in its Image settings.
- Column 1 is collapsible and starts collapsed: a 48px icon rail with expand, New project and Open project. Its header toggles it. Below 1280px window width it is always the rail. Never collapse the settings or either preview. Minimum window is `window-min`.

## Side A and side B

Two images, two colors, used everywhere they appear:

- `side-a` (orange) is the primary image and the front face. It is also the primary-action color, because Export acts on side A's project.
- `side-b` (blue) is the secondary image, whether merged onto the front or mirrored onto the back.
- Mark each image with a letter badge, "A" or "B", on `side-a-soft` / `side-b-soft`. Never identify a side by color alone.
- The user's extracted palette is data, never tokens. Never tint UI with a swatch color.

## Depth rule: single side only

Depth (layered relief) is only allowed on the front face. When a secondary image is set to the back face, disable the Depth group and show an `InlineNotice` in `warning` that says why: "Depth works on one face only, so no detail ends up floating. Switch side B to Merge to use depth." Do not hide the group; a disabled control with a reason beats a missing one.

## Outline rule: one silhouette owns every face

The base holds the shape: side A (its PNG alpha, or a `Shape` cut by that alpha), or an imported mesh. Side A's clear areas are a reference for open areas, so they stay open even inside a `Shape`. Every image after the base is a facepaint: it never grows or shrinks the outline, it can be moved, and it is clipped to the outline. Wherever it leaves the inside of the outline clear, that area is filled with one solid color instead of becoming a hole: the added image's own base color (its most common color) unless the user picks another. Picking is a checkbox, "Choose the back color": unticked shows the automatic color as a chip with "Auto: image B's base color" (or "Auto: the most used color" for a one-color logo, which has no base); ticked shows the palette chips, and the chosen color fills every part B leaves clear — all of the back around a logo on transparency. Moving an added image never changes the palette or that fill; the colors come from the images, not from where they sit. This is printability, not taste: a front half carrying material the back half lacks would be hanging in the air.

Say so where the user can see it, in `meta` under the control that would otherwise look broken — "Side A's transparency cuts the outline for both faces, so a flip design shares one silhouette."

## Resolution rule: the grid shapes the mesh, never the picture

The image view always shows the artwork at its own resolution (up to 2560 px on the longest edge), reduced to the same palette the mesh uses. The `Mesh grid` decides only the mesh: a `Slider` from 128 to 2048 px, Coarse to Fine, whose readout gives both the grid and the cell it cuts, e.g. `1024 px · 0.18 mm`. It is real for every image: a small image is scaled up smoothly to reach it. Outlines are traced and their stair corners cut to diagonals, so the printer follows slopes, not steps; a finer grid makes the remaining straight runs shorter. Detail is measured in mm² on the model, so it means the same at both resolutions.

## Placement rule: an added image is decoration, and decoration can be placed

An added image carries its own position, scale and rotation in millimetres over the base. Two exceptions, both stated rather than hidden:

- **The base's reverse is locked.** When an added image's own silhouette is a mirror of the base's outline, it is not decoration — it is the other side of the same object. It goes on the back face automatically, with the mirror that registers it, in `Auto`: the placement, mirror and transform controls are disabled (never hidden) with the reason shown, and it cannot be moved. Whatever numbers were last set are kept. The lock is derived from the shapes every run, so swapping the image releases it. There is no override. An image with no transparency of its own never counts, since a rectangle is its own mirror.
- **An imported mesh takes skins only.** When the base is an imported mesh rather than an image, every image is a skin projected onto it; Merge and Back face do not apply and the placement dropdown shows `Skin` alone, disabled.

## Transform gizmo

In the model viewport, lying on the face an added image lands on (the top face for Merge, the bottom face for Back face). The image is placed on the object itself, not on a flat picture of it, and dragging is exact: the pointer is cast onto the face's plane, so a drag reads in true millimetres at any zoom or angle.

- A 1px `side-b` outline around the image's placed box, drawn in perspective on the face, with four 8px square corner handles and one round rotation handle on a short stem beyond the top edge. Handles are `bg-100` filled with a `side-b` edge so they read over any artwork.
- Left-drag the box to move, a corner to scale uniformly, the stem to rotate. Left-drag anywhere else still orbits. The numeric fields and the gizmo are one value seen two ways and must never disagree.
- It belongs to the selected image, chosen in the image list (column 1) or by clicking that image's row in column 3. Side A is the base and is never moved, so selecting A hides the gizmo and says why in a pill.
- Shown only while its face points at the camera. B on the back face is placed from the Back preset or an orbit round to it.
- The box follows the face's mirror, so the handles sit on the artwork the user can see.
- Hidden, not greyed, while the image is locked to the base's reverse — the disabled fields and their notice carry the explanation.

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
