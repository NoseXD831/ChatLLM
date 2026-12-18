#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${HEXAGON_SDK_ROOT:?Hexagon SDK required}" "${HEXAGON_TOOLS_ROOT:?Hexagon tools required}"
dir="$PWD/../../build/htp"
mkdir -p "$dir"
if ! test -f "$dir/vision.tgz"; then
    curl -fsSL https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/b8100 -o "$dir/vision.tgz"
fi
echo "7c4ae3434b354b26c9d531be43963c3dab793234c6baf3f1d2a82d7e32343f34  $dir/vision.tgz" | sha256sum -c
tar xf "$dir/vision.tgz" -C "$dir"
cmake -G Ninja -S . -B "$dir/out" -DLLAMA_SOURCE="$dir/llama.cpp-b8100" \
 -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" \
 -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static \
 -DCMAKE_BUILD_TYPE=Release -DHEXAGON_SDK_ROOT="$HEXAGON_SDK_ROOT" -DHEXAGON_TOOLS_ROOT="$HEXAGON_TOOLS_ROOT"
cmake --build "$dir/out" --target chathtp -j2
out=../../ai/src/main/jniLibs/arm64-v8a
mkdir -p "$out"
"$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" -s "$dir/out/libchathtp.so" -o "$out/libchathtp.so"
cp "$dir/out/engine/ggml/src/ggml-hexagon"/libggml-htp-v*.so "$out/"
