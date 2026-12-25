The image editor's tools panel (#57, #76 to #78): while editing it takes the place of `Properties` under the canvas in the Image column, which then spans the width the hidden Model preview leaves. paint.net is the reference for the tools and their keys. Layout while editing: "Editing pixels" in `design/README.md`.

## Anatomy
The panel (`sp-toolpanel`, a `section` "Edit pixels") sits at the foot of the Image column, its own height (the canvas above takes the rest), on `bg-100` with a `line` rule above.
- **Header** (`row-h`, `space-3` inline padding, a `line` rule under it): "EDIT PIXELS · IMAGE A" in `column-header`; on the right **Revert edits** (ghost; disabled while there is no edit) and **Done** (`sp-btn`; not primary, Render model keeps that). Another image is edited by clicking its row in Layers, which asks first whether to keep these edits (#256, `LayerPanel` README).
- **Body** (`space-3` padding): three sections left to right, `space-6` apart with a `line` hairline between, each under its `sp-label` heading:
  1. **Tools**, its own width (406px; it never shrinks):
     - the **strip** (`sp-toolstrip`, `role="toolbar"`, `aria-orientation="horizontal"`, "Tools"): one `control-h` square button per tool (`sp-tool`, a 16px glyph from the app's `Icons`), `space-1` apart, left to right in this order:

       | Tool | Key | Glyph | Stage |
       | --- | --- | --- | --- |
       | Pan | H | `HAND` | #76 |
       | Paintbrush | B | `BRUSH` | #76 |
       | Eraser | E | `ERASER` | #76 |
       | Paint bucket | F | `BUCKET` | #77 |
       | Color picker | K | `PICKER` | #76 |
       | Rectangle select | S | `SELECT_RECT` | #77 |
       | Ellipse select | S | `SELECT_ELLIPSE` | #77 |
       | Lasso select | S | `LASSO` | #77 |
       | Magic wand | S | `WAND` | #77 |
       | Move selected pixels | M | `MOVE` | #78 |

       A 20px `line` rule (`sp-toolstrip-rule`) parts the painting tools from the selections, and the selections from the colors.
     - then the **colors**: the primary color (18px chip, top left) over the secondary (bottom right) in one `control-h` square (`sp-toolcolors`), each a `radius-sm` chip with a `line-strong` edge, Transparent drawn on the checker; then **Swap colors** (`SWAP`, X), a `sp-tool`. A click on a chip moves focus to Paint colors, on the chip of that color, to set it (a click there for the primary, a right click for the secondary).
     - under the strip, the active tool's name (`sp-label`) and its **options** (`sp-toolopts`, a row that wraps, `space-3` gaps): `NumberField`s with their label before them (`ink-muted`), and checkboxes (`sp-check`, the design system's box, never the browser's).
  2. **Paint colors** (flex 1, never under five chips a row, 126px): 22px chips (`sp-paint`) that wrap, `space-1` apart: the palette's rows first, in their order (a row's chip shows the color it prints and paints its own cluster's color, so a recolored row's paint still prints as that row; a Shape's own base row is left out, Transparent paints it), then Transparent (on the checker), then the colors added with +, then + (a free color, the native picker). A click sets the primary color, a right click the secondary; the chip of the primary is `aria-pressed` with a 2px `ink` edge.
  3. **History** (`col-image` wide, shrinking to 96px before Paint colors does): the editor's own steps (`sp-history`), one `control-h` row each, "Open" first, then each stroke by its tool's name; the current step is `aria-current="step"` on `side-a-soft`, the undone ones after it `ink-faint`. Four rows show, then it scrolls. A click goes to that step; from the keyboard, Ctrl+Z / Ctrl+Y walk it, so the steps are not Tab stops.
- **Second row** (`sp-toolpanel-body--ruled`: the same padding, a `line` rule above), two sections, `space-6` apart with a `line` hairline between (#76 E8):
  4. **Effects**, the Tools section's width (406px; it never shrinks): see Effects.
  5. **Clean-up** (flex 1): see Clean-up.

The body (both rows) fits the Image column from its narrowest, 760px (`window-min` with the rail forced, or 1280 with Projects open), at the same height: the preview shows 1104 and 764.

## Tool options
- **Paintbrush**: Size (px), Hardness (%), Antialiasing.
- **Eraser**: Size, Hardness, Antialiasing, and its tip as a `sp-meta` line: "Erasing at the image's edge changes its printed outline."
- **Color picker**: Sample "Image" | "Palette".
- **Paint bucket**: Tolerance (% in RGB, 0 to 100), Flood mode "Contiguous" | "Global" (a dropdown, `sp-select`, with no label before it: its value says what it is, and `aria-label` "Flood mode" names it; so the Magic wand's three options fit the Tools section's 406px on one row and the panel never changes height with the tool).
- **Rectangle select**, **Ellipse select**, **Lasso select**: Mode "Replace" | "Add" | "Subtract" | "Intersect" (a dropdown).
- **Magic wand**: Mode, Tolerance, Flood mode, in that order.
- **Move selected pixels**, **Move selection**: what it moves, "Selected pixels" | "Selection" (a dropdown with no label before it, `aria-label` "Move", as Flood mode); M switches it too, and the tool's name above follows.
- **Pan**: none; the options row then stays empty, at its height, so nothing below moves.

Tolerance is paint.net's: 0 takes the exact color only, 100 everything; two pixels match when their largest channel difference (alpha too) is within it, and every clear pixel is one color. Contiguous takes the matching pixels joined to the clicked one (4-connected), Global every matching pixel. Selections and fills have no Antialiasing: a pixel is in when its centre is, so no in-between color is ever added for the palette to pick up. Each tool keeps its options for the session; the bucket and the wand share Tolerance and Flood mode.

## Effects (#76 E8)
Filters and color changes written into the edited copy's pixels, as paint.net's Effects menu: each **Apply** is one History step, and there is no live preview (the canvas shows what Apply did; Ctrl+Z takes it back).
- **Row**: the effect (a dropdown, `sp-select`, no label before it, `aria-label` "Effect"), then **Apply** (`sp-btn`). Under it the effect's options (`sp-toolopts`, as a tool's), then one `sp-meta` line: "Applies to the whole image. On Done the colors are chosen again, so removed and recolored colors reset."
- **The effects**, in the dropdown's order, with their options (each keeps its values for the session):
  - **Noise reduction**: Method "Bilateral" | "Guided" | "Median" | "Non-local means" (a dropdown with no label, `aria-label` "Method"), Level (1 to 100, default 30).
  - **Sharpen**: Level (1 to 100, default 50).
  - **Local contrast**: Level (1 to 100, default 50).
  - **Flatten shading**: Level (ΔE, 1 to 20, default 8).
  - **Make a color transparent**: the color is the **primary** (its chip, read only, "Color" before it: pick it with the Color picker or from Paint colors), Tolerance (% in RGB, default 12), Background only (`sp-check`: only the pixels joined to the image's border through that color and clear pixels, so the same color inside the art stays). The pixels become clear (alpha 0). A soft edge can keep a ring of in-between pixels.
  - **Replace a color**: the **secondary** color becomes the **primary** (paint.net's Recolor: its chips, "Replace", the secondary, "with", the primary), Tolerance (% in RGB, default 12); alpha is kept.
  - Apply is disabled while the color an effect needs is Transparent; its tooltip says which: "Pick a primary color first", "Pick a secondary color first".
- **Whole image.** An effect never applies to the selection only: the palette replays the effects on the original image, which has no selection. The selection stays as it was; a float is committed first.
- **History.** The step is the effect's name ("Noise reduction", "Make a color transparent"). Effects are kept as steps with their values, beside the pixels: Done hands both to the app, and the palette is chosen from the original with the effects replayed. So an effect may add or drop a palette color and renumbers them (Done then resets removed and recolored colors and the depth order, as Max colors does), while painting, erasing, fills and moves never add a color. Revert edits drops the effects with the paint.
- **From project settings.** A project saved before the effects opens with its old Local contrast, Noise reduction, Sharpen, Flatten shading and transparent colors applied as an edit of their image. Unpainted, that edit is History's step after Open, "From project settings", so Ctrl+Z goes back to the image as loaded; painted, it is part of Open.

## Clean-up (#76 E8)
The image's own settings, not pixels: they work on the color map after the colors are chosen. Two columns (`space-6` apart, `space-3` between rows) of `Slider`s, each with its `HelpTip` (`Controls.help`), the same as Properties had them: **Edge smoothing** (0 to 100%, default 50, 0 is off), **Straighten outlines** (0 to 100, default off), **Detail** (0 to 100%, default 50) and **Minimum line width** (0 to 1.2 mm in 0.05 steps, default off). Under them one `sp-meta` line: "They work on the colors, not the pixels, so they show after Done."
- A change is not a History step and runs nothing while the editor is open: Done runs the pipeline once, and the changes are part of Done's one app undo step.
- Help tips: Edge smoothing "Lets stray pixels along an edge follow their neighbours, so a soft or JPG edge comes out clean. Higher also straightens a wide soft fade."; Straighten outlines "Straightens each color's outline, so the one-pixel bumps of a JPG edge go. Holes and the image's outline stay."; Detail "Low merges small specks into their neighbours; high keeps small islands. In mm² on the model: 2 mm² at 0, 0.5 mm² at 50, none at 100."; Minimum line width "Thickens lines thinner than this so they print, and folds small bits that are not lines into the color around them."

## Selections (#77)
- **Drawing.** Rectangle and Ellipse select drag a box from corner to corner (Shift: a square or a circle); Lasso select draws a free outline, closed on release. The Magic wand takes the area under a click. A click with no drag under Replace deselects.
- **Mode.** The options' Mode, or a modifier held when the press starts, which wins over it: Ctrl adds, Alt subtracts, Ctrl+Alt intersects (an addition to #77, which names Ctrl and Alt only; Alt is the eyedropper key elsewhere, so it is read this way only while a selection tool is active).
- **Overlay** (`sp-selection`): the selected pixels' outline, along their pixel edges at the canvas's zoom: a dashed 1px `focus` line (4 3, as `sp-gizmo-guide`) over a solid 1px `bg-000` line, so it reads on light and dark pixels and on the checker. The shape under way is drawn the same way until release. It stays drawn whatever tool is active.
- **Paint bucket.** A click fills the area it matches with the primary color, a right click with the secondary; Transparent clears it.
- **Painting inside it.** While there is a selection, the Paintbrush, the Eraser and the Paint bucket change only the pixels in it; a stroke outside it changes nothing. The bucket's area is its match within the selection.
- **Actions** (with a selection): **Delete** erases it (to Transparent); **Backspace** fills it with the primary color (Transparent erases). **Ctrl+A** selects all, **Ctrl+D** deselects, **Ctrl+I** inverts (with nothing selected: all).
- **History.** Each selection change, fill and delete is one step, by its name: the tool's ("Rectangle select", "Magic wand", "Paint bucket"), "Select all", "Deselect", "Invert selection", "Erase selection", "Fill selection". Undo brings the selection back as it was at that step. A change that leaves the selection as it was adds no step. Done keeps the pixels, not the selection.

## Move (#78)
One strip button, two tools: **Move selected pixels** moves the selection's pixels, **Move selection** its outline only. With nothing selected they do nothing.
- **Drag.** Press inside the selection and drag (the cursor is the move cursor while this tool is on; a press outside commits). **Arrow keys** nudge 1px, Shift + arrow 10px, with no snapping.
- **Floating.** Moved pixels float over the image until committed: **Enter**, another tool, or a press outside the selection. **Esc** puts them back. A second drag before then moves the same float. Undo, Done, Revert edits, a fill or a selection change commit it first.
- **The floating piece** is drawn at its place on the canvas at full opacity, over the image less what was lifted; what it left behind shows the checker (transparent). The selection's outline (`sp-selection`) moves with it. On a Shape (#52) the base color shows there in the face once Done runs: the editor shows the image alone, so it shows the checker.
- **Smart guides** (`sp-gizmo-guide`: the face's 1px dashed `focus` line, 4 3) while dragging: one line per axis it snapped to, across the canvas, at the line in image pixels. Within 6 screen px (converted to image px at the zoom), the nearest per axis, the selection's left / centre / right and top / middle / bottom against: the image's edges and centre lines, the other opaque areas' (alpha 128 and up, 8-connected, 4px and up, taken once per lift), and the ruler guides (#65) while the Rulers preference is on. The face is hidden while editing, but its guides still apply: each is mapped from mm on the face through the image's placement into image pixels (none while the image is rotated or not placed). **Alt** held turns snapping off for that drag. **No offset label** (#59): the line shows where it snapped.
- **History.** A move, from press (or the first nudge) to commit, is one step: "Move selected pixels" or "Move selection". A move back to where it started adds none. Undo restores the pixels and the selection as they were.
- Rotate and scale handles are out of scope.

## States
| State | Look |
| --- | --- |
| Rest | no fill or border, glyph `ink-muted` |
| Hover | `bg-300` fill, glyph `ink` |
| Pressed (pointer down) | `bg-300`, moved down 1px |
| Selected (the active tool, `aria-pressed="true"`) | `side-a-soft` fill, 1px `side-a` edge, glyph `ink` |
| Focus | 2px `focus` outline, 2px offset |
| Disabled | the rest look at 45% opacity (as a disabled button), `not-allowed` cursor: `ink-faint` was too close to rest |

Exactly one tool is selected. A tool that cannot act yet is shown disabled, with its tooltip, not hidden.

## Keyboard
- B, E, F, H, K, M, S pick the tool, X swaps the colors; single keys with no modifier, ignored while a text field has focus. S again cycles the four selection tools in the strip's order; M again switches Move selected pixels and Move selection.
- Space held pans with any tool; Ctrl + wheel zooms; Ctrl+0 fits. A focused strip button, chip or option keeps Space for itself, unless the mouse was moved over the canvas since the last other key: then Space pans.
- The strip is one Tab stop (roving `tabindex`): Left / Right move along it, Home / End jump, Enter or Space picks. The Paint colors are one more, the same way.
- Ctrl+Z / Ctrl+Y act on the editor's own history while it is open; Esc leaves a drag or a moved selection as it was, never the editor; Enter commits a moved selection.
- With Move active and a selection, the arrow keys nudge it (Shift: 10px); elsewhere they keep their focus roles.
- Ctrl+A, Ctrl+D, Ctrl+I, Delete and Backspace act on the selection (see Selections); a text field keeps them.

## Copy
- Each tool button has `aria-label` the tool's name and `aria-keyshortcuts` its key; the tooltip is the name and the key: "Paintbrush (B)", "Swap colors (X)".
- Color chips: "Primary color #3D5A80", "Secondary color Transparent"; Paint colors "Paint #3D5A80", "Paint Transparent", "Add a color".
- Names as above, sentence case. No "Pencil", no "Fill".
- Effects: "Effect" (its dropdown), "Apply", the effects' names as in Effects.
- The Color picker's glyph is `EYEDROPPER`, the swatch rows' eyedropper: one picker, one glyph.

## Consumer provides
The effects applied so far (kind and values, in order) and each effect's options, the image's four clean-up settings and their setter,
the active tool, which tools are available, the two colors, the floating piece and its offset, the smart guides' lines in image px (the ruler guides mapped through the image's placement), the active tool's options, the palette's colors, the History steps and the current one; the selection (a mask) and the shape under way; the image's letter for the header; Revert edits (and whether there is an edit) and Done.
