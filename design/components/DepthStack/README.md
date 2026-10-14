The depth stack configures layered relief for single-color printers, where each color becomes a height and you swap filament at a layer.

## Anatomy
Left: a vertical stack showing each color band's share of total height, bottom to top. Right: one row per color, bottom to top, with chip, hex, the layer number where its filament starts, and its start height in mm. Below: Base and Layer height `NumberField`s.

## Behaviour
- Unchecked, the group is just its heading and the "Build a height band per color" checkbox. The stack, the rows, Base and Layer height, and the swap list appear only once it is checked.
- Order defaults dark to light (darker filament underneath). Drag rows to reorder.
- Each band's thickness snaps to whole multiples of the layer height; changing layer height recomputes every start height.
- Export also writes a swap list ("Change to #3D5A80 at layer 7") into the 3MF metadata and shows it in a copyable panel.

## Single side only
Depth applies to the front face only so no detail is left floating. When side B is placed on the Back face, set `aria-disabled="true"` on `sp-depth`, disable the fields, and show a `warning` `InlineNotice` above the group explaining why and how to enable it (switch placement to Merge on front). Never hide the group.

## Consumer provides
the ordered palette, layer height, base thickness, and handlers for reorder and band thickness.
