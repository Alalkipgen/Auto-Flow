#!/usr/bin/env bash
# CI only: puts an x86-64 ffmpeg with libx264 + libmp3lame on PATH for tools/selftest-fixtures.sh.
# First a pinned static build (SHA-256 checked, ~42 MB, run through a small wrapper, see below), else apt (bounded,
# tools/ci-apt-install.sh).
# Fails when the ffmpeg it found lacks either encoder (the fixtures and the render tests need both).
set -u
URL=https://johnvansickle.com/ffmpeg/releases/ffmpeg-release-amd64-static.tar.xz
SHA256=abda8d77ce8309141f83ab8edf0596834087c52467f6badf376a6a2a4c87cf67  # ffmpeg 7.0.2-static
DIR="${RUNNER_TEMP:-/tmp}/ffmpeg-static"
mkdir -p "$DIR"
encoders() {
  local enc
  enc="$("$1" -hide_banner -encoders 2> /dev/null)" || { echo "::error title=ffmpeg::$1 -encoders failed"; return 1; }
  for want in libx264 libmp3lame; do
    grep -qw "$want" <<< "$enc" || { echo "::error title=ffmpeg::$1 has no $want encoder"; return 1; }
  done
}
if curl -sfL --retry 3 --connect-timeout 20 --max-time 300 -o "$DIR/ff.tar.xz" "$URL" \
  && echo "$SHA256  $DIR/ff.tar.xz" | sha256sum -c --quiet - \
  && mkdir -p "$DIR/static" && tar -xJf "$DIR/ff.tar.xz" -C "$DIR/static" --strip-components=1; then
  # The static build carries its own glibc, which reads the runner's iconv modules (a newer glibc's) when a demuxer
  # converts text — MPEG-TS service names — and crashes (exit 139). Each tool runs with no iconv modules instead:
  # such text stays as it is, and the binary itself is the checksummed one.
  mkdir -p "$DIR/no-gconv"
  for tool in ffmpeg ffprobe; do
    printf '#!/bin/sh\nGCONV_PATH="%s/no-gconv" exec "%s/static/%s" "$@"\n' "$DIR" "$DIR" "$tool" > "$DIR/$tool"
    chmod +x "$DIR/$tool"
  done
  echo "$DIR" >> "${GITHUB_PATH:-/dev/null}"
  "$DIR/ffmpeg" -hide_banner -version | head -1
  encoders "$DIR/ffmpeg"
  exit
fi
echo "::warning::static ffmpeg download or checksum failed; trying apt"
bash "$(dirname "$0")/ci-apt-install.sh" ffmpeg || exit
encoders "$(command -v ffmpeg)"
