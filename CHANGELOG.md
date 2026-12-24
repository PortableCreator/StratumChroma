# Changelog

Newest first. Each merged pull request adds its user-facing change under the unreleased version; the release review dates it and copies the list into the release notes.

## Unreleased

- The 3D preview shows the whole model when it opens and when Front, Back or Iso is chosen: a square or tall model's top and bottom were cut off.
- StratumChroma is rebuilt in Java 27 and JavaFX 27 (#159). It makes the same models and SVGs (Electron 0.4.0's release checks pass on it) with about a third of the memory: three merged images take about 300 MB instead of about 1,050 MB, and the installed app is 123 MB instead of 321 MB.
- Linux: a deb, an rpm and an AppImage, beside the Windows Store package. The deb and rpm open `.scproj` projects by double-click; the AppImage is one file that runs on most distributions without installing (#166).
- A new layout (#150): the project list as a rail; Layers above Model settings; the image with its Properties; and the Model preview, where images are placed with the placement box, rulers and guides, and zoomed and panned (Ctrl+wheel, Ctrl +/-/0, the zoom chip; wheel, middle drag or Space+drag pans).
- The 3D preview orbits, pans and zooms, with Front, Back and Iso views and an axis gizmo; it says so when the computer cannot draw 3D, and the saves still work (#165, #182). A `.scproj` given on the command line opens.
- Noise reduction has a fourth method, Non-local means (#142).
- While a model builds, the output header sweeps and the model turns (off under reduced motion, #153). Files past the 8-image limit are named in one warning (#149).
- 3MF exports put each part on its own filament (T1, T2, …), named with its color, and leave the slicer's printer settings alone.
- Alt works with the eyedropper again, as in 0.4: held, it shows every eyedropper and marks the color under the pointer in the palette; Alt + click on a picture or a palette row arms that row's eyedropper (#56).
- Depth's rows show each color's hex and starting height in full (the height's unit is in its tooltip).
- Resizing the window no longer marks the 3D model "Out of date." or rebuilds it with Auto-render on: only the picture is redrawn at the new size.
- New projects start in 3D model mode, with SVG one click away; the switch reads 3D model | SVG, the default first.
- The 3D / SVG output in the Model preview grows with the window (40% of the column), instead of staying 300 px tall.
- The 3D preview draws the model solid: it showed the inside of each color, its far walls through gaps where the tops should be. Exports were not affected.
- The Done / Failed notice after a save is one line in the output's foot (the whole sentence in its tooltip), so it no longer shrinks the 3D or SVG view when it appears.
- Settings and exported 3MF files give the app's version as 0.5.0, not 0.5.0-poc.
- Exporting no longer resizes the model and leaves unsaved changes: a size field that had focus wrote back the value it showed before the last update once the save dialog took the focus.

## 0.4.0 (2026-11-10)

- Ticking or unticking Background only now clears that image's transparent colors, so they are picked again for the new mode; colors chosen under one mode cleared different areas under the other. Other images keep theirs, and Undo brings both back (#145).
- Small details drawn in two shades are no longer erased by Detail when they are big enough together: the hole in the "e" of a logo with a shadow inside it, a thin outline around small text, or a letter's anti-aliased edge. They now print in one color, the larger shade. Small holes inside letters (the counters of A, B or R in small text) are kept too, down to a fifth of the size Detail removes (0.1 mm² at the default), in the color that shows through rather than the shade along the letter's edge. A speck on the background or on an edge between two colors still goes as before (#140).
- The image rows are layers, front first, with A always at the bottom: with three or more images, drag a row by its grip or press Alt+Up / Alt+Down to move it, or use Bring to front / Send to back in its settings. The one in front wins where images overlap. A move can be undone, keeps the colors, and is saved with the project. Each image keeps its letter when it moves (#79).
- A project can hold up to eight images: Add image or a drop adds C, D and so on, up to H, each a layer over A with its own row, Image settings and placement. Any one of them can go on the back face (choosing it moves the image already there to the front), and dragging one snaps to the edges of every other image on the same face. Placing an image raises Max colors to fit its colors too, and an image's Transparent colors list shows only its own colors, with the cleared parts shown on its row (#74).
- Noise reduction has a choice of method under its slider: Bilateral, the default and the same as before, evens out soft noise and grain; Guided does the same with no halo along edges and keeps small text better at high strength; Median removes specks and scan dust and keeps edges straight. The slider stays the strength; each image keeps its own choice, and older projects open as Bilateral (#142).
- Dragging Noise reduction, Sharpen, Local contrast or Flatten shading no longer uses more and more memory: on a large image a few sweeps could reach gigabytes. Only the last two values per image are kept, so stepping back to the previous value is still instant (#90).
- Dropping an image on a project that already has two no longer silently replaces image B (its settings and placement were lost, past Undo); the app now says it wasn't added. Dropping several files adds them in order and names any that weren't (#74).
- Projects are saved in a new format, ready for more than one added image. Older projects open as before; an older version of the app says a project saved by this one needs an update, instead of opening it without image B (#74).
- Every change on a large image is quicker (a Detail step on a 2000 px image: about 0.4 s, from 0.65 s): the Result pane is now drawn only as sharp as it is shown on screen, and redrawn sharper if the window grows. Saved files are unchanged (#118).
- A newly loaded image shows up about twice as fast: the number of colors is worked out alongside the first picture instead of before it, and Max colors updates once that picture is complete (#118).
- The ? in the title bar is now Settings (a gear), with the app's settings and help: Image processing chooses how many cores Noise reduction and Sharpen may use (Off, Balanced, the default, or Fast) and says how much memory each costs; it is remembered and applies at once. Take the tour is there too (#123).
- Noise reduction runs on the graphics card when there is one, so its steps on a large image take about as long as any other change, at any level (a 2000 px image at Noise 100: about 0.9 s, from 2–4 s). Without a usable graphics card it runs on the processor as before (#127).
- Very small images (under 32 px, such as pixel icons) no longer get extra in-between colors along their edges: a 16 px three-color image gave seven colors (#104).
- Moving a slider no longer makes a note appear or vanish and push the other sliders around. Those explanations are now behind a small help button next to the slider's name, shown on hover or keyboard focus (#120).
- Generate (and Render model) no longer greys out after every change: it stays clickable while the image updates and uses the latest settings (#119).
- Noise reduction and Sharpen now use several processor cores on large images, so their steps are up to about 40% faster; the result is exactly the same (#118).
- Changes show sooner on large images: the result appears at the Mesh grid's resolution first and sharpens a moment later. Dragging a slider now waits until it stops moving, and letting go updates at once, so the image isn't recomputed for every step of the drag (#118).
- A project saved by 0.2 whose image A had transparent padding now opens with image B where it was on the art; it could open smaller and shifted (#97).
- With a Shape, a line that Minimum line width thickens onto the base color now shows thickened in the Result pane too, as it prints; only the model and SVG had it (#89).
- Exported 3MF files now always name the app version that made them; a release could label them with the previous one (#95).
- Saved SVGs now come out at exactly the Width and Height shown; an image could render a few hundredths of a mm narrow (#94).
- Clicking the option that is already selected (SVG / 3D model, Cover / Contain) no longer redoes the image, adds an Undo step or marks the project unsaved (#96).
- Selecting the other image right after moving one no longer leaves the moved image's Result pane blank (#92).
- While "Save changes?" is open, clicking beside it no longer lets Tab, Esc, Ctrl+Z or Ctrl+S reach the app behind it, and pressing the close button twice no longer leaves a question that never finishes (#93).
- A damaged or hand-edited project file no longer leaves a white window: every setting is checked when it opens, and a bad one falls back to its default. If the window ever fails to draw, it now says so and offers Reload (#91).
- The window can always be closed: with unsaved changes, a crash no longer leaves it stuck until Task Manager, and if the app stops responding, closing it asks whether to keep waiting or close without saving (#98).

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
