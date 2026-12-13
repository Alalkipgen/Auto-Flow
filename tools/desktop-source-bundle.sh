#!/usr/bin/env bash
# Matching source beside desktop QA binaries; no native VLC downloads.
set -euo pipefail
out="${1:?output directory required}"; mkdir -p "$out"; out="$(cd "$out" && pwd)"
sha="$(git rev-parse HEAD)"
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/AutoFlow-$sha/dependency-sources"
git archive "$sha" | tar -x -C "$tmp/AutoFlow-$sha"
# Maven Central rate-limits shared CI addresses (HTTP 429), so Google's mirror of Maven Central is the
# second source; the pinned SHA-256 decides either way, so a mirror cannot swap the file.
mirrors=(https://repo.maven.apache.org/maven2 https://maven-central.storage-download.googleapis.com/maven2)
fetch() {
  local group="$1" artifact="$2" version="$3" expected="$4"
  local name="$artifact-$version-sources.jar"
  local file="$tmp/AutoFlow-$sha/dependency-sources/$name" base
  for base in "${mirrors[@]}"; do
    rm -f "$file"
    if curl -fLsS --retry 3 --connect-timeout 20 --max-time 300 "$base/${group//.//}/$artifact/$version/$name" -o "$file" \
      && echo "$expected  $file" | sha256sum -c -; then
      return 0
    fi
    echo "::warning::$name: $base did not give the pinned file; trying the next source" >&2
  done
  echo "::error::$name: no source gave the file with SHA-256 $expected" >&2
  return 1
}
fetch uk.co.caprica vlcj 4.8.3 c282af7e07d512048ab04f10eb7e4220a93f4f7965a4cee55a0103c613757680
fetch uk.co.caprica vlcj-natives 4.8.3 fc15a665094ffd09bcc5055d6edcf4ac2e5db7c10cb79b07b05424546a7349e7
fetch net.java.dev.jna jna 5.17.0 1e8dd4205deab6eb9d6045ad9e69a8754fc21029d56ede1dcd9f22a5e06571a7
fetch net.java.dev.jna jna-platform 5.17.0 63f67968e5714f854e8de84330aa371a33221871f8b110917769f15e517a6a24
# YFT's libraries (link import) come from YFT's lib-1 release, not Maven Central; pinned the same way.
yft() {
  local name="yft-$1-1-sources.jar" expected="$2"
  local file="$tmp/AutoFlow-$sha/dependency-sources/$name"
  if curl -fLsS --retry 3 --connect-timeout 20 --max-time 300 "https://github.com/Alalkipgen/YFT/releases/download/lib-1/$name" -o "$file" \
    && echo "$expected  $file" | sha256sum -c -; then
    return 0
  fi
  echo "::error::$name: lib-1 did not give the file with SHA-256 $expected" >&2
  return 1
}
yft core-model fd827fe8b4e9bb2bd472414a4fe7cc6df90d441fc680f90b52c03b1ec9050b99
yft extractor-api ab41c2250e7be8cc326cff0ef54624f2ef6f9d2ab2c5e3789c8ec3d4c765fe4b
yft extractor-sites 2dec4b5c9f8f4922dcecc61a31e94fc5e9b783244728594381dbeee25cc233fa
yft youtube-solver 211b2fbe35213f1b43ebc4002770363d2dafb26f373e824d97b25963e4dacf6e
printf 'Source commit: %s\nBuild: ./gradlew :app-desktop:packageExe (Windows, JDK25, WiX3.14.1) or :app-desktop:packageDeb (Linux, JDK21, dpkg-deb + fakeroot); see .github/workflows/ci.yml.\nNo native VLC is bundled.\n' "$sha" > "$tmp/AutoFlow-$sha/SOURCE-MANIFEST.txt"
# Python is present on both CI hosts; Git Bash on Windows does not ship the zip command.
python - "$tmp" "$out/AutoFlow-${sha:0:7}-desktop-source" "AutoFlow-$sha" <<'PYZIP'
import shutil, sys
shutil.make_archive(sys.argv[2], "zip", root_dir=sys.argv[1], base_dir=sys.argv[3])
PYZIP
(cd "$out" && sha256sum "AutoFlow-${sha:0:7}-desktop-source.zip" > "AutoFlow-${sha:0:7}-desktop-source.zip.sha256")
