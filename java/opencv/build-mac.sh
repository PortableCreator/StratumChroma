#!/usr/bin/env bash
# OpenCV 5.0 with Java bindings for macOS (#166), as build-linux.sh: one self-contained libopencv_java500.dylib
# for this Mac's architecture (ARCH, default uname -m: arm64 or x86_64; jpackage cannot cross-build, so the app
# is built on the same Mac). Needs the Xcode command line tools, cmake, ant (Homebrew) and a full JDK.
# MACOSX_DEPLOYMENT_TARGET (default 12.0): else the dylib needs this Mac's macOS and won't load on older ones.
# Then OPENCV_JAVA_DIR=~/opencv5/java for the golden suite and package.sh.
set -euo pipefail
cd ~ && mkdir -p opencv5 && cd opencv5
[ -d opencv-5.0.0 ] || { curl -sSL -o opencv-5.0.0.tar.gz https://github.com/opencv/opencv/archive/refs/tags/5.0.0.tar.gz && tar xzf opencv-5.0.0.tar.gz; }
export JAVA_HOME=${JAVA_HOME:-$(/usr/libexec/java_home)}
cmake -S opencv-5.0.0 -B build -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
  -DCMAKE_OSX_ARCHITECTURES="${ARCH:-$(uname -m)}" -DCMAKE_OSX_DEPLOYMENT_TARGET="${MACOSX_DEPLOYMENT_TARGET:-12.0}" \
  -DBUILD_LIST=core,imgproc,geometry,photo,java -DBUILD_JAVA=ON -DBUILD_opencv_python3=OFF \
  -DBUILD_TESTS=OFF -DBUILD_PERF_TESTS=OFF -DBUILD_EXAMPLES=OFF -DBUILD_DOCS=OFF \
  -DCMAKE_INSTALL_PREFIX=$HOME/opencv5/install > configure.log 2>&1
grep -E "Java:|ant:|JNI:|To be built|Disabled" configure.log || true
cmake --build build -j"$(sysctl -n hw.ncpu)" > build.log 2>&1
ls -la build/bin/*.jar build/lib/libopencv_java* 2>/dev/null
mkdir -p java && cp build/bin/opencv-500.jar build/lib/libopencv_java500.dylib java/
echo BUILD-DONE
