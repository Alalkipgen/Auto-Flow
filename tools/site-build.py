#!/usr/bin/env python3
"""Builds the Download Page (site/) and its latest.json from a release's own packages.

  python3 tools/site-build.py --tag v1.1.0 --dist dist --notes .github/release-notes.md --out site-out
  python3 tools/site-build.py --self-test      # every push: builds against fake packages and checks the result

`dist` holds the release's files: autoflow-<v>-*.apk, AutoFlow-<v>-*-unsigned-setup.exe,
autoflow_<v>_amd64.deb and AutoFlow-<v>-desktop-source.zip. Names, bytes and SHA-256 come from the real
files; the app reads latest.json with the same checks (UpdateCheck), so a page that would fail them is
never written.
"""
import argparse, base64, datetime, hashlib, html, json, pathlib, re, shutil, sys, tempfile

REPO = "Alalkipgen/Auto-Flow"
PAGE = "https://alalkipgen.github.io/Auto-Flow/"
DOWNLOAD = f"https://github.com/{REPO}/releases/download/"
ROOT = pathlib.Path(__file__).resolve().parent.parent
MAX_JSON = 64 * 1024


def kinds(v):
    """Release file patterns per kind, the same names the release job checks."""
    return {
        "android": f"autoflow-{v}-*.apk",
        "windows": f"AutoFlow-{v}-*-unsigned-setup.exe",
        "linux": f"autoflow_{v}_amd64.deb",
        "source": f"AutoFlow-{v}-desktop-source.zip",
    }


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def size_text(n):
    for unit, div in (("GB", 1 << 30), ("MB", 1 << 20), ("KB", 1 << 10)):
        if n >= div:
            return f"{n / div:.1f} {unit}"
    return f"{n} B"


def inline(text):
    out = html.escape(text, quote=False)
    out = re.sub(r"`([^`]+)`", r"<code>\1</code>", out)
    out = re.sub(r"\*\*([^*]+)\*\*", r"<b>\1</b>", out)
    out = re.sub(r"\[([^\]]+)\]\((https://[^)\s\"]+)\)", r'<a href="\2">\1</a>', out)
    return out


def markdown(md):
    """The small part of Markdown the release notes use: headings, bullets, tables, paragraphs."""
    lines, out, para, items, rows = md.splitlines(), [], [], [], []

    def flush():
        if para:
            out.append("<p>" + inline(" ".join(para)) + "</p>"); para.clear()
        if items:
            out.append("<ul>" + "".join(f"<li>{inline(i)}</li>" for i in items) + "</ul>"); items.clear()
        if rows:
            body = [r for r in rows if not re.fullmatch(r"\|[-:| ]+\|", r)]
            cells = [[c.strip() for c in r.strip("|").split("|")] for r in body]
            out.append("<table>" + "".join("<tr>" + "".join(f"<td>{inline(c)}</td>" for c in r) + "</tr>" for r in cells) + "</table>")
            rows.clear()

    for line in lines:
        s = line.rstrip()
        if not s.strip():
            flush(); continue
        m = re.match(r"(#{1,6}) (.*)", s)
        if m:
            flush(); level = min(len(m.group(1)) + 1, 6)
            out.append(f"<h{level}>{inline(m.group(2))}</h{level}>"); continue
        if s.startswith("|"):
            if para or items: flush()
            rows.append(s); continue
        m = re.match(r"\s*[-*] (.*)", s)
        if m:
            if para or rows: flush()
            items.append(m.group(1)); continue
        if items and line.startswith("  "):
            items[-1] += " " + s.strip(); continue
        if rows: flush()
        para.append(s.strip())
    flush()
    return "\n".join(out)


def summary(md, tag):
    """The first paragraph under the '## Auto Flow <tag>' heading, else the first paragraph."""
    blocks = re.split(r"\n\s*\n", md)
    for i, b in enumerate(blocks):
        if b.strip().startswith("## ") and tag in b and i + 1 < len(blocks):
            return " ".join(blocks[i + 1].split())[:500]
    for b in blocks:
        if b.strip() and not b.strip().startswith(("#", "|", "-")):
            return " ".join(b.split())[:500]
    return ""


def check_latest(data, tag):
    """The checks UpdateCheck applies to latest.json."""
    assert data["schema"] == 1
    assert re.fullmatch(r"\d+\.\d+\.\d+", data["version"]), data["version"]
    assert data["tag"] == "v" + data["version"] == tag
    prefix = DOWNLOAD + "v"
    for k in ("android", "windows", "linux", "source"):
        f = data[k]
        assert f["url"].startswith(prefix) and ".." not in f["url"], f["url"]
        assert re.fullmatch(r"[0-9a-f]{64}", f["sha256"]), f["sha256"]
        assert f["bytes"] > 0
    assert len(json.dumps(data).encode()) <= MAX_JSON


def build(tag, dist, notes_path, out, date=None):
    if not re.fullmatch(r"v\d+\.\d+\.\d+", tag):
        sys.exit(f"site-build: the tag must look like v1.2.3, got {tag!r}")
    v = tag[1:]
    dist = pathlib.Path(dist)
    files = {}
    for kind, pattern in kinds(v).items():
        found = sorted(dist.glob(pattern))
        if len(found) != 1:
            sys.exit(f"site-build: expected one {pattern} in {dist}, found {[p.name for p in found]}")
        p = found[0]
        files[kind] = {"name": p.name, "url": f"{DOWNLOAD}{tag}/{p.name}", "bytes": p.stat().st_size, "sha256": sha256(p)}
    notes = pathlib.Path(notes_path).read_text(encoding="utf-8")
    date = date or datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d")
    latest = {"schema": 1, "version": v, "tag": tag, "date": date, "page": PAGE,
              "notes": summary(notes, tag), **files}
    check_latest(latest, tag)
    out = pathlib.Path(out)
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    page = (ROOT / "site" / "index.html").read_text(encoding="utf-8")
    values = {"VERSION": v, "TAG": tag, "DATE": date, "SUMMARY": inline(latest["notes"]),
              "NOTES_HTML": markdown(notes), "RELEASE_URL": f"https://github.com/{REPO}/releases/tag/{tag}"}
    for kind, f in files.items():
        K = kind.upper()
        values.update({f"{K}_URL": html.escape(f["url"]), f"{K}_NAME": html.escape(f["name"]),
                       f"{K}_SIZE": size_text(f["bytes"]), f"{K}_BYTES": f"{f['bytes']:,}", f"{K}_SHA": f["sha256"]})
    page = re.sub(r"\{\{([A-Z_]+)\}\}", lambda m: values[m.group(1)], page)
    (out / "index.html").write_text(page, encoding="utf-8")
    shutil.copy(ROOT / "site" / "style.css", out / "style.css")
    shutil.copy(ROOT / "docs" / "brand" / "AutoFlow-Logo.svg", out / "logo.svg")
    # The repository keeps fonts as base64 text; the page carries Noto Sans Myanmar (OFL) for computers without one.
    font = base64.b64decode((ROOT / "fonts" / "NotoSansMyanmar-Regular.ttf.b64").read_text())
    (out / "NotoSansMyanmar-Regular.ttf").write_bytes(font)
    (out / "latest.json").write_text(json.dumps(latest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (out / ".nojekyll").write_text("")
    return latest


def self_test():
    with tempfile.TemporaryDirectory() as tmp:
        tmp = pathlib.Path(tmp)
        dist = tmp / "dist"; dist.mkdir()
        v = "9.8.7"
        names = [f"autoflow-{v}-abc1234.apk", f"AutoFlow-{v}-abc1234-unsigned-setup.exe",
                 f"autoflow_{v}_amd64.deb", f"AutoFlow-{v}-desktop-source.zip"]
        for i, n in enumerate(names):
            (dist / n).write_bytes(bytes([i + 1]) * (1000 + i))
            (dist / (n + ".sha256")).write_text("ignored\n")
        notes = tmp / "notes.md"
        notes.write_text("Installs over older versions.\n\n## Auto Flow v9.8.7\n\nLinks & <updates>.\n\n"
                         "### What is new\n\n- **One** — `code` and [a link](https://example.org).\n  more\n- Two\n\n"
                         "| File | For |\n|---|---|\n| `a.apk` | Android |\n", encoding="utf-8")
        latest = build(f"v{v}", dist, notes, tmp / "out", date="2026-01-02")
        page = (tmp / "out" / "index.html").read_text(encoding="utf-8")
        assert "{{" not in page, "a placeholder was left in the page"
        assert latest["notes"] == "Links & <updates>.", latest["notes"]
        assert "Links &amp; &lt;updates&gt;." in page
        assert latest["android"]["name"] == names[0] and latest["android"]["bytes"] == 1000
        assert latest["android"]["url"] == f"{DOWNLOAD}v{v}/{names[0]}"
        assert latest["source"]["sha256"] == hashlib.sha256(bytes([4]) * 1003).hexdigest()
        for n in names:
            assert n in page, n
        assert "<li><b>One</b> — <code>code</code> and <a href=\"https://example.org\">a link</a>. more</li>" in page
        assert json.loads((tmp / "out" / "latest.json").read_text())["tag"] == f"v{v}"
        for f in ("style.css", "logo.svg", ".nojekyll", "NotoSansMyanmar-Regular.ttf"):
            assert (tmp / "out" / f).exists(), f
        (dist / names[2]).unlink()
        try:
            build(f"v{v}", dist, notes, tmp / "out2")
            raise AssertionError("a missing package must fail the build")
        except SystemExit:
            pass
    print("site-build self-test: OK")


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--tag"); ap.add_argument("--dist"); ap.add_argument("--notes"); ap.add_argument("--out")
    ap.add_argument("--date"); ap.add_argument("--self-test", action="store_true")
    a = ap.parse_args()
    if a.self_test:
        self_test()
    else:
        if not all((a.tag, a.dist, a.notes, a.out)):
            ap.error("--tag, --dist, --notes and --out are required")
        print(json.dumps(build(a.tag, a.dist, a.notes, a.out, a.date), indent=2))
