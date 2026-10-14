# Primitive shapes as the carrier for an image skin

**Labels:** `enhancement`, `pipeline`, `ui`

## What

Let the model's outline come from a chosen primitive shape rather than the
image's bounding box. The image becomes a skin applied to that shape's front
face: pick a rounded rectangle, circle, hexagon, tag or keychain blank, drop an
image on it, and the colors are reduced and split into bodies exactly as they
are today — but the silhouette is the shape, not the picture.

This is the smaller half of the keychain / 3D-art use case.

Note that arbitrary outlines **already work**: PNG alpha under 128 becomes
`NO_MATERIAL`, so a transparent background and a punched ring hole both come
through as real geometry. This issue is not about making outlines possible, it
is about making the common ones parametric — no image editing, exact corner
radii, a hole positioned in millimetres rather than pixels, and an outline that
does not inherit the mesh grid's stair-stepping.

## Why

- Keychain blanks need a ring hole and rounded corners that no amount of image
  editing should be required to produce.
- Coasters, badges, tokens and magnets are all "a standard shape with artwork
  on it".
- The alpha channel then stays free for artwork cut-outs, instead of doing
  double duty as the outline.

## How it fits the current pipeline

The mesher already works from binary masks, so most of this is a mask
intersection rather than new geometry code.

- `src/core/shapes.ts` (new): rasterise a shape to a `Uint8Array` mask over the
  working grid. Start with `rect`, `rounded-rect`, `circle`, `hexagon`,
  `tag`. Each shape takes its own parameters (corner radius, aspect) plus an
  optional hole (centre, diameter, inset from an edge).
- `src/core/pipeline.ts`: after quantisation, set every pixel outside the shape
  mask to `NO_MATERIAL`. Everything downstream — coverage, despeckle, depth
  ranks, the mesher, the backing layer — already treats `NO_MATERIAL` as a
  hole, so no other core change should be needed.
- Fit mode for the artwork inside the shape: `cover` (crop) or `contain`
  (letterbox). `src/core/compose.ts` already has `fitOnto` for `contain`.
- `src/ui/SettingsColumn.tsx`: a Shape group above Size. It is about the model
  outline, so it belongs with Size rather than with Colors.
- The image viewport should show the shape's edge over the artwork so the crop
  is visible before export.

## Acceptance criteria

- [x] At least five shapes, each with its own parameters, selectable in the
      settings column.
- [x] An optional hole, positioned relative to an edge, that survives into the
      exported mesh as a real hole (not a painted region).
- [x] Artwork fit mode: cover and contain.
- [x] The shape outline is drawn over the image preview.
- [x] Depth mode and the blank back face both respect the shape.
- [x] `npm run verify` covers: pixels outside the shape are `NO_MATERIAL`; the
      hole is absent from every body; the shape's area matches its analytic
      area within one percent.

## Open questions

- Should a shape be usable with no image at all, as a blank to be painted
  later? That mostly falls out of the work, but it needs an empty-state answer
  in the viewport.
- Custom shapes from an SVG path is the obvious next step; out of scope here.
