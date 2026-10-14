# Reposition added images over the base shape

**Labels:** `enhancement`, `ui`, `pipeline`

## What

Treat the base image as the object and every added image as a skin laid onto
it, with its own position, scale and rotation that the user can set.

Three parts were asked for together. Two of them already landed:

| Part | State |
| --- | --- |
| The base image holds the main shape | **Done.** Side A's alpha is captured before any compositing and governs the outline of every face. |
| Additional images just follow it | **Done.** A merged image is clipped to that outline; a back-face image is clipped to it and filled where it is clear. |
| Reposition the added images | **This issue.** Added images are centred and letterboxed, with no way to move, scale or rotate them. Images that are the base's reverse stay locked to `Auto` — see below. |

So the work here is the transform and its controls — plus the question of
whether "additional images" should stay capped at one.

## Why

An added image is currently forced to the centre at whatever scale fits the
grid. For a keychain that means a logo can only ever sit dead centre at full
bleed. Anything real — a mark in a corner, a motif rotated to follow the
tag's shape, a small badge over one part of the artwork — is impossible.

Repositioning is also what makes the skin model honest: once the base owns the
shape, the added image is decoration, and decoration needs placement.

## Locked to Auto when the image is the base's reverse

An added image whose own silhouette already matches the base's — the mirrored
counterpart of the main shape — is not decoration, it is the other side of the
same object. Those must **not** be repositionable. They are locked to `Auto`,
registered to the base, with the transform controls disabled rather than
hidden.

Moving one would break the registration between the two faces: the front and
back would no longer line up along the same outline, the silhouette clip would
start eating the offset edge, and the result would print as a tag whose back
is shifted off its front.

Detection, at the point the added image is fitted:

- Take the added image's own alpha mask, after the active mirror is applied.
- Compare it to the base silhouette by intersection-over-union.
- At or above roughly 0.95, treat it as the base's reverse: force `Auto`,
  disable the transform fields and the gizmo, and say why.
- Below that, it is a skin: the transform is free.

The threshold needs tuning against real artwork — anti-aliased edges and a
one-pixel difference in export should not tip a genuine reverse into Free.
Make it a named constant, not a literal buried in the compare.

Two details worth getting right:

- The mode is **derived, not stored**. If the user swaps the image so the
  shapes no longer agree, it falls back to Free on its own, keeping whatever
  transform was last set.
- **Decided:** detection runs whatever the placement. A mirror of the base is
  moved to the back face with the registering mirror and cannot be moved —
  no override. Placement, mirror and transform controls are disabled with
  the reason shown, following the Depth rule's pattern. An image with no
  transparency of its own never counts (a rectangle is its own mirror).

## How it fits the current pipeline

The compositing path is short, so this is mostly a transform plus a gizmo.

- `src/core/types.ts`: add a transform to the secondary settings —
  `{ xMm, yMm, scale, rotationDeg }`, in millimetres so it survives a change
  of mesh grid or model width.
- `src/core/compose.ts`: `fitOnto` currently centres and letterboxes. Add a
  sibling that rasterises an image through an affine transform into the
  working grid, sampling with the same premultiplied-alpha box filter
  `resample` uses so edges stay clean.
- `src/core/pipeline.ts`: apply the transform where `fitOnto` is called today,
  before `mergeOver` and before `mirrorRgba`. The silhouette clip that runs
  afterwards already handles anything pushed past the outline, so overflow
  needs no special case. Mirror must be applied *after* the transform, or
  moving the image right would move it left on the back face.
- `src/ui/SettingsColumn.tsx`: the image row in the "Add image" group gains
  X, Y, scale and rotation `NumberField`s, and a reset.
- `src/ui/ImageViewport.tsx`: a drag gizmo over the B or Split view — drag to
  move, corner handles to scale, a rotation handle. This is the bulk of the
  work and the part worth getting right; the numeric fields alone would ship
  the feature but not make it pleasant.

## Acceptance criteria

- [x] Position, scale and rotation per added image, in millimetres and
      degrees, settable numerically.
- [x] A drag gizmo in the image viewport, with the numeric fields staying in
      step with it.
- [x] An image whose mirrored silhouette matches the base's is locked to
      `Auto`: controls disabled, gizmo off, reason shown, never hidden.
- [x] That lock is derived each run, so changing the image or the mirror
      releases it without the user clearing anything.
- [x] The transform is applied before mirroring, so a back-face image moves
      the way the preview shows it.
- [x] Anything pushed outside the base silhouette is clipped, not grown.
- [x] Reset returns to the current centred-and-fitted behaviour.
- [x] `npm run verify` covers: a translated image lands where it should within
      a pixel; rotation by 90 degrees four times is the identity; the outline
      is unchanged by any transform of the added image; an image built as the
      base's mirror reports `Auto` and ignores any transform set on it; a
      clearly different shape reports Free.

## Open questions

- **How many added images?** The design system says a project holds at most
  two, and the A/B badge scheme assumes it. Lifting the cap means rethinking
  the badges, the A/B/Split switcher and the per-image placement dropdown.
  Worth deciding before building the gizmo, since a list of N skins and a
  single secondary are different UIs.
- **Does the base image get a transform too?** Moving the base moves the
  shape, which is a different operation — closer to crop and fit. Probably a
  separate control, not this one.
- **Does a transform belong per face or per image?** If an image could be used
  on both faces later, the transform would need to travel per placement.
