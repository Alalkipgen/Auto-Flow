#!/usr/bin/env python3
"""Fail when old work labels or broken comment text are left.

python3 tools/check-labels.py [--comments] [--docs] [--list]
No option: both checks. docs/GLOSSARY.md explains every label and names the feature to use
instead. --comments: code comments (Kotlin, Java, Gradle, shell, YAML, Python, properties, TOML)
must have no work labels and no text left broken by a removed label, like "(/)" or "( ; )".
--docs: the same labels in Markdown, except the glossary, released CHANGELOG sections, the app's
prompt files' own text blocks and the bench reports under docs/perf.
--list: print every hit, not only the count per file.
"""
import re, subprocess, sys

def git(*a):
    r = subprocess.run(["git", *a], capture_output=True, text=True, errors="replace")
    if r.returncode: sys.exit(f"git {' '.join(a)} failed: {r.stderr.strip()}")
    return r.stdout

LABEL = re.compile(
    r"\bD-\d+[a-z]?\b"                                  # decisions D-07, D-217; Dubbing steps D-1b
    r"|\b(?:U|N|C|M|Q|S|F|R|V|VA|QT|G)-\d+[a-z]?\b"     # U-6a, N-9b, C-5, M-4, Q-41, S-4c, F-6, R-1, V-1e, VA-2, QT-3
    r"|\bP\d+-(?:G\d+-)?\d+[a-z]?\b"                    # P11-4b, P9-G2-1
    r"|\bG\d+-\d+\b"                                     # G2-13
    r"|\b[1-9][A-C]-\d+\b"                               # 5A-8, 5B-12
    r"|\bG-[A-Z]{2,}\b"                                  # G-ASR, G-OCR
    r"|\b[Pp]hase\s?\d+[a-z]?\b"                         # Phase 15
    r"|(?<![\w.#/\-])(?:F\d{1,2}[a-z]?|S\d{1,2}|R\d{1,2}|D[0-4]|T\d[a-z]?|A[0-2]|B[12]|G\d{1,2}[a-z]?)(?![\w\-])"  # F5, F3d, S6, R7, D3, T4b, G4b
    r"|\bGroup\s\d+\b|🆕|\bTrack\s[A-Z]\b|\bMilestone\s[A-Z]\b"   # Phase 9 group plans, tracks, milestones
    r"|§\s?\d|\bPLAN\s\d|\b[Ff]inal [Pp]lan\b")
# Tokens that look like labels but are values in code (docs/GLOSSARY.md "Tokens that look like labels").
NOT_LABELS = [
    (r"\bS\d{1,2}\b", r"[Ss]peaker|DubSpeaker|\bid\b|ids|S1…|\"S\d"),   # speaker ids S1, S2 …
    (r"\b[FR]4?\b", r"importance|[FR] / [FR]4"),                           # watch bench agreement scores F, F4, R, R4
    (r"\bD0\b", r"\brows?\b|D0\|"),                                    # row ids in test logs
    (r"\bR8\b", r"shrink|minif|ProGuard|proguard|R8 "),                  # Android's R8 shrinker
    (r"\bF0\b", r"pitch|Hz|[Mm]edian"),                                  # fundamental frequency
    (r"\b[AB][0-2]\b", r"[Aa]rm|window|block"),                          # watch bench windows A1, B1 …; block ids
]
BROKEN = re.compile(r"(?<![\w>\]`)])\(\s*[/;,·]?\s*\)|\(\s*[/;,·]\s|\s[/;,·]\s*\)|\s/\s+/\s|§(?!\s?\d)|\(\s*,|,\s*,")
CODE = (".kt", ".kts", ".java", ".sh", ".yml", ".yaml", ".py", ".properties", ".toml", ".pro", ".ps1")
SELF = {"tools/check-labels.py", "docs/GLOSSARY.md"}

def kotlin_comments(s, nested=True):
    out, i, n, line = [], 0, len(s), 1
    while i < n:
        if s.startswith("//", i):
            j = s.find("\n", i); j = n if j < 0 else j
            out.append((line, s[i:j])); i = j
        elif s.startswith("/*", i):
            depth, j = 1, i + 2
            while j < n and depth:
                if nested and s.startswith("/*", j): depth, j = depth + 1, j + 2
                elif s.startswith("*/", j): depth, j = depth - 1, j + 2
                else: j += 1
            for k, l in enumerate(s[i:j].split("\n")): out.append((line + k, l))
            line += s[i:j].count("\n"); i = j
        elif s.startswith('"""', i):
            j = s.find('"""', i + 3); j = n if j < 0 else j + 3
            while j < n and s[j] == '"': j += 1
            line += s[i:j].count("\n"); i = j
        elif s[i] == '"':
            j = i + 1
            while j < n and s[j] not in '"\n': j += 2 if s[j] == "\\" else 1
            i = j + 1
        elif s[i] == "'":
            j = i + 1
            while j < n and s[j] not in "'\n": j += 2 if s[j] == "\\" else 1
            i = j + 1
        else:
            if s[i] == "\n": line += 1
            i += 1
    return out

def hash_comments(s):
    out = []
    for no, l in enumerate(s.split("\n"), 1):
        if l.lstrip().startswith("#!"): continue
        m = re.search(r"(?:^|\s)(#.*)$", l)
        if m: out.append((no, m.group(1)))
    return out

def labels_in(text):
    hits = []
    for m in LABEL.finditer(text):
        tok = m.group(0)
        if any(re.fullmatch(t, tok) and re.search(c, text) for t, c in NOT_LABELS): continue
        if re.fullmatch(r"L\d{1,2}", tok): continue
        hits.append(tok)
    return hits

def doc_text(path, s):
    if path == "CHANGELOG.md":                       # released sections stay as released
        m = re.search(r"^## (?!Unreleased).*v\d", s, re.M); s = s[:m.start()] if m else s
    if path.startswith("docs/prompts/"):            # the prompt itself is the app's text, word for word
        s = re.sub(r"```text\n.*?\n```", "", s, flags=re.S)
    return s

def main(argv):
    want = {a for a in argv if a in ("--comments", "--docs")} or {"--comments", "--docs"}
    show = "--list" in argv
    files = git("ls-files").split()
    report, total = {}, 0
    for f in files:
        if f in SELF: continue
        try: s = open(f, encoding="utf-8").read()
        except (UnicodeDecodeError, IsADirectoryError, FileNotFoundError): continue
        hits = []
        if "--comments" in want and f.endswith(CODE) and not f.startswith("spikes/"):
            cs = kotlin_comments(s, not f.endswith(".java")) if f.endswith((".kt", ".kts", ".java")) else hash_comments(s)
            for no, txt in cs:
                hits += [(no, "label", t) for t in labels_in(txt)]
                hits += [(no, "broken", m.group(0).strip()) for m in BROKEN.finditer(txt)]
        if "--docs" in want and f.endswith(".md") and not f.startswith(("docs/perf/", "spikes/")):
            for no, l in enumerate(doc_text(f, s).split("\n"), 1):
                hits += [(no, "label", t) for t in labels_in(l)]
        if hits: report[f] = hits; total += len(hits)
    for f, hits in sorted(report.items()):
        print(f"{f}: {len(hits)}")
        if show:
            for no, kind, t in hits: print(f"  {f}:{no}: {kind} {t}")
    print(f"{total} hits in {len(report)} files" if total else "OK: no work labels or broken comment text")
    return 1 if total else 0

if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
