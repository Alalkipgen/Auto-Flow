#!/usr/bin/env bash
# Builds the pinned qwentts.cpp's qwen-tts (MIT; Howard 0.6B's tested revision) for the CPU, static, into
# <dir>/build/bin (docs/perf/voice-clone.md, Howard). Further arguments go to CMake, e.g. -DGGML_NATIVE=OFF
# -DGGML_CPU_ARM_ARCH=armv8-a.
set -euo pipefail
QWENTTS_CPP=2edb35f87b709a070b2d5379f77e5c52a1daa585  # 2026-11-17, the revision Howard's GGUFs were made and checked with
dir="${1:?usage: qwen-tts-build.sh <dir> [cmake args]}"; shift
if [ ! -d "$dir/.git" ]; then
  git init -q "$dir"
  git -C "$dir" fetch -q --depth 1 https://github.com/ServeurpersoCom/qwentts.cpp "$QWENTTS_CPP"
  git -C "$dir" checkout -q FETCH_HEAD
  git -C "$dir" submodule update -q --init --recursive --depth 1
fi
cmake -S "$dir" -B "$dir/build" -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DGGML_BLAS=OFF "$@" > "$dir/cmake.log"
cmake --build "$dir/build" --target qwen-tts -j "$(nproc)" > "$dir/build.log"
bin=$(find "$dir/build" -type f -name qwen-tts -perm -u+x | head -1)
mkdir -p "$dir/build/bin" && [ "$bin" = "$dir/build/bin/qwen-tts" ] || cp "$bin" "$dir/build/bin/qwen-tts"
ls -l "$dir/build/bin/qwen-tts"
