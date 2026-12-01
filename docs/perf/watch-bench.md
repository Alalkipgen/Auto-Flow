<!-- Live AI test run 46554589177 (suite watch-bench, branch work/phase-13-watch-bench): the P13-0 report as the bench wrote it. The ledger the run made: watch-bench/ledger.json. -->
# Watch bench (P13-0) — 2026-12-01

Film: tears_of_steel_720p.mov (Tears of Steel, Blender Foundation, CC BY 3.0), 12:14. Models: gemini-3.5-flash, gemini-3.5-flash-lite; prompt `docs/prompts/watch-ledger.md` v1; media resolution LOW; proxy 1 fps.

## Gates

| Gate | Target | Measured | Result |
|---|---|---|---|
| Tokens per 10-min part (prompt + output + thinking) | ≤ 60 000 | 89 128 (prompt only 74 626) | FAIL |
| The estimate range holds | 80 367–130 596 | 109 059 | PASS |
| Phone upload | — | PHONE_PENDING | non-blocking |

## Proxy and upload

| Proxy size | Estimate | Made in | Uploaded in | Chunks |
|---|---|---|---|---|
| 11.5 MB | 11.9 MB | 18 s | 23 s | 2 |

## Tokens

| Prompt | Output | Thinking | Total | Requests | Watched (overlap included) |
|---|---|---|---|---|---|
| 91 314 | 8 396 | 9 349 | 109 059 | 18 | 13:24 |

Estimate before the run: 80 367–130 596 tokens, 15 requests (repairs not included).

## Windows

| # | Part | Beats | Left out | Requests | Prompt | Output | Thinking | Model | Seconds |
|---|---|---|---|---|---|---|---|---|---|
| 1 | 0:00–0:55 | 6 | 0 | 1 | 4 992 | 769 | 1 811 | gemini-3.5-flash | 15 |
| 2 | 0:50–1:45 | 4 | 0 | 3 | 15 946 | 1 148 | 3 202 | gemini-3.5-flash | 177 |
| 3 | 1:40–2:35 | 7 | 0 | 1 | 5 147 | 722 | 1 878 | gemini-3.5-flash | 13 |
| 4 | 2:30–3:25 | 8 | 0 | 1 | 5 111 | 824 | 0 | gemini-3.5-flash-lite | 70 |
| 5 | 3:20–4:15 | 3 | 0 | 2 | 10 358 | 658 | 1 229 | gemini-3.5-flash-lite | 13 |
| 6 | 4:10–5:05 | 4 | 0 | 1 | 5 181 | 427 | 0 | gemini-3.5-flash-lite | 3 |
| 7 | 5:00–5:55 | 6 | 0 | 1 | 5 141 | 715 | 0 | gemini-3.5-flash-lite | 5 |
| 8 | 5:50–6:45 | 5 | 0 | 1 | 5 194 | 586 | 0 | gemini-3.5-flash-lite | 4 |
| 9 | 6:40–7:35 | 8 | 0 | 1 | 5 164 | 828 | 0 | gemini-3.5-flash-lite | 4 |
| 10 | 7:30–8:25 | 5 | 0 | 1 | 5 130 | 541 | 0 | gemini-3.5-flash-lite | 46 |
| 11 | 8:20–9:15 | 7 | 0 | 1 | 5 143 | 697 | 0 | gemini-3.5-flash-lite | 4 |
| 12 | 9:10–10:05 | 3 | 0 | 1 | 5 133 | 337 | 1 229 | gemini-3.5-flash | 17 |
| 13 | 10:00–10:55 | 0 | 0 | 1 | 5 152 | 9 | 0 | gemini-3.5-flash-lite | 2 |
| 14 | 10:50–11:45 | 0 | 0 | 1 | 5 152 | 9 | 0 | gemini-3.5-flash-lite | 2 |
| 15 | 11:40–12:14 | 1 | 0 | 1 | 3 370 | 126 | 0 | gemini-3.5-flash-lite | 2 |

## Ledger vs subtitles only

- Subtitle cues: 76; with their middle in a DIALOGUE / MIXED beat: 56 (73 %).
- Subtitle words found in the ledger's dialogue: 86 %.
- VISUAL beats (subtitles alone cannot give them): 31 of 63.

## Ledger

| Id | Time | Type | Imp. | Seen (Burmese) | Said |
|---|---|---|---|---|---|
| B001 | 0:08–0:17 | VISUAL | 3 | ကြီးမားသော ဒုံးပျံအင်ဂျင်များ မီးတောက်များ ထုတ်လွှတ်ကာ စတင်စက်နှိုးလိုက်သည်။ |  |
| B002 | 0:17–0:23 | VISUAL | 2 | အနာဂတ် မြို့ပြမြင်ကွင်းအထက်သို့ ဒုံးပျံတစ်စင်း မြင့်တက်ပျံသန်းသွားသည်။ |  |
| B003 | 0:23–0:30 | DIALOGUE | 4 | တံတားပေါ်တွင် အမျိုးသားတစ်ဦးနှင့် အမျိုးသမီးတစ်ဦး စကားပြောဆိုနေကြသည်။ | You're a jerk, Dom! Look, Celia, we have to follow our passions. You have your robotics and I just want to be awesome in space. |
| B004 | 0:30–0:40 | DIALOGUE | 4 | အမျိုးသမီးက သူမ၏ စက်ရုပ်လက်တုကို ပြသပြီး အမျိုးသားအား စွပ်စွဲပြောဆိုသည်။ | Why don't you just admit that you're freaked out by my robot hand? I- I'm not freaked out by it's... All right, fine. I'm freaked out. I'm having nightmares tha |
| B005 | 0:40–0:47 | MIXED | 3 | နှစ်ပေါင်း ၄၀ ကြာပြီးနောက် ဟိုလိုဂရမ် ပုံရိပ်အဖြစ် ပြန်လည်ဆန်းသစ်ထားသော သတိရစရာ မြင်ကွင်းကို တွေ့ရသည်။ | ...Dom! We're done! |
| B006 | 0:47–0:55 | MIXED | 3 | သိပ္ပံပညာရှင်တစ်ဦးသည် ကွန်ပျူတာ ထိန်းချုပ်ခန်းထဲတွင် စက်ရုပ်၏ မှတ်ဉာဏ်များကို ချိတ်ဆက်ပြင်ဆင်နေသည်။ | Robot's memory synced and locked. |
| B007 | 0:57–1:04 | MIXED | 3 | ဆိုက်ဘာနက်တစ် မျက်မှန် တပ်ဆင်ထားသော အမျိုးသားတစ်ဦးသည် လေ့လာဆန်းစစ်ရန်အတွက် စက်ပစ္စည်းများ တပ်ဆင်ထားသည့် ဦးနှောက်ကို ကြည့်ရှုနေသည်။ | This is pretty freaky. |
| B008 | 1:10–1:19 | VISUAL | 3 | အနာဂတ် မြို့ပြမြင်ကွင်းမှသည် မျှော်စင်ပေါ်တွင် စနိုက်ပါသမား စောင့်ကြည့်နေသည့်နေရာသို့ မြင်ကွင်းပြောင်းသွားသည်။ |  |
| B009 | 1:22–1:37 | VISUAL | 3 | စနိုက်ပါသမားသည် ၎င်း၏ မှန်ပြောင်းမှတစ်ဆင့် မြို့ပေါ်တွင် ပျံသန်းနေသော ယာဉ်ကို ချိန်ရွယ်ထားသည်။ |  |
| B010 | 1:38–1:45 | VISUAL | 3 | စနိုက်ပါသမား ချိန်ရွယ်နေစဉ် အိပ်ပျော်နေသော အမျိုးသား၏ မျက်နှာပေါ်မှ သတင်းစာ လွင့်ထွက်သွားသည်။ |  |
| B011 | 1:42–1:57 | VISUAL | 3 | စနိုက်ပါမှန်ပြောင်းမှတစ်ဆင့် တွေ့ရသော ပျံသန်းနေသည့် ယာဉ်တစ်စီးသည် အဆောက်အအုံများပေါ်သို့ ပျက်ကျသွားသည်။ |  |
| B012 | 1:57–2:00 | DIALOGUE | 2 | စနိုက်ပါသမားက အောက်သို့ ကြည့်ရင်း မေးခွန်းထုတ်လိုက်သည်။ | Should he be down there? |
| B013 | 2:00–2:15 | MIXED | 2 | အသက်ကြီးပိုင်းအမျိုးသားသည် အိပ်ရာမှ နိုးလာပြီး ထထိုင်ကာ စကားပြောသည်။ | I heard you guys talking last night. |
| B014 | 2:15–2:20 | DIALOGUE | 2 | အသက်ကြီးပိုင်းအမျိုးသားက သူ၏ အမှားမဟုတ်ကြောင်း ဆက်လက်ပြောဆိုသည်။ | It's not my fault, you know. |
| B015 | 2:20–2:26 | VISUAL | 3 | အသက်ကြီးပိုင်းအမျိုးသားသည် ကြိုးကို ကိုင်ကာ အောက်သို့ ဆင်းသွားသည်။ |  |
| B016 | 2:26–2:33 | VISUAL | 2 | စနိုက်ပါသမားသည် ဖျော်ရည်သောက်ပြီး ဘူးကို ဖိခြေလိုက်သည်။ |  |
| B017 | 2:33–2:35 | VISUAL | 3 | အသက်ကြီးပိုင်းအမျိုးသားသည် ကြိုးဖြင့် အောက်သို့ ဆင်းနေသည်ကို အပြင်ဘက်မှ မြင်တွေ့ရသည်။ |  |
| B018 | 2:39–2:52 | VISUAL | 3 | အသက်ကြီးပိုင်းအမျိုးသားသည် အဆောက်အဦးအတွင်း လျှောက်သွားနေသည်။ |  |
| B019 | 2:52–3:00 | VISUAL | 3 | အသက်ကြီးပိုင်းအမျိုးသားသည် အခန်းထဲသို့ ဝင်လာပြီး အခြားအမျိုးသမီးတစ်ဦးနှင့် ဆုံတွေ့သည်။ |  |
| B020 | 3:00–3:10 | VISUAL | 2 | အသက်ကြီးပိုင်းအမျိုးသားသည် ပြင်ပမြင်ကွင်းကို လှမ်းကြည့်နေသည်။ |  |
| B021 | 3:10–3:13 | MIXED | 4 | အသက်ကြီးပိုင်းအမျိုးသားနှင့် အခြားသူများ အဆောက်အဦးပေါ်မှ ကြည့်နေကြသည်။ | Are you ready? Course you're ready. You're a rock star. |
| B022 | 3:13–3:19 | MIXED | 3 | အမျိုးသားတစ်ဦးသည် စက်ပစ္စည်းကို ကိုင်ကာ အခြေအနေကို မေးမြန်းနေသည်။ | How is it looking, Barley? |
| B023 | 3:19–3:25 | MIXED | 4 | စနိုက်ပါသမားသည် ဆက်သွယ်ရေးစနစ်ဖြင့် ပြန်လည်ဖြေကြားနေသည်။ | We should have about ten minutes. Well, that's perfect. We're only one |
| B024 | 3:27–3:33 | MIXED | 3 | နည်းပညာရှင်များက စက်ပစ္စည်းများကို စတင်မောင်းနှင်လိုက်ပြီး စက်ရုပ်ကြီး စတင်လှုပ်ရှားလာသည်။ | Move your asses! Go, go, go! |
| B025 | 3:33–3:44 | MIXED | 4 | အနီရောင်အင်္ကျီဝတ်ထားသည့် အမျိုးသားက ဝမ်းသာအားရ အော်ဟစ်နေစဉ် စက်ရုပ်ကြီး ပေါ်ထွက်လာသည်။ | I love it! Come on! Go! That's nice. |
| B026 | 4:10–4:15 | MIXED | 3 | အမျိုးသားက စာရေးစားပွဲတွင် ထိုင်ကာ စက်ကိရိယာမှတစ်ဆင့် အမိန့်ပေးနေသည်။ | And action! |
| B027 | 4:15–4:19 | MIXED | 3 | နည်းပညာရှင်တစ်ဦးက ခလုတ်ကို နှိပ်ကာ မှတ်ဉာဏ်ပြောင်းလဲခြင်းလုပ်ငန်းစဉ်ကို စတင်နေသည်။ | Memory override in progress. |
| B028 | 4:19–4:23 | MIXED | 3 | စက်ရုပ်ကြီး၏ ရှေ့တွင် ရပ်နေသည့်လူငယ်ထံသို့ အချက်ပြပေးနေသည်။ | You're a jerk, John. |
| B029 | 4:23–4:25 | DIALOGUE | 2 | ဓာတ်ခွဲခန်းထဲတွင် နည်းပညာရှင်က တောင်းပန်နေသည်။ | Oops, sorry. Sorry. |
| B030 | 5:00–5:05 | VISUAL | 1 | စက်ရုပ်ကြီး၏ မျက်နှာပြင်တွင် စနစ်များ လည်ပတ်နေပြီး နောက်ပိုင်းတွင် နည်းပညာရှင်က ကွန်ပျူတာရှေ့၌ ထိုင်နေသည်။ |  |
| B031 | 5:05–5:11 | VISUAL | 2 | စက်ရုပ်၏အသွင်အပြင်ကို ပြသပြီးနောက် အမျိုးသမီးတစ်ဦးက အပြင်ဘက်တွင် ရပ်နေသည်။ |  |
| B032 | 5:11–5:28 | MIXED | 4 | တံတားပေါ်တွင် ရပ်နေသော လူငယ်က အမျိုးသမီးကို စကားပြောနေသည်။ | Look, Celia, we have to follow our passions. You have your robotics... and I just want to be awesome in space. |
| B033 | 5:28–5:39 | VISUAL | 2 | မြို့ပေါ်ရှိ အဆောက်အအုံများပေါ်တွင် စက်ရုပ်ကြီး လှုပ်ရှားသွားလာနေသည်ကို အဝေးမှ လှမ်းမြင်နေရသည်။ |  |
| B034 | 5:39–5:46 | MIXED | 3 | သေနတ်ကိုင်ထားသူတစ်ဦးနှင့် စက်ပစ္စည်း တပ်ဆင်ထားသူတို့က အခြေအနေကို စောင့်ကြည့်ပြောဆိုနေကြသည်။ | Kid's coming. Two minutes left. Two minutes. Seal it up. Give us six seconds. |
| B035 | 5:46–5:55 | MIXED | 4 | တံတားပေါ်တွင် ရပ်နေသော အမျိုးသမီးက လူငယ်ကို စက်ရုပ်လက်ဖြင့် ပြသကာ စကားပြောနေသည်။ | Why don't you just admit that you're freaked out by my robot hand? Celia, I love your robot hand. |
| B036 | 5:55–6:01 | DIALOGUE | 3 | လူငယ်နှင့် စက်ရုပ်လက်တပ်ဆင်ထားသည့်အမျိုးသမီးတို့ တံတားပေါ်တွင် ရပ်လျက် စကားပြောနေကြသည်။ | This is Celia. I was young and a dick. But there's no reason to destroy the world. |
| B037 | 6:01–6:05 | MIXED | 3 | အမျိုးသမီးက လူငယ်ကို ဒေါသတကြီးဖြင့် စိုက်ကြည့်ပြောဆိုနေသည်။ | Why does she do this? We already tried that one. |
| B038 | 6:05–6:19 | VISUAL | 4 | အခန်းအတွင်းမှ လူတစ်ဦး စက်ပစ္စည်းကို အလောတကြီး ထိန်းချုပ်နေစဉ် အမှားပေါ်လာကာ အော်ဟစ်နေသည်။ |  |
| B039 | 6:19–6:35 | DIALOGUE | 5 | အမျိုးသမီးက လူငယ်၏ ပါးစပ်ကို စက်ရုပ်လက်ဖြင့် ဖိကာ ဒေါသတကြီး စကားပြောနေသည်။ | You broke my heart! You forgot me on Earth! I should just crush you! No! |
| B040 | 6:35–6:45 | VISUAL | 3 | လူငယ်က စက်ရုပ်လက်ဖြင့် အဖိခံထားရဆဲဖြစ်ပြီး အခန်းတွင်းရှိလူများက တိတ်ဆိတ်စွာ စောင့်ကြည့်နေကြသည်။ |  |
| B041 | 6:45–6:48 | DIALOGUE | 3 | အမျိုးသမီးက လူငယ်၏ ပါးစပ်ကို စက်ရုပ်လက်ဖြင့် ဖိထားစဉ် အနီးရှိ neon စာတမ်းများကို မြင်ရသည်။ | I'm sorry. |
| B042 | 6:48–6:52 | DIALOGUE | 3 | မျက်လုံးတွင် စက်ပစ္စည်း တပ်ဆင်ထားသူက စကားပြောနေသည်။ | Good deathlip. |
| B043 | 6:52–6:55 | VISUAL | 3 | အမျိုးသမီးက လူငယ်၏ ပါးစပ်ပေါ်မှ စက်ရုပ်လက်ကို ဖယ်ရှားလိုက်သည်။ |  |
| B044 | 6:55–6:59 | VISUAL | 4 | လူငယ်နှင့် အခြားသူများ အဆောက်အဦးပေါ်တွင် ကြီးမားသော စက်ရုပ်ကြီးကို ကြည့်နေကြသည်။ |  |
| B045 | 6:59–7:07 | DIALOGUE | 4 | မျက်မှန်တပ်ထားသူက ကွန်ပျူတာ စခရင်များရှေ့တွင် ထိုင်ကာ စကားပြောနေသည်။ | Not my fault. |
| B046 | 7:07–7:12 | DIALOGUE | 4 | မျက်လုံးတွင် စက်ပစ္စည်းတပ်ထားသူက အဆောက်အဦးပေါ်မှ ကြည့်ကာ အမိန့်ပေးနေသည်။ | Fire, set! Run out of time! |
| B047 | 7:12–7:21 | VISUAL | 4 | စစ်ဝတ်စုံဝတ်ထားသူများက တာဝါတိုင်ပေါ်မှ လက်နက်များဖြင့် ပစ်ခတ်နေကြသည်။ |  |
| B048 | 7:21–7:35 | VISUAL | 4 | လူငယ်က အလုပ်ရုံအတွင်းတွင် စက်ပစ္စည်းများကို စစ်ဆေးနေသည်။ |  |
| B049 | 7:37–7:46 | VISUAL | 2 | အနက်ရောင်ဝတ်စုံဝတ်ထားသူက ကြိုးကိုင်ကာ အဆောက်အဦးအတွင်းသို့ ဆင်းသက်လာသည်။ |  |
| B050 | 7:46–7:57 | VISUAL | 3 | အနက်ရောင်ဝတ်စုံဝတ်ထားသူက ကြိုးဖြင့် လွှဲပျံကာ စက်ရုပ်များကို လက်နက်ဖြင့် ခုခံပစ်ခတ်နေသည်။ |  |
| B051 | 7:57–8:05 | VISUAL | 3 | အနက်ရောင်ဝတ်စုံဝတ်ထားသူက အော်ဟစ်ပစ်ခတ်ရင်း ကြိုးကိုင်ကာ ဆက်လက်ခုခံနေသည်။ |  |
| B052 | 8:05–8:25 | VISUAL | 2 | မျက်မှန်တပ်ထားသူက ကွန်ပျူတာစခရင်ရှေ့တွင် စိတ်လှုပ်ရှားစွာ ကြည့်နေသည်။ |  |
| B053 | 8:25–8:30 | DIALOGUE | 3 | အမျိုးသားတစ်ဦးနှင့် အမျိုးသမီးတစ်ဦးတို့ အခန်းတွင်း စကားပြောနေကြသည်။ | Captain, we have to abort. |
| B054 | 8:30–8:38 | VISUAL | 2 | လူငယ်တစ်ဦးသည် တံတားပေါ်တွင် စက်ရုပ်ကြီးရှေ့၌ ရပ်နေသည်။ |  |
| B055 | 8:38–8:41 | DIALOGUE | 3 | လူငယ်က စက်ရုပ်ကြီးကို စကားပြောနေသည်။ | The world's changed, Celia. |
| B056 | 8:41–8:51 | VISUAL | 2 | စက်ရုပ်ကြီးများနှင့် စက်မှုလက်မှုပစ္စည်းများ လှုပ်ရှားနေသည်။ |  |
| B057 | 8:51–8:58 | DIALOGUE | 4 | မုတ်ဆွေးမွှေးနှင့် အသက်ကြီးသူတစ်ဦးက စက်ရုပ်ကို ကြည့်ကာ စကားပြောနေသည်။ | Maybe we can too. |
| B058 | 8:58–9:03 | DIALOGUE | 4 | မျက်မှန်တပ်ထားသူက ကွန်ပျူတာစခရင်ကို ကြည့်ကာ စကားပြောနေသည်။ | Memory overwrite complete! |
| B059 | 9:03–9:15 | VISUAL | 4 | မုတ်ဆွေးမွှေးနှင့် အသက်ကြီးသူက စက်ရုပ်ကြီးကို ကိုင်တွယ်နေသည်။ |  |
| B060 | 9:16–9:27 | DIALOGUE | 3 | စက်တပ်မျက်လုံးဖြင့် အမျိုးသားနှင့် အမျိုးသမီးတို့ အခန်းထဲတွင် စကားပြောနေကြသည်။ | You know, there's a lesson to be learned from this. Could have gone worse. |
| B061 | 9:27–9:35 | VISUAL | 4 | စက်ရုပ်ကြီးက နံရံကို ရိုက်ခွဲကာ အခန်းအတွင်းသို့ ရုတ်တရက် ဝင်ရောက်လာသည်။ |  |
| B062 | 9:35–9:48 | VISUAL | 3 | မုတ်ဆွေးမွှေးနှင့် အသက်ကြီးသူသည် စက်ရုပ်ကြီးများစွာ ရှိနေသော စက်ရုံကျယ်ကြီးထဲတွင် ရပ်နေသည်။ |  |
| B063 | 11:50–12:10 | VISUAL | 3 | အမျိုးသားတစ်ဦးသည် စက်ရုပ်အိုဟောင်းများစုပုံနေသောနေရာတွင် ထჯိုင်ကာ မိုဘိုင်းဖုန်းဖြင့် ကြည့်ရှုနေသည်။ |  |

## Notes

- Models tried in order: gemini-3.5-flash, gemini-flash-latest, gemini-3.5-flash-lite; windows of 55 s with 5 s overlap.
- The subtitle comparison counts only what subtitles can show; a blind reading of the ledger against a subtitle-only one is the owner's (optional).

---

## P13-0b criteria (set before the run)

Committed before the P13-0b live run (T5) and never edited afterwards; the owner may adjust them before T5 only. The
run has two arms with all three levers on (D-180): Arm A = 1 fps, Arm B = 0.5 fps; the baseline is the run above
(46554589177).

### Criteria

- Cost, Arm B: all tokens, including repairs and thinking, <= 60 000 per 10 min.
- Quality, Arm B vs Arm A: R >= F - 5 points; R4 >= F4 - 10 points; VISUAL count >= 85 % of A's; cue coverage and word coverage each fall by no more than 3 points; gaps <= 1 per 10 min.
- Quality, Arm A vs baseline: cue coverage >= 70 %, word coverage >= 83 %, VISUAL >= 28, gaps <= 1 per 10 min.
- If F < 70 %, two 1 fps runs already disagree too much for R to judge the effect of fps. Say so, judge with coverage, VISUAL and the unmatched list instead, and recommend the owner's blind read.
- The owner may adjust these before T5 only.

### Definitions the criteria use

- Two beats from different ledgers match when they overlap in time by >= 50 % of the shorter beat.
- Noise floor F = the share of baseline beats (docs/perf/watch-bench/ledger.json) that an Arm A beat matches; F4 = the same for baseline beats with importance 4-5. Both runs are at 1 fps, so F and F4 show how much two runs disagree with no fps change at all.
- Recall R = the share of Arm A beats that an Arm B beat matches; R4 = the same for Arm A beats with importance 4-5.
- Cue coverage, word coverage and VISUAL are counted as in the baseline report above ("Ledger vs subtitles only"); gaps = the beats left out after the repairs.

### Decision table (for the Q-61 recommendation)

- B passes cost and quality: recommend 0.5 fps as the Watch default, 1 fps offered on the confirm card, and the three levers on. Say plainly that this redefines the P13-0 gate as "at the default fps" and needs the owner's yes. Turning labs.watchMode on needs the owner's yes too.
- B passes cost but fails quality: do not lower quality. Give A's measured cost and ask the owner to choose: keep Watch Mode opt-in, or accept a budget close to A's.
- A fails quality against the baseline: say which lever most likely hurt and why, propose a follow-up run with that switch off, and ask the owner before running it.
- B fails cost: show the token breakdown and propose no further lever without the owner.
