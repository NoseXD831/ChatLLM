#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
root=$PWD
ndk=$ANDROID_HOME/ndk/28.2.13676358
export PATH=$ANDROID_HOME/cmake/3.22.1/bin:$PATH
out=$root/../ai/src/main/jniLibs/arm64-v8a
mkdir -p "$out" "${1:-../build/native}"
cd "${1:-../build/native}"
test -f src.tgz || curl -fLsS https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/b6000 -o src.tgz
echo '9be103102d597a9820a525158f91d349ba84e19e12a9177bd591b67c82d2fc0f  src.tgz' | sha256sum -c
test -d llama.cpp-b6000 || tar xf src.tgz
if [[ ${2:-cpu} == vulkan ]]; then
test -f vk.tgz || curl -fsSL https://codeload.github.com/KhronosGroup/Vulkan-Headers/tar.gz/refs/tags/v1.4.313 -o vk.tgz
echo 'f3298b8dc620530493296759858a69b622f98ececa0e8c75488ad2000778148f  vk.tgz' | sha256sum -c
test -d Vulkan-Headers-1.4.313 || tar xf vk.tgz
cmake -S llama.cpp-b6000 -G Ninja -B arm -DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_FLAGS_RELEASE="-O2 -DNDEBUG" -DGGML_CPU_ARM_ARCH=armv8-a -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DBUILD_SHARED_LIBS=OFF -DGGML_LLAMAFILE=OFF -DLLAMA_BUILD_COMMON=OFF -DGGML_VULKAN=ON -DVulkan_INCLUDE_DIR="$PWD/Vulkan-Headers-1.4.313/include" -DVulkan_LIBRARY="$ndk/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/26/libvulkan.so" -DVulkan_GLSLC_EXECUTABLE="$ndk/shader-tools/linux-x86_64/glslc"
ninja -C arm -j2 llama
"$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android31-clang++" -DCHAT_VK -std=c++17 -O2 -fPIC -shared -static-libstdc++ -Wl,-z,max-page-size=16384,-z,defs,--exclude-libs,ALL -s -Illama.cpp-b6000/include -Illama.cpp-b6000/ggml/include "$root/chat.cpp" -Wl,--start-group arm/src/*.a arm/ggml/src/*.a arm/ggml/src/ggml-vulkan/libggml-vulkan.a -Wl,--end-group -llog -lvulkan -o "$out/libchatvk.so"
else
cmake -S llama.cpp-b6000 -G Ninja -B cpu -DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_FLAGS_RELEASE="-O2 -DNDEBUG" -DGGML_CPU_ARM_ARCH=armv8-a -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DBUILD_SHARED_LIBS=OFF -DGGML_LLAMAFILE=OFF -DLLAMA_BUILD_COMMON=OFF -DGGML_VULKAN=OFF
ninja -C cpu -j2 llama
"$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang++" -std=c++17 -O2 -fPIC -shared -static-libstdc++ -Wl,-z,max-page-size=16384,-z,defs,--exclude-libs,ALL -s -Illama.cpp-b6000/include -Illama.cpp-b6000/ggml/include "$root/chat.cpp" -Wl,--start-group cpu/src/*.a cpu/ggml/src/*.a -Wl,--end-group -llog -o "$out/libchatllm.so"
fi
cp llama.cpp-b6000/LICENSE "$root/LICENSE-llama.cpp"
