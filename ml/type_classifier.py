"""Tiny task / fixed / lesson classifier for HorizonPlan (instant, ~400 KB, no AI engine).

Features (mirrored exactly by TypeClassifier.kt):
  text -> normalize (same as VoiceTaskParser.normalize) -> every digit becomes '0'
  tokens = split on anything that is not a letter or digit
  features = "w:"+tok, "b:"+tok1+"_"+tok2, and char 2..4-grams of " "+tok+" " as "c:"+gram
  each distinct feature -> FNV-1a 32 over UTF-16 code units -> bucket (mod D); value 1/sqrt(#features)
Model: softmax(W x + b), W is [D][3], classes in order CLASSES.
Output: app/src/main/assets/models/type_classifier.bin = float32 LE: b[3] then W row-major [D][3].

Usage: python3 ml/type_classifier.py
"""
import json
import math
import os
import re
import struct

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "app", "src", "main", "assets", "models", "type_classifier.bin")
PARITY = os.path.join(HERE, "..", "app", "src", "test", "resources", "type_classifier_parity.json")
CLASSES = ["task", "fixed", "lesson"]
D = 1 << 15


def normalize(s):
    out = []
    for ch in s.lower():
        o = ord(ch)
        if 0x0660 <= o <= 0x0669:
            out.append(chr(ord("0") + o - 0x0660))
        elif 0x06F0 <= o <= 0x06F9:
            out.append(chr(ord("0") + o - 0x06F0))
        elif ch == "٫":
            out.append(".")
        elif ch in "أإآٱ":
            out.append("ا")
        elif ch == "ى":
            out.append("ي")
        elif ch == "ة":
            out.append("ه")
        elif ch == "ؤ":
            out.append("و")
        elif ch == "ئ":
            out.append("ي")
        elif ch == "ـ" or 0x064B <= o <= 0x0652 or ch == "ٰ":
            continue
        else:
            out.append(ch)
    return "".join(out)


TOKEN_SPLIT = re.compile(r"[^\w]+|_", re.UNICODE)


def tokens(text):
    t = re.sub(r"[0-9]", "0", normalize(text))
    return [w for w in TOKEN_SPLIT.split(t) if w]


def fnv1a(s):
    h = 0x811C9DC5
    for unit in struct.unpack("<%dH" % (len(s.encode("utf-16-le")) // 2), s.encode("utf-16-le")):
        h ^= unit
        h = (h * 0x01000193) & 0xFFFFFFFF
    return h


def features(text):
    toks = tokens(text)
    feats = set()
    for t in toks:
        feats.add("w:" + t)
        padded = " " + t + " "
        for n in (2, 3, 4):
            for i in range(len(padded) - n + 1):
                feats.add("c:" + padded[i:i + n])
    for a, b in zip(toks, toks[1:]):
        feats.add("b:" + a + "_" + b)
    if not feats:
        return [], 0.0
    return sorted({fnv1a(f) % D for f in feats}), 1.0 / math.sqrt(len(feats))


def load(name):
    with open(os.path.join(HERE, "data", name), encoding="utf-8") as f:
        return [json.loads(line) for line in f]


def vectorize(rows):
    return [features(r["text"]) for r in rows], np.array([CLASSES.index(r["type"]) for r in rows])


def predict(W, b, xs):
    out = np.zeros((len(xs), 3), dtype=np.float64)
    for i, (idx, v) in enumerate(xs):
        z = b + (W[idx].sum(axis=0) * v if idx else 0)
        z = z - z.max()
        e = np.exp(z)
        out[i] = e / e.sum()
    return out


def train(xs, ys, epochs=30, lr=0.5, l2=1e-5, seed=3):
    rng = np.random.default_rng(seed)
    W = np.zeros((D, 3), dtype=np.float64)
    b = np.zeros(3, dtype=np.float64)
    order = np.arange(len(xs))
    for ep in range(epochs):
        rng.shuffle(order)
        step = lr / (1 + ep * 0.15)
        for i in order:
            idx, v = xs[i]
            if not idx:
                continue
            z = b + W[idx].sum(axis=0) * v
            z -= z.max()
            p = np.exp(z)
            p /= p.sum()
            p[ys[i]] -= 1.0          # gradient of cross-entropy wrt logits
            W[idx] -= step * (np.outer(np.full(len(idx), v), p) + l2 * W[idx])
            b -= step * p
    return W.astype(np.float32), b.astype(np.float32)


def report(name, W, b, rows):
    xs, ys = vectorize(rows)
    p = predict(W, b, xs)
    pred = p.argmax(axis=1)
    acc = (pred == ys).mean()
    conf = p.max(axis=1)
    sure = conf >= 0.8
    print(f"{name}: accuracy {acc:.3f} on {len(rows)}; sure (>=0.8) {sure.mean():.2f} with accuracy {(pred[sure] == ys[sure]).mean() if sure.any() else 0:.3f}")
    for r, pr, c in zip(rows, pred, conf):
        if CLASSES[pr] != r["type"]:
            print(f"   MISS {r['type']:>6} -> {CLASSES[pr]:<6} {c:.2f}  {r['text']}")
    return acc


def metrics(W, b, rows):
    """Per-class precision / recall / F1, confusion matrix, and accuracy/coverage at several thresholds."""
    xs, ys = vectorize(rows)
    p = predict(W, b, xs)
    pred, conf = p.argmax(axis=1), p.max(axis=1)
    cm = np.zeros((3, 3), dtype=int)
    for t, q in zip(ys, pred):
        cm[t, q] += 1
    per = {}
    for k, name in enumerate(CLASSES):
        tp = cm[k, k]
        prec = tp / cm[:, k].sum() if cm[:, k].sum() else 0.0
        rec = tp / cm[k, :].sum() if cm[k, :].sum() else 0.0
        per[name] = {"precision": round(float(prec), 3), "recall": round(float(rec), 3),
                     "f1": round(float(2 * prec * rec / (prec + rec)) if prec + rec else 0.0, 3), "support": int(cm[k, :].sum())}
    sweep = {}
    for th in (0.5, 0.6, 0.7, 0.8, 0.9, 0.95):
        sure = conf >= th
        sweep[th] = {"coverage": round(float(sure.mean()), 3),
                     "accuracy_when_sure": round(float((pred[sure] == ys[sure]).mean()), 3) if sure.any() else None}
    return {"accuracy": round(float((pred == ys).mean()), 3), "per_class": per, "confusion": cm.tolist(), "threshold_sweep": sweep}


def leakage(train_rows, test_rows):
    """Exact or near-exact (normalized) overlap between training and test sentences."""
    seen = {" ".join(tokens(r["text"])) for r in train_rows}
    return [r["text"] for r in test_rows if " ".join(tokens(r["text"])) in seen]


if __name__ == "__main__":
    train_rows, dev_rows, real_rows = load("train.jsonl"), load("dev.jsonl"), load("test_real.jsonl")
    leaks = leakage(train_rows, real_rows)
    assert not leaks, f"real test sentences leaked into training: {leaks}"
    W, b = train(*vectorize(train_rows))
    report("dev (synthetic, unseen)", W, b, dev_rows)
    report("real sentences (never trained on)", W, b, real_rows)
    result = {"dev": metrics(W, b, dev_rows), "real": metrics(W, b, real_rows), "train_size": len(train_rows),
              "buckets": D, "classes": CLASSES}
    os.makedirs(os.path.join(HERE, "reports"), exist_ok=True)
    with open(os.path.join(HERE, "reports", "type_classifier.json"), "w", encoding="utf-8") as f:
        json.dump(result, f, indent=1)
    real = result["real"]
    print("real per class:", json.dumps(real["per_class"]))
    print("real confusion (rows=true task/fixed/lesson):", real["confusion"])
    print("real threshold sweep:", json.dumps(real["threshold_sweep"]))
    # Quality gate: never ship a classifier that got worse on real sentences.
    assert real["accuracy"] >= 0.95, f"real accuracy {real['accuracy']} < 0.95: not exporting"
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "wb") as f:
        f.write(struct.pack("<3f", *b))
        f.write(W.astype("<f4").tobytes())
    print("wrote", os.path.relpath(OUT), os.path.getsize(OUT), "bytes")
    # Fixtures so the Kotlin twin is checked against these exact probabilities.
    probe = [r["text"] for r in real_rows[:12]] + ["", "  ", "٥ ساعات!!", "Gym_from 6"]
    xs = [features(t) for t in probe]
    ps = predict(W, b, xs)
    os.makedirs(os.path.dirname(PARITY), exist_ok=True)
    with open(PARITY, "w", encoding="utf-8") as f:
        json.dump([{"text": t, "p": [round(float(v), 6) for v in p], "features": len(x[0])} for t, x, p in zip(probe, xs, ps)], f, ensure_ascii=False, indent=1)
