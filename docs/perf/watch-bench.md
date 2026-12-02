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

---

## P13-0b results (run 46653785896, 2026-12-01)

Live AI run 46653785896 (suite watch-bench, key primary): both arms in one job, windows in turn A1, B1 …, all three
levers on, prompt v1, the same film (372 178 639 bytes, 12:14). The report as the bench wrote it:
[`watch-bench/p13-0b.md`](watch-bench/p13-0b.md); ledgers [`ledger-a.json`](watch-bench/ledger-a.json) and
[`ledger-b.json`](watch-bench/ledger-b.json); blind read [`blind.md`](watch-bench/blind.md) (key in `blind-key.txt`, open
it after reading). 181 620 tokens counted against the 250 000 cap. A first start (46642058334) stopped at the film
download before any request (download.blender.org answered 403; mirror fallback #426). The criteria above were not edited.

### Numbers

| | Baseline (1 fps, levers off) | Arm A (1 fps, levers on) | Arm B (0.5 fps, levers on) |
|---|---|---|---|
| Tokens per 10 min (all) | 89 128 | 84 872 | 63 555 |
| – frames / sound / text prompt | not split in P13-0 | 55 850 / 5 563 / 0 | 36 768 / 5 612 / 0 |
| – repairs, text-only / video | not split (all video) | 0 / 17 540 | 0 / 15 715 |
| – output / thinking | 6 860 / 7 640 | 5 917 / 0 | 5 459 / 0 |
| USD per 10 min · per 2-hour film (paid tier, `config/models.json` prices) | ≈ 0.081 · ≈ 0.98 ¹ | 0.0396 · 0.475 | 0.0364 · 0.437 |
| Requests · repairs code / text / video | 18 · – / – / 3 | 19 · 0 / 0 / 4 | 20 · 0 / 0 / 5 |
| Windows answered by gemini-3.5-flash / -lite | 4 / 11 | 0 / 15 | 2 / 13 |
| Beats · VISUAL | 63 · 31 | 63 · 32 | 57 · 24 |
| Cue coverage · word coverage | 73.7 % (56 / 76) · 86 % | 59.2 % (45 / 76) · 81 % | 75.0 % (57 / 76) · 88 % |
| Gaps (beats left out) | 0 | 1 (0.8 per 10 min) | 1 (0.8 per 10 min) |
| Beats valid only by the wider edge | – | 0 | 0 |
| Agreement | — | F 90.5 % (57 / 63) · F4 88.9 % (16 / 18) | R 88.9 % (56 / 63) · R4 78.6 % (11 / 14) |

¹ Worked out afterwards from the baseline's window table with the same rates (the P13-0 run recorded no money; each
window's requests counted at the model that answered it). The same method gives Arm A's $0.0396 exactly.

### Criteria

| Criterion | Target | Measured | Result |
|---|---|---|---|
| Cost, Arm B (all tokens per 10 min) | ≤ 60 000 | 63 555 | **FAIL** (+5.9 %: outside the 5 % band 57 000–63 000, so Arm B was not run again) |
| F ≥ 70 % (R can judge fps) | ≥ 70 % | 90.5 % | yes — R is used |
| B vs A: R ≥ F − 5 | ≥ 85.5 % | 88.9 % | PASS |
| B vs A: R4 ≥ F4 − 10 | ≥ 78.9 % | 78.6 % | **FAIL** by 0.3 points (one beat; the report rounds both down, 78 % and 88 %) |
| B vs A: VISUAL ≥ 85 % of A's | ≥ 27.2 | 24 | **FAIL** |
| B vs A: cue coverage falls ≤ 3 points | ≥ 56.2 % | 75.0 % | PASS (rose 15.8) |
| B vs A: word coverage falls ≤ 3 points | ≥ 78 % | 88 % | PASS (rose 7) |
| B: gaps ≤ 1 per 10 min | ≤ 1 | 0.8 | PASS |
| A vs baseline: cue coverage | ≥ 70 % | 59.2 % | **FAIL** |
| A vs baseline: word coverage | ≥ 83 % | 81 % | **FAIL** |
| A vs baseline: VISUAL | ≥ 28 | 32 | PASS |
| A vs baseline: gaps ≤ 1 per 10 min | ≤ 1 | 0.8 | PASS |

### What the numbers say

- **Cost.** Half the frames cut the frame tokens by a third (55 850 → 36 768 per 10 min); sound stays ≈ 5.6 k.
  **Correction (2026-12-02, bench fix):** the "text prompt 0" rows cannot be right (every request sends the prompt).
  The old split, when Gemini's `promptTokensDetails` gave no separate sound figure, took a computed sound out of what was
  left after `VIDEO`, so the "sound" row (≈ 5.6 k) is that remainder — mostly the text prompt — not a measured sound.
  Where the sound is counted is not verified: half the frames took 19 082 off "frames" (≈ 300 frames × 66) and about
  17–19 k per 10 min of per-second tokens stayed in it, which suggests the sound is inside `VIDEO`; one request's
  `promptTokensDetails` (or `countTokens`) would settle it. Totals, gates, verdicts and the Q-61 answer (D-192) are
  unchanged. `WatchBench.split` now keeps Gemini's measured split as reported: the row reads "VIDEO tokens" and sound
  "not itemized separately". Thinking
  was 0 in both arms (baseline 7 640): the switch asks `minimal`, and almost every window was answered by
  gemini-3.5-flash-lite (gemini-3.5-flash was busy), which reported little thinking in the baseline too. Repairs by kind
  found nothing fixable without the picture (0 code, 0 text-only), so every repair resent the video: 15 715 per 10 min in
  Arm B (25 %), 17 540 in Arm A (21 %). Arm B's first requests alone are 47 840 per 10 min.
- **Arm A against the baseline (both 1 fps).** The beats line up (F 90.5 %), but Arm A has two holes the baseline has
  not: 3:05–3:20 (no beat; the baseline's B021 "Are you ready? … You're a rock star", importance 4, and B022 "How is it
  looking, Barley?") and 6:22–6:40 (the baseline's B039 "You broke my heart! … I should just crush you!", importance 5);
  13 cues the baseline covers are not covered. The other baseline beats it misses are three VISUAL beats in the first
  two windows (B002, B008, B009), which the baseline got from gemini-3.5-flash.
- **Which lever, if any.** Thinking is the only switch that changes a 1 fps request: edge by fps keeps the 1 s edge at
  1 fps (0 beats by the wider edge) and repairs by kind sorted no problem as text-fixable, so every repair went with the
  video as before. The evidence that thinking caused the drop is weak: the baseline window behind the 6:22–6:40 hole
  (5:50–6:45) was also flash-lite with 0 thinking tokens, all of Arm A ran on flash-lite against 4 flash windows in the
  baseline, and Arm B, with the same switch, covered 75 % of the cues. Model mix and run-to-run noise fit as well.
- **Arm B against Arm A.** Recall holds (88.9 %) and B covers more cues and words than A, but it has a quarter fewer
  VISUAL beats (24 vs 32) and misses three of A's 14 important beats (7:52–8:10, the man on the rope fighting the
  robots; 8:10–8:21, his descent and the explosion; 4:26–4:32, the robot moving and speaking to the young man).

### Decision (Q-61)

Rows of the decision table that apply: **B fails cost**, and **A fails quality against the baseline** (B also fails two
quality criteria against A, so "B passes cost and quality" does not apply). Therefore:

- Nothing is turned on or changed: `labs.watchMode` stays off; `watch.fps` 1.0 / `slowFps` 0.5; the three switches off;
  the gate and prompt v1 as they are.
- B's token breakdown is above; no further lever is proposed without the owner.
- The lever that most likely hurt Arm A is thinking (the only one that acts at 1 fps), on weak evidence. Proposed
  follow-up, only with the owner's yes: one run of Arm A alone with `thinking` off and the other two switches on
  (≈ 105 k tokens; the live test turns all three on today, so it needs a small bench change first).
- The owner's blind read of `blind.md` stays optional.

---

## C-7 criteria — G-WATCH (set before the run, Phase 15 F2i)

Committed before the C-7 live run and not edited afterwards. Spec: [`docs/specs/v1-final-plan.md`](../specs/v1-final-plan.md)
C-7 and §7 G-WATCH ("the D-173 coverage criteria pass at the chosen fps; ≤ 60 000 tokens per 10 min; the cost card
shows real numbers").

**What changed since P13-0b** (the only differences from its run): repairs as C-7 makes them — what code can fix
without changing what a beat says is fixed with no request (`BeatRules.fix`: swapped times, a beat past the part cut to
it or, with under a second inside, left to the part that shows that time, a too short beat widened to 1 s, a too long
one cut into parts of at most 20 s, an importance outside 1–5); only an empty visual, a DIALOGUE beat without words or
an answer that is not the asked JSON is asked again with the video, **at most once per part** (P13-0b: twice). The
text-only repair and the wider edge at 0.5 fps are deleted (P13-0b: 0 text repairs, 0 beats by the wider edge);
thinking `watch.thinking` (minimal) is asked on every watch request, as in both P13-0b arms.

**Run.** Live AI `suite = watch-bench`, `key = second`, cap 250 000 tokens: the same film (Tears of Steel, 12:14), prompt
v1, LOW, `text.candidates`; Arm A = 1 fps, Arm B = 0.5 fps, windows in turn A1, B1 …

**G-WATCH, per arm** (the bench prints it, `WatchBench.gWatch`):

1. Cost: every token (first requests, repairs, output, thinking) ≤ 60 000 per 10 min.
2. Coverage — P13-0b's bars against the P13-0 ledger: cue coverage ≥ 70 %, word coverage ≥ 83 %, VISUAL beats ≥ 28,
   gaps ≤ 1 per 10 min.

**Decision.**

- Arm B passes both → G-WATCH passes at 0.5 fps: `watch.fps` 0.5 becomes Watch's default (the cost card's first
  choice), 1 fps is offered with its measured cost. Only Arm A passes → 1 fps stays the default. Both → 0.5 fps.
- No arm passes both → G-WATCH fails. Watch stays the visible opt-in (Q-61) at 1 fps with 0.5 fps offered. The C-7
  repairs ship only as the part that passed (R-1): Arm A's tokens per 10 min below P13-0b Arm A's 84 872 **and** its
  coverage not below P13-0b Arm A's (cue 59.2 %, word 81 %, VISUAL 32, gaps 0.8 per 10 min); otherwise the repair change
  is reverted. One fix round only if the run shows a cause in the repairs themselves (e.g. one problem kind leaving
  beats out); no new lever.
- Either way the measured tokens per 10 min of each arm are what the Watch cost card shows (F5 U-3), recorded in D-202.

## C-7 results (run 46986184713, 2026-12-02)

Live AI run 46986184713 (`suite = watch-bench`, `key = second`): both arms in one job, windows in turn A1, B1 …, the
C-7 repairs, prompt v1, LOW, the same film (12:14). The report as the bench wrote it:
[`watch-bench/c-7.md`](watch-bench/c-7.md); ledgers [`c-7-ledger-a.json`](watch-bench/c-7-ledger-a.json) and
[`c-7-ledger-b.json`](watch-bench/c-7-ledger-b.json). 140 902 tokens counted against the 250 000 cap. The criteria above
were not edited.

**Model.** Every window of both arms was answered by `gemini-3.5-flash-lite` (thinking `minimal`): the second key was at
its daily `gemini-3.5-flash` limit (D-203), so the chain went on to its last candidate. The prompt side (frames, sound,
text) is the same whatever model answers; output and thinking may differ on Flash.

| | Arm A, 1 fps | Arm B, 0.5 fps | P13-0b Arm A / Arm B |
|---|---|---|---|
| Tokens per 10 min (all) | 66 904 | **48 247** | 84 872 / 63 555 |
| – video (as Gemini counts it) | 55 850 | 36 768 | — |
| – text prompt | 5 670 | 5 676 | — |
| – repairs with the video | 0 | 0 | 17 540 / 15 715 |
| – output · thinking | 5 382 · 0 | 5 803 · 0 | — |
| USD per 10 min · per 2-hour film (paid tier) | $0.0319 · $0.3830 | $0.0272 · $0.3269 | $0.0396 / $0.0364 per 10 min |
| Requests | 15 | 15 | — |
| Beats fixed in code · repairs sent | 4 · 0 | 4 · 0 | — |
| Cue · word coverage | 81 % · 88 % | 78 % · 86 % | 59.2 % · 81 % (A) |
| VISUAL beats · gaps per 10 min | 29 · 0.0 | 30 · 0.0 | 32 · 0.8 (A) |
| Time of the requests | 391 s | 186 s | — |

| G-WATCH (C-7) | Arm A, 1 fps | Arm B, 0.5 fps |
|---|---|---|
| Tokens per 10 min ≤ 60 000 | 66 904 FAIL | 48 247 PASS |
| Cue coverage ≥ 70 % | 81 % PASS | 78 % PASS |
| Word coverage ≥ 83 % | 88 % PASS | 86 % PASS |
| VISUAL beats ≥ 28 | 29 PASS | 30 PASS |
| Gaps ≤ 1 per 10 min | 0.0 PASS | 0.0 PASS |
| **All** | **FAIL** | **PASS** |

Agreement: Arm B matches 98 % of Arm A's beats (100 % of importance 4–5); the one Arm A beat with no Arm B match is a
DIALOGUE beat of importance 3 (6:01–6:06).

### Decision (by the rule above)

Only Arm B passes both → **G-WATCH passes at 0.5 fps** (D-202): the 0.5 fps proxy (`watch.slowFps`) becomes Watch's
default — the cost card's first choice in F5 U-3 — and 1 fps is offered with its measured cost. The C-7 repair change
ships whole (no repair with the video was needed; the code fixes took 4 beats a arm). No fix round.

**Seen in the ledgers (not a criterion):** a beat over 20 s that the code cuts into parts keeps its whole dialogue on
every part (e.g. B015 / B016 at 3:03–3:25), so the same words appear twice in the ledger. Word coverage is counted on
subtitle words, so it is not inflated; the Recap script prompt may see the line twice. Left for F5 U-3 to watch.
