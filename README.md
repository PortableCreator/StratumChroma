# StratumChroma

Turn an image into a color-separated SVG or a multicolor 3MF. StratumChroma
reduces a picture to a few flat colors, then either traces one SVG group per
color for a slicer to lay onto a model, or builds one mesh body per color and
exports a 3MF a multi-material slicer can print directly.

Windows and Linux desktop. From 0.5.0 the app is Java 27 + JavaFX 27 (`java/`);
the Electron build it replaces (0.4.x) is at tag `v0.4.0`. macOS follows in
0.7.0 (#200).

Source: https://github.com/PortableCreator/StratumChroma (Apache License 2.0).
Downloads are on its [Releases](https://github.com/PortableCreator/StratumChroma/releases)
page and in the [Microsoft Store](https://apps.microsoft.com/detail/9PKN94RJB7VN).
Website: https://portablecreator.github.io/stratumchroma

![StratumChroma: a logo layered on the sample image, with its 3D model](docs/screenshot.png)

## What it does

Four parts, left to right: the projects rail; **Layers** above **Model
settings** (Max colors, the palette, depth, shape, size); the selected image
with its **Properties** (placement, mirror, transform) and **Edit pixels**;
and the **Model preview**: the face as it will print, where images are placed,
and under it the 3D model or the SVG. Edit pixels opens the image editor: its
canvas takes the Model preview's place and Model settings' width, its tools
Properties'.

- **Max colors** — 2 to 16, k-means in CIELAB so the palette is perceptual.
  It is a ceiling: colors closer than **Merge similar** (about ΔE) become one,
  so JPG noise and a line's anti-aliased rim don't each take a filament. The
  palette starts from a deterministic split rather than random seeds, so one
  step of any slider moves the colors a little instead of jumping.
- **Image editor** — **Edit pixels** edits one image in its own pixels:
  Paintbrush, Eraser and Color picker; Rectangle, Ellipse, Lasso and Magic
  wand selections; the Paint bucket; Move, for the selected pixels or the
  selection alone; its own undo history. **Effects** change the whole image,
  one step each: Noise reduction, Sharpen, Local contrast, Flatten shading,
  Make a color transparent and Replace a color. **Clean-up** holds Edge
  smoothing, Straighten outlines, Detail and Minimum line width. **Done** hands
  the edit back as one undo step; the palette keeps its colors unless the
  effects changed.
- **Noise reduction** — an editor effect, with four methods: bilateral
  (OpenCV's edge-keeping blur), guided (keeps small text), median (for specks
  and dust) and non-local means (slowest, about a second on a large photo).
- **Flatten shading** — an editor effect: grows the image into regions
  bounded by real (Canny) edges and paints each one its average, so colors
  split at edges rather than in the middle of a gradient or vignette.
- **Edge smoothing** (Clean-up) — soft or JPEG edges come out clean: thin
  bands that are only a blend of their two neighbours (or a chroma-bleed rim)
  take a side instead of becoming a third color, then a relabel lets stray
  pixels follow their neighbours. The slider sets how strongly.
- **Detail** (Clean-up) — merges small specks into their neighbours at the
  low end, keeps small islands at the high end. Measured in mm² on the model.
- **Remove a color** — the × on a swatch row drops that color and repaints its
  pixels from the colors that border them, so you can get down to the
  printer's slot count without re-reducing at a lower k.
- **PNG alpha is the silhouette** — transparent pixels carry no material, so
  the outline and any cut-outs (a keyring hole, for instance) become real
  geometry rather than a painted region. The cutoff is hard at alpha 128.
- **Shapes** — or let a parametric shape own the outline instead: rectangle,
  rounded rectangle, circle, hexagon or tag, with a ring hole placed in
  millimetres. The image is fitted in (cover or contain), and its transparent
  areas show the shape's base color; only the ring hole is open.
- **Flip designs** — the base image's outline governs *every* face. A second
  image is a facepaint: clipped to that same silhouette, and wherever it is
  clear inside the outline, filled with its own base color (or one you choose)
  rather than becoming a hole. One shape, different art each side, and no way
  for the front half to end up overhanging empty space.
- **Placing the second image** — it is added to the Layers list only, and
  joins the model and the palette once placed: merged onto the front face, or
  on the back face with its own mirror. Move, scale and rotate it with the
  placement box on the face in the Model preview, or type the position in
  millimetres in Properties; drags
  snap to the face's edges and centre and to the other images. An image that is the base's mirrored outline (with its own
  transparency) is recognised as the reverse side, goes to the back, and stays
  locked in register.
- **SVG for your slicer** — or a color-separated SVG, one
  group per color (T1, T2, …) at the real size in mm, for a slicer's SVG /
  emboss tool to lay onto your own model (PrusaSlicer, Bambu Studio,
  OrcaSlicer). Or one SVG per color. Switch the Model preview's **3D model |
  SVG** to SVG; new projects start in 3D.
- **Model on demand** — the output row stays hidden while you clean up the
  image; **Render model** (or **Generate SVG**) under the face opens it and
  builds the model, and Save 3MF / Save STL there write the files. After a
  change it shows "Out of date.", or Auto-render rebuilds it live.
- **Full-quality preview, adjustable mesh** — the image view keeps the
  artwork's own resolution; the mesh grid (128–2048 px, shown with its cell
  size in mm) only decides how finely the model is cut. An exporter's dark
  anti-alias matte along the outline is bled away so it never prints as a
  ring.
- **Blank back face** — with a single image the reverse would show the artwork
  mirrored, so one color is laid across the whole back and the artwork sits on
  top of it.
- **Depth mode** — HueForge-style layered relief for single-color printers.
  Each color becomes a height band and the export carries a filament swap list
  ("Change to #3D5A80 at layer 7"). Front face only, so nothing is left
  floating; it switches off when the secondary image is on the back, with a
  notice saying why.
- **Undo / Redo** — every model edit (a removed or recolored swatch, a slider,
  placement, depth, size) steps back with Ctrl+Z and forward with Ctrl+Y, or
  the title bar buttons; a slider drag is one step.
- **Projects** — a project saves as one `.scproj` file with every image
  inside; recent projects are listed, and only unsaved changes prompt before
  they are discarded.
- **Export** — 3MF with one body and one base material per color. Binary STL
  is there too, for a quick slicer sanity check.

## Downloads

| OS | Package | Where |
|---|---|---|
| Windows | MSIX (automatic updates) | the [Microsoft Store](https://apps.microsoft.com/detail/9PKN94RJB7VN) |
| Windows | `.msi` | [GitHub Releases](https://github.com/PortableCreator/StratumChroma/releases) |
| Linux | `.deb` (Debian, Ubuntu), `.rpm` (Fedora, openSUSE), `.AppImage` (any distribution, no install) | [GitHub Releases](https://github.com/PortableCreator/StratumChroma/releases) |
| macOS | signed `.dmg` | from 0.7.0 (#200) |

The MSIX, MSI, deb and rpm register `.scproj` projects, so they open by double-click.
The AppImage runs without installing, so it registers nothing unless a tool
such as AppImageLauncher integrates it.

## Building and running

Needs JDK 27 with the JavaFX 27 jmods and SDK, and OpenCV 5.0's Java build
(`opencv-500.jar` and its native library): the Windows release's `build/java`,
or `java/opencv/build-linux.sh` on Linux. Set `JAVA_HOME` to the JDK and
`OPENCV_JAVA_DIR` to that OpenCV folder.

```sh
cd java
./gradlew test                  # the golden suite (frozen fixtures from 0.4.0), unit tests, tokens check
./gradlew :chroma-app:run       # the app
./gradlew :tools:tokens         # tokens.css and Tokens.java from design/tokens.json
./gradlew :tools:icon           # the icons and the tour's sample.png from chroma-app/icons/*.svg
chroma-app/package.sh           # a self-contained app image: jlink runtime + jpackage
TYPE=deb chroma-app/package.sh  # or rpm, appimage on Linux; msi on Windows
chroma-app/package-msix.sh      # the Store's MSIX (Windows SDK)
```

`TOOLS` points `package.sh` at the folder with `jdk-27*`, `javafx-jmods-27*`
and `javafx-sdk-27*` (required); every Gradle call needs `OPENCV_JAVA_DIR`.
jpackage cannot cross-build, so each OS makes its own packages. The packaged
app checks itself with `StratumChroma --regress <outdir> ChessKids.png
Icon.jpg image_f767ce15.jpg` (60 checks): Electron 0.4.0's release checks, the
Alt eyedropper, the image editor, switching layers while editing and every
tour step.

`java/linux-check.sh` runs the whole Linux check in a throwaway Ubuntu 24.04
container (Docker): it builds OpenCV, runs the tests, makes the deb, rpm and
AppImage, installs the deb and runs `--regress` on it and on the AppImage. How
to run it is at its top; with `NEXUS_URL` set, its downloads go through that
Nexus proxy.

Issue numbers (#200) in the docs, the changelog and the commit messages refer
to the project's own tracker, not to GitHub's.

## How it is put together

The app is in `java/` (Gradle):

```
chroma-core           the pipeline, ported line for line from Electron 0.4.0's src/core; OpenCV 5.0 through its Java bindings
chroma-services       the app state (runs, undo, unsaved changes, exports), decoding, dialogs, preferences
chroma-app            the JavaFX window, the --regress checks, package.sh / package-msix.sh, icons/ (with the source SVGs)
tools/                build-time only, never shipped: the :tools:icon and :tools:tokens tasks
golden/               fixtures recorded from Electron 0.4.0's verify run, frozen; replayed by GoldenTest
opencv/               OpenCV 5.0 with Java built from source for Linux (and macOS, #200)
linux-check.sh        the Linux build, tests and packages in a container; what CI's linux job runs
```

The pipeline, all in chroma-core's `Pipeline`: on each image, bleed the edge
matte → local contrast → noise reduction → sharpen → flatten shading (all
opt-in); then resample (or fit into the Shape) → outline → place the added
images, merged or mirrored onto the back → k-means in CIELAB (on the unplaced
images at their own resolution, so moving an image or changing the mesh grid
never changes the palette) → clean boundaries (Edge smoothing) → despeckle by
Detail → minimum line width → palette with coverage and one filament per color
→ depth plan → mesh → 3MF. It runs on the mesh grid for the model, and again
at the artwork's own resolution for the image view.

Geometry lives on an integer lattice (`Mesh`) rather than in millimetres, so
the renderer, the 3MF writer and the STL writer all convert from one source
and vertices that should match are bit-identical. Each color region is traced
as a polygon and its stair corners are cut to diagonals, so edges print as
slopes rather than pixel steps; caps are triangulated, and every body comes
out closed.

## Design system

Everything visual comes from `design/`, which is the source of truth for
layout, color, type, states and copy. The app's `tokens.css` and
`Tokens.java` are generated from `design/tokens.json` by `./gradlew
:tools:tokens`: change the design system first, then regenerate. The app's own
layout lives in its `app.css`.

## Known gaps

This is a draft. Deliberately unfinished:

- **Alpha** — a hard cutoff at 128, so a soft or feathered edge snaps in or
  out rather than producing a chamfer.
- **Mesh** — outlines are smoothed to 45° at most: curves are short straight
  runs rather than true arcs. Raise the Mesh grid to make those runs finer.

What changed in each version is in `CHANGELOG.md`. What comes next: 0.7.0 Lithophanes, then 0.8.0. `docs/issues/` keeps the original write-ups.

## License

Apache License 2.0: see `LICENSE` and `NOTICE`. The installers also bundle
OpenCV, Jackson, JavaFX and a Java runtime, each under its own license; see
`THIRD-PARTY-NOTICES.md`.
