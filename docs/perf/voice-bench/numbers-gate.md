# Numbers gate — 2026-11-30

Next-level §6.2 (P11-5). Voice **Kore** speaks each line of `numbers.my.txt` twice: digits as written, then numbers as words (the P11-5 converter). Errors = SAFE numbers whose words are not in the read-back (both sides normalised the read-back way, §6.3); findings = AudioCheck.

| # | Numbers | Errors (digits) | Errors (words) | Findings (digits) | Findings (words) |
|---|---|---|---|---|---|
| 1 | ၂၀၂၃ | 0 | 0 | — | — |
| 2 | ၃,၅၀၀ | 1 | 1 | — | — |
| 3 | ၇၅% | 0 | 0 | — | — |
| 4 | ၅.၈ | 0 | 0 | PEAK | PEAK |
| 5 | ၁,၂၅၀,၀၀၀ | 1 | 1 | — | PEAK |
| **All** | 5 | **2** | **2** | | |

**Gate: FAIL** — numbers as words did not lower the number errors (2 with words, 2 with digits). “Read numbers as words” stays off by default (opt-in per project).

Heard (read-back text):

- 1 digits: ဒီဇာတ်ကားကို နှစ်ထောင့်နှစ်ဆယ့်သုံးခုနှစ်မှာ ပထမဆုံး ပြသခဲ့ပါတယ်။
- 1 words: ဒီဇာတ်ကားကို နှစ်ထောင့်နှစ်ဆယ့်သုံးခုနှစ်မှာ ပထမဆုံး ပြသခဲ့ပါတယ်။
- 2 digits: လက်မှတ်တစ်စုံကို သုံးထောင်ငါးရာကျပ်နဲ့ ရောင်းပါတယ်။
- 2 words: လက်မှတ်တစ်စောင်ကို သုံးထောင်ငါးရာကျပ်နဲ့ ရောင်းပါတယ်။
- 3 digits: ကြည့်ရှုသူ ခုနစ်ဆယ့်ငါးရာခိုင်နှုန်းက ဒီဇာတ်ကားကို ကြိုက်ကြပါတယ်။
- 3 words: ကြည့်ရှုသူ ခုနစ်ဆယ့်ငါးရာခိုင်နှုန်းက ဒီဇာတ်ကားကို ကြိုက်ကြပါတယ်။
- 4 digits: သူ့ရဲ့ အရပ်က ငါးဒသမရှစ်ပေ ရှိပါတယ်။
- 4 words: သူ့ရဲ့ အရပ်က ငါးဒသမရှစ်ပေ ရှိပါတယ်။
- 5 digits: ဒီဗီဒီယိုကို လူ တစ်ဒသမနှစ်ငါးသန်း ကြည့်ပြီးပါပြီ။
- 5 words: ဒီဗီဒီယိုကို လူ တစ်သိန်းနှစ်သောင်းငါးထောင် ကြည့်ပြီးပါပြီ။

- Read-back tokens: 2846.
