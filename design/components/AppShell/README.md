The app shell is the window: a title bar over four fixed-order columns.

## Structure
- Title bar, `titlebar-h`, on `bg-000`: app name in `display` 600, project name in `ink-muted` followed by "· unsaved" while it has unsaved changes; **Settings** (a ghost icon `Button`, a gear, #123: app settings and help, including Take the tour; see `Settings`), then Undo and Redo as ghost icon `Button`s (disabled with nothing to step to; Ctrl+Z, Ctrl+Y / Ctrl+Shift+Z) just left of the native caption buttons at the right (Windows Mica/backdrop is fine behind it). Questions that need an answer (unsaved changes) are a `Dialog` over the whole window, never a Windows pop-up.
- Columns: the four parts of `design/README.md`'s Layout table, in that order, separated by 1px `line` hairlines.
- Each column: a 40px header (`column-header` text, optional right-side readout in `value`) and a body with `space-3` padding.

## Columns
See the Layout table in `design/README.md` (#150): 1. Projects (`ProjectList`, New, Open and Save project), 2. Layers + Model settings, 3. Image + Properties (the tools panel while editing), 4. Model preview.

## Rules
- The order follows the work, left to right; never reorder.
- Model settings and Properties scroll within their columns; the Image column's pane and Model preview never scroll, their viewports fill them.
- The image editor widens column 3 and hides Model preview and Model settings (`design/README.md`, Editing pixels); nothing else changes a column's width.
- Column 1 is collapsible and starts collapsed, as a 48px icon rail (expand, New project, Open project, Save project); a button in its header expands or collapses it. Under 1280px window width it is always the rail. Minimum window width `window-min`.
- Drag-and-drop an image anywhere on the window imports it into the open project.

## Consumer provides
the four column contents and the project name.
