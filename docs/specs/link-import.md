# Link import

Link import brings a public video into a project from a link instead of a file: YouTube, Facebook,
TikTok, Instagram, or a direct video file link. The downloaded file then goes through the normal import, exactly
like a picked file. Why it works this way: [DECISIONS.md](../DECISIONS.md#product-rules) (Link import
rules, Own or licensed footage, Ship, choice, or delete).

## Links it takes

| Site | Links |
|---|---|
| YouTube | `youtube.com/watch?v=`, `youtu.be/`, `youtube.com/shorts/`, `m.youtube.com` |
| Facebook | `facebook.com/…/videos/…`, `facebook.com/reel/…`, `facebook.com/watch?v=`, `facebook.com/share/v/…`, `facebook.com/share/r/…`, `fb.watch/…` |
| TikTok | `tiktok.com/@user/video/…`, `vm.tiktok.com/…`, `vt.tiktok.com/…`, `tiktok.com/t/…` |
| Instagram | `instagram.com/p/…`, `instagram.com/reel/…`, `instagram.com/reels/…`, `instagram.com/tv/…`, also after a user name |
| Direct | an `https` URL whose path ends in `.mp4`, `.mov`, `.m4v`, `.mkv` or `.webm` |

Anything else (playlists, channels, profiles, live streams, other sites) is refused before any request,
with "This link is not a single video the app can import".

Every request, redirects included, goes only to a public host: `localhost`, `.local`, `.internal` and
`.home.arpa` names, literal loopback, private and link-local addresses and ports over 65535 are
refused. A public name that resolves to a private address is not looked up.

## Where it appears

- Every step that picks one video: Movie Recap, Dubbing and Subtitles, and Quick Recap, Quick Subtitles
  and Quick Dub. **Pick a video** opens the link dialog (`LinkPicker` in front of the `FilePicker`):
  paste a link, or **Pick a file** for the normal file picker.
- Android's share sheet: a shared `text/plain` with a link opens the same dialog; the downloaded file
  then goes to the Inbox, where the user picks the tool.

## Flow

1. The user pastes the link and ticks "This is a video I own or may use".
2. The app looks it up signed out and shows what it found: title, quality and size, for example
   "1080p · 850 MB · Download?". When the site offers more than one height, a row of quality chips
   picks another (Format choice); the default is picked. Only the default's size is read at lookup: a
   chip whose size the site does not state shows "size not known", and **Download** stays on.
3. The disk check needs the stated bytes × 2 (the parts and the merged file) plus 0.5 GB
   (`DubLengthEstimate.DISK_MARGIN_BYTES`). It runs when **Download** starts, after reading a size not yet
   known; with only one quality it also runs right after the lookup. A refusal says how much space is needed.
4. **Download** fetches the picked quality's parts, merges them with a stream copy, probes the result, then runs the
   normal import into the project. The parts are deleted. The project keeps the link
   (`SourceVideo.link`, from `<file>.link` next to the download), so VM render can fetch it again.
5. Cancelling or any failure deletes every temporary file.

## Format choice

- Video: H.264 (AVC) first, then VP9; never AV1; the best height up to 1080p, where the height is the
  picture's shorter side (a portrait 720×1280 file is 720p).
- Audio: AAC first, then Opus.
- AVC with AAC is merged into MP4 with `ffmpeg -c copy`; any other pair goes into MKV.
- With no separate pair, the best progressive file with sound up to 1080p is taken. TikTok names only the
  picture codec of its files with sound, so its whole files are taken as carrying sound; the probe still
  asks for a sound track.
- Stream lists (HLS or DASH manifests) are never downloaded; only files are.
- With none of these, it fails with "This video has no file the app can use".
- The quality chips offer the best file of each height up to 1080p by the same ranking; files with no
  stated height are offered only when they are the choice itself. Instagram often states no height to a
  signed-out visitor, so its quality shows as the file type.
- VM render asks for the phone video's height first (`LinkTarget.height`); the usual choice when the
  site does not offer it.

## Downloads

- Every request asks for a range of at most 10 MiB (YouTube's media hosts need it; the same rule
  applies everywhere).
- A redirect to another site goes on without the file's cookie and sign-in.
- An answer's `Content-Range` must start at the byte asked for. A host that ignores the range gets one
  restart from zero, then the download fails; an empty file is never a finished one. A resume answered
  416 is finished only when the size it states equals the saved bytes; else it restarts from zero.
- A part resumes from its saved bytes; each request retries 3 times with backoff; an expired signed
  link gets one fresh lookup at the picked height; when the site no longer offers it, the download
  fails instead of taking another quality.
- The merge is checked by a probe: the duration within ±1 s of the stated length when the site states
  one, and a sound track.

## Privacy

- No sign-in, no browser session, no cookies of the user.
- Cookies a site sets during one lookup stay in memory, go back only to that site's own hosts and are
  dropped when the lookup ends (TikTok's media host needs `tt_chain_token` from the page answer).
  "Own hosts" means the last two labels, three under a suffix such as `co.uk`; an IP address is only
  itself.
- The link goes only to its own site; no download services of others.

## YouTube's player script

When YouTube's answer needs it, the player script is solved by the yt-dlp ejs scripts (inside YFT's
`youtube-solver` library) running in quickjs-ng `qjs` 0.18.0 (`QjsProgram`):

- Android: `libqjs.so` in the APK (the static Linux build for the phone's ABI), run from the app's
  native library folder.
- Desktop: fetched on first need from the `models-1` release, then the Model mirror, into
  `tools/` under the app's folder, and checked against its pinned SHA-256.

There is no PoToken; YouTube is asked through clients that need none first (YFT).

## Libraries

The site readers come from YFT as JVM jars published on YFT's `lib-N` prereleases
(`core-model`, `extractor-api`, `extractor-sites`, `youtube-solver`). Gradle reads them from that
release through an ivy repository with pinned checksums in `gradle/verification-metadata.xml`. HTTP
goes through `HttpURLConnection` (`UrlExtractorHttp`); downloads through `RangedDownloader`.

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
  "tiktok":   { "on": true, "messageMy": "", "messageEn": "" },
  "instagram": { "on": true, "messageMy": "", "messageEn": "" }
}
```

It is read with the daily `models.json` fetch and the same checks. A missing section or site means on.
A stopped site shows its message (or "This site is stopped for now") and offers file import. It is a
remote stop for a broken site, not a feature flag.

## Gate

`tools/link-gate/links.txt` is fixed before the first measurement: 10 YouTube (Blender Studio, CC BY),
10 TikTok (NASA), 6 Facebook (NASA; the public ones that could be found signed out),
10 Instagram (NASA, ESA) and 5 direct links (NASA image library, Blender), all from official public
accounts. `LinkGate` runs the desktop
app's real import for every link:

```
AutoFlow --link-gate tools/link-gate/links.txt link-gate-report.md
```

It writes a Markdown report with one row per link and the count per site. `AUTOFLOW_QJS` may point to
a `qjs` program to use instead of the fetched one.

A link passes when the file is downloaded and passes the merge check (duration within ±1 s of the
stated length when the site states one, a video track, and a sound track for site links), the lookup
takes at most 20 s, and files over 50 MB average at least 500 KB/s. A site needs 9 of 10 (Facebook: all
but one), direct 5 of 5, per platform where it ships; one fix round, then only what passed ships, and
a site that fails everywhere is stopped in `linkSites`. The size a site states for a file is only a guide: the host's own
`Content-Range` total decides when a download is complete. Sites often answer a data-centre address
differently from a home connection, so a failure seen only from a server is run again from a home
connection before a site is stopped.

Result (2026-12-13, Linux desktop, after one fix round): 31 of 31 passed —
[perf/link-gate-linux-2026-12-13.md](../perf/link-gate-linux-2026-12-13.md). Windows and Android run the same
JVM code; their own gate runs are owed before a site is called proven there.

Instagram, VK, Vimeo and X (2026-12-28, Linux desktop, at most one fix round): Instagram 10 of 10 ships;
VK 7 of 10, Vimeo 0 of 10 and X 0 of 10 do not —
[perf/link-gate-linux-2026-12-28.md](../perf/link-gate-linux-2026-12-28.md).

## Checks

| Check | Blocks merge |
|---|---|
| Extractor wiring with saved site answers (`UrlExtractorHttp` on a local server) | Yes |
| Downloader: ranges, resume, cancel and cleanup, disk refusal | Yes |
| Merge arguments and the probe check | Yes |
| `qjs` against the offline solver vectors (Linux, Windows) | Yes |
| `link-live.yml`: weekly lookups of 2 links per site and today's YouTube player | No |
