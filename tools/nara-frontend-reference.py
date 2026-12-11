#!/usr/bin/env python3
"""Write the parity set for the Kotlin port of Nara Mini v1's frontend: Burmese lines and the reference's phonemes.

Usage: tools/nara-frontend-reference.py <nara-mini-v1 folder> <fleurs my_mm folder> <out .tsv.gz.b64>
The lines: every FLEURS Burmese transcript (train, dev and test .tsv; CC-BY-4.0) and every Burmese string of the app's
UI, Latin words taken out (the reference speaks those through eSpeak, which the app replaces). Each output line is
`text<TAB>phonemes`, the passages' phonemes joined by " | " — the reference's own split_speech, verbalize,
prepare_names and phonemize, nothing else. The file is gzip in base64 text (76-character lines), so it diffs and
uploads as text.
"""
import base64
import gzip
import re
import sys
from pathlib import Path

model, fleurs, out = Path(sys.argv[1]).resolve(), Path(sys.argv[2]), Path(sys.argv[3])
sys.path.insert(0, str(model))
from frontend.my_numbers import verbalize  # noqa: E402
from frontend.nara_frontend import phonemize, prepare_names  # noqa: E402
from synthesize import split_speech  # noqa: E402

LATIN = re.compile(r"[A-Za-z][A-Za-z'\-.]*")
BURMESE = re.compile('[\u1000-\u1021]')


def clean(t):
    t = LATIN.sub(' ', t)
    t = re.sub(r'[ \t]+', ' ', t).strip()
    return t if BURMESE.search(t) else None


lines, seen = [], set()
for split in ('train', 'dev', 'test'):
    for row in (fleurs / f'{split}.tsv').read_text(encoding='utf-8').splitlines():
        cols = row.split('\t')
        if len(cols) > 2:
            t = clean(cols[2])
            if t and t not in seen:
                seen.add(t); lines.append(t)
ui = Path(__file__).resolve().parent.parent / 'ui/src/commonMain/kotlin/io/github/alalkipgen/autoflow/ui/i18n/UiStrings.kt'
for lit in re.findall(r'"((?:[^"\\]|\\.)*)"', ui.read_text(encoding='utf-8')):
    lit = re.sub(r'\$\{[^}]*\}|\$[A-Za-z_]\w*|%[sd]|\\[nt"$\\]', ' ', lit)
    t = clean(lit)
    if t and t not in seen:
        seen.add(t); lines.append(t)

rows = []
for t in lines:
    assert not re.search('[A-Za-z]', t), t
    phon = ' | '.join(phonemize(prepare_names(p)) for p in split_speech(verbalize(t)))
    rows.append(f'{t}\t{phon}')
packed = gzip.compress(('\n'.join(rows) + '\n').encode('utf-8'), compresslevel=9, mtime=0)
out.write_text(base64.encodebytes(packed).decode('ascii'), encoding='ascii')
print(f'{len(rows)} lines → {out} ({out.stat().st_size} bytes)')
