Number fields take exact physical values in millimetres: model width/height, base thickness, layer height, color height.

## Anatomy
`sp-field` wraps a right-aligned input in `value` style and a fixed unit suffix in `ink-muted`. Label above in `label`, `space-2` gap.

## Behaviour
- Accept "80", "80.0", "80mm"; store mm. Round display to the field's precision (sizes 0.1 mm, heights 0.01 mm).
- Arrow keys step by the precision; Shift+Arrow by 10×.
- **Size: Width, link, Height** (#72). Width and Height are linked by default; the link toggle between them (`sp-size-link`, a ghost icon button, `aria-pressed`, `focus` ink while linked) sets them free.
  - Linked, one field moves the other by the face's aspect: image A's printed part without a Shape, a circle's or hexagon's own, or a rect / rounded rect / tag's current proportions.
  - Unlinked, each is set alone: image A is stretched to Width x Height, a circle becomes an ellipse, a hexagon is stretched. Unlinking keeps the size on screen.
  - Height always shows the model's real height, so with A linked it changes when A's printed part does (a color made transparent).
- Invalid input reverts on blur and shows the reason as a `caption` in `danger` under the field.

## Consumer provides
value, unit (always mm for lengths), precision, min/max, label, disabled.
