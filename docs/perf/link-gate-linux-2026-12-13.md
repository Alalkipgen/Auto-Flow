# Link gate, Linux desktop, 2026-12-13

Run with `AutoFlow --link-gate tools/link-gate/links.txt` from a Linux server (a data-centre address), the desktop app's real import: lookup signed out, ranged download, merge, probe. `qjs` v0.18.0 was fetched from `models-1` on the first YouTube link.

First run: YouTube 10/10, TikTok 0/10 (no usable file: TikTok names only the picture codec of its files with sound, and a portrait 720×1280 file counted as 1280p), Facebook 3/6 (the size Facebook states for a part was a few hundred bytes off, so one part was cut short and two stopped), direct 5/5. Fix round: the host's own `Content-Range` total wins over the stated size, a file's height is its shorter side, and TikTok's whole files are taken as carrying sound (the merge check still asks for a sound track). Second run below.

Signed out, from Linux · qjs v0.18.0.

| Site | Passed |
|---|---|
| YOUTUBE | 10 / 10 |
| TIKTOK | 10 / 10 |
| FACEBOOK | 6 / 6 |
| DIRECT | 5 / 5 |

| Site | Link | Note | Result | Lookup | Download |
|---|---|---|---|---|---|
| YOUTUBE | https://www.youtube.com/watch?v=YE7VzlLtp-4 |  | ✅ 720p avc1.4D401F + mp4a.40.2 → .mp4, 84.7 MB, 597 s; 84.8 MB at 20221 KB/s | 1.3 s | 4.2 s |
| YOUTUBE | https://youtu.be/eRsGyueVLvQ |  | ✅ 818p avc1.640028 + mp4a.40.2 → .mp4, 184.6 MB, 888 s; 184.8 MB at 35064 KB/s | 0.8 s | 5.3 s |
| YOUTUBE | https://www.youtube.com/watch?v=R6MlUcmOul8 |  | ✅ 800p avc1.640028 + mp4a.40.2 → .mp4, 192.7 MB, 734 s; 192.9 MB at 47342 KB/s | 0.7 s | 4.1 s |
| YOUTUBE | https://youtu.be/WhWc3b3KhnY |  | ✅ 804p avc1.640028 + mp4a.40.2 → .mp4, 83.5 MB, 464 s; 83.6 MB at 32177 KB/s | 0.8 s | 2.6 s |
| YOUTUBE | https://www.youtube.com/watch?v=Y-rmzh0PI3c |  | ✅ 804p avc1.640028 + mp4a.40.2 → .mp4, 181.7 MB, 731 s; 181.9 MB at 41100 KB/s | 0.8 s | 4.4 s |
| YOUTUBE | https://m.youtube.com/watch?v=mN0zPOpADL4 |  | ✅ 804p avc1.640028 + mp4a.40.2 → .mp4, 38.3 MB, 232 s; 38.4 MB at 32785 KB/s | 0.7 s | 1.2 s |
| YOUTUBE | https://www.youtube.com/watch?v=SkVqJ1SGeL0 |  | ✅ 1080p avc1.640028 + mp4a.40.2 → .mp4, 40.0 MB, 150 s; 40.0 MB at 34881 KB/s | 0.6 s | 1.1 s |
| YOUTUBE | https://youtu.be/PVGeM40dABA |  | ✅ 804p avc1.640028 + mp4a.40.2 → .mp4, 44.3 MB, 185 s; 44.3 MB at 27074 KB/s | 0.6 s | 1.6 s |
| YOUTUBE | https://www.youtube.com/watch?v=_cMxraX_5RE |  | ✅ 804p avc1.640028 + mp4a.40.2 → .mp4, 131.9 MB, 630 s; 132.0 MB at 41430 KB/s | 0.7 s | 3.2 s |
| YOUTUBE | https://www.youtube.com/watch?v=UXqq0ZvbOnk |  | ✅ 1072p vp9 + opus → .mkv, 84.4 MB, 263 s; 84.4 MB at 27564 KB/s | 0.8 s | 3.1 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7702504724049743117 |  | ✅ 720p avc1 → .mp4, 12.4 MB, 108 s; 12.4 MB at 23772 KB/s | 0.5 s | 0.5 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7667244788046892319 |  | ✅ 720p avc1 → .mp4, 0.7 MB, 13 s; 0.7 MB at 2657 KB/s | 0.9 s | 0.3 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7665075736742530317 |  | ✅ 720p avc1 → .mp4, 3.4 MB, 25 s; 3.4 MB at 14531 KB/s | 0.4 s | 0.2 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7697300954667994381 |  | ✅ 720p avc1 → .mp4, 14.0 MB, 121 s; 14.0 MB at 33075 KB/s | 1.7 s | 0.4 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7665725247332601118 |  | ✅ 720p avc1 → .mp4, 2.1 MB, 16 s; 2.1 MB at 8719 KB/s | 0.4 s | 0.2 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7676868860749827342 |  | ✅ 540p avc1 → .mp4, 2.0 MB, 28 s; 2.0 MB at 7587 KB/s | 1.0 s | 0.3 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7665358680627399966 |  | ✅ 720p avc1 → .mp4, 2.8 MB, 53 s; 2.8 MB at 10542 KB/s | 0.5 s | 0.3 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7679196253401386254 |  | ✅ 720p avc1 → .mp4, 15.6 MB, 125 s; 15.6 MB at 5441 KB/s | 0.9 s | 2.9 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7683502372135505165 |  | ✅ 720p avc1 → .mp4, 10.7 MB, 66 s; 10.7 MB at 30915 KB/s | 0.8 s | 0.3 s |
| TIKTOK | https://www.tiktok.com/@nasa/video/7685144199716408589 |  | ✅ 720p avc1 → .mp4, 2.9 MB, 11 s; 2.9 MB at 13011 KB/s | 0.7 s | 0.2 s |
| FACEBOOK | https://www.facebook.com/NASA/videos/1545698173928341/ |  | ✅ 1080p avc1.4D4028 + mp4a.40.5 → .mp4, 10.4 MB, 60 s; 10.5 MB at 16630 KB/s | 1.1 s | 0.6 s |
| FACEBOOK | https://www.facebook.com/reel/1716778699486588/ |  | ✅ 720p avc1.64001f + mp4a.40.5 → .mp4, 29.4 MB, 212 s; 29.5 MB at 37073 KB/s | 0.3 s | 0.8 s |
| FACEBOOK | https://www.facebook.com/NASA/videos/439461080913195/ |  | ✅ 720p avc1.64001f + mp4a.40.5 → .mp4, 4.8 MB, 60 s; 4.8 MB at 7830 KB/s | 1.9 s | 0.6 s |
| FACEBOOK | https://www.facebook.com/NASA/videos/1380134307388381/ |  | ✅ 720p avc1.64001f + mp4a.40.5 → .mp4, 24.8 MB, 112 s; 24.8 MB at 21729 KB/s | 1.7 s | 1.1 s |
| FACEBOOK | https://www.facebook.com/NASA/videos/1376651124309650/ |  | ✅ 720p avc1.64001f + mp4a.40.5 → .mp4, 18.3 MB, 200 s; 18.4 MB at 26612 KB/s | 2.1 s | 0.7 s |
| FACEBOOK | https://www.facebook.com/reel/1056346190744779/ |  | ✅ 720p avc1.64001f + mp4a.40.5 → .mp4, 2.6 MB, 23 s; 2.6 MB at 5580 KB/s | 0.8 s | 0.5 s |
| DIRECT | https://download.blender.org/durian/trailer/sintel_trailer-480p.mp4 |  | ✅ ? ? → .mp4, 4.4 MB; 4.4 MB at 12747 KB/s | 0.2 s | 0.3 s |
| DIRECT | https://images-assets.nasa.gov/video/Artemis%20Origins/Artemis%20Origins~medium.mp4 |  | ✅ ? ? → .mp4, 25.2 MB; 25.2 MB at 38552 KB/s | 0.2 s | 0.7 s |
| DIRECT | https://images-assets.nasa.gov/video/KSC-01172026-Artemis%20II_Rollout_Timelapse/KSC-01172026-Artemis%20II_Rollout_Timelapse~medium.mp4 |  | ✅ ? ? → .mp4, 77.9 MB; 77.9 MB at 39424 KB/s | 0.1 s | 2.0 s |
| DIRECT | https://images-assets.nasa.gov/video/NHQ_2019_0719_We%20Go%20as%20the%20Artemis%20Generation/NHQ_2019_0719_We%20Go%20as%20the%20Artemis%20Generation~medium.mp4 |  | ✅ ? ? → .mp4, 19.7 MB; 19.7 MB at 34652 KB/s | 0.1 s | 0.6 s |
| DIRECT | https://images-assets.nasa.gov/video/Artemis%20II%20Science%20-%20AVATAR%20Vertical%20Video/Artemis%20II%20Science%20-%20AVATAR%20Vertical%20Video~medium.mp4 |  | ✅ ? ? → .mp4, 22.4 MB; 22.4 MB at 28681 KB/s | 0.1 s | 0.8 s |
