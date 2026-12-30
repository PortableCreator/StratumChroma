StratumChroma is a Windows and Linux desktop tool (macOS in 0.7.0) that turns an image (PNG first) into a color-separated SVG or a multicolor 3MF: it quantizes the picture into a few flat colors, one body per color, ready for a multi-material slicer. A second image can be merged onto the same face or placed on the mirrored back face, and a depth mode builds HueForge-style layered relief for single-color printers. The interface is a quiet workbench; the user's artwork and model are the only loud things on screen.

The system is named StratumChroma, after the sibling Stratum project.

## Layout: four parts, left to right (#150)

The window is the `AppShell`: a `titlebar-h` title bar, then the columns below, separated by `line` hairlines. The layers sit with the model they make, the selected image with its own properties, and the preview takes the rest. This table is the reference; the Design canvas on #150 (artboard 1, 1440 x 900) was the first draft, and where the two differ (four parts, the editor without a live preview) this file wins.

| # | Part | Width | Holds |
| --- | --- | --- | --- |
| 1 | Projects | 48px rail; `col-library` open | `ProjectList`: the rail's expand, **New project**, **Open project** and **Save project** (Ctrl+S) as icon buttons; open, the same as full buttons above the recent projects. Collapsed by default, always the rail under 1280px |
| 2 | Layers + Model settings | `col-layers` 288px | `LayerPanel` on top: **Add image** and the count ("3 of 8") in the header, the rows front first with A, the base, locked at the bottom, and the action bar (Bring to front, Send to back, Make primary, Remove). Under it, **Model settings** (scrolls): Max colors and Merge similar (`Slider`), the palette (`SwatchList`), Depth (`DepthStack`), Shape, Size, Mesh grid |
| 3 | Image + Properties | `col-image` 264px | `ImageColumn` on top: the selected layer alone, Original / As placed, the 220px pane with its zoom, its size, where it goes and its colors, and **Edit pixels** (#76). Under it, `Properties` (the tools panel while editing) (scrolls): the selected layer's placement, mirror and transform; its clean-up and effects are in the image editor |
| 4 | Model preview | flex 1 | `ModelPreview` on `bg-000`: header with Front / Back, Rulers and the color count. Row 1 is the whole face as it will print, on the checker, with the rulers and the placement box; its bottom bar holds **3D model \| SVG**, **Auto-render**, the last action's notice while row 2 is closed, and the one primary button, **Render model** / **Generate SVG**. Row 2 (40% of the column, at least 240px; shown once Generate opens it) is the output: the SVG, or the 3D model with Front / Back / Iso, its size and body count, and **Save SVG** / **Save one per color** or **Save STL** / **Save 3MF** at its foot beside the last action's notice |

- **Images are layers.** A is the base, always the bottom row and locked; B, C, ... to H are layers over it, front first. Selecting a row selects that image everywhere: Properties, the Image column and its placement box in Model preview row 1. The selected row is `side-b-soft` with a 2px inset bar in the layer's side color.
- **Row 2 renders on demand** (#26). While it renders, a 2px `side-a` sweep runs along its header and the model turns slowly; both stop under `prefers-reduced-motion`. A stale result stays, dimmed, marked "Out of date."
- **Row 1 shows a recompute** (#230). While the picture is being recomputed (a run of the image, or a freshly loaded A's Max colors suggestion still to land), the same 2px `side-a` sweep runs along the Model preview header's bottom edge; it appears only once the recompute has lasted `DEBOUNCE_MS` (150ms), so fast runs don't flicker, and building the model or tracing the SVG (row 2's) doesn't show it; with Auto-render on, a run builds the model too, so row 2's sweep and "Rendering…" stand for both. Under `prefers-reduced-motion` the bar holds still at the header's left, a third of its width. Between an import and its first picture, row 1 says "Reading the image…" in `ink-muted`.
- **Shape** names its first option **Image A's outline**, with a meta line under it naming the base: its badge and file name ("A · ChessKids.png, the base layer").
- **SVG mode hides what only a mesh has** (#9): Depth, Thickness, Blank back face, and Back face in a layer's placement. Hidden, not disabled. A layer on the back face is out of the SVG until 3D mode.
- **Adding an image does not place it**: a new layer is **Not placed** (in the Layers list and the Image column only, no palette color) until its placement is set, except on a `Shape`, where it starts on the front.
- Every column starts with a header in `column-header` style, uppercase, `ink-muted`, 40px tall, with a `line` rule under it.
- **Narrow windows** (under 1280px): the rail is forced; Model settings and Properties scroll within their columns; Model preview never goes under 480px. `window-min` is 1100 x 700. While editing, the Image column is 764px at the minimum (760 with Projects open at 1280) and the tools panel still fits at its own height.

## Editing pixels (#76 to #78)

**Edit pixels** at the bottom of the Image column opens the image editor on the selected layer. It edits that one image; nothing shows the model while it is open. While it is open:

| Part | While editing |
| --- | --- |
| Title bar | as ever; nothing goes under it |
| Projects | the rail, unchanged |
| Layers | stays, **locked** but for switching: one image per session, the edited one selected. A click on another row (or Up / Down in the list) edits that image instead: with nothing changed since the editor opened it switches at once, else it asks "Keep your edits to A before editing B?" (Cancel, Discard edits, Keep edits; Keep is Done, Discard goes back to the image as it opened) (#256). Add image, the drag grip, the eye, Alt+Up / Alt+Down and the action bar are disabled. **Model settings** under it hides, and Layers takes the column's height |
| Image column | widens to flex 1, into the width Model preview leaves. On top the **canvas** (flex 1, `canvas` with the checker, its zoom in a `caption` chip): the selected image alone, upright in its own pixels, not rotated or mirrored, at any zoom; its header keeps the image's chip (see `ImageColumn`'s While editing). Under it the **tools panel** (`ToolStrip`) in place of `Properties`: the tool strip, the active tool's options, Paint colors and History, then a second row with Effects and Clean-up (#76 E8), with Revert edits and Done in its header |
| Model preview | hidden, both rows: the face and the rendered 3D model or SVG |

- Painting runs no pipeline per stroke; the stroke is drawn on the canvas itself. **Done** runs it once.
- **The edit decides the outline.** An erased edge of A changes the printed size, the placements and the reverse lock, as Make a color transparent does; the Eraser's tip says so.
- **One undo step.** The app records none while the editor is open; Done adds one step from the state at open, and the editor's History is dropped. Revert edits goes back to the original image and is itself a History step.
- Done closes it (Esc never does); the panels come back as they were.
- **Opening and closing move** (#226): `motion-layout` (220ms) ease-out. Opening, Model preview's edge slides to the window's right edge, so the Image column seems to widen into its place, Model settings closes up under Layers and Properties closes up under the image, each fading out. Closing (Done, or anything else that ends the session) is the reverse: the editor's edge slides back to its 264px and the panels open downward, fading. The new layout is in place at once and the motion is a picture of the old one wiped away over it: input goes to the new layout, the canvas and the face are laid out once at their final size, Done's run starts at once, and no text is scaled. Under reduced motion it switches in one frame.
- **Ruler guides still apply.** The face is hidden, but a move's smart guides (#78) include its ruler guides while the Rulers preference is on, mapped from mm on the face into the image's pixels.

## Side A and side B

Two images, two colors, used everywhere they appear:

- `side-a` (orange) is the primary image and the front face. It is also the primary-action color, because Export acts on side A's project.
- `side-b` (blue) is the secondary image, whether merged onto the front or mirrored onto the back.
- Mark each image with a letter badge, "A" or "B", on `side-a-soft` / `side-b-soft`. Never identify a side by color alone.
- **More layers (#74).** Images added after B are C, D, … in layer order, up to H. Their badge is neutral (`sp-badge--n`: `bg-300` with a `line-strong` edge), and their controls use the `side-b` tint like B's: every added image is a secondary one. A row, its Properties and its placement box name the image by its letter.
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

On the face in Model preview row 1: the one place images are moved, in either mode. The Image column and row 2's model and SVG only show the result. The box is drawn flat over the picture, in the face's own millimetres, and follows the face's mirror, so a back-face B's box sits on the artwork as the pane shows it.

- A 1px `side-b` outline around the image's placed box, with four 8px square corner handles and one round rotation handle on a short stem beyond the top edge. Handles are `bg-100` filled with a `side-b` edge so they read over any artwork.
- Only the selected image has a box, handles included; with one image it is always selected, so its handles always show.
- Left-drag the box to move, a corner to scale uniformly, the stem to rotate. The numeric fields and the box are one value seen two ways and must never disagree.
- It belongs to the selected image, chosen by clicking that image's row. Side A holds the outline and is not moved, so without a `Shape` A has no box; on a `Shape` side A is a facepaint, and its box is drawn in `side-a` (`sp-gizmo--a`). A B that is not placed has none until it is.
- Absent, not greyed, while the image is locked to the base's reverse — the disabled fields and their notice carry the explanation.
- A drag runs no pipeline until it ends, so it keeps up with the pointer: the face hides its result and draws the image itself where the box is, as loaded, on the Shape's base color and cut to the shape. Letting go stores the transform and reprocesses once; the drawing stays until the new result is in, then the reduced colors replace it, so the old placement never flashes back.
- While an eyedropper is armed or Alt is held the box lets clicks through (`sp-gizmo--passive`), so picking works inside it.
- **Snap guides** (#59): a move snaps the box's edges or centre to the face's edges and centre, the other image's box on the same face, and a Shape's ring hole, within 6 screen px; a dashed `focus` line (`sp-gizmo-guide`) crosses the picture through each snapped line while it holds, with no label (the lines and the X / Y fields say where it is). A rotation snap has no label either (the Rotation field shows the angle); a scale snap shows a mono label (`sp-gizmo-label`: "Scale fits the width") under the box, or over it when the pane is too short. Rotation snaps to 15° steps, scale to where the box fits the face's width or height. Alt held while dragging turns snapping off. Arrow keys move 0.5 mm, Shift 5 mm.
- **The Image column is read only.** Its Original shows the image as loaded and never any edit (no placement box, rulers, guides, clean-up or transparent colors), so the user can always compare the original with the latest result. Placing happens on the face, painting in the image editor.
- **Rulers and guides** (#65): the Model preview header's **Rulers** checkbox (off by default, remembered in the app preferences) puts a 16px mm ruler along the top and left edges of the face in row 1 (the Image column has none), fixed to the pane rather than the picture, so it stays put while the picture's size changes and its ticks run on into the margin (#81), in millimetres on the model from the face's centre (the transform fields' origin), y down. Ticks every 1, 5, 10, 50… mm, the finest at least 5px apart; labels at least 40px apart. A `focus` mark on each ruler follows the pointer over the pane. Drag from the top ruler for a vertical guide, from the left for a horizontal one: it shows its value ("X 20.0 mm") while dragging and snaps to whole mm, 0.1 mm with Shift; let go over the pane to place it (off the model too), back on a ruler or off the pane to remove it. Each guide has a `focus` triangle on its ruler (`sp-ruler-mark`), and pressing the ruler on that mark grabs the guide, so one lying inside the placement box (which takes the clicks there) can still be moved, removed or (double-click the mark) typed; double-click a guide to type its value. A moved guide keeps its offset from the pointer, and a click under 3px of movement changes nothing. A guide is focusable (Tab): arrow keys move it 1 mm, Shift 0.1 mm; Delete removes it; Enter types its value. Guides outside the pane are kept but not drawn. Guides are solid 1px `focus` lines across the face (one set per project, as the face shows them), saved in the project and undoable. They are snap targets for the placement box while the rulers show. The rulers and guides lie under the placement box, so its handles win where they meet.

## Content and voice

- Plain, short, imperative. Sentence case everywhere except `column-header`.
- Name things by what the user sees: "Max colors", "Detail", "Mirror", "Depth", "Layer height". Avoid "quantization", "k-means", "posterize" in the UI.
- Units always shown, in `value` style: `0.08 mm`, `42%`, `8 colors`. Millimetres are the only length unit.
- Errors say what happened and what to do: "Couldn't read photo.webp. Export it as PNG and try again."
- No emoji, no exclamation marks.

## Visual foundations

- **Color.** Dark is the primary theme; Light mirrors it. Surfaces step `bg-000` → `bg-300` by lightness only; there are no tinted surfaces except the two `-soft` badges. `canvas` is reserved for viewports.
- **Type.** System faces: Segoe UI Variable for interface (`sans`, `display`) and Cascadia Mono for numbers (`mono`) on Windows 11; other platforms fall back to their system UI and monospace faces. The app bundles no fonts. Every changing number is set in `value` so columns of digits don't jitter.
- **Spacing.** 4px grid: `space-1` to `space-6`. Controls are `control-h`; list rows `row-h`.
- **Radii.** `radius-md` on controls, `radius-lg` on viewports and flyouts, `radius-sm` on swatch chips. No pills.
- **Borders, not shadows.** Structure comes from `line` hairlines. Only flyouts, menus and dialogs take `shadow-flyout`.
- **States.** Hover: `bg-300`. Selected: `side-a-soft` fill plus a check or badge (no colored edge bars; an icon-only toggle takes a 1px `side-a` edge instead). Disabled: `ink-faint` text, no border change, `not-allowed` cursor. Focus: 2px solid `focus` outline, 2px offset, on every control.
- **Status.** `success`, `warning`, `danger` always travel with an icon and a word. Never rely on hue.
- **Motion.** Durations are tokens (`motion` in `tokens.json`, #235). `motion-hover` (120ms ease-out) on hover and segment changes: a control's fill eases to its new color. `motion-layout` (220ms ease-out) when panels change size (opening and closing the image editor, #226). `motion-move` (150ms ease-out) when something moves to a new place: the tour's cut-out between steps, the model view's Front / Back / Iso and double-click reset, the model easing back from its render turn. The model viewport turns while it renders, then eases back. Tooltips show after `tip-delay` (500ms), so a pointer crossing a toolbar does not flash them; a HelpTip's explanation after `help-delay` (150ms), since its button is there to be asked. Respect reduced motion: no hover easing, and every move lands at once.
- **Transparency.** PNG alpha renders over a 12px checkerboard of `canvas` and `checker`.

## Iconography

Simple 1.5px stroke glyphs on a 16px grid, in `ink` or `ink-muted`, the same on every OS (the app's `Icons`; the previews here draw the same kind). No icon pack or icon font is bundled. Icons that carry meaning (status, the A/B badge letters) meet 3:1 on their ground.

## How the app takes the system

The JavaFX app's `tokens.css` and `Tokens.java` are generated from `tokens.json` by `./gradlew :tools:tokens` in `java/`; never edit them by hand. The app's own `app.css` adds layout only, with no values of its own. `components/bundle.css` serves the `preview.html` pages alone.
