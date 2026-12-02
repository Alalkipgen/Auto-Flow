# Auto Flow — Next Level Final Perfect Plan (v1.0)

- ရက်စွဲ: 2026-12-02
- Base: `main` @ 5af3e00 (PR #448, #449 open)
- အခြေအနေ: **Owner approved 2026-12-02 → D-194** · Task list: `docs/PLAN.md` Phase 15
- ဒီ plan က D-192 ရဲ့ Q-61/63/65 အဖြေတွေကို အစားထိုးပြီး Q-66 ကို ဖြေရှင်းတယ် (§3.3)။
- English: owner-approved v1.0 plan (D-194). Coding agents take tasks from `docs/PLAN.md` Phase 15; this file holds the reasons, numbers, gates and risks.

> **တစ်ကြောင်းအနှစ်ချုပ်** — Core 5 flow ကို အကောင်းဆုံး + အသက်သာဆုံး လုပ်၊ ရေးပြီးသား feature အားလုံးကို user UI ထဲ ထုတ်ပြ၊ gate မအောင်တာ ဖျက်၊ competitor must-have ၅ ခု ထည့်၊ ပြီးမှ **v1.0 ကို တစ်ခါတည်း** release။ Release ပြီးနောက် ပြင်စရာကို APK အသစ်မလိုဘဲ config နဲ့ ပြင်နိုင်အောင်။

---

## 0. ရည်မှန်းချက်

| ပန်းတိုင် | အဓိပ္ပာယ် |
|---|---|
| Core အကောင်းဆုံး | Recap · Subtitles · Dubbing · Voice & Audio · Music Video — quality မကျဘဲ |
| Cost အသက်သာဆုံး | Free (on-device / Edge / Manual AI) အရင်; AI token/request ကို တိုင်းပြီး gate ထား |
| အကုန်မြင်ရ | Built feature = သူ့ step ထဲမှာ option အဖြစ်။ Settings = API key, default, storage ပဲ |
| Glass UI + ၃ platform | လက်ရှိ Glass UI (D-137) ပဲ; feature တိုင်း Android · Windows · Linux ၃ ခုလုံး — PR တစ်ခုထဲ |
| တစ်ခါတည်း release | v1.0.0 (Android APK + Windows EXE + Linux .deb) → freeze |
| ပြုပြင်စရာနည်း | Model/endpoint/ဈေးနှုန်း ပြောင်းရင် config နဲ့ ပြင် (M-1) |

**"Perfect" ရဲ့ အဓိပ္ပာယ်:** ship တဲ့ feature တိုင်း — (1) အလုပ်လုပ်တယ် (2) user မြင်ရတယ် (3) E2E + gate ဖြတ်ပြီး (4) cost တိုင်းပြီး။ "OFF ထားပြီး နောက်မှ စမ်း" ဆိုတာ **မရှိ**။

---

## 1. ယခင် F0–F5 Final Plan အပေါ် သုံးသပ်ချက်

### 1.1 ထိန်းထားသင့်တာ (မှန်တယ်)
- Evidence ကို ရိုးရိုးသားသား ပြတာ (D-162, D-173, D-180, D-193 gate ဂဏန်းတွေ)
- Release = green commit တစ်ခုတည်း; Track S E2E
- PR #448 (Linux `check` fail) ကို အရင်ပြင်
- ASR / read-back ကို capability အလိုက် ခွဲ route
- Provenance + cache key (တစ်ခါပေးပြီးသား AI အလုပ် ပြန်မပေး)
- Voice lock; downloader / news / publish မလုပ်

### 1.2 ပြောင်းသင့်တာ ၅ ချက်
1. **"Feature Shelf / Beta corner" မလုပ်နဲ့** — ဒါလည်း ဖွက်ထားတာပဲ။ Step ထဲမှာ ပေါ်ရမယ်၊ မဟုတ်ရင် ဖျက်။
2. **"အရင် release, နောက်မှ ထည့်" မလုပ်နဲ့** — owner က မကြာခဏ maintain မလုပ်နိုင်လို့ Q-61/63/65/66 ကို v1.0 ထဲ ထည့်။
3. **Groq မထည့်နဲ့** — key/provider အသစ် = maintenance အသစ်။ On-device ASR (sherpa-onnx) က cost 0၊ key မလို။
4. **Cost ကို release gate လုပ်** (G-COST) — quality gate တစ်ခုတည်း မလုံလောက်။
5. **Maintenance နည်းအောင် design** — ဥပမာ 2026 Oct မှာ Edge TTS ပျက်ခဲ့ (Sec-MS-GEC v2 မဖြစ်မနေ၊ 403; Microsoft က v1 `speech.platform.bing.com` → v2 `api.msedgeservices.com` ပြောင်းနေ) [S7]။ App ရဲ့ `models.json` မှာ v1 endpoint + `secMsGecVersion` ရှိတယ် — ပြောင်းသွားရင် APK အသစ် မထုတ်ဘဲ ပြင်နိုင်ရမယ် (M-1)။

### 1.3 Owner ပြောတာ မှန်တယ်
"Code ရေး၊ test လုပ်၊ ပြီးတော့ Settings ထဲ OFF" = အချိန်ဖြုန်း။ Root cause က **"spike → OFF flag → owner နောက်မှ စမ်း"** pattern နဲ့ **gate မအောင်ရင် park** လုပ်တာ။ လက်ရှိ:
- Built ပြီး OFF (၇ ခု): `speakerDub`, `watchMode`, `manualAi`, `highlights`, `denoise`, `ocrSubtitles`, `prompts.v2` — labs ၆ ခုကိုပဲ non-test code ≈94 နေရာမှာ စစ်နေ
- Placeholder flag (code မရှိ, ၆ ခု): `voiceClone`, `vocalSeparation`, `smartReframe`, `autoCaptionPlacement`, `wordKaraoke`, `wholeMovieTranscribe`
- N-18 elder style: run ၂ ကြိမ်၊ spike အဖြစ်ပဲ ကျန်
- Watch levers ၃ ခု (`thinking`, `repairByKind`, `edgeByFps`) code ထဲမှာ off

→ ဒီ plan က အဲဒါတွေ **အကုန် ဆုံးဖြတ်ချက်ချ** — UI ထဲ ထုတ်ပြ (promote) သို့မဟုတ် ဖျက်။

---

## 2. စည်းမျဉ်း ၇ ချက်

| # | စည်းမျဉ်း | အဓိပ္ပာယ် |
|---|---|---|
| R-1 | Ship or Delete | Gate မအောင်ရင် fix round **တစ်ကြိမ်**; ထပ်မအောင်ရင် code ဖျက်။ တစ်စိတ်တစ်ပိုင်း အောင်ရင် အောင်တဲ့အပိုင်းပဲ ပြ (ဥပမာ speaker 88% အောင်၊ gender 65% မအောင် → gender ကို user ရွေး) |
| R-2 | Natural place | Feature = သူသုံးတဲ့ step ထဲ။ Settings = key, default, storage |
| R-3 | Free first + cost ပြ | Option တိုင်းမှာ "Free / ≈N tokens" label; free ကို အပေါ်ဆုံး |
| R-4 | Never pay twice | Provenance + cache key; ပြန် run ရင် ပြောင်းတဲ့အပိုင်းပဲ AI ခေါ် |
| R-5 | Gate first | Feature မရေးခင် gate သတ်မှတ်; live AI run အရေအတွက် ကန့်သတ် (§7) |
| R-6 | Glass UI + ၃ platform | လက်ရှိ Glass UI (D-137) ပဲ သုံး (UI/theme အသစ် မလုပ်); feature တိုင်း Android · Windows · Linux ၃ ခုလုံးမှာ တစ်နည်းတည်း (KMP shared + engine တူ)၊ PR တစ်ခုထဲ; ၃ ခုလုံးမှာ မရရင် ship မလုပ် (R-1) |
| R-7 | Low maintenance | Provider အသစ်မထည့်; feature တစ်ခု code path တစ်ခု; engine/model version pin + SHA-256 |

---

## 3. Scope — v1.0 ထဲ ဘာပါမလဲ

### 3.1 ရေးပြီးသား feature → user UI ထဲ ထုတ်ပြ

| Feature (decision) | အခု | v1.0 မှာ user မြင်ရမယ့်နေရာ | အခြေအနေ |
|---|---|---|---|
| Manual AI (D-182) | Settings → AI, flag OFF | AI confirm card **တိုင်း**မှာ "Prompt copy / အဖြေ paste — Free" | အမြဲပြ |
| OCR subtitles (D-190/191) | flag OFF; Gemini 2 fps; 5 s sheet ၁ ခု = request ၁ (10 min = 120 req) | Source card: "Burned-in subtitle ဖတ်: On-device (Free) / AI (ပိုတိကျ)" | On-device = G-OCR (F4); AI = C-1 dedupe |
| RNNoise (D-187) | flag OFF | Clean up sound ထဲ "Noise removal (RNNoise)" | အမြဲပြ |
| Speaker dub (D-162) | flag OFF; speaker 88% (gate 85% ✅), gender 65% (gate 90% ❌) | Dubbing → Voice step: "Speaker ခွဲ (auto) → speaker တစ်ယောက်ချင်း voice/gender ကို user အတည်ပြု" | R-1: auto gender မပြ |
| Watch mode (D-173/180) | flag OFF; 10 min = 84,872 tok (1 fps, \$0.0396) / 63,555 tok (0.5 fps, \$0.0364) | Recap + Quick Recap: "ဗီဒီယိုကို AI နဲ့ ကြည့် (Vision)" — **default OFF**; run မတိုင်ခင် ဒီ video အတွက် ≈token / ≈\$ cost card (1 fps vs 0.5 fps) → confirm; စကားသံနည်းတဲ့ video (on-device VAD) ဆို "အကြံပြု" ပဲ (auto မ run) | Q-61: ကုန်ကျမှုများပေမယ့် user တကယ်လိုရင် သုံးနိုင် — **မြင်ရတဲ့** opt-in; C-7 |
| Shorts ideas (D-184) | flag OFF; watchMode လို | Export → Shorts (Watch သုံးရင် AI idea; မသုံးရင် rule-based — §3.4 #3) | |
| Elder style (N-18, D-193) | spike | Voice step style list: "Elder" — **Edge voice (Thiha, Nilar) မှာပဲ** | Gemini voice မှာ မပြ; elder-light ဖျက် |
| Prompt v2 (D-161) | flag OFF | Eval (version တစ်ခု ၃ run) → winner တစ်ခုတည်း ကျန်၊ loser ဖျက် | G-PROMPT |
| Always-ON flags | `studioV2`, `quickRecap`, `tools.*`, `labs.dubbing`, `labs.edgeVoices`, `quality.*`, `prompts.presets/storyMemory` | Flag ဖြုတ်၊ ရိုးရိုး code | — |

### 3.2 ဖျက်မယ့်အရာ
- Placeholder flag ၆ ခု — `vocalSeparation` က flag မဟုတ်ဘဲ feature အစစ်အဖြစ် F3 မှာ ပြန်လာမယ်
- Settings → Self-test → "Preview features" list တစ်ခုလုံး
- Watch levers code (C-7 မှာ သုံးတာ ကလွဲ)
- `studioV2=false` path သီးသန့် code
- Elder-light style နဲ့ gate မအောင်တဲ့ Gemini elder
- Prompt eval loser

### 3.3 Q-61 / Q-63 / Q-65 / Q-66 — D-192 ကို အစားထိုး

| Q | D-192 (2026-12-02) | v1.0 Plan | ဘာကြောင့် |
|---|---|---|---|
| Q-61 Watch | opt-in ထား | Recap step ထဲ **မြင်ရတဲ့** opt-in (default OFF) + per-video cost card + confirm + VAD "အကြံပြု" + C-7 repairs လျှော့ | ကုန်ကျမှုများ (audio နဲ့ transcribe တာထက် token ≈2 ဆ) ပေမယ့် dialogue နည်းတဲ့ / ရုပ်နဲ့ပြောတဲ့ video တွေမှာ user တကယ်လို; Settings flag = ဖွက်ထားတာ |
| Q-63 Offline ASR | Whisper မစ (Burmese ညံ့) | **sherpa-onnx SenseVoice + Silero VAD** — zh/yue/en/ja/ko source အတွက်၊ G-ASR အောင်တဲ့ language ပဲ [S1][S3]။ Burmese ASR/read-back = Gemini ဆက် | Recap/Dubbing source အများစု (တရုတ်/ကိုရီးယား/ဂျပန်/အင်္ဂလိပ်) → transcription cost 0 |
| Q-65(a) Vocal separation | မစ | **YES** — sherpa-onnx source separation (Spleeter 2-stem / UVR-MDX-Net; gate + license နဲ့ ရွေး) [S2] | Dubbing မှာ မူရင်းအသံကို 15% လျှော့ရုံ (`originalVolume 0.15`) အစား "မူရင်းစကားသံ ဖယ်၊ music & effects ထား" |
| Q-65(b) Voice clone | မလုပ် | **မလုပ် (ဆုံးဖြတ်ပြီး၊ defer မဟုတ်)** — recommend | Burmese ရတဲ့ open model = VoxCPM2 (2B params) [S8]; C++ engine အသစ် (VoxCPM.cpp / llama.cpp-omni) [S9]; model ≈1 GB+ (estimate)၊ ဖုန်းမှာ speed မသိ၊ consent ပြဿနာ။ Owner "yes" ဆိုရင် F3-clone + gate |
| Q-66 Elder | run တစ်ကြိမ်ထပ် | **ပြီးပြီ (D-193)** — Edge (Thiha, Nilar) elder-strong ship; Gemini Kore မပြ; elder-light ဖျက်; N-18 close | Run 2: Kore က QUIETER take ၁ ခု (plain 2.97 vs styled 3.13/3.28 LU) နဲ့ fail; light က CER 0.057 > 0.042 |

Separation ကို သုံးမယ့်နေရာ:
- **Dubbing default:** "မူရင်းစကားသံ ဖယ်၊ music & effects ထား" (fallback: မူရင်း 15%)
- **Recap:** separated music ကို background bed အဖြစ်
- **Voice & Audio:** "Vocals / Music ခွဲ" tool သီးသန့်

### 3.4 Competitor app ၃ ခုဆီက must-have ၅ ခု [S11][S12][S13]

| # | Feature | Auto Flow မှာ | Phase |
|---|---|---|---|
| 1 | On-device ASR (free transcription) | sherpa-onnx SenseVoice + VAD; Source card မှာ "On-device (Free)" | F3 |
| 2 | On-device burned-in subtitle OCR | RapidOCR / PP-OCR ONNX (Apache-2.0) [S10] — ONNX Runtime ကို sherpa-onnx နဲ့ မျှသုံး; Gemini = "ပိုတိကျ" option | F4 |
| 3 | Long → Shorts (project မရွေး) | Rule-based (scene + cue density) clip ရွေး → 9:16 + captions + blur fill; Watch ရှိရင် AI idea ထပ် | F5 |
| 4 | Character voice cards | Library ထဲ `SavedVoice` card: character ၁ ယောက် = voice + style + speed; project ကြား ပြန်သုံး; speaker dub နဲ့ ချိတ် | F5 |
| 5 | Quick Dub / Quick Subtitles wizard | Quick Recap လို — confirm card ၁ ခု၊ script approve ၁ ကြိမ် → export draft အထိ auto | F5–F6 |
| + | Vision recap ("21AI Vision Recap" လို) | Watch mode (§3.1) | F5 |

### 3.5 v1.0 မှာ မလုပ်တာ (ဆုံးဖြတ်ပြီး)
Voice clone (recommend) · Video downloader · News / Audiobook / Dhamma · Publish (N-16, Q-64) · Gemini Live (N-15) · Audiobook (N-13) · Smart reframe · Word karaoke · Auto caption placement · Account / ads · Groq · Azure (Q-14/Q-46 — key မရှိ) · Offline Whisper (sherpa-onnx SenseVoice နဲ့ အစားထိုး)

### 3.6 Flow တစ်ခုချင်း user မြင်ရမယ့် UI map
- **Recap / Quick Recap:** Source card (ASR: On-device Free / AI · Burned-in OCR: On-device Free / AI) → "AI နဲ့ ကြည့်" (Watch — default OFF, cost card + confirm, 1 / 0.5 fps, စကားသံနည်းရင် အကြံပြု) → Script (preset, story memory, Manual AI) → Voice (voice card, Edge elder style) → Music bed (separated music) → Export (+ Shorts)
- **Subtitles / Quick Subtitles:** Source card (ASR / OCR) → Translate (Manual AI option) → Style → SRT / burn-in export
- **Dubbing / Quick Dub:** Source (≤10 min; G-ASR + G-COST အောင်ရင် ≤45 min) → Speakers (auto ခွဲ၊ gender user အတည်ပြု) → Speaker တစ်ယောက်ချင်း voice card → Background: "စကားသံ ဖယ်၊ music ထား" (default) / "မူရင်း 15%" → Smart read-back → Export
- **Voice & Audio:** TTS (Edge / Gemini; Edge elder style), Clean up sound (RNNoise), Vocals / Music ခွဲ
- **Music Video:** feature အသစ် မထည့်; shared အပိုင်း (cost card, Check everything) ကိုပဲ အကျိုးခံစား
- **Home:** အလုပ်လုပ်တဲ့ tool ပဲ ပြ (placeholder tile မရှိ)

---

## 4. Cost — 10-min source တစ်ခုအတွက်

Cost model (`models.json`): audio 32 tok/s · output 12 tok/s · request ၁ ခု prompt 300 tok · request ၁ ခု audio 20 s။

| အလုပ် | အခု (တိုင်း/တွက်) | v1.0 target | နည်း |
|---|---|---|---|
| Transcription (audio) | ≈35k tok / 30 req (cost model) | **0** (on-device language) | F3 SenseVoice |
| Burned-in OCR | 120 req (5 s sheet ၁ ခု = 1 req) | **0** on-device; AI ရွေးရင် ≈−70% (estimate) | F4, C-1 |
| Read-back (line အကုန်) | ≈20–35k tok (estimate) | ≈−80% (estimate) | C-2 |
| Translation / script | Flash | Eval အောင်တဲ့ task မှာ Flash-Lite၊ thinking minimal၊ cache-friendly | C-3, C-4 |
| Watch (Vision) | 84,872 (1 fps) / 63,555 (0.5 fps) tok — repairs 17,540 / 15,715 (တိုင်းပြီး, D-180) | ≤60k (D-173 gate) | C-7 |
| TTS | Edge default (free) | မပြောင်း; Gemini TTS free tier ≈10 req/day | — |

**Dubbing 10 min စုစုပေါင်း:** အခု ≈75–85k tok / ≈60 req → target ≈15–20k tok / ≈10–15 req (**≈−75%, estimate** — F2 cost bench နဲ့ တိုင်းပြီးမှ အတည်)။

**ဈေးနှုန်း သတိ:**
- Gemini 3.8 Flash: \$0.75 / \$3.75 (1M in / out) 2026-12-31 အထိ → **2027-01-01 ကစ \$1.50 / \$7.50 (နှစ်ဆ)** [S4]
- Gemini 3.5 Flash-Lite: \$0.30 / \$2.50 [S4] → C-3 ပိုအရေးကြီးလာ
- Batch = 50% လျှော့ (paid tier ပဲ) [S4]; implicit caching = 2.5+ မှာ default [S5]
- Rate limit က **project** အလိုက် (key အလိုက် မဟုတ်) [S6] — project တစ်ခုထဲက key အများကြီးထည့်လည်း quota မတိုး

### Cost measures

| # | Measure | အသေးစိတ် |
|---|---|---|
| C-1 | OCR visual dedupe | Subtitle မပြောင်းတဲ့ frame/sheet ကို skip; ပြောင်းတဲ့ region ပဲ ပို့ |
| C-2 | Smart + batched read-back | Gemini-voice take အကုန် + risky Edge line (နာမည်/ဂဏန်း/ရှည်) + random 5% sample; request ၁ ခုထဲ batch |
| C-3 | Task အလိုက် model + thinking | Translation / script / read-back တစ်ခုချင်း Flash vs Flash-Lite eval (G-MODEL); thinking minimal |
| C-4 | Implicit cache order | System / glossary / story memory ကို prompt အစမှာ မပြောင်းဘဲ ထား; `cachedContentTokenCount` ကို log + cost card မှာ ပြ |
| C-5 | Manual AI | AI confirm card တိုင်းမှာ copy/paste — Free |
| C-6 | Prompt set တစ်ခုတည်း | v1 / v2 eval ၃ run စီ → winner ကျန် |
| C-7 | Watch repairs လျှော့ | Repairs (≈16–18k / 10 min) ကို လိုတဲ့ kind ပဲ; levers ထဲက အလုပ်ဖြစ်တာ ကျန်၊ ကျန်တာ ဖျက် |
| C-8 | Free-first source order | Source card မှာ Free option အပေါ်; AI option မှာ ≈token label |

---

## 5. Release ပြီးနောက် ပြုပြင်စရာ နည်းအောင်

| # | Feature | အသေးစိတ် |
|---|---|---|
| M-1 | Remote config + notice | Repo က `config/models.json` ကို တစ်ရက်တစ်ခါ fetch; JSON schema + host allowlist စစ်; last-good သိမ်း; bundled fallback; user ရွေးထားတဲ့ file (`modelsConfigPath`) က အမြဲ နိုင်; key **လုံးဝ မပါ**။ Edge endpoint / `secMsGecVersion`၊ model နာမည်၊ ဈေးနှုန်း ကို APK မလိုဘဲ ပြင် |
| M-2 | Update notice | GitHub Releases latest tag စစ် → notice ပြ (auto-install မလုပ်) |
| M-3 | Model retire fallback | Text model 404 / retired → `models.json` candidate နောက်တစ်ခု auto; TTS model ပြောင်းရင် user ကို မေး (အသံပြောင်းလို့) |
| M-4 | Engine pin + model mirror | sherpa-onnx version pin; model file ကို ကိုယ့် GitHub release မှာ mirror + SHA-256; app ထဲ model manager နဲ့ လိုမှ download |
| M-5 | "Check everything" | Key, Edge token, model, model file, storage — ခလုတ် ၁ ခု၊ report ၁ ခု |
| M-6 | Code နည်း | Flag ဖြုတ်၊ prompt set ၁ ခု၊ feature ၁ ခု path ၁ ခု |
| M-7 | Diagnostic report | Key မပါတဲ့ report export — ပြဿနာ မြန်မြန်ရှာဖို့ |

မှတ်ချက်: M-1 / M-2 ကို D-194 နဲ့ approve ပြီး — task တွေက `docs/PLAN.md` Phase 15 (F1)။

---

## 6. Phases (PR ၁ ခု ≈400 lines အောက်၊ task ၁ ခု branch ၁ ခု၊ လက်ရှိ Glass UI၊ Android · Windows · Linux PR တစ်ခုထဲ)

| Phase | ဘာလုပ် | PR (≈) | ပြီးတဲ့ အမှတ် |
|---|---|---|---|
| F0 Baseline | #449 အရင် merge; #448 Linux `check` fail ပြင်ပြီး CI အကုန် green မှ merge (plan docs = P15-0 ပြီး) | 2 | `main` 3 OS green |
| F1 Foundation | Flag → product (always-on ဖြုတ်၊ placeholder ဖျက်၊ Preview features ဖျက်); capability router (on-device / Gemini / Manual AI); provenance + cache key; M-1, M-2, M-3, M-5, M-7 | 6 | Product flag read site 0; Check everything green |
| F2 Cost | C-1 … C-7 + cost bench (10-min reference; flow တိုင်း token / request / time) | 6 | Bench ဂဏန်း DECISIONS ထဲ |
| F3 On-device engine | sherpa-onnx dep + model manager (M-4); on-device ASR (G-ASR); separation (G-SEP); Dubbing 10 → 45 min (gate) — F3-clone = owner yes မှ | 6 | G-ASR, G-SEP pass |
| F4 On-device OCR | RapidOCR / PP-OCR on shared ONNX Runtime (၃ platform လုံး); G-OCR; **ship or delete** | 3 | G-OCR pass သို့ code ဖျက် |
| F5 UI (လက်ရှိ Glass UI) | U-1 Source card · U-2 Voice cards · U-3 Watch (default OFF, cost card, VAD အကြံပြု) / Shorts in Recap · U-4 Shorts any project · U-5 Quick Dub / Subtitles · U-6 Voice & Audio (RNNoise, separation, elder) · U-7 Home = working tools | 7 | Built feature အကုန် UI ထဲ |
| F6 Track S | S-2b … e E2E (flow တိုင်း + Quick Dub); S-3 reference renders; G-COST final | 6 | E2E green, G-COST pass |
| F7 Release | Owner ဖုန်း + PC QA session ၁ ကြိမ်; v1.0.0 APK + EXE + Linux .deb (အခု `TargetFormat.Exe` ပဲ); release notes + third-party licenses; owner go → release → freeze | 2 | v1.0.0 published |

စုစုပေါင်း ≈38 PR။ F3 နဲ့ F4 ပြိုင်လုပ်လို့ရ; ကျန်တာ အစဉ်လိုက်။

---

## 7. Gates (R-1: fail = fix ၁ ကြိမ် → ဖျက်)

| Gate | Pass condition |
|---|---|
| G-ASR | Reference clip (zh / en / ko / ja) မှာ CER/WER ≤ Gemini + 3 pts; cue timing ±300 ms ≥90%; ဖုန်းမှာ 10 min audio ≤5 min; 60 min source crash / OOM မရှိ |
| G-SEP | Music stem ကို on-device ASR ဖြတ်ရင် စကားလုံး ≤5%; loudness ±1 LU; clipping မရှိ; ဖုန်းမှာ 10 min ≤10 min |
| G-OCR | Recall ≥ Gemini − 3 pts; timing ±250 ms |
| G-RB | Smart read-back က all-lines read-back တွေ့တဲ့ bad take ≥95% ကို ဖမ်း (seeded set) |
| G-PROMPT | Version ၁ ခု ၃ run; winner = lint mean အမြင့်၊ regression 0 |
| G-MODEL | Task တစ်ခုချင်း Flash-Lite score ≥ Flash − 2 pts → Flash-Lite; မဟုတ်ရင် Flash |
| G-WATCH | D-173 coverage criteria pass (ရွေးထားတဲ့ fps မှာ); token target ≤60k / 10 min; cost card မှာ တကယ့်ဂဏန်း ပြ |
| G-COST | Dubbing 10 min token ≤ အခု 30%; on-device language subtitles = transcription AI token 0; on-device OCR = request 0 |
| G-E2E | Track S E2E flow အကုန် Linux + Windows CI (real ffmpeg) + Android graph test green; feature တိုင်း ၃ platform လုံးမှာ အလုပ်လုပ် (လက်ရှိ Glass UI) |

**Live AI budget:** run ≈10 ကြိမ်၊ ၁ ကြိမ် ≤300k tokens (စုစုပေါင်း ≈3M) — gate eval (G-PROMPT, G-MODEL, G-RB, G-WATCH, G-COST) အတွက်ပဲ။

---

## 8. Owner ဆုံးဖြတ်ချက် ၅ ခု — approved 2026-12-02 (D-194)

| # | ဆုံးဖြတ်ချက် | ရလဒ် | အခြေအနေ / မှတ်ချက် |
|---|---|---|---|
| 1 | Scope | ✅ Approved | D-192 ရဲ့ Q-61/63/65 ကို အစားထိုး၊ Q-66 ဖြေရှင်း; M-1 remote config, M-2 update notice, competitor must-have ၅ ခု ပါ |
| 2 | Dependency အသစ် | ✅ Approved (အခြေအနေ ၃ ခု) | (a) arm64-v8a ပဲ + model လိုမှ download + SHA-256 (b) G-ASR / G-SEP ဖုန်း time gate မအောင်ရင် ဖျက် (c) RapidOCR ကို F4 spike မှာ ONNX Runtime မျှသုံးလို့ရမှ ထည့်၊ မရရင် OCR = AI + C-1။ SenseVoice model terms ကို mirror မလုပ်ခင် စစ် |
| 3 | Voice clone | ❌ No (ဆုံးဖြတ်ပြီး) | Voice cards + Edge elder style နဲ့ character အသံ ကွဲပြားမှု |
| 4 | Live AI budget | ✅ ≈10 run × ≤300k tokens | Run တစ်ခုချင်း hard cap; latency မလိုတဲ့ eval = Batch (50%, paid tier); ဖြစ်နိုင်ရင် 2027-01-01 မတိုင်ခင် |
| 5 | F0 | ✅ Approved | #449 အရင် merge → #448 ပြင် → CI အကုန် green မှ merge; Coding Agent က F0 ကနေ ဆက်လုပ် |

**Owner ထပ်ဖြည့်ချက် (2026-12-02):**
- **Watch (Q-61):** ကုန်ကျမှုများပေမယ့် user တကယ်လိုရင် သုံးနိုင်အောင် ထည့် — default OFF; run မတိုင်ခင် ဒီ video အတွက် ≈token / ≈\$ cost card (1 fps vs 0.5 fps) → confirm; စကားသံနည်းတဲ့ video (on-device VAD) ဆို "အကြံပြု" ပဲ၊ auto မ run; C-7 နဲ့ repairs လျှော့
- **Glass UI + ၃ platform:** လက်ရှိ Glass UI ပဲ သုံး; feature တိုင်း Android · Windows · Linux ၃ ခုလုံးမှာ PR တစ်ခုထဲ — မရရင် ship မလုပ်; v1.0.0 မှာ Linux package (.deb) ပါ

---

## 9. Risks

| Risk | ကာကွယ်နည်း |
|---|---|
| APK size (sherpa-onnx Android AAR v2.0.1 = 47.2 MB [S1]) | arm64-v8a native lib ပဲ; model = on-demand download |
| ဖုန်းမှာ နှေး | G-ASR / G-SEP မှာ ဖုန်း time gate; မအောင်ရင် ship မလုပ် (R-1) — AI option ဆက်ရှိ |
| SenseVoice model terms | Release မတိုင်ခင် license စစ်; mirror ခွင့်မရရင် upstream link နဲ့ download |
| sherpa-onnx + RapidOCR ONNX Runtime version မတူ | F4 အစမှာ compatibility spike ၁ ခု; မရရင် OCR = AI-only + C-1 |
| Edge v1 → v2 migration | M-1 config နဲ့ ပြင်; EdgeToken မှာ v2 token ရှိပြီး |
| Gemini ဈေး 2027-01-01 နှစ်ဆ | C-3 Flash-Lite; cost card ဈေးကို M-1 နဲ့ update |
| Rate limit per project | Key များ ≠ quota များ; on-device + Manual AI = free path |
| Watch ကုန်ကျမှု | Default OFF + per-video cost card + confirm; C-7; ဈေးကို M-1 နဲ့ update |
| Linux package | F7 မှာ Compose Desktop `TargetFormat.Deb` ကို Linux CI မှာ build; sherpa-onnx က linux-x64 / win-x64 native lib ပါ [S1] |

---

## 10. Definition of Done (v1.0.0)

- [ ] Product feature flag 0 — Settings မှာ key / default / storage ပဲ
- [ ] Built feature အကုန် step ထဲ မြင်ရ (§3.1, §3.6)
- [ ] Feature တိုင်း လက်ရှိ Glass UI နဲ့ Android · Windows · Linux ၃ ခုလုံးမှာ အလုပ်လုပ်
- [ ] Gate အကုန် pass သို့ code ဖျက်ပြီး (§7)
- [ ] G-COST pass; option တိုင်းမှာ ≈token / Free label
- [ ] Track S E2E green (Android + Windows); Linux CI green
- [ ] M-1 / M-2 / M-3 / M-5 / M-7 အလုပ်လုပ်
- [ ] v1.0.0 = APK + EXE + Linux .deb; release notes + third-party licenses
- [ ] Owner go

---

## 11. Sources

Repo (`main` @ 5af3e00): AGENTS.md · PLAN.md (Phase 14, Track S) · DECISIONS.md (D-161, D-162, D-173, D-180, D-182, D-184, D-187, D-190, D-191, D-192, D-193) · features.json · models.json · PR #448, #449

- [S1] sherpa-onnx — https://github.com/k2-fsa/sherpa-onnx · https://github.com/k2-fsa/sherpa-onnx/releases/expanded_assets/v2.0.1 · https://k2-fsa.github.io/sherpa/onnx/java-api/non-android-java.html
- [S2] Source separation models — https://k2-fsa.github.io/sherpa/onnx/source-separation/models.html · https://github.com/k2-fsa/sherpa-onnx/releases/expanded_assets/source-separation-models
- [S3] SenseVoice — https://k2-fsa.github.io/sherpa/onnx/sense-voice/index.html · https://github.com/k2-fsa/sherpa/blob/master/docs/source/onnx/sense-voice/pretrained.rst
- [S4] Gemini pricing — https://ai.google.dev/gemini-api/docs/pricing?model=gemini-3.1-flash-lite
- [S5] Gemini caching — https://ai.google.dev/gemini-api/docs/caching?api=generateContent
- [S6] Gemini rate limits — https://ai.google.dev/gemini-api/docs/rate-limits?_=16102026
- [S7] Edge TTS break (Oct 2026) — https://github.com/rany2/edge-tts/issues/490 · https://github.com/rany2/edge-tts/pull/492
- [S8] VoxCPM2 — https://huggingface.co/openbmb/VoxCPM2 · https://github.com/OpenBMB/VoxCPM
- [S9] VoxCPM deploy / C++ — https://openbmb.cn/docs/en/guides/voxcpm/voxcpm-2/deploy · https://github.com/bluryar/VoxCPM.cpp
- [S10] RapidOCR — https://rapidai.github.io/RapidOCRDocs/main/en/model_list · https://rapidai.github.io/RapidOCRDocs/main/en/model_licenses/ · https://github.com/RapidAI/RapidOcrAndroidOnnx
- [S11] Premium Recap — https://premiumrecap.uk/download-app
- [S12] RecapBoxx Studio — https://play.google.com/store/apps/details?id=com.recapboxx.studio99
- [S13] KG Recap — https://play.google.com/store/apps/details?id=com.kgrecap.app
