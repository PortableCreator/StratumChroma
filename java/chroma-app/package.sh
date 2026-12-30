#!/usr/bin/env bash
# The JavaFX app as a self-contained app image (#164; per-OS installers are #166): a jlink runtime of
# JDK 27 with JavaFX 27 as modules (from the JavaFX jmods), the app's jars on the class path, and
# OpenCV 5.0's native library beside them. The memory settings are the spike's (#160): Serial GC,
# a small heap that gives memory back (an idle full GC in Session, shrunk in one step: -ShrinkHeapInSteps),
# no 3D anti-aliasing.
#   TOOLS (required): jdk-27*, javafx-jmods-27*; OPENCV_JAVA_DIR: OpenCV 5.0's Java folder.
#   VERSION (default 0.6.1). CONSOLE=1 keeps a console (for --auto's STEP lines, #160; the Node script that read them is at tag v0.4.0).
#   TYPE (default app-image): an installer of this OS instead, from that image: deb or rpm on Linux, dmg on
#   macOS (StratumChroma-<VERSION>-<uname -m>.dmg), msi on Windows (needs WiX), or appimage on Linux (appimagetool, as jpackage makes none: APPIMAGETOOL,
#   else release 1.9.1 is downloaded and its sha256 checked, as is the runtime; it needs the file command on PATH). The Store's MSIX is package-msix.sh.
#   Installers carry the .scproj association (scproj.properties) and go to chroma-app/build/installers/,
#   which a later run keeps (build/package is rebuilt each time).
#   macOS: MAC_SIGN_ID (the full "Developer ID Application: Name (TEAMID)" in the login keychain) signs the .app
#   and the dmg with the hardened runtime; jpackage signs every executable and .dylib in the bundle, OpenCV's too,
#   and its default entitlements give the JVM allow-jit, allow-unsigned-executable-memory and
#   disable-library-validation. MAC_NOTARY_PROFILE (a profile saved by xcrun notarytool store-credentials) then
#   notarizes and staples the dmg. Unset, the dmg is unsigned.
set -euo pipefail
cd "$(dirname "$0")/.."
TOOLS=${TOOLS:?set TOOLS to the folder with jdk-27*, javafx-jmods-27* and javafx-sdk-27*}
JDK=$(ls -d "$TOOLS"/jdk-27* | head -1)
[ -d "$JDK/Contents/Home" ] && JDK=$JDK/Contents/Home  # the macOS JDK is a bundle
FX_JMODS=$(ls -d "$TOOLS"/javafx-jmods-27* | head -1)
: "${OPENCV_JAVA_DIR:?set OPENCV_JAVA_DIR to the OpenCV 5.0 Java folder}"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) OS=windows ;; Darwin) OS=mac ;; *) OS=linux ;; esac
# Beside the jar (a source build) or in x64/ (the Windows release); the other pattern matches nothing.
NATIVE=$( { ls "$OPENCV_JAVA_DIR"/x64/*opencv_java500* "$OPENCV_JAVA_DIR"/*opencv_java500* 2>/dev/null || true; } | grep -vE '\.jar$' | head -1)

export JAVA_HOME="$JDK"; [ "$OS" = windows ] && export JAVA_HOME="$(cygpath -w "$JDK")"
./gradlew -q :chroma-app:installDist
OUT=chroma-app/build/package
rm -rf "$OUT" && mkdir -p "$OUT/lib"
# JavaFX comes from the jmods into the runtime; everything else is the class path.
find chroma-app/build/install/chroma-app/lib -name '*.jar' ! -name 'javafx-*' -exec cp {} "$OUT/lib/" \;
cp "$NATIVE" "$OUT/lib/"

MODS=$("$JDK/bin/jdeps" --ignore-missing-deps --print-module-deps --multi-release 27 \
  --module-path "$(ls -d "$TOOLS"/javafx-sdk-27*)/lib" --add-modules javafx.controls -cp "$OUT/lib/*" "$OUT"/lib/chroma-app*.jar)
MODS="$MODS,javafx.controls,jdk.unsupported"
FXM=$FX_JMODS; [ "$OS" = windows ] && FXM=$(cygpath -w "$FX_JMODS")
STRIP=--strip-debug; [ "$OS" != windows ] && ! command -v objcopy >/dev/null && STRIP=--strip-java-debug-attributes
"$JDK/bin/jlink" --module-path "$FXM" --add-modules "$MODS" $STRIP --no-header-files --no-man-pages --compress zip-6 --output "$OUT/runtime"

OPTS="${JAVA_OPTS:--XX:+UseSerialGC -Xms16m -Xmx1g -XX:-ShrinkHeapInSteps -Xmn12m -XX:MinHeapFreeRatio=5 -XX:MaxHeapFreeRatio=20 --enable-native-access=ALL-UNNAMED,javafx.graphics -Djavafx.enablePreview=true -Djavafx.suppressPreviewWarning=true}"
EXTRA=(); [ "$OS" = windows ] && [ -n "${CONSOLE:-}" ] && EXTRA=(--win-console)
# The app icon, rendered from chroma-app/icons/icon.svg by ./gradlew :tools:icon into chroma-app/icons/ (committed).
case "$OS" in windows) ICON=icon.ico ;; mac) ICON=icon.icns ;; *) ICON=icon.png ;; esac
EXTRA+=(--icon chroma-app/icons/$ICON)
SIGN=(); [ "$OS" = mac ] && [ -n "${MAC_SIGN_ID:-}" ] && SIGN=(--mac-sign --mac-app-image-sign-identity "$MAC_SIGN_ID")
# ${A[@]+"${A[@]}"}: macOS's bash 3.2 calls an empty array unbound under set -u.
[ "$OS" = mac ] && EXTRA+=(--mac-package-identifier com.portablecreator.stratumchroma ${SIGN[@]+"${SIGN[@]}"})
MAIN_JAR=$(basename "$(ls "$OUT"/lib/chroma-app*.jar)")
cp ../LICENSE ../NOTICE ../THIRD-PARTY-NOTICES.md "$OUT/lib/"  # into the app's app/ folder, beside the jars they cover
"$JDK/bin/jpackage" --type app-image --name StratumChroma --app-version "${VERSION:-0.6.1}" --vendor PortableCreator \
  --input "$OUT/lib" --main-jar "$MAIN_JAR" --main-class com.portablecreator.stratumchroma.app.App --runtime-image "$OUT/runtime" \
  --java-options "$OPTS -Djava.library.path=\$APPDIR" "${EXTRA[@]}" --dest "$OUT"
echo "jlink modules: $MODS"
du -sh "$OUT/runtime" "$OUT"/StratumChroma*

TYPE=${TYPE:-app-image}
[ "$TYPE" = app-image ] && exit 0
APP=$OUT/StratumChroma; [ "$OS" = mac ] && APP=$OUT/StratumChroma.app
if [ "$TYPE" = appimage ]; then
  # The app image under opt/, an AppRun into its launcher, and the menu entry and icon appimagetool wants at the top.
  DIR=$OUT/StratumChroma.AppDir
  mkdir -p "$DIR/opt" chroma-app/build/installers && cp -r "$APP" "$DIR/opt/stratumchroma"
  printf '#!/bin/sh\nexec "$(dirname "$(readlink -f "$0")")/opt/stratumchroma/bin/StratumChroma" "$@"\n' > "$DIR/AppRun"
  chmod +x "$DIR/AppRun"
  printf '%s\n' '[Desktop Entry]' Type=Application Name=StratumChroma 'Exec=StratumChroma %f' Icon=stratumchroma \
    'Categories=Graphics;' 'MimeType=application/x-stratumchroma-project;' > "$DIR/stratumchroma.desktop"
  cp chroma-app/icons/icon.png "$DIR/stratumchroma.png"
  # Pinned releases, not continuous: the runtime is the first code every AppImage user runs. The version is in the
  # cached name, so a copy from another release is never reused.
  TOOL=${APPIMAGETOOL:-chroma-app/build/appimagetool-1.9.1-x86_64.AppImage}
  # Via .part: an HTTP error page kept at $TOOL would pass the -x test on every later run.
  # GITHUB_MIRROR: a proxy of github.com (linux-check.sh sets it to Nexus); its login from ~/.netrc.
  GH=${GITHUB_MIRROR:-https://github.com}
  # get <file> <url> <sha256>: set -e is ignored inside an a || { b && c; } list, so a failed download or a wrong
  # checksum stops here by hand. The hashes are GitHub's digests of the release assets; a mirror serves the same bytes.
  get() { curl -fsSL --netrc-optional -o "$1.part" "$2" && echo "$3  $1.part" | sha256sum -c --quiet && mv "$1.part" "$1" \
    || { echo "download failed or checksum mismatch: ${2##*/}" >&2; exit 1; }; }
  # A user's own APPIMAGETOOL is taken as it is.
  [ -x "$TOOL" ] || { get "$TOOL" "$GH/AppImage/appimagetool/releases/download/1.9.1/appimagetool-x86_64.AppImage" \
    ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0; chmod +x "$TOOL"; }
  # The runtime too, which appimagetool would otherwise fetch from github.com itself.
  RT=chroma-app/build/runtime-20251108-x86_64
  [ -s "$RT" ] || get "$RT" "$GH/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64" \
    2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d
  # Extract-and-run: no FUSE needed, so it works in a container.
  ARCH=x86_64 "$TOOL" --appimage-extract-and-run --runtime-file "$RT" "$DIR" "chroma-app/build/installers/StratumChroma-${VERSION:-0.6.1}-x86_64.AppImage"
  ls -la chroma-app/build/installers/*.AppImage
  exit 0
fi
INST=(); [ "$OS" = linux ] && INST=(--linux-shortcut --linux-menu-group Graphics --linux-app-category graphics)
[ "$OS" = mac ] && INST=(${SIGN[@]+"${SIGN[@]}"})
"$JDK/bin/jpackage" --type "$TYPE" --name StratumChroma --app-version "${VERSION:-0.6.1}" --vendor PortableCreator \
  --description "Turn images into layered, color-swapped 3D prints" --app-image "$APP" \
  --file-associations chroma-app/scproj.properties --icon chroma-app/icons/$ICON ${INST[@]+"${INST[@]}"} --dest chroma-app/build/installers
if [ "$OS" = mac ] && [ "$TYPE" = dmg ]; then  # the architecture in the name: arm64 and x86_64 dmgs side by side
  DMG=chroma-app/build/installers/StratumChroma-${VERSION:-0.6.1}-$(uname -m).dmg
  mv -f "chroma-app/build/installers/StratumChroma-${VERSION:-0.6.1}.dmg" "$DMG"
fi
ls -la chroma-app/build/installers/*."$TYPE"
if [ "$OS" = mac ] && [ "$TYPE" = dmg ] && [ -n "${MAC_SIGN_ID:-}" ]; then
  codesign -f --timestamp -s "$MAC_SIGN_ID" "$DMG"
  if [ -n "${MAC_NOTARY_PROFILE:-}" ]; then
    xcrun notarytool submit "$DMG" --keychain-profile "$MAC_NOTARY_PROFILE" --wait
    # Fails unless Apple accepted it (no ticket to staple), so a rejected dmg stops the release here.
    xcrun stapler staple "$DMG"
  fi
  codesign -dv "$DMG" 2>&1 | grep -E 'Authority|Timestamp' || true
fi
