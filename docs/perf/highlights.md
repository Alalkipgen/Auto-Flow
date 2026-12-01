# Shorts finder — N-12a spike (2026-12-01)

**Question** (spec §10, N-12): can the beat ledger Watch Mode writes (P13) pick 15–60 s clips for Shorts by itself — no
new AI request, no picture — and do the picks hold up when the ledger is made again?

**Answer: yes, with a plain rule; the picks follow the ledger's importance, so they are as steady as the ledger.** Two
1 fps ledgers of the same film agree on 4 of 5 clips (the baseline's best three are all among the other run's five);
a 0.5 fps ledger agrees on 2–3 of 5. Every importance-5 beat lands in a clip in all three ledgers. Because the user
approves (and can re-rate) the ledger before anything is made from it, the clips come from the approved ledger.
Evidence: `HighlightsTest` (6 rule tests) and `HighlightsLedgersTest` (pins every number below), fakes only, no
request.

## The rule (`core/watch/Highlights.kt`, not in the app yet)

1. **Runs.** Beats sorted by time; a beat that starts more than **2 s** after the run so far ends starts a new run. A
   clip never jumps a hole in the ledger.
2. **Candidates.** Every stretch of whole, consecutive beats of one run that lasts **15–60 s** and holds a beat of
   importance **≥ 4**.
3. **Score.** Each beat's seconds × a weight by importance: 5 → 3, 4 → 2, 3 → 0.5 (context), 2 → −0.5, 1 → −1 (kept
   as whole half-points in code). Context makes a short peak grow to 15 s; dull edges are cut.
4. **Pick.** Best score first (then the shorter, then the earlier); a candidate that overlaps a picked clip is skipped;
   at most **5** clips. Same ledger → same clips, whatever the beats' order.

Two clips of different ledgers **match** when they overlap by ≥ 50 % of the shorter one — the rule the P13-0b bench
used for beats (T4b).

## The three committed ledgers

Film: Tears of Steel (Blender Foundation, CC BY 3.0), 12:14 — `docs/perf/watch-bench/ledger.json` (P13-0 baseline),
`ledger-a.json` and `ledger-b.json` (P13-0b). Peak beat = the clip's most important beat; its words if it has any,
else what is seen.

### Baseline (P13-0, 1 fps)

| # | Clip | Length | Peak | Beats | Peak beat (said, else seen) |
|---|---|---|---|---|---|
| 1 | 5:46–6:45 | 59 s | 5 (B039) | B035–B040 (6) | You broke my heart! You forgot me on Earth! I should just crush you! … |
| 2 | 6:45–7:35 | 50 s | 4 (B048) | B041–B048 (8) | လူငယ်က အလုပ်ရုံအတွင်းတွင် စက်ပစ္စည်းများကို စစ်ဆေးနေသည်။ |
| 3 | 8:51–9:48 | 57 s | 4 (B059) | B057–B062 (6) | မုတ်ဆွေးမွှေးနှင့် အသက်ကြီးသူက စက်ရုပ်ကြီးကို ကိုင်တွယ်နေသည်။ |
| 4 | 3:10–3:44 | 34 s | 4 (B025) | B021–B025 (5) | I love it! Come on! Go! That's nice. |
| 5 | 0:08–1:04 | 55 s | 4 (B004) | B001–B007 (7) | Why don't you just admit that you're freaked out by my robot hand? I- … |

### Arm A (P13-0b, 1 fps)

| # | Clip | Length | Peak | Beats | Peak beat (said, else seen) |
|---|---|---|---|---|---|
| 1 | 7:25–8:21 | 56 s | 5 (B048) | B044–B048 (5) | အမျိုးသားသည် ကြိုးကိုဆွဲ၍ အမြင့်မှ ဆင်းသက်ကာ ပေါက်ကွဲမှုဖြစ်ပွားစေသည်။ |
| 2 | 5:38–6:22 | 44 s | 4 (B035) | B030–B035 (6) | ဓာတ်ခွဲခန်းတွင် လူတစ်ဦးက ထိတ်လန့်တကြား အော်ဟစ်နေသည်။ |
| 3 | 8:50–9:48 | 58 s | 4 (B056) | B054–B059 (6) | မုတ်ဆိတ်မွေးနှင့်အမျိုးသားသည် စက်ရုပ်၏ဦးခေါင်းကို လက်ဖြင့်ထိတွေ့နေသည်။ |
| 4 | 3:20–3:41 | 21 s | 5 (B020) | B018–B020 (3) | How are we looking? Come on! Go! |
| 5 | 6:40–7:25 | 45 s | 4 (B042) | B036–B043 (8) | Where else? |

### Arm B (P13-0b, 0.5 fps)

| # | Clip | Length | Peak | Beats | Peak beat (said, else seen) |
|---|---|---|---|---|---|
| 1 | 2:40–3:25 | 45 s | 5 (B015) | B013–B015 (3) | How's it looking, Barley? We should have about 10 minutes. Well, … |
| 2 | 5:45–6:35 | 50 s | 5 (B033) | B027–B033 (7) | You broke my heart. You forgot me on Earth. I should just crush you. |
| 3 | 0:07–1:03 | 56 s | 4 (B002) | B001–B005 (5) | You are a jerk, Tom. Look Celia, we have to follow our passions. You … |
| 4 | 7:05–7:57 | 52 s | 4 (B041) | B039–B042 (4) | အဖြူရောင်ဝတ်စုံဝတ်ထားသူများ စက်ရုပ်ကြီးကို သေနတ်များဖြင့် ရိုက်ကူးတိုက်ခိုက်နေကြသည်။ |
| 5 | 4:02–4:25 | 23 s | 4 (B019) | B019–B021 (3) | That's nice. Nothing to worry about. Come. There she is. You love … |

## Agreement

| Measure | Value |
|---|---|
| Baseline clips an Arm A clip matches (two 1 fps runs: the noise floor) | **4 / 5** — not matched: #5 0:08–1:04 |
| The baseline's best three among Arm A's five | **3 / 3** |
| Arm A clips an Arm B clip matches (1 fps vs 0.5 fps) | **2 / 5** — not matched: #3 8:50–9:48, #4 3:20–3:41, #5 6:40–7:25 |
| Baseline clips an Arm B clip matches | **3 / 5** — not matched: #3 8:51–9:48, #4 3:10–3:44 |
| Importance-5 beats inside a clip | 1 / 1, 2 / 2, 2 / 2 |
| Importance ≥ 4 beats inside a clip | 17 / 18, 10 / 14, 11 / 12 |
| Clip time in total | 4:15, 3:44, 3:46 |

## Findings

1. The clips are where the ledgers put their weight: "You broke my heart!" (5:46–6:45) is in all three; the rope
   descent and explosion (7:25–8:21), the robot workshop (8:50–9:48) and the opening quarrel (0:07–1:04) each in two.
2. Where the ledgers disagree it is the ledgers, not the rule: the same stretch got importance 4 in one run and 3 in
   another (Arm B rated the 8:50–9:48 workshop 3 where both 1 fps runs said 4, and gave 3:05–3:25 a 5 where they gave
   2–4).
   Agreement between two 1 fps runs (80 %) is close to the beats' own (F = 90.5 %, P13-0b).
3. A clip is whole beats, so it starts and ends on a beat's edge — on a line or a shot change, never mid-sentence.
4. No request and no picture: the finder costs nothing, runs on any platform (`commonMain`) and on any approved ledger,
   including one the user has edited.
5. The clips are times in the source film. Making a 9:16 Short (reframe, captions) is not part of N-12; smart reframe
   is N-17.

## Next (N-12b → N-12c)

N-12b is done (D-184): the card and Copy times. N-12c is done (D-185): Save clip copies the clip (no re-encode; it may start a moment early, at a key frame). The plan as written:

Flag `labs.highlights` (off; only with `labs.watchMode` on, since it needs a ledger). On the Story step's Beats card,
once the ledger is approved: **Shorts ideas** — up to five clips (number, time, length, peak beat's words or picture),
**Copy times** (all clips as text) and **Save clip** (the clip cut from the source by ffmpeg into the project's
`shorts/` folder; the same command on Android, Windows and Linux). Tests: the card at 360 / 1024 × EN / MY, the
saved clip's length with real ffmpeg on Linux and Windows CI.
