Number fields take exact physical values in millimetres: model width/height, base thickness, layer height, color height.

## Anatomy
`sp-field` wraps a right-aligned input in `value` style and a fixed unit suffix in `ink-muted`. Label above in `label`, `space-2` gap.

## Behaviour
- Accept "80", "80.0", "80mm"; store mm. Round display to the field's precision (sizes 0.1 mm, heights 0.01 mm).
- Arrow keys step by the precision; Shift+Arrow by 10×.
- Width and height are linked to the image aspect by default; the link toggle sits between them.
- Invalid input reverts on blur and shows the reason as a `caption` in `danger` under the field.

## Consumer provides
value, unit (always mm for lengths), precision, min/max, label, disabled.
