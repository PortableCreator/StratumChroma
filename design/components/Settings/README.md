App settings and help (#123), from the title bar's **Settings** button (a ghost icon `Button`, a gear), which replaced the question-mark Take the tour button. App-wide and remembered between launches (the app preferences), never per project.

## Parts
- `sp-flyout` (`role="dialog"`, `aria-label="Settings"`): 320px, under the button and right-aligned to it, `bg-200`, 1px `line-strong`, `radius-lg`, `shadow-flyout`, `space-4` padding; above the columns, below a `Dialog`.
- Sections, each with a `colhead` heading:
  - **Performance**: *Image processing*, a `SegmentedControl` of **Off** / **Balanced** / **Fast**, and one `meta` sentence for the one chosen, saying what it costs:
    - Off: "No extra cores or memory. Noise reduction still uses the graphics card when there is one." (#127 runs it on the GPU whatever this says; the setting is about CPU cores.)
    - Balanced (the default): "Noise reduction and Sharpen use 2 more cores, about 110 MB more memory."
    - Fast: "Noise reduction and Sharpen use up to 6 more cores, about 330 MB more memory."
    The JavaFX app leaves Performance out until it has something to set: its filters run in one process with no worker pool, so the three choices would change nothing (GPU filters are #167).
  - **Help**: **Take the tour** (a default `Button`), and the version in `ink-faint` ("Version 0.3.0"). Later help pages go here.

## Behaviour
- The button toggles the flyout; Esc, a click outside it or choosing Take the tour closes it, and focus goes back to the button.
- A change applies at once, without a restart; nothing in the project changes, so it is not an undo step and nothing becomes unsaved.

## Consumer provides
the current choice, the version, and what Take the tour does.
