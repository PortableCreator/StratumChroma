#!/usr/bin/env bash
# The Linux check of #166, in a throwaway Ubuntu 24.04 container: OpenCV 5.0 (opencv/build-linux.sh), the
# Java tests (with and without X), package.sh's app image, its deb, rpm and AppImage, the deb installed, and the
# release checks (--regress) on the installed app and on the AppImage under Xvfb. From the repo root, with three
# test images in a folder:
#   docker run --rm -v sc-opencv5:/root/opencv5 -v "$PWD:/src:ro" -v <images>:/data:ro -v <out>:/out \
#     ubuntu:24.04 bash /src/java/linux-check.sh
# /data holds ChessKids.png, Icon.jpg and image_f767ce15.jpg; /out gets the deb, rpm and AppImage. It checks main as
# committed (a clone of /src). The volume keeps the OpenCV build between runs. The bare image has no system
# menu folders, which the deb's menu entry needs (xdg-desktop-menu), so it makes the ones a desktop has.
# CI runs it as root in its job container, with SRC, DATA and OUT pointing elsewhere.
# Without the three images in DATA the release checks are skipped, not failed. Exits 1 if any step failed.
# NEXUS_URL (the server, or any repository URL on it) sends every download through that Nexus: noble (apt),
# github (JDK, OpenCV, appimagetool), ci-tools (the JavaFX jmods and SDK
# zips, as raw files), gradle-dist, and maven-public and gradle-plugins (nexus.init.gradle).
# NEXUS_USER / NEXUS_PASSWORD are its login (unset: anonymous).
set -uo pipefail
SRC=${SRC:-/src} DATA=${DATA:-/data} OUT=${OUT:-/out}
FAIL=0
export DEBIAN_FRONTEND=noninteractive
step() { echo "=== $* ($(date +%T))"; }
# Runs a step into its log, printing the lines matching $1; on failure the log's tail, and the run is marked failed.
# While it runs, a line a minute: the time taken and the newest line of its log, or of the newest of the WATCH
# files (a step that logs elsewhere, as the OpenCV build), so a long step never looks hung in CI.
run() { local pat=$1 log=/tmp/step-$RANDOM.log n=0 f; shift
  "$@" > "$log" 2>&1 & local pid=$!
  while kill -0 $pid 2>/dev/null; do
    sleep 5; n=$((n + 5))
    if [ $((n % 60)) = 0 ]; then
      f=$(ls -t ${WATCH:-} "$log" 2>/dev/null | head -1)
      echo "  ... $((n / 60)) min: $(tail -1 "$f" 2>/dev/null | tr -d '\r' | cut -c1-120)"
    fi
  done
  wait $pid; local rc=$?; grep -E "$pat" "$log"
  [ $rc = 0 ] || { echo "--- failed ($rc), last lines:"; tail -25 "$log"; FAIL=1; }; }
NEXUS=${NEXUS_URL:+${NEXUS_URL%%/repository/*}}; NEXUS=${NEXUS%/}
GITHUB_MIRROR=https://github.com FX=https://download2.gluonhq.com/openjfx/27.0.1
if [ -n "$NEXUS" ]; then
  R=$NEXUS/repository GITHUB_MIRROR=$NEXUS/repository/github FX=$NEXUS/repository/ci-tools
  HOSTPORT=${NEXUS#*://}
  if [ -n "${NEXUS_USER:-}" ]; then
    # curl reads ~/.netrc (host without port); apt its auth.conf.d by URL: over plain http it uses a login only
    # when the machine names the scheme too.
    printf 'machine %s login %s password %s\n' "${HOSTPORT%%:*}" "$NEXUS_USER" "${NEXUS_PASSWORD:-}" > ~/.netrc && chmod 600 ~/.netrc
    printf 'machine %s login %s password %s\n' "$NEXUS" "$NEXUS_USER" "${NEXUS_PASSWORD:-}" > /etc/apt/auth.conf.d/nexus.conf
    chmod 600 /etc/apt/auth.conf.d/nexus.conf
  fi
  # Nexus only: PPAs a CI image adds (git-core, from ppa.launchpadcontent.net) are not on it.
  rm -f /etc/apt/sources.list.d/*; : > /etc/apt/sources.list
  printf 'Types: deb\nURIs: %s/noble/\nSuites: noble noble-updates noble-security\nComponents: main universe\nSigned-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg\n' "$R" \
    > /etc/apt/sources.list.d/nexus.sources
  echo "downloads through Nexus${NEXUS_USER:+ (signed in)}"
fi
export GITHUB_MIRROR
step apt
PKGS="build-essential file cmake ant python3 curl unzip git openjdk-21-jdk fakeroot dpkg-dev rpm binutils xvfb xauth xdg-utils desktop-file-utils shared-mime-info libgtk-3-0 libgl1 libxtst6 libxxf86vm1"
apt_all() { apt-get -o Acquire::Retries=3 update -qq && apt-get -o Acquire::Retries=3 install -y -qq $PKGS > /tmp/apt.log 2>&1; }
# Everything after needs these, so a failure stops the run. Once more after a minute first: a Nexus proxy that
# got one bad answer upstream blocks that remote for a while ("Remote Auto Blocked until ...").
apt_all || { grep -E "^E:" /tmp/apt.log | tail -3; echo "apt failed; again in 60 s"; sleep 60; apt_all; } \
  || { grep -E "^E:" /tmp/apt.log | tail -5; echo "apt failed twice: stopping"; exit 1; }
step tools
mkdir -p /tools && cd /tools
# get <file> <url> <sha256>: a failed download or a wrong checksum stops here: everything after needs these. The
# hashes are the vendors' own (Adoptium's .sha256.txt, Gluon's .sha256); a mirror serves the same bytes.
get() { curl -fsSL --netrc-optional --retry 3 -o "$1" "$2" || { echo "download failed: ${2##*/}"; exit 1; }
  echo "$3  $1" | sha256sum -c --quiet || { echo "checksum mismatch: ${2##*/}"; exit 1; }; }
# One JDK build, not Adoptium's latest, so every run gets the same one.
get jdk.tgz "$GITHUB_MIRROR/adoptium/temurin27-binaries/releases/download/jdk-27.0.1.1%2B4/OpenJDK27U-jdk_x64_linux_hotspot_27.0.1.1_4.tar.gz" \
  005e57ee860978acfeeff1be2b30f770664fe2b941e9b803c61c76992086d107 && mkdir jdk-27 && tar xzf jdk.tgz -C jdk-27 --strip-components=1
get jm.zip "$FX/openjfx-27.0.1_linux-x64_bin-jmods.zip" 323ceb45b938485f6921d7c31c994cc649adb1f75b16192580ff84a3119694ba && unzip -q jm.zip
get sdk.zip "$FX/openjfx-27.0.1_linux-x64_bin-sdk.zip" 732d816289e31fd59c612a0d4d6f1a5fc2749f1567d584f18b6b15e6636d9e38 && unzip -q sdk.zip
ls /tools; /tools/jdk-27/bin/java -version 2>&1 | head -1
step clone
git config --global --add safe.directory "*" && git clone -q "$SRC" /work && cd /work && git log --oneline -1
if [ -n "$NEXUS" ]; then
  # Gradle itself from gradle-dist, the Maven repositories from Nexus (nexus.init.gradle reads NEXUS).
  sed -i "s|^distributionUrl=.*|distributionUrl=$R/gradle-dist/gradle-9.9.0-bin.zip|" java/gradle/wrapper/gradle-wrapper.properties
  mkdir -p ~/.gradle/init.d && cp java/nexus.init.gradle ~/.gradle/init.d/
  [ -n "${NEXUS_USER:-}" ] && export GRADLE_OPTS="-Dgradle.wrapperUser=$NEXUS_USER -Dgradle.wrapperPassword=${NEXUS_PASSWORD:-}"
  export NEXUS
fi
step opencv
[ -f $HOME/opencv5/java/libopencv_java500.so ] || WATCH="$HOME/opencv5/configure.log $HOME/opencv5/build.log" \
  run "Java:|JNI:|BUILD-DONE" env JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 bash java/opencv/build-linux.sh
[ -f $HOME/opencv5/java/libopencv_java500.so ] || { echo "no OpenCV build (see ~/opencv5/build.log): stopping"; tail -20 $HOME/opencv5/build.log $HOME/opencv5/configure.log 2>/dev/null; exit 1; }
export OPENCV_JAVA_DIR=$HOME/opencv5/java JAVA_HOME=/tools/jdk-27 TOOLS=/tools
step gradle-test
cd /work/java
run "FAILED|SKIPPED|tests completed|BUILD" ./gradlew test --no-daemon
echo "--- chroma-app under Xvfb"
run "FAILED|tests completed|BUILD" xvfb-run -a ./gradlew :chroma-app:cleanTest :chroma-app:test --no-daemon
step app-image
cd /work/java/chroma-app
run "^[0-9.]+[KMG]?\s" bash package.sh
for t in deb rpm appimage; do step $t; run "installers/" env TYPE=$t bash package.sh; done
step install-deb
mkdir -p /usr/share/desktop-directories /usr/share/applications /etc/xdg/menus
apt-get install -y -qq ./build/installers/*.deb >/dev/null && ls /opt/stratumchroma/bin && dpkg -L stratumchroma | grep -E "desktop|mime|png" | head || FAIL=1
IMGS=("$DATA/ChessKids.png" "$DATA/Icon.jpg" "$DATA/image_f767ce15.jpg")
if ls "${IMGS[@]}" >/dev/null 2>&1; then
  step regress
  cd /work/java/chroma-app && xvfb-run -a -s "-screen 0 1600x1000x24" /opt/stratumchroma/bin/StratumChroma --regress /tmp/regress "${IMGS[@]}" 2>&1 | grep -E "FAIL|RESULT" || FAIL=1
  step regress-appimage
  xvfb-run -a -s "-screen 0 1600x1000x24" ./build/installers/StratumChroma-*.AppImage --appimage-extract-and-run --regress /tmp/regress-appimage "${IMGS[@]}" 2>&1 | grep -E "FAIL|RESULT" || FAIL=1
else
  echo "=== regress skipped: $DATA lacks ChessKids.png, Icon.jpg and image_f767ce15.jpg (not in the repo)"
fi
mkdir -p "$OUT" && cp /work/java/chroma-app/build/installers/* "$OUT"/ 2>/dev/null; ls -la "$OUT"
step "done (failed: $FAIL)"
exit $FAIL
