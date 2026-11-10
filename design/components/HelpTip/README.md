A small help button next to a control's label whose explanation floats over the layout instead of taking room in it (#120). For notes that used to appear under a slider for some values and push the controls below it while the slider was dragged.

## Parts
- `sp-help`: inline, next to the label text, 16px.
- `sp-help-btn`: a ghost icon button, a 14px help glyph (a circled question mark) in `ink-faint`, `ink` on hover and focus; `cursor: help`. `aria-label="About {label}"`, `aria-describedby` the tip.
- `sp-help-tip` (`role="tooltip"`): floats below the button, 240px wide at most, `bg-300`, 1px `line-strong`, `radius-md`, `shadow-flyout`, `space-2` × `space-3` padding, 12/18 `ink`. Above the column's content; it never changes the height of anything.

## Behaviour
- Shown while the button is hovered or has keyboard focus (`:hover`, `:focus-within`); hidden otherwise. No click needed, nothing to dismiss.
- Always in the DOM, so a screen reader reads it with the button.
- Never the only place for something the user must act on: that is an `InlineNotice`.

## Copy
One or two plain sentences: what the control does, then the case worth knowing ("With Flatten shading on, …"). A value the app set for the user goes first ("Set to 6 from the image.").

## Consumer provides
label (for the accessible name), text.
