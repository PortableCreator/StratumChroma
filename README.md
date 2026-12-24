# StratumChroma

Turn an image into a color-separated SVG or a multicolor 3MF. StratumChroma
reduces a picture to a few flat colors, then either traces one SVG group per
color for a slicer to lay onto a model, or builds one mesh body per color and
exports a 3MF a multi-material slicer can print directly.

Windows and Linux desktop. From 0.5.0 the app is Java 27 + JavaFX 27 (`java/`);
the Electron + React + three.js build it replaces (0.4.x, `electron/` and
`src/`) stays in the repository until the Java build is out on the Microsoft
Store. macOS follows in 0.6.0 (#200).

![StratumChroma: a logo layered on a 16-color image](docs/screenshot.png)

## What it does

Four columns, left to right: projects; **Model settings** (Max colors, the
palette, depth, shape, size, export); the **image preview**, one Original |
Result row per image, where **Edit** opens that image's own settings under
it; and the **3D model**.

- **Max colors** — 2 to 16, k-means in CIELAB so the palette is perceptual.
  It is a ceiling: colors closer than **Merge similar** (about ΔE) become one,
  so JPG noise and a line's anti-aliased rim don't each take a filament. The
  palette starts from a deterministic split rather than random seeds, so one
  step of any slider moves the colors a little instead of jumping.
- **Noise reduction** — an OpenCV bilateral filter on the source before
  anything else; off by default.
- **Flatten shading** — grows the image into regions bounded by real (Canny)
  edges and paints each one its average, so colors split at edges rather than
  in the middle of a gradient or vignette; off by default.
- **Edge smoothing** — soft or JPEG edges come out clean: thin bands that are
  only a blend of their two neighbours (or a chroma-bleed rim) take a side
  instead of becoming a third color, then a relabel lets stray pixels follow
  their neighbours. The slider sets how strongly.
- **Detail** — merges small specks into their neighbours at the low end, keeps
  small islands at the high end. Measured in mm² on the model.
- **Remove a color** — the × on a swatch row drops that color and repaints its
  pixels with the nearest one still in the palette, so you can get down to the
  printer's slot count without re-reducing at a lower k.
- **PNG alpha is the silhouette** — transparent pixels carry no material, so
  the outline and any cut-outs (a keyring hole, for instance) become real
  geometry rather than a painted region. The cutoff is hard at alpha 128.
- **Shapes** — or let a parametric shape own the outline instead: rectangle,
  rounded rectangle, circle, hexagon or tag, with a ring hole placed in
  millimetres. The image is fitted in (cover or contain), and its transparent
  areas still cut open areas inside the shape.
- **Flip designs** — the base image's outline governs *every* face. A second
  image is a facepaint: clipped to that same silhouette, and wherever it is
  clear inside the outline, filled with its own base color (or one you choose)
  rather than becoming a hole. One shape, different art each side, and no way
  for the front half to end up overhanging empty space.
- **Placing the second image** — it is added to the image preview only, and
  joins the model and the palette once placed: merged onto the front face, or
  on the back face with its own mirror. Move, scale and rotate it with the
  placement box on its Result pane, or type the position in millimetres; drags
  snap to the face's edges and centre and to the other images. An image that is the base's mirrored outline (with its own
  transparency) is recognised as the reverse side, goes to the back, and stays
  locked in register.
- **SVG for your slicer** — the default output: a color-separated SVG, one
  group per color (T1, T2, …) at the real size in mm, for a slicer's SVG /
  emboss tool to lay onto your own model (PrusaSlicer, Bambu Studio,
  OrcaSlicer). Or one SVG per color. Switch the export bar to **3D model** for
  the 3MF.
- **Model on demand** — the 3D model column stays hidden while you clean up
  the image; **Generate 3D model** under the image preview opens it and builds
  the model, and Save 3MF / Save STL there write the files. After a change it
  shows "Out of date." with Render model, or Auto-render rebuilds it live.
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
- **Projects** — a project saves as one `.scproj` file with both images
  inside; recent projects are listed, and only unsaved changes prompt before
  they are discarded.
- **Export** — 3MF with one body and one base material per color. Binary STL
  is there too, for a quick slicer sanity check.

## Downloads

| OS | Package | Where |
|---|---|---|
| Windows | MSIX | the Microsoft Store |
| Linux | `.deb` (Debian, Ubuntu), `.rpm` (Fedora, openSUSE), `.AppImage` (any distribution, no install) | GitHub Releases |
| macOS | signed `.dmg` | from 0.6.0 (#200) |

The MSIX, deb and rpm register `.scproj` projects, so they open by double-click.
The AppImage runs without installing, so it registers nothing unless a tool
such as AppImageLauncher integrates it.

## Running the Java app (0.5.0)

Needs JDK 27 with the JavaFX 27 jmods and SDK, and OpenCV 5.0's Java build
(`opencv-500.jar` and its native library): the Windows release's `build/java`,
or `java/opencv/build-linux.sh` on Linux. Set `JAVA_HOME` to the JDK and
`OPENCV_JAVA_DIR` to that OpenCV folder.

```sh
cd java
./gradlew test                  # the golden suite (Electron's verify calls, replayed) and unit tests
./gradlew :chroma-app:run       # the app
chroma-app/package.sh           # a self-contained app image: jlink runtime + jpackage
TYPE=deb chroma-app/package.sh  # or rpm, appimage on Linux; msi on Windows
chroma-app/package-msix.sh      # the Store's MSIX (Windows SDK)
```

`TOOLS` points `package.sh` at the folder with `jdk-27*`, `javafx-jmods-27*`
and `javafx-sdk-27*` (required). jpackage cannot
cross-build, so each OS makes its own packages. The packaged app checks itself
against Electron 0.4.0's release checks with `StratumChroma --regress <outdir>
ChessKids.png Icon.jpg image_f767ce15.jpg` (37 checks).

`java/linux-check.sh` runs the whole Linux check in a throwaway Ubuntu 24.04
container (Docker): it builds OpenCV, runs the tests, makes the deb, rpm and
AppImage, installs the deb and runs `--regress` on it and on the AppImage. How
to run it is at its top; with `NEXUS_URL` set, its downloads go through that
Nexus proxy.

Issue numbers (#200) in the docs, the changelog and the commit messages refer
to the project's own tracker, not to GitHub's.

## Running the Electron app (0.4.x, until it is retired)

Needs **Node 20 or newer** — Vite 6 and Electron 33 both refuse older
runtimes.

```sh
npm install
npm run dev      # Vite + Electron with HMR
npm run build    # typecheck and bundle
npm run verify   # headless run of the pipeline, with assertions
npm run dist        # test build: release/win-unpacked/StratumChroma.exe
npm run dist:store  # MSIX package for the Microsoft Store, per release
```

If `npm install` leaves Electron without its binary, npm 11 blocked the
postinstall script: `npm install-scripts approve electron esbuild`, then
`node node_modules/electron/install.js`.

## How it is put together

The Java app (`java/`, Gradle):

```
chroma-core           the pipeline, ported line for line from src/core; OpenCV 5.0 through its Java bindings
chroma-services       the app state (runs, undo, unsaved changes, exports), decoding, dialogs, preferences
chroma-app            the JavaFX window, the --regress checks, package.sh / package-msix.sh, icons/
golden/               fixtures recorded from Electron's verify run (npm run golden), replayed by GoldenTest
opencv/               OpenCV 5.0 with Java built from source for Linux (and macOS, #200)
linux-check.sh        the Linux build, tests and packages in a container; what CI's linux job runs
```

The Electron app it replaces:

```
electron/main.ts      frameless window (native caption buttons), dialogs, file IO
electron/zip.ts       minimal OPC zip writer, so 3MF export needs no dependency
electron/preload.ts   contextBridge -> window.stratumchroma
src/core/             the whole pipeline, no React
src/core/worker.ts    owns the decoded images; runs the pipeline and exporters off the UI thread
src/core/cv.ts        OpenCV (opencv.js, WebAssembly) for denoise and edges; worker-only
src/state/store.ts    zustand; one pipeline run in flight, debounced ~150ms (none mid-drag); undo history
src/ui/               one file per column, plus primitives mapping 1:1 onto design/components
scripts/verify.ts     the headless pipeline check
```

The pipeline, all in `src/core/pipeline.ts`: on each image, bleed the edge
matte → noise reduction → flatten shading (both opt-in); then resample (or fit
into the Shape) → outline → place side B, then merge it or mirror it onto the
back → k-means in CIELAB (on the unplaced images at their own resolution, so
moving B or changing the mesh grid never changes the palette) → clean
boundaries (Edge smoothing) → despeckle by Detail → palette with coverage and
one filament per color → depth plan → mesh → 3MF. It runs on the mesh grid for the
model, and again at the artwork's own resolution for the image view.

Geometry lives on an integer lattice (`src/core/mesh.ts`) rather than in
millimetres, so the renderer, the 3MF writer and the STL writer all convert
from one source and vertices that should match are bit-identical. Each color
region is traced as a polygon and its stair corners are cut to diagonals, so
edges print as slopes rather than pixel steps; caps are triangulated, and every
body comes out closed.

## Design system

Everything visual comes from `design/`, which is the source of truth for
layout, color, type, states and copy. `src/styles/tokens.css` and
`src/styles/components.css` are verbatim copies of `design/tokens.css` and
`design/components/bundle.css` — change the design system first, then re-copy.
App-only layout lives in `src/styles/app.css`.

## Known gaps

This is a draft. Deliberately unfinished:

- **Swatch list** — the color override and per-row removal work; dragging one
  row onto another to merge a chosen pair, does not.
- **Alpha** — a hard cutoff at 128, so a soft or feathered edge snaps in or
  out rather than producing a chamfer.
- **Mesh** — outlines are smoothed to 45° at most: curves are short straight
  runs rather than true arcs. Raise the Mesh grid to make those runs finer.

What changed in each version is in `CHANGELOG.md`. What comes next: the STL import epic (#3) and its stages (#4–#8). `docs/issues/` keeps the original write-ups.
