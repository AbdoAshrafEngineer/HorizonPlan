"""Fine-tunes LiquidAI/LFM2.5-350M to read one planner sentence and answer with a tiny JSON.

  {"type":"task"}                                  work to finish (the app keeps the sentence as the title)
  {"type":"fixed","name":"الجيم"}                   a busy time that blocks the day
  {"type":"lesson","course":"الكوتلن","lesson":"الدرس التالت"}

Runs on a CPU (GitHub Actions). Usage: python3 ml/finetune.py OUT_DIR
"""
import json
import math
import os
import random
import sys
import time

import torch
from transformers import AutoModelForCausalLM, AutoTokenizer

HERE = os.path.dirname(os.path.abspath(__file__))
BASE = "LiquidAI/LFM2.5-350M"
SYSTEM = open(os.path.join(HERE, "system_prompt.txt"), encoding="utf-8").read()


def target(r):
    d = {"type": r["type"]}
    if r["type"] == "fixed":
        d["name"] = r["name"]
    if r["type"] == "lesson":
        d["course"] = r["course"]
        d["lesson"] = r["lesson"]
    return json.dumps(d, ensure_ascii=False, separators=(",", ":"))


def load(name):
    with open(os.path.join(HERE, "data", name), encoding="utf-8") as f:
        return [json.loads(line) for line in f]


def messages(text):
    return [{"role": "system", "content": SYSTEM}, {"role": "user", "content": text}]


def encode(tok, r):
    prompt = tok.apply_chat_template(messages(r["text"]), tokenize=False, add_generation_prompt=True)
    full = tok.apply_chat_template(messages(r["text"]) + [{"role": "assistant", "content": target(r)}], tokenize=False)
    p = tok(prompt, add_special_tokens=False).input_ids
    f = tok(full, add_special_tokens=False).input_ids
    assert f[: len(p)] == p, "chat template: prompt is not a prefix of the full example"
    return f, [-100] * len(p) + f[len(p):]


@torch.no_grad()
def evaluate(model, tok, rows, label):
    model.eval()
    ok_type = ok_all = 0
    for r in rows:
        # transformers 5 returns a dict here; older versions a tensor.
        enc = tok.apply_chat_template(messages(r["text"]), add_generation_prompt=True, return_tensors="pt", return_dict=True)
        ids = enc["input_ids"]
        out = model.generate(input_ids=ids, attention_mask=enc.get("attention_mask"), max_new_tokens=48, do_sample=False)
        reply = tok.decode(out[0][ids.shape[1]:], skip_special_tokens=True).strip()
        try:
            got = json.loads(reply[reply.index("{"): reply.rindex("}") + 1])
        except Exception:
            got = {}
        want = json.loads(target(r))
        ok_type += got.get("type") == want["type"]
        ok_all += got == want
        if got.get("type") != want["type"]:
            print(f"   MISS {want['type']:>6} -> {got.get('type')!s:<6} {r['text']}  => {reply}")
    n = len(rows)
    print(f"{label}: type {ok_type}/{n} = {ok_type / n:.3f}; exact {ok_all}/{n} = {ok_all / n:.3f}", flush=True)
    model.train()
    return ok_type / n


def main(out_dir):
    torch.manual_seed(0)
    random.seed(0)
    torch.set_num_threads(os.cpu_count() or 4)
    tok = AutoTokenizer.from_pretrained(BASE)
    model = AutoModelForCausalLM.from_pretrained(BASE, torch_dtype=torch.float32)
    train_rows, dev_rows, real_rows = load("train.jsonl"), load("dev.jsonl"), load("test_real.jsonl")
    print("before training:", flush=True)
    evaluate(model, tok, real_rows, "real (base model)")

    data = [encode(tok, r) for r in train_rows]
    pad = tok.pad_token_id if tok.pad_token_id is not None else tok.eos_token_id
    epochs, batch, lr = 2, 16, 4e-5
    steps = epochs * math.ceil(len(data) / batch)
    opt = torch.optim.AdamW(model.parameters(), lr=lr, weight_decay=0.0)
    sched = torch.optim.lr_scheduler.LambdaLR(opt, lambda s: min(1.0, (s + 1) / 30) * max(0.05, 1 - s / steps))
    model.train()
    step, t0 = 0, time.time()
    for ep in range(epochs):
        random.shuffle(data)
        for i in range(0, len(data), batch):
            chunk = data[i:i + batch]
            width = max(len(x) for x, _ in chunk)
            ids = torch.tensor([x + [pad] * (width - len(x)) for x, _ in chunk])
            labels = torch.tensor([y + [-100] * (width - len(y)) for _, y in chunk])
            mask = torch.tensor([[1] * len(x) + [0] * (width - len(x)) for x, _ in chunk])
            loss = model(input_ids=ids, attention_mask=mask, labels=labels).loss
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            opt.step()
            sched.step()
            opt.zero_grad()
            step += 1
            if step % 20 == 0:
                print(f"epoch {ep + 1} step {step}/{steps} loss {loss.item():.4f} ({time.time() - t0:.0f}s)", flush=True)

    dev_acc = evaluate(model, tok, dev_rows[:120], "dev (synthetic, unseen)")
    real_acc = evaluate(model, tok, real_rows, "real (never trained on)")
    os.makedirs(out_dir, exist_ok=True)
    model.save_pretrained(out_dir, safe_serialization=True)
    tok.save_pretrained(out_dir)
    with open(os.path.join(out_dir, "eval.json"), "w") as f:
        json.dump({"dev_type_acc": dev_acc, "real_type_acc": real_acc}, f)
    if real_acc < 0.9:
        sys.exit(f"real-sentence accuracy {real_acc:.3f} is below 0.90: not publishing")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "out/model")
