A question the app must have answered before it goes on (#70): unsaved changes, removing an image, and keeping edits when the image editor switches images (#256). It replaces the Windows pop-up (`window.confirm`), which ignored the theme and could only say OK / Cancel. Messages that need no answer stay `InlineNotice`s; file pickers stay the native Windows dialogs.

## Parts
- `sp-dialog-scrim`: covers the window (`rgba(0,0,0,.5)`) and takes every click, so nothing behind it changes while it is open. Above the tour's layer.
- `sp-dialog`: 400px (never wider than the window less 32px), centred, `bg-200`, 1px `line-strong`, `radius-lg`, `shadow-flyout`, `space-6` padding. `role="alertdialog"`, `aria-modal="true"`, labelled by its title and described by its sentence.
  - `sp-dialog-title`: 16px `display` 600, the question itself.
  - One plain sentence under it, in `ink`: what happens otherwise.
  - `sp-dialog-foot`: the buttons, right-aligned, the primary last (as the tour's Next).

## Behaviour
- Focus moves to the primary button when it opens, stays inside it (Tab and Shift+Tab cycle its buttons; a click on the scrim or the dialog's text does not move it, and focus that reaches the app behind is pulled back, #93), and goes back where it was afterwards.
- Esc is Cancel. Enter presses the focused button.
- One at a time; the caller awaits the answer. A question asked while one is open is answered Cancel at once (#93), so the first caller still gets its answer.

## Copy
**Unsaved changes** (New project, Open project, a recent project, closing the window):
- Title: "Save changes to {project}?"
- Sentence: "Your changes will be lost if you don't save them."
- Buttons: **Cancel**, **Don't save**, **Save** (primary). Save saves first and goes on only once it has; if the save is cancelled or fails, nothing is discarded. With no image there is nothing to save, so Save is left out.

**Remove image** (Layers' Remove, or Delete on the selected row):
- Title: "Remove image {letter}?"
- Sentence: "{file name} leaves the project. Undo can't bring it back."
- Buttons: **Cancel**, **Remove** (primary).

**Keep edits** (the image editor, another layer's row): "Keep your edits to A before editing B?" with Cancel, Discard edits and Keep edits; see `LayerPanel`'s README.
