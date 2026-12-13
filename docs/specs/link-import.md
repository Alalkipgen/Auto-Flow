# Link import

Link import brings a public video into a project from a link instead of a file: YouTube, Facebook,
TikTok, or a direct video file link. The downloaded file then goes through the normal import, exactly
like a picked file. Why it works this way: [DECISIONS.md](../DECISIONS.md#product-rules) (Link import
rules, Own or licensed footage, Ship, choice, or delete).

## Links it takes

| Site | Links |
|---|---|
| YouTube | `youtube.com/watch?v=`, `youtu.be/`, `youtube.com/shorts/`, `m.youtube.com` |
| Facebook | `facebook.com/…/videos/…`, `facebook.com/reel/…`, `facebook.com/watch?v=`, `facebook.com/share/v/…`, `facebook.com/share/r/…`, `fb.watch/…` |
| TikTok | `tiktok.com/@user/video/…`, `vm.tiktok.com/…`, `vt.tiktok.com/…`, `tiktok.com/t/…` |
| Direct | an `https` URL whose path ends in `.mp4`, `.mov`, `.m4v`, `.mkv` or `.webm` |

Anything else (playlists, channels, profiles, live streams, other sites) is refused before any request,
with "This link is not a single video the app can import".

## Where it appears

- Every step that adds a video: Movie Recap, Dubbing and Subtitles, and Quick Recap, Quick Subtitles
  and Quick Dub. Beside **Pick a video** sits **Paste a link**.
- Android's share sheet: a shared `text/plain` with a link opens the Inbox, where the user picks the
  tool.

## Flow

1. The user pastes the link and ticks "This is a video I own or may use".
2. The app looks it up signed out and shows what it found: title, length, quality and size, for
   example "1080p · 850 MB · Download?".
3. The disk check runs: the stated bytes × 2 (the parts and the merged file) plus 0.5 GB
   (`DubLengthEstimate.DISK_MARGIN_BYTES`). A refusal shows both sizes in GB, like `MovieDisk`.
4. **Download** fetches the parts, merges them with a stream copy, probes the result, then runs the
   normal import into the project. The parts are deleted.
5. Cancelling or any failure deletes every temporary file.

## Format choice

- Video: H.264 (AVC) first, then VP9; never AV1; the best height up to 1080p.
- Audio: AAC first, then Opus.
- AVC with AAC is merged into MP4 with `ffmpeg -c copy`; any other pair goes into MKV.
- With no separate pair, the best progressive file with sound up to 1080p is taken.
- With none of these, it fails with "This video has no file the app can use".

## Downloads

- Every request asks for a range of at most 10 MiB (YouTube's media hosts need it; the same rule
  applies everywhere).
- A part resumes from its saved bytes; each request retries 3 times with backoff; an expired signed
  link gets one fresh lookup.
- The merge is checked by a probe: the duration within ±1 s of the stated length when the site states
  one, and a sound track.

## Privacy

- No sign-in, no browser session, no cookies of the user.
- Cookies a site sets during one lookup stay in memory, go back only to that site's own hosts and are
  dropped when the lookup ends (TikTok's media host needs `tt_chain_token` from the page answer).
- The link goes only to its own site; no download services of others.

## YouTube's player script

When YouTube's answer needs it, the player script is solved by the yt-dlp ejs scripts running in
quickjs-ng `qjs` 0.18.0: bundled in the desktop packages, and `libqjs.so` in the APK. There is no
PoToken; YouTube is asked through clients that need none first (YFT).

## Failure reasons

Each ends with "Download it another way and import the file":

| Reason | When |
|---|---|
| Private or removed | The site says the video is private, removed or not found |
| Sign-in or age check | The site asks to sign in or to confirm the age |
| Region blocked | The site says the video is not available in this country |
| No usable file | None of the formats above exists |
| Site stopped | `linkSites` stops the site, with its message |
| Site changed | The answer cannot be read |
| Network | No connection, timeouts, or downloads that keep failing |
| Not enough space | The disk check refused |

## Site status (`linkSites`)

`config/models.json` may hold:

```json
"linkSites": {
  "youtube":  { "on": true, "messageMy": "", "messageEn": "" },
  "facebook": { "on": true, "messageMy": "", "messageEn": "" },
  "tiktok":   { "on": true, "messageMy": "", "messageEn": "" }
}
```

It is read with the daily `models.json` fetch and the same checks. A missing section or site means on.
A stopped site shows its message (or "This site is stopped for now") and offers file import. It is a
remote stop for a broken site, not a feature flag.

## Gate

`tools/link-gate/links.txt` is fixed before the first measurement: 10 YouTube, 10 Facebook, 10 TikTok
and 5 direct links, all public domain (NASA) or Creative Commons (Blender open movies and others). The
desktop app's `--link-gate <file>` looks up and downloads every link and writes `link-gate-report.md`.
It runs from a home connection, never from a CI runner.

A link passes when the file imports, its duration is within ±1 s of the stated length (direct: the
byte count equals `Content-Length`), its height is the best available up to 1080p, it has sound, the
lookup takes at most 20 s, files over 50 MB average at least 500 KB/s, and the request log shows no
cookie except lookup cookies sent to the same site's hosts. A site needs 9 of 10, direct 5 of 5, per
platform where it ships; one fix round, then only what passed ships, and a site that fails everywhere
is removed.

## Checks

| Check | Blocks merge |
|---|---|
| Extractor wiring with saved site answers (Ktor `MockEngine`) | Yes |
| Downloader: ranges, resume, cancel and cleanup, disk refusal | Yes |
| Merge arguments and the probe check | Yes |
| `qjs` against the offline solver vectors (Linux, Windows) | Yes |
| `link-live.yml`: weekly lookups of 2 links per site and today's YouTube player | No |
