# Plot from Wikipedia gate, Linux desktop, 2026-12-13

Run with `AutoFlow --wiki-gate tools/wiki-gate/titles.txt <report>` (here `./gradlew :app-desktop:run --args="--wiki-gate …"`)
from a Linux server (a data-centre address), the desktop app's real `WikiPlot`: one signed-out search (`generator=search`, top 5,
disambiguation pages dropped) and one plain-text extract of the picked article, named by the app's User-Agent. The 20 films
(12 Western, 8 Korean, Chinese, Japanese, Thai and Indian) were fixed before the first run; this is the first run.

Signed out, from Linux, English Wikipedia's API with the app's User-Agent.

- Right article in the top 5: 20 / 20 (bar 18)
- Plot of 500 characters or more: 20 / 20 (bar 16)
- Gate: PASS

| Film | Year | From | Right article | Rank | Section | Plot chars | Note |
|---|---|---|---|---|---|---|---|
| Inception | 2010 | United States | Inception | ✅ 1 | Plot | ✅ 2765 |  |
| The Dark Knight | 2008 | United States | The Dark Knight | ✅ 1 | Plot | ✅ 2858 |  |
| Titanic | 1997 | United States | Titanic (1997 film) | ✅ 1 | Plot | ✅ 2900 |  |
| Avatar | 2009 | United States | Avatar (2009 film) | ✅ 1 | Plot | ✅ 2924 |  |
| Interstellar | 2014 | United States | Interstellar (film) | ✅ 1 | Plot | ✅ 2994 |  |
| The Shawshank Redemption | 1994 | United States | The Shawshank Redemption | ✅ 1 | Plot | ✅ 2966 |  |
| Joker | 2019 | United States | Joker (2019 film) | ✅ 1 | Plot | ✅ 2925 |  |
| Gravity | 2013 | United States | Gravity (2013 film) | ✅ 1 | Plot | ✅ 2900 |  |
| Oppenheimer | 2023 | United States | Oppenheimer (film) | ✅ 1 | Plot | ✅ 2966 |  |
| The Martian | 2015 | United States | The Martian (film) | ✅ 1 | Plot | ✅ 2977 |  |
| Get Out | 2017 | United States | Get Out | ✅ 1 | Plot | ✅ 2989 |  |
| Mad Max: Fury Road | 2015 | Australia | Mad Max: Fury Road | ✅ 1 | Plot | ✅ 2995 |  |
| Parasite | 2019 | South Korea | Parasite (2019 film) | ✅ 1 | Plot | ✅ 2871 |  |
| Train to Busan | 2016 | South Korea | Train to Busan | ✅ 1 | Plot | ✅ 2941 |  |
| Oldboy | 2003 | South Korea | Oldboy (2003 film) | ✅ 1 | Plot | ✅ 2953 |  |
| Crouching Tiger, Hidden Dragon | 2000 | China | Crouching Tiger, Hidden Dragon | ✅ 1 | Plot | ✅ 2944 |  |
| The Wandering Earth | 2019 | China | The Wandering Earth | ✅ 1 | Plot | ✅ 2954 |  |
| Spirited Away | 2001 | Japan | Spirited Away | ✅ 1 | Plot | ✅ 2982 |  |
| Shutter | 2004 | Thailand | Shutter (2004 film) | ✅ 1 | Plot | ✅ 2843 |  |
| 3 Idiots | 2009 | India | 3 Idiots | ✅ 1 | Plot | ✅ 2996 |  |
