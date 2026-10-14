# Changelog

Newest first. Each merged pull request adds its user-facing change under the unreleased version; the release review dates it and copies the list into the release notes.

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
