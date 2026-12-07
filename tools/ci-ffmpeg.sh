#!/usr/bin/env bash
# CI only: puts an x86-64 ffmpeg with libx264 + libmp3lame on PATH for tools/selftest-fixtures.sh.
# First a pinned static build (SHA-256 checked, ~42 MB), else apt (bounded, tools/ci-apt-install.sh).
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
  && tar -xJf "$DIR/ff.tar.xz" -C "$DIR" --strip-components=1; then
  echo "$DIR" >> "${GITHUB_PATH:-/dev/null}"
  "$DIR/ffmpeg" -hide_banner -version | head -1
  encoders "$DIR/ffmpeg"
  exit
fi
echo "::warning::static ffmpeg download or checksum failed; trying apt"
bash "$(dirname "$0")/ci-apt-install.sh" ffmpeg || exit
encoders "$(command -v ffmpeg)"
