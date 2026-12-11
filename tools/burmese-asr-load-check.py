#!/usr/bin/env python3
"""Load check for on-device Burmese speech (Nara SAR) on the pinned sherpa-onnx.

Run inside the model folder (acoustic.onnx under onnx/, tokenizer.model, sar.json, transcribe.py from
https://huggingface.co/YeeNyunn/nara-sar) with FLEURS my_mm dev.tsv and its clips under dev/dev/:
    pip install "sherpa-onnx==2.0.1" onnxruntime sentencepiece soundfile
    N=60 python3 burmese-asr-load-check.py
Prints the engine's and the reference decoder's character error rate, how far they differ and the speed.
See docs/perf/on-device-asr-burmese.md.
"""
import os
import sys, json, time, math, csv, unicodedata, re, numpy as np, onnxruntime as ort, sentencepiece as spm, sherpa_onnx
sys.path.insert(0, '.')
from transcribe import read_audio, chunks, normalize
sp = spm.SentencePieceProcessor(model_file='tokenizer.model')
id2char = {int(k): v for k, v in json.load(open('sar.json'))['id2char'].items()}
with open('tokens.txt', 'w') as f:
    for i in range(sp.get_piece_size()):
        p = sp.id_to_piece(i)
        f.write(f"{p} {i}\n")
print('vocab', sp.get_piece_size(), 'pieces 0-5', [sp.id_to_piece(i) for i in range(6)])
so = ort.SessionOptions(); so.intra_op_num_threads = 2
sess = ort.InferenceSession('onnx/acoustic.onnx', so, providers=['CPUExecutionProvider'])
print('inputs', [(i.name, i.shape, i.type) for i in sess.get_inputs()], 'outputs', [(o.name, o.shape) for o in sess.get_outputs()])
rec = sherpa_onnx.OfflineRecognizer.from_omnilingual_asr_ctc(model='onnx/acoustic.onnx', tokens='tokens.txt', num_threads=2, debug=False)
def ref(values):
    ids = sess.run(None, {'audio': values[None]})[0][0].argmax(-1)
    out, prev = [], -1
    for t in ids:
        if t != prev and t != 0: out.append(id2char.get(int(t), ''))
        prev = t
    return ''.join(out).strip()
def eng(values, raw):
    s = rec.create_stream(); s.accept_waveform(16000, raw); rec.decode_stream(s)
    return s.result
def norm(s):
    s = unicodedata.normalize('NFC', s)
    s = s.translate({ord(c): str(i) for i, c in enumerate('၀၁၂၃၄၅၆၇၈၉')})
    return re.sub(r'[\s\u200b\u200c\u200d\ufeff။၊,.!?"\'“”()\-:;]', '', s)
def ed(a, b):
    p = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        c = [i]
        for j, y in enumerate(b, 1): c.append(min(p[j] + 1, c[j - 1] + 1, p[j - 1] + (x != y)))
        p = c
    return p[-1]
rows = [r for r in csv.reader(open('dev.tsv'), delimiter='\t')][:N]
E = {'ref': 0, 'eng': 0}; tot = 0; diff = 0; secs = 0; t0 = time.time(); et = 0
for r in rows:
    a = read_audio(f'dev/dev/{r[1]}'); secs += len(a) / 16000
    R, G = [], []
    for s0, e0 in chunks(a):
        R.append(ref(normalize(a[s0:e0])))
        t = time.time(); G.append(eng(None, a[s0:e0]).text.strip()); et += time.time() - t
    gt = norm(r[2]); tot += len(gt)
    E['ref'] += ed(norm(' '.join(R)), gt); E['eng'] += ed(norm(' '.join(G)), gt); diff += ed(norm(' '.join(R)), norm(' '.join(G)))
print(f"clips {N}, audio {secs/60:.1f} min; CER vs FLEURS text: reference {100*E['ref']/tot:.2f} %, engine {100*E['eng']/tot:.2f} %; engine vs reference {100*diff/tot:.2f} %; engine RTF {et/secs:.2f} (2 threads)")
