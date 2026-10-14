Sliders set a bounded value the user tunes by eye: Max colors and Detail.

## Anatomy
Label row (label left in `label`, live value right in `value` with its unit), the native range input tinted with `side-a` via `accent-color`, and tick labels in `caption` / `ink-faint`.

## Instances
- **Max colors**: integer 2 to 16, default 6. Ticks at 2, 4, 8, 12, 16. The value reads "6 colors".
- **Detail**: 0 to 100%, default 50. End labels "Smooth" and "Fine" instead of numbers. Higher detail keeps smaller islands of color; lower merges specks into neighbours. The size is measured on the printed model, not in pixels: Smooth merges islands under 2 mm², the default 50% under 0.5 mm², Fine none — so small lettering survives the default at any image resolution.

## Behaviour
- Preview updates live while dragging (debounced ~150ms); the 3MF mesh regenerates on release.
- Arrow keys step by 1; Page Up/Down by 10% of the range.
- Max colors is the filament count: each color is one body and one filament (T1, T2, …). There is no separate slot setting to reconcile it with.

## Consumer provides
min, max, step, value, label, unit or end labels, and the change handler.
