#!/usr/bin/env python3
"""Whether a push changes only docs, for CI's preflight job: writes `code=true` or `code=false` to $GITHUB_OUTPUT.

python3 tools/ci-docs-only.py [--base <commit>]

Docs only (code=false, the other CI jobs skip): every changed file passes is_docs. On main the diff is the push
(from the commit before it); on a branch it is everything the branch adds to main, so a code change whose run a
later push cancelled (CI cancels a branch's run in progress) is still checked when that later push is docs only.
Anything else runs the whole CI, and so does every case the diff cannot be trusted in: a tag, a branch with no
common commit with main, a base commit that is not in the history (a force push) or a git error. A file a build or test reads (the
licences in the packages, the QA sheet next to them, prompts and bench inputs under docs/) is never docs here.
"""
import os, subprocess, sys

# Docs only: these three, Markdown directly in docs/ (not in its folders) but for READ_BY_BUILD, and the mockups.
ROOT_DOCS = {"README.md", "CHANGELOG.md", "AGENTS.md"}
READ_BY_BUILD = {"docs/THIRD-PARTY.md", "docs/V1-QA.md"}
NO_COMMIT = "0" * 40


def git(*a):
    r = subprocess.run(["git", *a], capture_output=True, text=True)
    return r.stdout.strip() if r.returncode == 0 else None


def is_docs(path):
    if path in ROOT_DOCS or path.startswith("docs/mockups/"):
        return True
    folder, _, name = path.rpartition("/")
    return folder == "docs" and name.endswith(".md") and path not in READ_BY_BUILD


def base_commit(argv):
    if "--base" in argv:
        return argv[argv.index("--base") + 1]
    ref = os.environ.get("GITHUB_REF", "")
    if ref.startswith("refs/tags/"):
        return None
    if ref.startswith("refs/heads/") and ref != "refs/heads/main":
        return git("merge-base", "origin/main", "HEAD")    # a branch: all it adds to main, not only this push
    before = os.environ.get("BEFORE", "")
    if before and before != NO_COMMIT:
        return before if git("merge-base", "--is-ancestor", before, "HEAD") is not None else None
    return git("merge-base", "origin/main", "HEAD")        # no commit before: what it adds to main


def decide(argv):
    base = base_commit(argv)
    if not base:
        return True, "a tag, a force push or no base commit: the whole CI"
    names = git("diff", "--no-renames", "--name-only", base, "HEAD")
    if names is None:
        return True, f"git diff {base[:12]}..HEAD failed: the whole CI"
    files = [f for f in names.splitlines() if f]
    other = [f for f in files if not is_docs(f)]
    if other:
        return True, f"{len(other)} of {len(files)} changed files are not docs, e.g. {other[0]}"
    return False, f"docs only ({len(files)} files): the label check is all that runs"


if __name__ == "__main__":
    code, why = decide(sys.argv[1:])
    print(why)
    out = os.environ.get("GITHUB_OUTPUT")
    if out:
        with open(out, "a") as f:
            f.write(f"code={'true' if code else 'false'}\n")
