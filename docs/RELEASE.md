# Release

How a version of Auto Flow is built, checked and published. The last release is **v1.0.2**
(2026-12-11). Why it works this way: [DECISIONS.md](DECISIONS.md#release-and-ci).

## Versions

| Where | Value |
|---|---|
| Android | `versionName` in `app-android/build.gradle.kts`; `versionCode` = the CI run number (`-PversionCode`) |
| Desktop | `desktopVersion` in `app-desktop/build.gradle.kts` (Windows needs `MAJOR.MINOR.BUILD`) |
| Notes | `.github/release-notes.md` (the GitHub Release text) and `CHANGELOG.md` |

Both version values change together. A build shows its version and commit in the Settings footer;
the APK artifact carries a `BUILD.txt` with its source commit and run.

## Packages

Every CI run on `main` and every PR builds the three packages as artifacts:

| File | For | Built and checked by |
|---|---|---|
| `autoflow-<version>-<sha>.apk` | Android 8.0+ (arm64) | `android`: the release build, not debuggable, version checked, signed with the stable key (certificate SHA-256 `d7c3e543…2036f2f0`, from the `ANDROID_KEYSTORE_*` secrets), one ONNX Runtime, ffmpeg built in |
| `AutoFlow-<version>-<sha>-unsigned-setup.exe` | Windows 10 / 11 (x64) | `windows-installer`: WiX 3.14.1, per-user install; installed, launched and uninstalled on the runner; **not code-signed** |
| `autoflow_<version>_amd64.deb` | Debian / Ubuntu (x64) | `linux-deb`: installed, launched and removed on the runner |

Each file has a `.sha256` of the binary itself (an Actions zip digest is not a binary hash). Desktop
packages come with the matching application source and the pinned VLCJ / JNA sources. Without the
keystore secret a PR or `main` build is signed with the runner's debug key (with a warning) and will
not install over an earlier build; a release build without the secret fails.

## Publishing

The `release` job runs after `android`, `windows-installer` and `linux-deb` pass, and publishes only
on the owner's go:

- a pushed `v1.*` tag, or
- a commit on `main` that changes `.github/release-tag.txt` to `v1.*`.

It creates (or updates) one GitHub Release "Auto Flow <tag>" with the APK, EXE, `.deb`, the desktop
source zip `AutoFlow-<version>-desktop-source.zip` and their `.sha256` files and the notes from
`.github/release-notes.md`. Nothing is published by any other path: every other job's token can only read,
except `pages`, which writes only GitHub Pages.

## Download Page

Right after `release`, the `pages` job downloads the files the release just published, builds the
Download Page with `tools/site-build.py` (from `site/` and the release notes) and deploys it to
<https://alalkipgen.github.io/Auto-Flow/>, with `latest.json` for the app's Update notice: version,
date, the notes' first paragraph, and each package's name, link, bytes and SHA-256. Every push builds
the page from fake packages in `labels` (`--self-test`), so a broken builder fails before a release.
Pages' source in the repository settings is **GitHub Actions**; the default `github-pages`
environment allows `main`, where releases come from.

The job refuses to publish when:

- the tag is not `vMAJOR.MINOR.PATCH` (`v0.*` or `v1.*`);
- a package's file name does not carry the tag's version (`versionName` / `desktopVersion`), so a tag
  cannot publish another build;
- a package is missing. An old-style `v0.*` tag publishes the APK only.

The `android` job of a release run (a `v0.*` / `v1.*` tag, or `.github/release-tag.txt` changed on `main`)
fails without the `ANDROID_KEYSTORE_*` secrets and checks the stable certificate.

## Checklist

1. Move `CHANGELOG.md`'s `## Unreleased` items under the new version; update
   `.github/release-notes.md` (packages, what is new, known limits, licences).
2. Raise `versionName` and `desktopVersion`.
3. Green CI on the release commit, including the live checks the change needs
   ([TESTING.md](TESTING.md#live-ai-runs)).
4. The owner runs [V1-QA.md](V1-QA.md) on the artifacts and says go.
5. Change `.github/release-tag.txt` on `main` (or push the tag); the `release` job publishes.
6. Check the Release: three packages, the source zip, four `.sha256` files, the notes; and the
   Download Page and its `latest.json` show the new version.

Updates install over the previous version: Android with the same key (no data lost), PC over the old
app. Projects, the Library and settings stay in `~/.autoflow` (Windows `%USERPROFILE%\.autoflow`).

## Licences in the packages

- `docs/THIRD-PARTY.md` lists every library, on-device model, font and online service with its
  licence. Both apps ship it as `licenses/THIRD-PARTY.md` (Android: the `thirdPartyNotice` task;
  desktop: `processResources`); `ThirdPartyNoticeTest` keeps the copy in step.
- Desktop packages include VLCJ (GPL-3.0), so the combined desktop binary is GPL-3.0 with the
  matching source beside each build; native VLC is not bundled.
- The APK runs a GPL-2.0-or-later ffmpeg (with libx264) as a separate program, built from pinned
  sources by `tools/ffmpeg-android/` (`versions.sh`, `build.sh`; cached in CI, about 25 minutes on a
  miss); the APK carries its licence texts and build info.
- Phosphor icons (MIT) ship as `licenses/PHOSPHOR-ICONS.txt`; RNNoise's model (BSD-3-Clause) as
  `config/denoise/` with its licence.
