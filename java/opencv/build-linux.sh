#!/usr/bin/env bash
# OpenCV 5.0 with Java bindings for Linux x64 (#163, #166): the modules the app uses, linked into one
# self-contained libopencv_java500.so, as the Windows release's opencv_java500.dll. Needs build-essential,
# cmake, ant, python3 and a full JDK (the headless one has no libjawt, so CMake finds no JNI and skips Java).
# Then OPENCV_JAVA_DIR=~/opencv5/java for the golden suite.
set -euo pipefail
cd ~ && mkdir -p opencv5 && cd opencv5
# GITHUB_MIRROR: a proxy of https://github.com (linux-check.sh sets it to Nexus); --netrc-optional for its login.
[ -d opencv-5.0.0 ] || { curl -fsSL --netrc-optional -o opencv-5.0.0.tar.gz "${GITHUB_MIRROR:-https://github.com}/opencv/opencv/archive/refs/tags/5.0.0.tar.gz" && tar xzf opencv-5.0.0.tar.gz; }
export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-21-openjdk-amd64}
cmake -S opencv-5.0.0 -B build -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
  -DBUILD_LIST=core,imgproc,geometry,photo,java -DBUILD_JAVA=ON -DBUILD_opencv_python3=OFF \
  -DBUILD_TESTS=OFF -DBUILD_PERF_TESTS=OFF -DBUILD_EXAMPLES=OFF -DBUILD_DOCS=OFF -DWITH_IPP=ON \
  -DCMAKE_INSTALL_PREFIX=$HOME/opencv5/install > configure.log 2>&1
grep -E "Java:|ant:|JNI:|To be built|Disabled" configure.log || true
cmake --build build -j4 > build.log 2>&1
ls -la build/bin/*.jar build/lib/libopencv_java* 2>/dev/null
mkdir -p java && cp build/bin/opencv-500.jar build/lib/libopencv_java500.so java/
echo BUILD-DONE
