# Golden fixtures (#162)

What the Java port must reproduce: every call Electron 0.4.0's `scripts/verify.ts` made into its
`src/core` (and `electron/zip`), recorded with its arguments, its result and any argument it changed in place.

- **Frozen:** recorded at bb4b36a from tag v0.4.0's `src/core` (`npm run golden`: `scripts/golden.mjs`
  bundled verify with each core import wrapped by `scripts/golden-rec.ts`). The Electron build is retired, so
  the Java port is the reference now; recording from TypeScript again means checking out v0.4.0.
- **Re-baseline:** a deliberate change in `chroma-core` re-records the fixtures it moves, in the same PR:
  `./gradlew :chroma-core:test -Pgolden.rerecord=module.fn,...` writes the named ones from the Java port
  (the calls' inputs stay as recorded). Name only the functions whose behaviour changed on purpose.
- **Replay:** `cd java && ./gradlew :chroma-core:test` (`GoldenTest`: one test per recorded call;
  `-Pgolden.allowRed` reports without failing the build).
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

Only verify's own synthetic images are recorded; the real test images are checked by the packaged app's
`--regress`.
