Buttons trigger one action; the primary variant is reserved for Export 3MF.

## Variants
- `sp-btn sp-btn--primary`: `side-a` fill, `on-side-a` text. One per window: Export 3MF, pinned to the bottom of the Settings column.
- `sp-btn`: `bg-200` fill, `line-strong` border. Import image, Add secondary image, Regenerate.
- `sp-btn--ghost`: no fill or border until hover (`bg-300`). Reset, Cancel, toolbar actions.
- `sp-btn--icon`: square `control-h`, icon only; always give it an `aria-label` and a tooltip.

## Consumer provides
The label (verb first, sentence case: "Export 3MF", "Add secondary image"), an optional 16px leading icon, and the disabled state.

## Do / don't
- Disable Export while a regenerate is running; don't hide it.
- Don't put two primary buttons in one view.
- Height is always `control-h`; text in `button` style.
