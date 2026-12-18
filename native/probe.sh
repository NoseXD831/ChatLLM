#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")"
"$ANDROID_HOME/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang++" -std=c++17 -shared -fPIC -O2 -static-libstdc++ -Wl,-z,max-page-size=16384,-z,defs,--exclude-libs,ALL -s probe.cpp -lneuralnetworks -o ../ai/src/main/jniLibs/arm64-v8a/libchatprobe.so
