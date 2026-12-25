The top of the Layers + Model settings column (#150, #154): every image in the project as a layer, front first, and the actions on the selected one. It replaces the stacked image rows of the four-column layout and takes over their #79 grip and drop line.

## Anatomy
- **Header** (40px, `line` under it): "LAYERS" in `column-header`; the count in `value` / `ink-muted` ("3 of 8": images in the project, of `MAX_ADDED` + 1); **Add image** (icon button, download glyph). Add image picks one or more files (#149).
- **Rows** (48px, 8px inline padding, 8px gap), front first: the layers from the end of `settings.added`, then A.
  - Grip (`ink-faint` "⋮⋮", 10px), dragging the row; the row it lands above shows the drop line (`side-b`, 2px).
  - Eye (24px icon button): placed or not. Its label says what a click does ("Image C is placed; click to set Not placed").
  - Thumbnail 48 x 32 on `canvas`, `line` border, `radius-sm`; the selected row's border is its side color.
  - Letter badge (16px, `mono` 10px bold): A on `side-a`, B on `side-b`, C onward on `line-strong` with `bg-000` text. The letter comes from the layer's id (`letterOfId`), so moving a layer never renames it.
  - Name (`body`, ellipsis) over where it goes (`caption`, `ink-muted`): "Merged · 100%", "Back face · Horizontal", "Not placed"; A's reads "Base · outline and size".
- **A's row** is last, with a `line` rule above it: no grip, a lock (14px, "Locked base") in place of the eye. It cannot be dragged, hidden or moved.
- **Action bar** (4px 8px padding, `line` under it): Bring to front, Send to back, Make primary, then on the right Remove (with the image's letter in its label). Each acts on the selected row and is disabled where it would do nothing.

## States
- Selected: `side-b-soft` fill and a 2px inset bar on the left in the layer's side color (`side-a` for A). Hover: `bg-300`.
- Keyboard: the list is a listbox; Up / Down select, Alt+Up / Alt+Down move the selected layer a step (#79), Delete asks to remove.
- A move is one undo step and changes no color or cluster id.
- While the image editor is open (#76): the edited image stays selected, and a click on another row, or Up / Down, edits that image instead (#256). With nothing changed since the editor opened it switches at once; else the themed dialog asks "Keep your edits to A before editing B?" with Cancel, Discard edits and Keep edits (Keep is Done; Discard takes the image back to how it opened; Cancel stays). The grip, the eye, Add image, Alt+Up / Alt+Down, Delete and the action bar are disabled.

## Consumer provides
the layers in order (id, letter, name, thumbnail, placement text, placed), the selected key, and the callbacks: select, switch the editor to another image (#256), move(id, toIndex), toggle placed, add, make primary, remove.
