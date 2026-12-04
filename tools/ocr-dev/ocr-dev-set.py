#!/usr/bin/env python3
"""The on-device OCR fix round's tuning set (never Tears of Steel): Sintel (Blender Foundation, CC BY 3.0) with its own subtitle lines, and
made-up film text in the subtitle band. Writes, for a 1280 x 544 picture and the burn's Medium text (30 px):
  sintel-en-dense.srt / sintel-zh-dense.srt  Sintel's 26 lines (zh folded to Simplified) shown one after another over
                                              the first 750 s, so every scene carries a subtitle;
  signs.ass                                  ASS Dialogue lines (layer 1) to burn with them: labels, words, lone letters
                                              and digits, text beside a subtitle on its row, centred titles.
Seeded, so the same files come out every time. Needs opencc-python-reimplemented for the zh fold (not a repo dependency).
"""
import random, re

W, H, PX, END = 1280, 544, 30, 750.0

def parse(path):
    text = open(path, encoding='utf-8').read().replace('\r', '')
    out = []
    for block in text.strip().split('\n\n'):
        lines = block.split('\n')
        a, b = re.findall(r'(\d+):(\d+):(\d+),(\d+)', lines[1])
        sec = lambda t: int(t[0]) * 3600 + int(t[1]) * 60 + int(t[2]) + int(t[3]) / 1000
        out.append((sec(a), sec(b), '\n'.join(l.strip() for l in lines[2:] if l.strip())))
    return out

def stamp(t, sep=','):
    ms = int(round(t * 1000)); return f"{ms // 3600000:02d}:{ms // 60000 % 60:02d}:{ms // 1000 % 60:02d}{sep}{ms % 1000:03d}"

def dense(cues, seed):
    rnd, t, out, i = random.Random(seed), 1.0, [], 0
    while True:
        a, b, text = cues[i % len(cues)]
        d = min(4.5, max(1.0, b - a)) * rnd.uniform(0.8, 1.2)
        if t + d > END: return out
        out.append((t, t + d, text)); t += d + rnd.uniform(0.4, 2.0); i += 1

def write(path, cues):
    with open(path, 'w', encoding='utf-8') as f:
        for n, (a, b, text) in enumerate(cues, 1): f.write(f"{n}\n{stamp(a)} --> {stamp(b)}\n{text}\n\n")

en = dense(parse('sintel-en.srt'), 1)
try:
    from opencc import OpenCC
    fold = OpenCC('t2s').convert
except ImportError:
    raise SystemExit('pip install opencc-python-reimplemented (the zh fold)')
zh = dense([(a, b, fold(t)) for a, b, t in parse('sintel-zh-hant.srt')], 2)
write('sintel-en-dense.srt', en); write('sintel-zh-dense.srt', zh)

rnd = random.Random(3)
WORDS = ['GLOBAL', 'EXIT', 'HOTEL', 'POLICE', 'ARRIVALS', 'Netherlands', 'OPEN', 'DANGER', 'AOK-GLOBAL', 'SYSTEM', 'ONLINE',
         'Gate 4', 'Room 12', 'CAFE', 'No Parking', 'STOP', 'Platform 9', 'MARKET', 'Bakery', 'TAXI', 'Station', 'LOCKED',
         'WARNING', 'Level 3', 'press start', 'Sector 7G', 'BANK', 'Pharmacy', 'SALE 50%', 'RADIO', '出口', '酒店', '危险',
         '营业中', '停车场', '北京路', '小心地滑', '欢迎光临']
FONTS = ['Liberation Sans', 'Liberation Serif', 'Liberation Mono', 'Arial', 'Impact', 'Courier New', 'Georgia', 'Verdana',
         'Noto Sans SC']
COLOURS = ['&HFFFFFF&', '&H00FFFF&', '&HC0C0C0&', '&HFFFF00&', '&H0080FF&', '&H404040&', '&H80FF80&']

def code():
    k = rnd.random()
    if k < 0.4: return ''.join(rnd.choice('ABCDEFGHKLMNPRSTVXZ') for _ in range(rnd.randint(1, 3))) + ''.join(rnd.choice('0123456789') for _ in range(rnd.randint(1, 3)))
    if k < 0.7: return f"{rnd.randint(0, 99):02d}:{rnd.choice(['', rnd.choice('EHe'), f'{rnd.randint(0, 59):02d}'])}"
    return rnd.choice(['-', '']) + rnd.choice(WORDS[:12]).upper()[: rnd.randint(2, 8)]

def sign(t, kind):
    d = min(6.0, 0.5 * 12 ** rnd.random())
    size = PX * rnd.uniform(0.45, 1.8)
    x, y = rnd.uniform(0.04, 0.96) * W, rnd.uniform(0.70, 0.97) * H
    if kind == 'word': text = rnd.choice(WORDS)
    elif kind == 'letter': text = rnd.choice('aEx3K7o')
    elif kind == 'row':  # beside a subtitle on its bottom row, at about its size
        on = [c for c in en + zh if c[0] <= t < c[1]]
        if not on: return None
        d = min(d, on[0][1] - t); text = code() if rnd.random() < 0.6 else rnd.choice(WORDS)
        size = PX * rnd.uniform(0.8, 1.25); y = H - 0.055 * H * 0.5 - 0.06 * H * 0.5 - 18
        x = rnd.choice([rnd.uniform(0.03, 0.2), rnd.uniform(0.8, 0.97)]) * W
    elif kind == 'title':  # centred, above the subtitle's place
        text = rnd.choice(WORDS); x = W / 2 + rnd.uniform(-0.02, 0.02) * W; y = rnd.uniform(0.70, 0.80) * H
        size = PX * rnd.uniform(1.0, 2.0); d = rnd.uniform(1.0, 3.0)
    else: text = code()
    tags = (f"\\an5\\pos({x:.0f},{y:.0f})\\fn{rnd.choice(FONTS)}\\fs{size:.0f}\\c{rnd.choice(COLOURS)}\\bord{rnd.choice([0, 0, 1, 2])}"
            f"\\shad0\\blur{rnd.choice([0, 0.5, 1, 1.5])}\\frz{rnd.uniform(-6, 6):.1f}")
    return f"Dialogue: 1,{stamp(t, '.')[1:-1]},{stamp(t + d, '.')[1:-1]},s1,,0,0,0,,{{{tags}}}{text}"

out, t = [], 2.0
while t < END - 1:
    k = rnd.random()
    kind = 'code' if k < 0.35 else 'word' if k < 0.65 else 'letter' if k < 0.75 else 'row' if k < 0.9 else 'title'
    s = sign(t, kind)
    if s: out.append(s)
    t += rnd.expovariate(1 / 3.5)
open('signs.ass', 'w', encoding='utf-8').write('\n'.join(out) + '\n')
print(len(en), 'en cues,', len(zh), 'zh cues,', len(out), 'signs')
