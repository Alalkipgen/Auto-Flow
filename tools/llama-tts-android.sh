#!/usr/bin/env bash
# Builds llama.cpp's llama-tts for Android (docs/perf/voice-clone.md, "Android opt-in"): arm64-v8a with dot-product
# instructions (the one arm64 build of the clone gate within the speed guard), the gate's pinned commit, static libc++,
# ggml's own threads instead of OpenMP, with the NDK and API level of tools/ffmpeg-android/versions.sh. Into <out>/:
# libllamatts.so (the program, stripped; a lib*.so name so the APK extracts it to nativeLibraryDir, the only place
# Android lets an app run a program, like libffmpeg.so), BUILDINFO.txt and licenses/llama.cpp-LICENSE.
# Needs ANDROID_NDK_HOME.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
source "$here/ffmpeg-android/versions.sh"
out="${1:?usage: llama-tts-android.sh <out dir>}"
ndk="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}"
src="${LLAMA_TTS_SRC:-build/llama-tts-android/src}"
LLAMA_TTS_TARGETS=llama-tts bash "$here/llama-tts-build.sh" "$src" \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM="android-$ANDROID_API" -DANDROID_STL=c++_static \
  -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod -DGGML_OPENMP=OFF
mkdir -p "$out/licenses"
"$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" -o "$out/libllamatts.so" "$src/build/bin/llama-tts"
cp "$src/LICENSE" "$out/licenses/llama.cpp-LICENSE"
{
  echo "llama.cpp $(git -C "$src" rev-parse HEAD), llama-tts"
  echo "NDK $NDK_VERSION, android-$ANDROID_API, arm64-v8a, -march=armv8.2-a+dotprod, no OpenMP, static libc++"
  echo "libllamatts.so $(stat -c %s "$out/libllamatts.so") bytes, sha256 $(sha256sum "$out/libllamatts.so" | cut -d' ' -f1)"
} > "$out/BUILDINFO.txt"
cat "$out/BUILDINFO.txt"
