Sliders set a bounded value the user tunes by eye: Max colors and Detail.

## Anatomy
Label row (label left in `label`, live value right in `value` with its unit), the native range input tinted with `side-a` via `accent-color`, and tick labels in `caption` / `ink-faint`.

## Instances
- **Max colors**: integer 2 to 16, default 6. Ticks at 2, 4, 8, 12, 16. The value reads "6 colors". Loading side A sets it to the colors the image really has (#68), and its HelpTip says so first ("Set to 11 from the image.") until the value changes; an opened project keeps its own.
- **No note under a slider that comes and goes with its value** (#120): it moved the controls below mid-drag. An explanation goes in the slider's HelpTip (`help`), which floats over the layout.
- **Detail**: 0 to 100%, default 50. End labels "Smooth" and "Fine" instead of numbers. Higher detail keeps smaller islands of color; lower merges specks into neighbours. The size is measured on the printed model, not in pixels: Smooth merges islands under 2 mm², the default 50% under 0.5 mm², Fine none — so small lettering survives the default at any image resolution.
- **Minimum line width**: 0 to 1.2 mm in steps of 0.05, default 0. Placed after Detail. The value reads "off" at 0, else "0.40 mm"; end labels "Off" and "1.2 mm". Features narrower than this on the printed model are thickened when they are lines, or folded into their neighbour when they are slivers, so nothing is narrower than a nozzle line.

- **Noise reduction** (the image editor's Effects, #76 E8): 0 to 100%, default off; end labels "Off" and "Smooth". Its method (Bilateral | Guided | Median | Non-local means) is a dropdown before the track on the same row (`sp-slider--lead`), the ends under the track; the slider is the strength, and the HelpTip explains each method.

## Behaviour
- Preview updates once the drag rests: while the pointer is down, a change runs after 300 ms without movement, and letting go runs at once; a keyboard step runs after ~150 ms (#118). The 3MF mesh regenerates on release.
- Arrow keys step by 1; Page Up/Down by 10% of the range.
- Max colors is the filament count: each color is one body and one filament (T1, T2, …). There is no separate slot setting to reconcile it with.

## Consumer provides
min, max, step, value, label, unit or end labels, and the change handler.
