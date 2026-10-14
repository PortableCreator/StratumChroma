The swatch list shows the colors extracted from the image, one row per color body in the 3MF.

## Anatomy (per 32px row)
Chip (20px, `radius-sm`, `line-strong` inset ring so pale colors don't vanish), hex in `hex` style, a coverage bar in `ink-muted`, coverage % in `value`, and its filament ("T1"…): one per color, numbered by coverage, the same names the 3MF gives its bodies.

## Behaviour
- Sorted by coverage, largest first. Rows sit on `bg-200` divided by `line`.
- Click the chip to override the color with a picker (match a real filament); the row keeps the original hex as a tooltip.
- Drag one row onto another to merge two colors into one body.
- Two ways to drop a color, both revealed on hover or focus, in either mode:
  - **Make transparent** (a struck-square icon, #38): the color becomes clear in the base and a merged image. Its areas leave the SVG and the model (a hole on the base, the base showing through an added image), and nothing grows into them. For an SVG's background (a slicer imports an SVG's whole outline as one part) and an added image's background.
  - **×, remove:** the color folds into its neighbours, for cleaning up the palette.
- A transparent color **keeps its row, in place**, shown as transparent: a checkerboard chip, its hex, "Transparent" where the coverage bar was, no filament (it prints nothing), and a restore button (↺) instead of the ×. **Restore all** brings back removed and transparent colors alike.
- The chip colors are the user's data. Never reuse them for UI chrome.
- Hover or focus a row to find that color: in every image view, every other color fades to 15% so its pixels stand out over the checkerboard. Leaving the row restores the view. The highlight is a lens on the image only; it never changes the result or the model.

## Consumer provides
an array of { hex, coverage, slot }, and handlers for override, remove and merge.
