#!/usr/bin/env bash
# Builds the pinned qwentts.cpp's qwen-tts (MIT; Howard 0.6B's tested revision) for the CPU, static, into
# <dir>/build/bin (docs/perf/voice-clone.md, Howard). Further arguments go to CMake, e.g. -DGGML_NATIVE=OFF
# -DGGML_CPU_ARM_ARCH=armv8-a. QWENTTS_PATCH (files, space-separated) applies patches to the checkout first, such as
# Howard's nonstreaming-icl.patch for cloning from a recording and its words and tools/qwen-tts-release-pages.patch
# (the mapped model files leave the process's memory once copied); QWENTTS_CTX (e.g. 1024) sets the talker's context,
# 4096 positions upstream (896 MB of f32 cache on a CPU).
set -euo pipefail
QWENTTS_CPP=2edb35f87b709a070b2d5379f77e5c52a1daa585  # 2026-11-17, the revision Howard's GGUFs were made and checked with
dir="${1:?usage: qwen-tts-build.sh <dir> [cmake args]}"; shift
if [ ! -d "$dir/.git" ]; then
  git init -q "$dir"
  git -C "$dir" fetch -q --depth 1 https://github.com/ServeurpersoCom/qwentts.cpp "$QWENTTS_CPP"
  git -C "$dir" checkout -q FETCH_HEAD
  git -C "$dir" submodule update -q --init --recursive --depth 1
fi
for patch in ${QWENTTS_PATCH:-}; do
  patch=$(realpath "$patch")
  git -C "$dir" apply --reverse --check "$patch" 2>/dev/null || git -C "$dir" apply "$patch"
done
if [ -n "${QWENTTS_CTX:-}" ]; then
  sed -i -E "s/pt->talker.head_dim, [0-9]+, pt->max_batch/pt->talker.head_dim, $QWENTTS_CTX, pt->max_batch/" "$dir/src/pipeline-tts.cpp"
  grep -q "head_dim, $QWENTTS_CTX, pt->max_batch" "$dir/src/pipeline-tts.cpp"
fi
cmake -S "$dir" -B "$dir/build" -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DGGML_BLAS=OFF "$@" > "$dir/cmake.log"
cmake --build "$dir/build" --target qwen-tts -j "$(nproc)" > "$dir/build.log"
bin=$(find "$dir/build" -type f -name qwen-tts -perm -u+x | head -1)
mkdir -p "$dir/build/bin" && [ "$bin" = "$dir/build/bin/qwen-tts" ] || cp "$bin" "$dir/build/bin/qwen-tts"
ls -l "$dir/build/bin/qwen-tts"
