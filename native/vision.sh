#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
root=$PWD
ndk=$ANDROID_HOME/ndk/28.2.13676358
export PATH=$ANDROID_HOME/cmake/3.22.1/bin:$PATH
out=$root/../ai/src/main/jniLibs/arm64-v8a
mkdir -p "$out" "${1:-../build/native}"
cd "${1:-../build/native}"
test -f vision.tgz || curl -fsSL https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/b8100 -o vision.tgz
echo '7c4ae3434b354b26c9d531be43963c3dab793234c6baf3f1d2a82d7e32343f34  vision.tgz' | sha256sum -c
test -d llama.cpp-b8100 || tar xf vision.tgz
cmake -S llama.cpp-b8100 -G Ninja -B vision -DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_FLAGS_RELEASE="-O2 -DNDEBUG -g0" -DGGML_CPU_ARM_ARCH=armv8-a -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DBUILD_SHARED_LIBS=OFF -DGGML_LLAMAFILE=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_OPENSSL=OFF -DLLAMA_CURL=OFF -DLLAMA_BUILD_SERVER=OFF
ninja -C vision -j2 mtmd
"$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang++" -DCHAT_VISION -std=c++17 -O2 -fPIC -shared -static-libstdc++ -Wl,-z,max-page-size=16384,-z,defs,--exclude-libs,ALL -s -Illama.cpp-b8100/include -Illama.cpp-b8100/ggml/include -Illama.cpp-b8100/tools/mtmd "$root/chat.cpp" -Wl,--start-group vision/tools/mtmd/*.a vision/src/*.a vision/ggml/src/*.a -Wl,--end-group -llog -o "$out/libchatvision.so"
cp llama.cpp-b8100/LICENSE "$root/LICENSE-vision"
