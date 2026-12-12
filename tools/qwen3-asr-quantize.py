#!/usr/bin/env python3
"""Quantize a large float32 Qwen3-ASR decoder export to one int8 file without loading it whole.

  qwen3-asr-quantize.py <decoder.onnx> <decoder.int8.onnx> [block]

Every large MatMul becomes an 8-bit MatMulNBits (asymmetric weights per block of `block` inputs, default 32;
accuracy_level 4, so the engine quantizes activations per block too, not per tensor). When the embedding table is
tied to the output projection, the embedding Gather reads the same packed weights, so they are stored once. Weights
are read through a memory map and written one small ModelProto at a time, then the graph; protobuf merges repeated
fields, so the file parses as one model (it must stay under protobuf's 2 GiB). The export script's own int8 step
(onnxruntime quantize_dynamic) loads the whole float32 decoder and quantizes activations per tensor."""

import os, sys, numpy as np, onnx
from onnx import helper, TensorProto, numpy_helper

src, dst = sys.argv[1], sys.argv[2]
BLK = int(sys.argv[3]) if len(sys.argv) > 3 else 32
base = os.path.dirname(os.path.abspath(src))
m = onnx.load(src, load_external_data=False)
g = m.graph
inits = {t.name: t for t in g.initializer}
maps = {}

def load(t):
    ext = {e.key: e.value for e in t.external_data}
    if not ext:
        return numpy_helper.to_array(t)
    loc = ext["location"]
    if loc not in maps:
        maps[loc] = np.memmap(os.path.join(base, loc), dtype=np.uint8, mode="r")
    off, ln = int(ext.get("offset", 0)), int(ext["length"])
    return np.frombuffer(maps[loc][off:off + ln], dtype=helper.tensor_dtype_to_np_dtype(t.data_type)).reshape(tuple(t.dims))

def pack(w):  # w [K, N] -> q [N, nb, BLK] uint8, scales [N*nb], zp [N*nb]
    K, N = w.shape
    nb = K // BLK
    assert K % BLK == 0
    q = np.empty((N, nb, BLK), np.uint8); s = np.empty((N, nb), np.float32); z = np.empty((N, nb), np.uint8)
    step = max(1, (32 << 20) // (4 * K))
    for j in range(0, N, step):
        c = np.ascontiguousarray(np.asarray(w[:, j:j + step], np.float32).T).reshape(-1, nb, BLK)
        lo = np.minimum(c.min(-1), 0); hi = np.maximum(c.max(-1), 0)
        sc = (hi - lo) / 255.0; sc[sc == 0] = 1.0
        zp = np.clip(np.round(-lo / sc), 0, 255)
        q[j:j + step] = np.clip(np.round(c / sc[..., None]) + zp[..., None], 0, 255).astype(np.uint8)
        s[j:j + step] = sc; z[j:j + step] = zp.astype(np.uint8)
    return q, s.reshape(-1), z.reshape(-1)

out = open(dst + ".part", "wb")
total = 0
def put(name, arr):
    global total
    piece = onnx.ModelProto()
    piece.graph.initializer.append(numpy_helper.from_array(arr, name))
    b = piece.SerializeToString(); out.write(b); total += len(b)

# the embedding is tied to the output projection when the Gather table equals the MatMul weight transposed
gathers = [n for n in g.node if n.op_type == "Gather" and n.input[0] in inits and len(inits[n.input[0]].dims) == 2 and inits[n.input[0]].dims[0] > 50000]
mms = [n for n in g.node if n.op_type == "MatMul" and n.input[1] in inits and len(inits[n.input[1]].dims) == 2 and inits[n.input[1]].data_type == TensorProto.FLOAT and np.prod(inits[n.input[1]].dims) >= 65536]
tied = None
if len(gathers) == 1:
    E = load(inits[gathers[0].input[0]])
    for n in mms:
        d = inits[n.input[1]].dims
        if d[1] == E.shape[0] and d[0] == E.shape[1]:
            W = load(inits[n.input[1]])
            idx = np.random.default_rng(0).integers(0, E.shape[0], 64)
            if np.array_equal(np.asarray(W[:, idx]).T, np.asarray(E[idx])):
                tied = (gathers[0], n)
    print("tied", bool(tied), flush=True)

dropped = set(); repl = {}
for n in mms:
    wname = n.input[1]
    K, N = inits[wname].dims
    q, s, z = pack(load(inits[wname]))
    bn = wname.replace(":", "_")
    put(bn + "_q", q); put(bn + "_s", s); put(bn + "_z", z)
    dropped.add(wname)
    repl[id(n)] = [helper.make_node("MatMulNBits", [n.input[0], bn + "_q", bn + "_s", bn + "_z"], list(n.output), name=n.name + "_nbits",
                                    domain="com.microsoft", K=K, N=N, bits=8, block_size=BLK, accuracy_level=4)]
    if tied and n is tied[1]:
        gn = tied[0]; ids = gn.input[1]; y = gn.output[0]; nb = K // BLK
        put(bn + "_s3shape", np.array([N, nb, 1], np.int64)); put(bn + "_eshape", np.array([0, 0, -1], np.int64))
        repl[id(gn)] = [
            helper.make_node("Reshape", [bn + "_s", bn + "_s3shape"], [bn + "_s3"], name=gn.name + "_s3"),
            helper.make_node("Reshape", [bn + "_z", bn + "_s3shape"], [bn + "_z3u"], name=gn.name + "_z3"),
            helper.make_node("Cast", [bn + "_z3u"], [bn + "_z3"], to=TensorProto.FLOAT, name=gn.name + "_z3f"),
            helper.make_node("Gather", [bn + "_q", ids], [y + "_gq"], axis=0, name=gn.name + "_q"),
            helper.make_node("Gather", [bn + "_s3", ids], [y + "_gs"], axis=0, name=gn.name + "_s"),
            helper.make_node("Gather", [bn + "_z3", ids], [y + "_gz"], axis=0, name=gn.name + "_z"),
            helper.make_node("Cast", [y + "_gq"], [y + "_gf"], to=TensorProto.FLOAT, name=gn.name + "_cast"),
            helper.make_node("Sub", [y + "_gf", y + "_gz"], [y + "_gc"], name=gn.name + "_sub"),
            helper.make_node("Mul", [y + "_gc", y + "_gs"], [y + "_g4"], name=gn.name + "_mul"),
            helper.make_node("Reshape", [y + "_g4", bn + "_eshape"], [y], name=gn.name + "_out"),
        ]
        dropped.add(gn.input[0])
    del q, s, z
    print("packed", wname, (K, N), flush=True)

nodes = []
for n in g.node:
    nodes += repl.get(id(n), [n])
used = {i for n in nodes for i in n.input}
assert not (used & dropped), used & dropped
keep = []
for t in g.initializer:
    if t.name in dropped:
        continue
    keep.append(numpy_helper.from_array(np.array(load(t)), t.name) if t.external_data else t)
del g.node[:]; g.node.extend(nodes)
del g.initializer[:]; g.initializer.extend(keep)
if not any(o.domain == "com.microsoft" for o in m.opset_import):
    m.opset_import.append(helper.make_opsetid("com.microsoft", 1))
b = m.SerializeToString(); out.write(b); total += len(b)
out.close(); os.replace(dst + ".part", dst)
print(f"matmuls={len(mms)} tied={bool(tied)} bytes={total} ({total/2**30:.3f} GiB)")
