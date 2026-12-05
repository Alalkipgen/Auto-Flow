#!/usr/bin/env bash
# Remakes the README pictures in docs/readme/ from ReadmeShotsTest: the Burmese UI with fixture data only.
# Each picture is a WebP inside a small SVG, so the files are plain text. Needs ImageMagick 7 with WebP; on Linux
# the Compose tests need a display: xvfb-run -a bash tools/readme-shots.sh. Extra arguments go to Gradle.
set -euo pipefail
cd "$(dirname "$0")/.."
shots=$(mktemp -d)
AUTOFLOW_README_SHOTS_DIR="$shots" bash ./gradlew :ui:desktopTest --rerun --tests '*ReadmeShotsTest*' "$@"

# <webp> <svg>: the picture as a data URI in an SVG of the same size.
wrap() {
  local w h
  read -r w h < <(magick identify -format '%w %h\n' "$1")
  printf '<svg xmlns="http://www.w3.org/2000/svg" width="%s" height="%s" viewBox="0 0 %s %s"><image width="%s" height="%s" href="data:image/webp;base64,%s"/></svg>\n' \
    "$w" "$h" "$w" "$h" "$w" "$h" "$(base64 -w0 "$1")" > "$2"
}

magick "$shots/subtitles-desktop.png" -quality 85 "$shots/subtitles.webp"
magick "$shots/home-phone.png" "$shots/subtitles-phone.png" "$shots/dubbing-phone.png" \
  -background none +smush 40 -resize 1400x -quality 85 "$shots/phone.webp"
mkdir -p docs/readme
wrap "$shots/subtitles.webp" docs/readme/subtitles.svg
wrap "$shots/phone.webp" docs/readme/phone.svg
echo "docs/readme/subtitles.svg and docs/readme/phone.svg remade"
