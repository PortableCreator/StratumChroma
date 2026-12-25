The top of the Image + Properties column (#150, #155), 264px: the selected layer alone, as loaded or as placed, with `Properties` under it. The image editor (#76 to #78) opens from here.

## Anatomy
- **Header** (40px, 12px inline padding): "IMAGE" in `column-header`, then the selected image's chip: its letter badge and file name on its side's soft color (`side-a-soft` / `side-b-soft`).
- **Body** (12px padding, 12px gaps):
  - **Show** (`SegmentedControl`, two segments): **Original** (the file as loaded) | **As placed** (as edited, fitted as it sits on its face).
  - **Pane** (220px tall, checker, `line` border, `radius-lg`): the picture, contained; its zoom in a `caption` chip at the bottom right.
  - **Info list** (`caption` labels, `ink-muted`): Size (px, `value`), Placed (where it goes), Colors (14px chips of the colors it shows).
  - **Edit pixels** (button, pencil glyph) under the info list: opens the image editor on this image. Disabled with no image, its tooltip saying why.

## While editing
While the editor is open ("Editing pixels" in `design/README.md`) the column is flex 1, not 264px, and spans the width Model preview leaves. The pane becomes the **canvas** (flex 1 in height, not 220px): the image alone, upright, its zoom chip kept. The Show choice, the info list and Edit pixels are hidden; the header keeps the image's chip. `ToolStrip`'s tools panel takes the place of `Properties` under it.

The change animates (`motion-layout`, ease-out; instant under reduced motion): opening, Model preview's left edge slides to the right edge while the column is already at its new width under it, and Properties closes up under the pane, fading; closing, the reverse. The column is laid out once at its end width, never per frame, and never scaled.

## Rules
- View only: placing happens in Model preview row 1, on the face.
- The pane is drawn only as fine as it is shown (#118).

## Consumer provides
the selected image (letter, name, side, pixels as loaded and as placed, size, placement, colors), the Show choice, and Edit pixels.
