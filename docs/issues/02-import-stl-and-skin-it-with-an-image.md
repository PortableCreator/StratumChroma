# Import an STL and skin it with an image

**Labels:** `enhancement`, `epic`, `pipeline`, `3d`

## What

Import an existing mesh (STL first, then 3MF/OBJ) and use an image to colour
it, the way OrcaSlicer's colour painting works — except the colours come from a
projected image rather than a brush. The result exports as the same multicolor
3MF this app already writes: one body per filament.

The target is custom keychains and 3D art, where someone already has the model
and wants artwork on it without hand-painting every facet.

## Why

Right now the model is always generated from the image: a flat slab, or a
depth-mode relief. That covers plaques and lithophane-style prints, but not the
large existing world of printable models that just need colour.

## How it fits the current pipeline

This is the biggest change proposed so far, because it inverts the data flow.
Today geometry is derived from the image; here geometry is an input and the
image only decides colour.

Roughly:

1. **Import.** `src/core/stl.ts` currently only writes; add a reader for both
   binary and ASCII STL. Weld vertices on import so the mesh is usable.
2. **Projection.** Map each surface point to a pixel. Planar projection along
   an axis covers keychains and reliefs and should ship first; cylindrical and
   spherical are the obvious follow-ups; real UV unwrapping is a separate
   project. The projection needs a gizmo in the model viewport — move, rotate
   and scale the image over the mesh — which is the bulk of the UI work.
3. **Colour assignment.** Sample the quantised image per triangle. The palette
   code in `src/core/quantize.ts` is independent of geometry and can be reused
   as-is.
4. **Splitting.** Triangles that straddle a colour boundary have to be cut, or
   the colour edges land on triangle edges and look ragged. Subdivide against
   the boundary, or refine the mesh near boundaries first. This is the hard
   part and deserves its own spike.
5. **Export.** Group triangles by colour into bodies. `src/core/threemf.ts`
   already writes one object per body from welded vertex/triangle arrays, so it
   should need little change once the split mesh exists.

The current `LatticeBody` type assumes an integer voxel lattice, which an
imported mesh will not sit on. Expect to generalise the body type to carry
plain float vertices, with the lattice becoming one producer among several.

## Acceptance criteria

- [ ] Binary and ASCII STL import, with a clear error for malformed files.
- [ ] Imported mesh renders in the model viewport with correct bounds and a
      size readout in mm.
- [ ] Planar projection of the quantised image onto the mesh, with an
      interactive gizmo for placement.
- [ ] Triangles are split at colour boundaries so edges follow the image, not
      the mesh topology.
- [ ] Export produces a 3MF with one body per colour that slices correctly in
      a multi-material slicer.
- [ ] Depth mode is disabled for imported meshes, with an `InlineNotice`
      explaining why — the same pattern the back face already uses.
- [ ] With an imported mesh as the base, every image is a **skin** and
      nothing else: Merge and Back face do not apply, and the placement
      dropdown shows `Skin` alone, disabled. The mesh owns the shape and
      both faces, so there is no front/back split for an image to choose.

## Risks

- Mesh splitting is where this will either succeed or bog down. Worth a
  timeboxed spike before committing to the rest.
- Triangle counts from real STLs are far higher than the voxel mesher's output.
  The viewport and the 3MF writer both need a look at performance.
- Imported meshes are frequently non-manifold or have flipped normals. Decide
  early whether to repair them or to refuse with a clear message.

## Suggested split

Land this as several issues rather than one:

1. STL import and display (no colour).
2. Planar projection and the placement gizmo.
3. Colour assignment without splitting (per-triangle, ragged edges) — already
   useful, and it de-risks the export path.
4. Boundary splitting.
5. Cylindrical and spherical projection.
