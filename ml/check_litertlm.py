"""Runs the exported .litertlm on the real sentences with the LiteRT-LM Python API (same engine as the app).

Usage: python3 ml/check_litertlm.py MODEL.litertlm
Exits non-zero when type accuracy is below 0.9 or the bundle does not load.
"""
import inspect
import json
import os
import sys

import litert_lm

HERE = os.path.dirname(os.path.abspath(__file__))
SYSTEM = open(os.path.join(HERE, "system_prompt.txt"), encoding="utf-8").read()


def text_of(reply):
    if isinstance(reply, str):
        return reply
    if isinstance(reply, dict):
        c = reply.get("content", reply)
        if isinstance(c, list):
            return "".join(p.get("text", "") for p in c if isinstance(p, dict))
        return str(c)
    return str(reply)


def main(path):
    print("litert_lm", getattr(litert_lm, "__version__", "?"))
    print("create_conversation", inspect.signature(litert_lm.Engine.create_conversation) if hasattr(litert_lm.Engine, "create_conversation") else "?")
    rows = [json.loads(l) for l in open(os.path.join(HERE, "data", "test_real.jsonl"), encoding="utf-8")]
    ok = 0
    with litert_lm.Engine(path) as engine:
        for r in rows:
            try:
                conv = engine.create_conversation(messages=[{"role": "system", "content": SYSTEM}])
            except TypeError:
                conv = engine.create_conversation(system_instruction=SYSTEM)
            with conv:
                reply = text_of(conv.send_message(r["text"]))
            try:
                got = json.loads(reply[reply.index("{"): reply.rindex("}") + 1])
            except Exception:
                got = {}
            good = got.get("type") == r["type"]
            ok += good
            print(("ok  " if good else "MISS"), r["type"], "->", got.get("type"), "|", r["text"], "=>", reply.strip()[:120], flush=True)
    acc = ok / len(rows)
    print(f"on-device engine, real sentences: type {ok}/{len(rows)} = {acc:.3f}")
    if os.environ.get("CHECK_ONLY_LOADS") == "1":
        print("preflight: the bundle loads and answers; accuracy is not gated for the untrained base model")
        return
    if acc < 0.9:
        sys.exit("exported model is below 0.90 on real sentences: not publishing")


if __name__ == "__main__":
    main(sys.argv[1])
