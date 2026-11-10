The app shell is the window: a title bar over four fixed-order columns.

## Structure
- Title bar, `titlebar-h`, on `bg-000`: app name in `display` 600, project name in `ink-muted` followed by "· unsaved" while it has unsaved changes; **Settings** (a ghost icon `Button`, a gear, #123: app settings and help, including Take the tour; see `Settings`), then Undo and Redo as ghost icon `Button`s (disabled with nothing to step to; Ctrl+Z, Ctrl+Y / Ctrl+Shift+Z) just left of the native caption buttons at the right (Windows Mica/backdrop is fine behind it). Questions that need an answer (unsaved changes) are a `Dialog` over the whole window, never a Windows pop-up.
- Columns: `col-library` | `col-settings` | 3fr | 2fr (column 4 only once generated; until then column 3 is 1fr) (column 3 is wider because each image row is split into Original | Result), separated by 1px `line` gutters (`gap:1px` over a `line` background).
- Each column: a 40px header (`column-header` text, optional right-side readout in `value`) and a body with `space-3` padding.

## Columns
1. **Projects**: `ProjectList`.
2. **Model settings**: Max colors and Merge similar (`Slider`), the palette (`SwatchList`), Depth (`DepthStack`), Shape, Size (`NumberField`s), Mesh grid, and at the bottom Save project.
3. **Image preview(s)**: `Viewport`, image mode, one row per image, each with **Edit**; **Add image** in the header. In edit mode only the edited row shows, with that image's **Image settings** under it: its own clean-up `Slider`s (a new image starts at the defaults); **Transparent colors**: the palette as chips, click one to make it clear in this image only (struck through while clear, click again to restore) — on A a hole like PNG alpha, on a merged B the base shows through, on a back-face B the back fill; under the chips a **Background only** checkbox (off by default) with one meta line: the clear colors go only where they reach the image's edge, so artwork of the same color inside the image stays (a checker baked into a JPG), and changing it empties that image's clear colors to be picked again (#145); for side B its placement (Not placed, Merge onto front, Back face), mirror and transform; Make primary and Remove.
4. **SVG preview** or **Model preview** (by the SVG | 3D model switch in column 3's export bar). Hidden until **Generate** in that bar opens it; while the model is open in 3D mode that button reads **Render model** instead (`col-settings` | 1fr without it); its close (×) hides it again. **Save SVG** and **Save one per color**, or **Save 3MF** and **Save STL**, sit at its bottom.

## Rules
- The order follows the work, left to right; never reorder.
- Column 2 scrolls on its own, and so does Image settings; columns 3 and 4 never scroll otherwise, their viewports fill them.
- Edit mode changes column 3's rows, never a column's width.
- Column 1 is collapsible and starts collapsed, as a 48px icon rail (expand, New project, Open project); a button in its header expands or collapses it. Under 1280px window width it is always the rail. Minimum window width `window-min`.
- Drag-and-drop an image anywhere on the window imports it into the open project.

## Consumer provides
the four column contents and the project name.
