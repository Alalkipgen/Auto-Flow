#!/usr/bin/env bash
# Builds the pinned mainline llama.cpp's llama-tts (and llama-quantize) for the CPU, static, into <dir>/build/bin
# (docs/perf/voice-clone.md). Further arguments go to CMake, e.g. -DGGML_NATIVE=OFF -DGGML_CPU_ARM_ARCH=armv8-a;
# LLAMA_TTS_TARGETS picks other targets (tools/llama-tts-android.sh builds llama-tts alone).
set -euo pipefail
LLAMA_CPP=e43fe3ba5c48839c749b328a44ea35cd85ce93df  # 2026-12-11
dir="${1:?usage: llama-tts-build.sh <dir> [cmake args]}"; shift
if [ ! -d "$dir/.git" ]; then
  git init -q "$dir"
  git -C "$dir" fetch -q --depth 1 https://github.com/ggml-org/llama.cpp "$LLAMA_CPP"
  git -C "$dir" checkout -q FETCH_HEAD
fi
cmake -S "$dir" -B "$dir/build" -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DLLAMA_CURL=OFF \
  -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF "$@" > "$dir/cmake.log"
# shellcheck disable=SC2086  # the targets are words
cmake --build "$dir/build" --target ${LLAMA_TTS_TARGETS:-llama-tts llama-quantize} -j "$(nproc)" > "$dir/build.log"
ls -l "$dir/build/bin/llama-tts"
