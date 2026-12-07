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


def load_tokenizer(name):
    """LFM2.5's tokenizer_config is in the transformers-5 layout (v5 class name, extra_special_tokens as a list).
    Same tokenizer.json and chat template, rewritten into the 4.x layout that the LiteRT converter needs."""
    import shutil
    import tempfile

    from transformers import PreTrainedTokenizerFast
    try:
        return AutoTokenizer.from_pretrained(name)
    except (ValueError, AttributeError):
        pass
    if os.path.isdir(name):
        src = name
    else:
        from huggingface_hub import snapshot_download
        src = snapshot_download(name, allow_patterns=["tokenizer*", "special_tokens_map.json", "chat_template*"])
    dst = tempfile.mkdtemp(prefix="tok4x_")
    for f in os.listdir(src):
        if f.startswith(("tokenizer", "special_tokens_map", "chat_template")):
            shutil.copy(os.path.join(src, f), dst)
    path = os.path.join(dst, "tokenizer_config.json")
    with open(path, encoding="utf-8") as f:
        cfg = json.load(f)
    cfg["tokenizer_class"] = "PreTrainedTokenizerFast"
    extra = cfg.pop("extra_special_tokens", None)
    if isinstance(extra, list):
        cfg["additional_special_tokens"] = list(dict.fromkeys(list(cfg.get("additional_special_tokens") or []) + extra))
    elif isinstance(extra, dict):
        cfg["extra_special_tokens"] = extra
    with open(path, "w", encoding="utf-8") as f:
        json.dump(cfg, f, ensure_ascii=False, indent=1)
    tok = PreTrainedTokenizerFast.from_pretrained(dst)
    print("tokenizer: rewrote v5 config for transformers 4.x; chat template:", bool(tok.chat_template), flush=True)
    return tok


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
    tok = load_tokenizer(BASE)
    assert tok.chat_template, "tokenizer has no chat template"
    model = AutoModelForCausalLM.from_pretrained(BASE, torch_dtype=torch.float32)
    train_rows, dev_rows, real_rows = load("train.jsonl"), load("dev.jsonl"), load("test_real.jsonl")
    if os.environ.get("BASELINE") == "1":
        evaluate(model, tok, real_rows, "real (base model)")
    # The 65k-token embedding table is ~20% of the weights; the task needs no new words, so keep it fixed.
    model.get_input_embeddings().weight.requires_grad_(False)
    budget = float(os.environ.get("TIME_BUDGET_MIN", "150")) * 60

    data = [encode(tok, r) for r in train_rows]
    pad = tok.pad_token_id if tok.pad_token_id is not None else tok.eos_token_id
    # Both 2-epoch runs reached ~0 loss by mid-epoch 1, so 1 epoch is enough (and halves CPU time).
    epochs, batch, lr = int(os.environ.get("EPOCHS", "1")), 16, 4e-5
    steps = epochs * math.ceil(len(data) / batch)
    opt = torch.optim.AdamW([p for p in model.parameters() if p.requires_grad], lr=lr, weight_decay=0.0)
    sched = torch.optim.lr_scheduler.LambdaLR(opt, lambda s: min(1.0, (s + 1) / 30) * max(0.05, 1 - s / steps))
    model.train()
    step, t0 = 0, time.time()
    stop = False
    for ep in range(epochs):
        # Batches of similar length waste less compute on padding; the batch order is still shuffled.
        data.sort(key=lambda x: len(x[0]))
        batches = [data[i:i + batch] for i in range(0, len(data), batch)]
        random.shuffle(batches)
        for chunk in batches:
            if time.time() - t0 > budget:
                print(f"time budget reached after {step} steps: stopping and evaluating", flush=True)
                stop = True
                break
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
        if stop:
            break

    print(f"trained {step} steps in {time.time() - t0:.0f}s", flush=True)
    dev_acc = evaluate(model, tok, dev_rows[:60], "dev (synthetic, unseen)")
    real_acc = evaluate(model, tok, real_rows, "real (never trained on)")
    os.makedirs(out_dir, exist_ok=True)
    model.to(torch.bfloat16).save_pretrained(out_dir, safe_serialization=True)
    tok.save_pretrained(out_dir)
    with open(os.path.join(out_dir, "eval.json"), "w") as f:
        json.dump({"dev_type_acc": dev_acc, "real_type_acc": real_acc, "steps": step, "seconds": round(time.time() - t0),
                   "base": BASE, "epochs_planned": epochs, "batch": batch, "lr": lr}, f)
    if real_acc < 0.9:
        sys.exit(f"real-sentence accuracy {real_acc:.3f} is below 0.90: not publishing")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "out/model")
