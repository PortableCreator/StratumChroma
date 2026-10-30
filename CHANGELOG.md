# Changelog

Newest first. Each merged pull request adds its user-facing change under the unreleased version; the release review dates it and copies the list into the release notes.

## 0.3.0 (2026-10-30)

- Models with small holes no longer get open edges that slicers offer to repair: a face next to two holes lined up diagonally is now closed (#88).
- Clearing a number field (Width, Height, Thickness…) to type a new value no longer breaks the model: with Width and Height linked, an empty Width used to make Height blank and the project unsaveable. A value outside a field's range is ignored until it is valid (#87).
- With a color made transparent, changing Detail, Edge smoothing, Straighten outlines, Minimum line width or the removed colors no longer makes another color disappear (#86).
- A small image (or a small drawing on a large transparent canvas) no longer freezes the app for minutes on load: Edge smoothing's work is capped for artwork scaled up a lot (#85).
- The rulers now sit along the top and left edges of the Result pane instead of hugging the picture, so they stay put when the size changes; their scale runs on past the model, guides cross the whole pane and can be placed off the model, and dragging a guide off the pane removes it (#81).
- Size has Width and Height, linked by default: change one and the other follows; unlink them to set each alone (image A, or a circle or hexagon Shape, is then stretched to fit). Without a Shape the size is now image A's printed part, so transparent padding or a background made transparent no longer makes the print smaller than Width. A Shape's Height has moved into Size, and the 3MF, STL and SVG are now exactly the size shown (#72).
- Exported 3MF files open in 3D Builder and other Windows 3D apps without "One or more objects are invalidly defined". A color on both the blank back and the art (or on both faces) is now two touching parts, the lower one named "back" in the slicer, and two pixels of a color that meet only at a corner no longer touch there (#82).
- Rulers (the checkbox in the image preview header, remembered between launches) show millimetres along each image's Result pane, from the center like the X / Y fields. Drag from a ruler to add a guide (whole mm, Shift for 0.1 mm) that a moved image snaps to; drag it back to the ruler to remove it, double-click it to type a value, or Clear guides. Guides are saved with the project and undoable (#65).
- Unsaved changes are asked about in a dialog that matches the app instead of a Windows pop-up, with Save, Don't save and Cancel; closing the window with unsaved changes now asks too, instead of losing them (#70).
- Max colors is now set from the image when you load it: a flat logo gets its own number of colors (the tour's sample, 11), a photo gets 16, and a note under the slider says so. Moving the slider keeps your value, and an opened project keeps its saved one (#68).
- A short tour on the first launch walks through the main features, one step at a time; Take the tour (the ? in the title bar) starts it again, and Use a sample image gives it a picture to point at (#62).
- Images are now moved, scaled and rotated on their Result pane in the image preview (click the image's row, then drag its box), in SVG mode too; the model and SVG previews only show the result. While you drag, the image moves and resizes in the preview straight away, and its colors are reduced once when you let go. A drag snaps to the shape's center and edges, the other image and the ring hole, with a guide line; rotation snaps to 15° steps and scale to the shape's width or height. Hold Alt while dragging to place freely. Arrow keys move a selected image 0.5 mm (Shift: 5 mm). Fit image A shows Custom once image A has been moved or resized; choosing Cover or Contain fits it afresh . With the model open, the Generate 3D model button under the image preview reads Render model, replacing the one in the model view (#59).
- Hovering a color under Transparent colors in an image's settings now highlights it in the image, as hovering a palette row does; with Background only ticked, only the part that would clear (#63).
- Colors set to the same hex are one color: overriding a swatch to another swatch's color (or two swatches to one color) merges them into one row, one filament, one part in the 3MF and one SVG group; a merged row recolors as one, and Undo splits it. Each swatch has an eyedropper button: click it, then click a color in the Original or Result pane or another swatch to give the swatch that color; a Result pixel or a swatch gives its color exactly, so the two merge. Alt + click a color in the image (or a swatch) to pick for it: holding Alt shows every eyedropper and highlights the swatch of the color under the pointer; while an eyedropper is armed a loupe beside the cursor magnifies the pixels under it and shows the color a click picks (#56).
- A Shape is now a solid base in its own Base color (white by default, in the Shape group), with the images painted on its front: image A's clear areas and Contain's bars show the base instead of being cut out, and only the ring hole stays open. Projects saved with a Shape open this way too. Image A now fits inside the shape by default and can be moved, scaled and rotated on it like image B (fields in its Image settings, or the gizmo), and an image added to a shaped project starts on the front. A base color not in the image adds one filament; in an SVG it is its own group (#52).
- Minimum line width (Image settings, after Detail): lines thinner than the value in mm are thickened so they print, and slivers along an edge are folded into their neighbour; off by default (#15).
- Straighten outlines: a new image setting after Edge smoothing that turns wobbly edges into straight lines and clean curves, with fewer points in the SVG; off by default (#18).
- Sharpen slider in Image settings (after Noise reduction, off by default): narrows a soft or upscaled edge so its in-between shades no longer become colors or rims, with no halo and the printed colors still the image's own (#17).
- Local contrast slider in Image settings (off by default): lifts close shades apart before the palette is chosen, so a dull photo or a soft crease gets its own colors; the colors that print stay the image's own (#16).
- The Original pane keeps showing the image as loaded when a color is made transparent; only the Result, the SVG and the model drop it (#44).
- The image preview no longer stays faded after removing or clearing the swatch under the pointer (#42).
- Removing a color next to one made transparent (one shade of a checker background cleared, the other removed with ×) now clears it too, instead of filling it with another color (#53).
- Background only (Image settings, under Transparent colors; off by default): the clear colors go only where they reach the image's edge, so a checker baked into a JPG clears while white letters or grey highlights of the same colors inside the logo stay (#55).

## 0.2.0 (2026-10-14)

- Transparent colors: each swatch can now make its color transparent (next to ×, which still removes it into a neighbour), so a background leaves the SVG or the model. Each image can also make colors clear on its own (Image settings): a hole in the base, or the base showing through an added image (#38).
- Each image has its own clean-up sliders (Noise reduction, Flatten shading, Edge smoothing, Detail); an added image starts at the defaults, and a merged image's values apply to its own area only (#36).
- SVG mode, the new default: export a color-separated SVG (one group per color, real size in mm) or one SVG per color, for a slicer's SVG tool. Switch to 3D model in the export bar for the 3MF; projects from 0.1 open in 3D (#9).
- The 3D model is rendered on demand: its column stays hidden until Generate 3D model (under the image preview), and slider changes update the image preview only (a fifth faster per step at a 2048 grid, and no model upload). After a change the model shows "Out of date." with Render model; Auto-render brings back live updates. Export moved there as Save 3MF / Save STL, and always builds an up-to-date model first (#26).
- Settings split in two: Model settings (colors, palette, depth, shape, size, export) in their own column, and each image's settings under it in the image preview with Edit, so nothing needs scrolling to reach (#25).
- A second image is added to the preview only; it joins the model and the palette once you place it (merge onto the front, or the back face) (#25).
- Undo and Redo (Ctrl+Z, Ctrl+Y) for model edits: deleted colors, color changes, sliders, placement, depth and size (#28).
- The image preview fits the whole picture: tall and square images were cut off at the top and bottom (#27).
- One slider step now changes the result a little: the palette no longer jumps between two choices, and Mesh grid no longer changes the colors (#23).
- Soft JPG edges no longer leave a tan or pale rim between two colors (#10).
- Flatten shading at low values no longer paints brown areas where orange meets navy (#11).
- Noise reduction slider: smooths JPG noise before colors are chosen (off by default) (#12).
- Flatten shading follows real edges: outlines and close colors with soft edges stay apart (#12).
- Specks of a source pixel or two are cleaned up at any Detail, including 100% (#10).

## 0.1.0 (2026-10-06, Microsoft Store beta)

First release.

- Image to multicolor 3MF: up to 16 colors, one part and one filament per color; opens as one object in OrcaSlicer and Bambu Studio.
- Settings: Max colors, Detail, Merge similar, Flatten shading, Edge smoothing (#11).
- Clean boundaries along soft edges instead of flakes; removing a color repaints it from the colors around it (#10).
- Second image merged onto the front or placed on the back face, moved with a gizmo in the model view; a mirrored outline goes to the back automatically.
- Shapes (rectangle, rounded rectangle, circle, hexagon, tag) with an optional ring hole; PNG transparency cuts the outline.
- Depth mode for single-color printers, with a filament-swap list.
- Blank back face; smooth outlines; projects saved as one `.scproj` file.
