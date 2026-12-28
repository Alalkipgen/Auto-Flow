# Link gate, Linux desktop, 2026-12-28 (Vimeo, VK, Instagram, X)

Run with `AutoFlow --link-gate` from a Linux server (a data-centre address), the desktop app's real import: lookup signed out, ranged download, merge, probe, with the extractors of the pinned `lib-1`. Links come from official public accounts only (Blender Studio, ESA, NASA, NASA JPL, Roscosmos); no personal or private accounts. A site needs 9 of 10.

| Site | First run | After one fix round | Ships |
|---|---|---|---|
| Vimeo | 0 / 10 | — | No |
| VK | 8 / 10 | 7 / 10 | No |
| Instagram | 10 / 10 | — | Yes |
| X | 0 / 10 | — | No |

- **Vimeo:** every video page was a browser challenge; the signed-out player page had the file list for 3 of the 10, and only 1 of those had a whole file (the rest HLS/DASH only). A fix round could not reach 9 of 10, so no Vimeo code ships.
- **X:** the public post endpoint answered `403` to every link from this address. No X code ships.
- **VK:** the fix round added half a second to VK's stated length (whole seconds, rounded down, so a 35.0 s file said 34 s); that link then passed. In the full run after the fix, `170242318` (an old upload) again had no file, and two large files averaged under 500 KB/s (441 and 481 KB/s; both were over 620 KB/s in the first run, and other builds ran on the server during the 441 KB/s one). 7 of 10 is below the bar, so no VK code ships.
- **Instagram:** signed-out answers give whole MP4 files with no stated height, so the quality shows as "MP4".

Data-centre addresses are often answered differently from home connections, so Vimeo, VK and X could do better at home; a new run from a home connection is needed before any of them is tried again. Windows and Android run the same JVM code; their own gate runs are owed.

## First run

| Site | Link | Note | Result | Lookup | Download |
|---|---|---|---|---|---|
| VIMEO | https://vimeo.com/640499893 |  | ❌ SIGN_IN login_required | 0.9 s | 0.0 s |
| VIMEO | https://vimeo.com/423808888 |  | ❌ SIGN_IN login_required | 0.5 s | 0.0 s |
| VIMEO | https://vimeo.com/325910798 |  | ❌ SIGN_IN login_required | 0.4 s | 0.0 s |
| VIMEO | https://vimeo.com/238843230 |  | ❌ SIGN_IN login_required | 0.5 s | 0.0 s |
| VIMEO | https://vimeo.com/217499569 |  | ❌ SIGN_IN login_required | 0.4 s | 0.0 s |
| VIMEO | https://vimeo.com/228254309 |  | ❌ SIGN_IN login_required | 0.4 s | 0.0 s |
| VIMEO | https://vimeo.com/228101344 |  | ❌ SIGN_IN login_required | 0.4 s | 0.0 s |
| VIMEO | https://vimeo.com/228100483 |  | ❌ SIGN_IN login_required | 0.4 s | 0.0 s |
| VIMEO | https://vimeo.com/69653376 |  | ❌ SIGN_IN login_required | 0.4 s | 0.0 s |
| VIMEO | https://vimeo.com/69652974 |  | ❌ SIGN_IN login_required | 0.3 s | 0.0 s |
| VK | https://vk.com/video-30315369_456242308 |  | ✅ 720p ? → .mp4, 21.1 MB, 97 s; 21.1 MB at 634 KB/s | 3.2 s | 33.3 s |
| VK | https://vk.com/video-30315369_456240179 |  | ✅ 1080p ? → .mp4, 116.3 MB, 186 s; 116.3 MB at 721 KB/s | 2.7 s | 161.3 s |
| VK | https://vk.com/video-30315369_170242318 |  | ❌ NO_FILE no_media_found | 2.3 s | 0.0 s |
| VK | https://vk.com/video-30315369_456243961 |  | ✅ 1080p ? → .mp4, 69.2 MB, 100 s; 69.2 MB at 622 KB/s | 1.8 s | 111.1 s |
| VK | https://vk.com/video-30315369_171462957 |  | ✅ 1080p ? → .mp4, 132.4 MB, 213 s; 132.4 MB at 643 KB/s | 2.5 s | 205.5 s |
| VK | https://vk.com/video-30315369_456244601 |  | ❌ 1080p ? → .mp4, 9.6 MB, 34 s; download: CHANGED check | 3.1 s | 15.1 s |
| VK | https://vk.com/video-30315369_456244229 |  | ✅ 1080p ? → .mp4, 1011.1 MB, 2252 s; 1011.1 MB at 626 KB/s | 2.4 s | 1615.0 s |
| VK | https://vkvideo.ru/video-30315369_456242969 |  | ✅ 1080p ? → .mp4, 253.9 MB, 385 s; 253.9 MB at 718 KB/s | 2.7 s | 353.2 s |
| VK | https://vkvideo.ru/video-30315369_456242898 |  | ✅ 720p ? → .mp4, 71.9 MB, 284 s; 71.9 MB at 672 KB/s | 2.4 s | 106.9 s |
| VK | https://vk.com/video-30315369_456242112 |  | ✅ 720p ? → .mp4, 61.0 MB, 209 s; 61.0 MB at 676 KB/s | 2.4 s | 90.2 s |
| INSTAGRAM | https://www.instagram.com/reel/DeTUk4sDSp-/ |  | ✅ ? ? → .mp4, 3.2 MB, 43 s; 3.2 MB at 3834 KB/s | 0.9 s | 0.8 s |
| INSTAGRAM | https://www.instagram.com/p/DbYmqpplO_N/ |  | ✅ ? ? → .mp4, 6.2 MB, 44 s; 6.2 MB at 4683 KB/s | 0.7 s | 1.3 s |
| INSTAGRAM | https://www.instagram.com/reel/De2t82PPyx9/ |  | ✅ ? ? → .mp4, 12.3 MB, 59 s; 12.3 MB at 4986 KB/s | 0.9 s | 2.5 s |
| INSTAGRAM | https://www.instagram.com/reel/Dg0iHhQK_Q9/ |  | ✅ ? ? → .mp4, 14.4 MB, 73 s; 14.4 MB at 5291 KB/s | 0.8 s | 2.7 s |
| INSTAGRAM | https://www.instagram.com/reel/Dd1gQBsCWE8/ |  | ✅ ? ? → .mp4, 12.1 MB, 38 s; 12.1 MB at 5190 KB/s | 0.8 s | 2.3 s |
| INSTAGRAM | https://www.instagram.com/reel/DewpPEshQ4U/ |  | ✅ ? ? → .mp4, 2.7 MB, 11 s; 2.7 MB at 3945 KB/s | 1.1 s | 0.7 s |
| INSTAGRAM | https://www.instagram.com/reel/DeMkpPMCayS/ |  | ✅ ? ? → .mp4, 11.2 MB, 89 s; 11.2 MB at 4685 KB/s | 1.1 s | 2.4 s |
| INSTAGRAM | https://www.instagram.com/reel/DexGZ9ylUu1/ |  | ✅ ? ? → .mp4, 9.2 MB, 89 s; 9.2 MB at 4639 KB/s | 1.0 s | 2.0 s |
| INSTAGRAM | https://www.instagram.com/reel/DecCJtjxEWt/ |  | ✅ ? ? → .mp4, 13.4 MB, 105 s; 13.4 MB at 5259 KB/s | 0.9 s | 2.6 s |
| INSTAGRAM | https://www.instagram.com/reel/Dewvde3u8-9/ |  | ✅ ? ? → .mp4, 10.0 MB, 96 s; 10.0 MB at 4767 KB/s | 1.1 s | 2.1 s |
| X | https://x.com/NASA/status/2137259591411085513 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |
| X | https://x.com/NASA/status/2137248044676772053 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |
| X | https://x.com/NASA/status/2137224373400691034 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |
| X | https://x.com/NASA/status/2137206114873692326 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |
| X | https://x.com/NASA/status/2137177412936855793 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |
| X | https://x.com/NASA/status/2137165832283377950 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |
| X | https://x.com/NASA/status/2137153412240441487 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |
| X | https://x.com/NASA/status/2136172013848789454 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |
| X | https://x.com/NASA/status/2136160696912204075 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |
| X | https://x.com/NASAWebb/status/2135027735206519055 |  | ❌ SIGN_IN login_required | 0.1 s | 0.0 s |

## VK after the fix round

| Site | Link | Note | Result | Lookup | Download |
|---|---|---|---|---|---|
| VK | https://vk.com/video-30315369_456242308 |  | ✅ 720p ? → .mp4, 21.1 MB, 97 s; 21.1 MB at 621 KB/s | 3.5 s | 34.0 s |
| VK | https://vk.com/video-30315369_456240179 |  | ❌ 1080p ? → .mp4, 116.3 MB, 186 s; 116.3 MB at 441 KB/s — under 500 KB/s | 2.3 s | 263.3 s |
| VK | https://vk.com/video-30315369_170242318 |  | ❌ NO_FILE no_media_found | 1.9 s | 0.0 s |
| VK | https://vk.com/video-30315369_456243961 |  | ✅ 1080p ? → .mp4, 69.2 MB, 100 s; 69.2 MB at 666 KB/s | 1.5 s | 103.8 s |
| VK | https://vk.com/video-30315369_171462957 |  | ✅ 1080p ? → .mp4, 132.4 MB, 213 s; 132.4 MB at 724 KB/s | 2.2 s | 182.7 s |
| VK | https://vk.com/video-30315369_456244601 |  | ✅ 1080p ? → .mp4, 9.6 MB, 34 s; 9.6 MB at 641 KB/s | 2.9 s | 15.0 s |
| VK | https://vk.com/video-30315369_456244229 |  | ❌ 1080p ? → .mp4, 1011.1 MB, 2252 s; 1011.1 MB at 481 KB/s — under 500 KB/s | 5.4 s | 2098.9 s |
| VK | https://vkvideo.ru/video-30315369_456242969 |  | ✅ 1080p ? → .mp4, 253.9 MB, 385 s; 253.9 MB at 700 KB/s | 2.6 s | 362.7 s |
| VK | https://vkvideo.ru/video-30315369_456242898 |  | ✅ 720p ? → .mp4, 71.9 MB, 284 s; 71.9 MB at 694 KB/s | 2.6 s | 103.4 s |
| VK | https://vk.com/video-30315369_456242112 |  | ✅ 720p ? → .mp4, 61.0 MB, 209 s; 61.0 MB at 549 KB/s | 3.5 s | 110.9 s |
