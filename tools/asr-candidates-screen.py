#!/usr/bin/env python3
"""Screens on-device speech candidates on the gate clips (tools/asr-bench-clips.py <dir> 25 test), whole clips
without the VAD, scored like AsrScore (number-free). Run in <dir> with the sherpa-onnx model folders beside clips/:
    python3 asr-candidates-screen.py <sv|pk|pkja|zko|qw> en,ja,ko
A screen, not the gate: the gate runs the app pipeline (OnDeviceAsrBenchTest). See docs/perf/on-device-asr-candidates.md."""
import sys, json, time, wave, resource, numpy as np, sherpa_onnx as so
NUM = set("〇零一二三四五六七八九十百千万萬亿億两兩")
WORDS = set("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen twenty thirty forty fifty sixty seventy eighty ninety hundred thousand million billion percent".split())
def units(t, lang):
    p = ''.join((chr(ord(c) - 0xFEE0) if '\uff01' <= c <= '\uff5e' else c) for c in t)
    p = ''.join(c.lower() if c.isalnum() else ' ' for c in p)
    if lang in ('zh', 'ja', 'ko'): return [c for c in p if not c.isspace() and not (c.isdigit() or c in NUM)]
    return [w for w in p.split(' ') if w and not (w in WORDS or any(ch.isdigit() for ch in w))]
def ed(a, b):
    p = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        c = [i]
        for j, y in enumerate(b, 1): c.append(min(p[j] + 1, c[j - 1] + 1, p[j - 1] + (x != y)))
        p = c
    return p[-1]
name, langs = sys.argv[1], sys.argv[2].split(',')
D = {'sv': 'sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17', 'pk': 'sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8',
     'pkja': 'sherpa-onnx-nemo-parakeet-tdt_ctc-0.6b-ja-35000-int8', 'zko': 'sherpa-onnx-zipformer-korean-2024-06-24',
     'qw': 'sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25'}[name]
def make(lang):
    d = D + '/'
    if name == 'sv': return so.OfflineRecognizer.from_sense_voice(model=d + 'model.int8.onnx', tokens=d + 'tokens.txt', language=lang, use_itn=True, num_threads=2)
    if name == 'pk': return so.OfflineRecognizer.from_transducer(encoder=d + 'encoder.int8.onnx', decoder=d + 'decoder.int8.onnx', joiner=d + 'joiner.int8.onnx', tokens=d + 'tokens.txt', model_type='nemo_transducer', num_threads=2)
    if name == 'pkja': return so.OfflineRecognizer.from_nemo_ctc(model=d + 'model.int8.onnx', tokens=d + 'tokens.txt', num_threads=2)
    if name == 'zko': return so.OfflineRecognizer.from_transducer(encoder=d + 'encoder-epoch-99-avg-1.int8.onnx', decoder=d + 'decoder-epoch-99-avg-1.int8.onnx', joiner=d + 'joiner-epoch-99-avg-1.int8.onnx', tokens=d + 'tokens.txt', num_threads=2)
    if name == 'qw': return so.OfflineRecognizer.from_qwen3_asr(conv_frontend=d + 'conv_frontend.onnx', encoder=d + 'encoder.int8.onnx', decoder=d + 'decoder.int8.onnx', tokenizer=d + 'tokenizer', num_threads=2)
refs = json.load(open('clips/refs.json'))
for lang in langs:
    rec = make(lang); e = n = 0; audio = dt = 0.0
    for r in [x for x in refs if x['lang'] == lang]:
        w = wave.open('clips/' + r['file']); a = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768
        t = time.time(); s = rec.create_stream(); s.accept_waveform(16000, a); rec.decode_stream(s); dt += time.time() - t; audio += len(a) / 16000
        R, H = units(r['text'], lang), units(s.result.text, lang); e += ed(R, H); n += len(R)
    print(f"{name} {lang}: {100*e/n:.1f} % ({'CER' if lang!='en' else 'WER'}, number-free, {n} units), RTF {dt/audio:.2f}, peak {resource.getrusage(resource.RUSAGE_SELF).ru_maxrss//1024} MB", flush=True)
