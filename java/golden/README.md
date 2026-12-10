# Golden fixtures (#162)

What the Java port must reproduce: every call `scripts/verify.ts` makes into `src/core` (and
`electron/zip`), recorded with its arguments, its result and any argument it changed in place.

- **Record:** `npm run golden` (`scripts/golden.mjs` bundles verify with each core import wrapped by
  `scripts/golden-rec.ts`; verify must still pass). Re-record whenever `src/core` changes, in the same PR.
- **Replay:** `cd java && ./gradlew :chroma-core:test` (`GoldenTest`: one test per recorded call,
  red as "not ported yet" until `Ports.PORTS` has the function; `-Pgolden.allowRed` reports without
  failing the build).
- **Format:** `fixtures/<module>.<function>.json.gz`, `{ fn, calls: [{ args, result, threw?, changed? }] }`.
  Typed arrays are `{ $t, b64 }` (bytes little-endian); `{ $n }` is undefined, NaN or an infinity;
  `{ $map }`, `{ $set }`, `{ $date }`, `{ $fn }` (a function, by name); `$class` names a class
  instance beside its fields. `index.json` lists each function's recorded and kept call counts.
- **Kept:** at most 64 calls per function, evenly spaced over the run (11,106 recorded, 747 kept);
  `GOLDEN_MAX_CALLS` changes it. Left out: `cv` (loads OpenCV) and `strips` (Electron's filter pool,
  not ported, #160).
- **Same bytes every run:** `elapsedMs` is not recorded, `makeZip`'s clock is pinned and the run is
  in UTC.
- **Tolerances:** `tolerances.json`, per function; everything else is exact. Java uses OpenCV 5.0, as
  OpenCV.js does (`OPENCV_JAVA_DIR`, see `chroma-core/build.gradle.kts`). Loosen a tolerance only with a measured
  reason.

Only verify's own synthetic images are recorded. The real test images (ChessKids.png, Icon.jpg,
WithPawn.jpg, ...) are not in the repo yet: recording them needs a decision on committing them and a
decoder in the recording run.
