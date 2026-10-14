The project list fills column 1. It shows projects and nothing else: no images, no save button. Images are added in column 3 (Add image) and managed in their Image settings (Edit on their row); Save project sits with Export at the bottom of column 2.

## Anatomy
A section headed "Projects" in `column-header`, with a collapse button at the right of the column header. Then rows `row-h` tall (32px thumbnail on `canvas`, name in `body`, a `caption` / `ink-muted` line under it):
- **New project**: starts an empty project. While the project you are working in has never been saved, this row is selected: it *is* that project, and the app opens on it.
- **Open project…**: picks a `.scproj` file.

Then "Recent": one row per recently saved or opened project, newest first, at most 8. Thumbnail: side A at save time; under the name, the date. The project you have open is the selected row. A recent file that has gone missing is dropped from the list, and the reason is shown.

Ask before discarding only when there is something to lose: changes made since the project was last saved, opened or started. A fresh app, a just-opened project, or a just-saved one never asks. New, Open and Recent all follow this. Unsaved changes show in the title bar as "· unsaved" after the project name.

## Collapsed (the default)
A 48px icon rail: the expand button in the header, then New project and Open project as icon buttons with tooltips. Below 1280px window width the column is always the rail.

## Rules
- Selected row: `side-a-soft` fill. Hover: `bg-300`.
- A project holds at most two images: the first imported is side A, the second side B.
- A `.scproj` is one file with both original images inside, so it never points at images that moved. Errors say what to do: "Couldn't open old.scproj. It isn't a StratumChroma project."

## Consumer provides
the current project's path, the recent list, and whether the column is collapsed.
