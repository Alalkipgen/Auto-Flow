#!/usr/bin/env bash
# Copy on-device model files onto this repo's models-1 prerelease, unchanged and checked by size and SHA-256
# (.github/workflows/models-mirror.yml). Each line of $1: <asset name> <bytes> <sha256> <source>, where source is an
# https link, `spm-tokens:<link>` for a sherpa-onnx tokens.txt ("<piece> <id>" per line) made from that
# SentencePiece model, or `llama-tts:<system>:<link>` for the cloned voice's program packed from that llama.cpp release
# archive with the tag's LICENSE (tools/llama-tts-pack.py), `voice-sample:<run id>:<voice>` for a voice's picker
# sample made from that Nara Mini gate run's takes (tools/voice-sample.py), or `clone-sample:<run id>:<voice>` for the
# cloned voice's example made from that clone gate run's takes, its louder peak at -3 dBFS. A file already on the release at its size
# is skipped; `#` starts a comment line.
set -euo pipefail
list="${1:?usage: models-mirror.sh <list>}"
tag=models-1
have=$(gh release view "$tag" --json assets --jq '.assets[] | "\(.name) \(.size)"')
work=$(mktemp -d)
while read -r name bytes sha src; do
  { [ -z "${name:-}" ] || [ "${name#\#}" != "$name" ]; } && continue
  if grep -qxF "$name $bytes" <<<"$have"; then echo "$name: already on $tag"; continue; fi
  f="$work/$name"
  case "$src" in
    spm-tokens:https://*)
      curl -sfL --retry 3 --connect-timeout 20 -o "$work/spm.model" "${src#spm-tokens:}"
      python3 -m pip install -q sentencepiece
      python3 - "$work/spm.model" "$f" <<'PY'
import sys, sentencepiece as spm
sp = spm.SentencePieceProcessor(model_file=sys.argv[1])
with open(sys.argv[2], "w", encoding="utf-8", newline="\n") as w:
    for i in range(sp.get_piece_size()): w.write(f"{sp.id_to_piece(i)} {i}\n")
PY
      ;;
    llama-tts:*:https://*)
      rest="${src#llama-tts:}"; system="${rest%%:*}"; link="${rest#*:}"
      tag_of=$(sed -n 's#.*/releases/download/\([^/]*\)/.*#\1#p' <<<"$link")
      archive="$work/${link##*/}"
      curl -sfL --retry 3 --connect-timeout 20 -o "$archive" "$link"
      curl -sfL --retry 3 --connect-timeout 20 -o "$work/LICENSE" "https://raw.githubusercontent.com/ggml-org/llama.cpp/$tag_of/LICENSE"
      python3 tools/llama-tts-pack.py "$archive" "$system" "$f" "LICENSE=$work/LICENSE"
      rm -f "$archive"
      ;;
    voice-sample:*:*)
      rest="${src#voice-sample:}"; run="${rest%%:*}"; voice="${rest#*:}"
      [ -d "$work/takes-$run" ] || gh run download "$run" -n live-ai-tts-my -D "$work/takes-$run"
      python3 tools/voice-sample.py "$(find "$work/takes-$run" -type d -name nara-takes | head -1)" "$voice" "$f"
      ;;
    clone-sample:*:*)
      rest="${src#clone-sample:}"; run="${rest%%:*}"; voice="${rest#*:}"
      [ -d "$work/clone-$run" ] || gh run download "$run" -n clone-takes -D "$work/clone-$run"
      python3 tools/voice-sample.py "$work/clone-$run/takes" "$voice" "$f" -3
      ;;
    https://*) curl -sfL --retry 3 --connect-timeout 20 -o "$f" "$src" ;;
    *) echo "::error::$name: unknown source $src"; exit 1 ;;
  esac
  got=$(stat -c %s "$f")
  [ "$got" = "$bytes" ] || { echo "::error::$name: $got bytes, not $bytes"; exit 1; }
  echo "$sha  $f" | sha256sum -c --quiet - || { echo "::error::$name: wrong SHA-256"; exit 1; }
  gh release upload "$tag" "$f" --clobber
  echo "::notice::$name copied to $tag"
  rm -f "$f"
done < "$list"
