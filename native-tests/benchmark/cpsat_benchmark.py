#!/usr/bin/env python3
"""
Compare HorizonPlan's solver (simulated annealing + greedy repair, C++) with Google OR-Tools CP-SAT
on the SAME problems and the SAME objective.

  pip install ortools
  cmake --build build/native-tests --target solver_cli
  python3 native-tests/benchmark/cpsat_benchmark.py build/native-tests/solver_cli [--seconds 20]

Week tier: CP-SAT model is exact (same constraints and objective, incl. the variance term),
so "gap" is the true distance from the proven optimum.
Day tier: CP-SAT model omits the 90-minute break rule (hard to state compactly), so it is a
RELAXATION: its value is an upper bound and the reported gap is a worst case.
"""
import argparse
import random
import statistics
import subprocess
import sys
import time

from ortools.sat.python import cp_model

W = dict(priority=10, learning=8, variance=60, energy=3, context=12, stability=2, urgency=2)
PW = {1: 1, 2: 2, 3: 4, 4: 7, 5: 11}
VAR_SCALE = 2.0        # must match solver.cpp kVarianceScale
MIN_BALANCE_CAP = 120  # must match solver.cpp kMinBalanceCapacity
SLOT = 5
SLOTS = 288


def params(now=0, iters=12000):
    return [20261205, iters, 0, W["priority"], W["learning"], W["variance"], W["energy"],
            W["context"], W["stability"], W["urgency"], 90, 10, now, 0, 3, -1]


def run_cli(cli, mode, arrays):
    text = mode + "\n" + "\n".join(f"{len(a)} " + " ".join(map(str, a)) for a in arrays) + "\n"
    t0 = time.perf_counter()
    out = subprocess.run([cli], input=text, capture_output=True, text=True, check=True).stdout
    return list(map(int, out.split())), (time.perf_counter() - t0) * 1000


# ============================================================================ week tier
def week_windows(items, days):
    lo, hi, overdue = [], [], []
    for it in items:
        l = max(0, it["earliest"])
        h = it["deadline"]
        od = h < 0
        h = days - 1 if od else min(h, days - 1)
        lo.append(l); hi.append(h); overdue.append(od)
    for _ in range(len(items)):
        for i, it in enumerate(items):
            p = it["prereq"]
            if p >= 0 and lo[p] > lo[i]:
                lo[i] = lo[p]
    return lo, hi, overdue


def week_objective(items, cap, assign):
    days = len(cap)
    lo, hi, overdue = week_windows(items, days)
    total = 0.0
    for i, it in enumerate(items):
        d = assign[i]
        pw = PW[it["priority"]]
        if d < 0:
            if it["prev"] >= 0:
                total -= W["stability"] * it["dur"] / 30
            continue
        value = pw * it["dur"] / 30 * (W["learning"] if it["learning"] else W["priority"]) * (1.5 if overdue[i] else 1)
        urg = W["urgency"] * pw * it["dur"] / 60 * (4 if overdue[i] else 1)
        total += value - urg * d / days
        if it["prev"] >= 0 and it["prev"] != d:
            total -= W["stability"] * it["dur"] / 30
    loads = [0] * days
    for i, d in enumerate(assign):
        if d >= 0:
            loads[d] += items[i]["dur"]
    us = [loads[d] / cap[d] for d in range(days) if cap[d] >= MIN_BALANCE_CAP]
    if us:
        m = sum(us) / len(us)
        total -= W["variance"] * sum((u - m) ** 2 for u in us) * VAR_SCALE
    return total


def week_feasible(items, cap, high, assign):
    days = len(cap)
    lo, hi, _ = week_windows(items, days)
    load = [0] * days; hl = [0] * days
    for i, d in enumerate(assign):
        it = items[i]
        if d < 0:
            continue
        if not (lo[i] <= d <= hi[i]):
            return False
        load[d] += it["dur"]
        if it["load"] >= 3:
            hl[d] += it["dur"]
        p = it["prereq"]
        if p >= 0 and (assign[p] < 0 or assign[p] > d):
            return False
    return all(load[d] <= cap[d] and hl[d] <= high[d] for d in range(days))


def week_cpsat(items, cap, high, seconds):
    days = len(cap)
    lo, hi, overdue = week_windows(items, days)
    active = [d for d in range(days) if cap[d] >= MIN_BALANCE_CAP]
    n = len(active)
    A = n * n * 10**6  # scale so the variance term has integer coefficients
    m = cp_model.CpModel()
    x = {}
    defer = []
    for i, it in enumerate(items):
        row = []
        for d in range(days):
            if lo[i] <= d <= hi[i]:
                x[i, d] = m.NewBoolVar(f"x{i}_{d}")
                row.append(x[i, d])
        y = m.NewBoolVar(f"defer{i}")
        defer.append(y)
        m.AddExactlyOne(row + [y])
    def day_expr(i):
        return sum(d * x[i, d] for d in range(days) if (i, d) in x)
    for i, it in enumerate(items):
        p = it["prereq"]
        if p >= 0:
            m.AddImplication(defer[p], defer[i])
            m.Add(day_expr(p) <= day_expr(i) + days * defer[i])
    loads = []
    for d in range(days):
        load = sum(items[i]["dur"] * x[i, d] for i in range(len(items)) if (i, d) in x)
        m.Add(load <= cap[d])
        m.Add(sum(items[i]["dur"] * x[i, d] for i in range(len(items)) if (i, d) in x and items[i]["load"] >= 3) <= high[d])
        loads.append(load)
    obj = []
    for i, it in enumerate(items):
        pw = PW[it["priority"]]
        value = pw * it["dur"] / 30 * (W["learning"] if it["learning"] else W["priority"]) * (1.5 if overdue[i] else 1)
        urg = W["urgency"] * pw * it["dur"] / 60 * (4 if overdue[i] else 1)
        stab = W["stability"] * it["dur"] / 30
        for d in range(days):
            if (i, d) in x:
                term = value - urg * d / days - (stab if it["prev"] >= 0 and it["prev"] != d else 0)
                obj.append(round(term * A) * x[i, d])
        if it["prev"] >= 0:
            obj.append(round(-stab * A) * defer[i])
    # Variance of utilisation, exactly: e_d = floor(1000*load/cap), s_d = n*e_d - sum(e).
    es = []
    for d in active:
        e = m.NewIntVar(0, 1000, f"e{d}")
        scaled = m.NewIntVar(0, 1000 * cap[d], f"s{d}")
        m.Add(scaled == 1000 * loads[d])
        m.AddDivisionEquality(e, scaled, cap[d])
        es.append(e)
    total_e = sum(es)
    for k, e in enumerate(es):
        dev = m.NewIntVar(-1000 * n, 1000 * n, f"dev{k}")
        m.Add(dev == n * e - total_e)
        sq = m.NewIntVar(0, (1000 * n) ** 2, f"sq{k}")
        m.AddMultiplicationEquality(sq, [dev, dev])
        # penalty = W_var * VAR_SCALE * sum((dev/(1000 n))^2) ; times A = n^2 1e6  ->  W_var*VAR_SCALE*sq
        obj.append(-int(W["variance"] * VAR_SCALE) * sq)
    m.Maximize(sum(obj))
    solver = cp_model.CpSolver()
    solver.parameters.max_time_in_seconds = seconds
    solver.parameters.num_workers = 8
    t0 = time.perf_counter()
    status = solver.Solve(m)
    ms = (time.perf_counter() - t0) * 1000
    assign = []
    for i in range(len(items)):
        d = next((d for d in range(days) if (i, d) in x and solver.Value(x[i, d])), -1)
        assign.append(d)
    bound = solver.BestObjectiveBound() / A
    return assign, ms, solver.StatusName(status), bound


def gen_week(rng, kind):
    days = 7
    # Capacity after sleep, meals, work hours and five prayer blocks (35 min each).
    base = {"normal": (420, 540), "busy": (300, 420), "complex": (180, 330)}[kind]
    cap = [rng.randint(*base) // 5 * 5 for _ in range(days)]
    if kind != "normal":
        cap[rng.randrange(days)] = rng.choice([0, 60, 90])  # e.g. travel / family day
    high = [240] * days
    n_tasks = {"normal": 18, "busy": 35, "complex": 60}[kind]
    items = []
    for _ in range(n_tasks):
        dur = rng.choice([15, 30, 45, 60, 60, 90])
        items.append(dict(dur=dur, priority=rng.randint(1, 5), load=rng.randint(1, 3), earliest=0,
                          deadline=rng.choice([-1, 0, 1, 2, 3, 4, 5, 6, 8, 10] if kind == "complex" else [1, 2, 3, 4, 5, 6, 8]),
                          prereq=-1, learning=False, prev=-1))
    # Long tasks split into chained chunks; learning goals as session chains.
    for _ in range({"normal": 2, "busy": 4, "complex": 7}[kind]):
        start = len(items)
        is_learning = rng.random() < 0.6
        for k in range(rng.randint(3, 5)):
            items.append(dict(dur=45 if is_learning else 90, priority=rng.randint(2, 5), load=3, earliest=0,
                              deadline=6 if is_learning else rng.randint(3, 8), prereq=start + k - 1 if k else -1,
                              learning=is_learning, prev=-1))
    if kind == "complex":  # warm start from a perturbed previous plan
        for it in items:
            if rng.random() < 0.5:
                it["prev"] = rng.randrange(days)
    return cap, high, items


def week_flat(items):
    out = []
    for i, it in enumerate(items):
        out += [i, it["dur"], it["priority"], it["load"], 0, it["earliest"], it["deadline"], it["prereq"],
                1 if it["learning"] else 0, it["prev"], -1]
    return out


# ============================================================================ day tier
def energy_table():
    e = [1, 1, 1, 1, 1, 2, 4, 6, 8, 9, 9, 9, 7, 5, 3, 3, 5, 6, 6, 5, 4, 3, 2, 1]
    prefix = [0] * 1441
    for mnt in range(1440):
        prefix[mnt + 1] = prefix[mnt] + e[mnt // 60]
    return e, prefix


def day_objective(items, starts, prefix):
    total = 0.0
    placed = []
    for it, s in zip(items, starts):
        pw = PW[it["priority"]]
        if s < 0:
            if it["prev"] >= 0:
                total -= W["stability"] * it["dur"] / 15
            continue
        e = min(1440, s + it["dur"])
        if it["pinned"] < 0:
            total += W["priority"] * pw * it["dur"] / 30
        total += W["energy"] * it["load"] * (prefix[e] - prefix[s]) / 60
        total -= W["urgency"] * pw * it["dur"] / 60 * (s / 1440)
        if it["pinned"] < 0 and it["prev"] >= 0:
            total -= W["stability"] * abs(s - it["prev"]) / 15
        placed.append((s, e, it["cat"]))
    placed.sort()
    total -= W["context"] * sum(1 for a, b in zip(placed, placed[1:]) if a[2] != b[2])
    return total


def break_violations(items, starts, after=90, length=10):
    """Same rule as solver.cpp countViolations: cognitive runs (load>=2, gaps<10) over 90 min
    must be a single block, and a run of >=90 min must be followed by 10 free minutes."""
    blocks = sorted((s, min(1440, s + it["dur"]), it["load"]) for it, s in zip(items, starts) if s >= 0)
    v = 0
    k = 0
    while k < len(blocks):
        if blocks[k][2] < 2:
            k += 1
            continue
        run = blocks[k][1] - blocks[k][0]; end = blocks[k][1]; count = 1; j = k + 1
        while j < len(blocks):
            if blocks[j][2] < 2:
                j += 1
                continue
            if blocks[j][0] - end >= length:
                break
            run += blocks[j][1] - blocks[j][0]; end = max(end, blocks[j][1]); count += 1; j += 1
        if run > after and count > 1:
            v += 1
        if run >= after and any(b[2] < 2 and b[0] < end + length and b[1] > end for b in blocks):
            v += 1
        k = j
    return v


def day_cpsat(items, blocked, now, prefix, seconds):
    blocked_slot = [False] * SLOTS
    for s, e in blocked:
        for k in range(s // SLOT, min(SLOTS, -(-e // SLOT))):
            blocked_slot[k] = True
    now_slot = -(-now // SLOT)
    m = cp_model.CpModel()
    S = 1000
    nodes = []  # (index, presence literal, start-slot expression, length in slots, category)
    obj = []
    occ = [[] for _ in range(SLOTS)]
    pinned_occ = [False] * SLOTS
    for i, it in enumerate(items):
        L = max(1, -(-it["dur"] // SLOT))
        pw = PW[it["priority"]]
        if it["pinned"] >= 0:
            s = it["pinned"]
            for k in range(s // SLOT, min(SLOTS, -(-(s + it["dur"]) // SLOT))):
                pinned_occ[k] = True
            e = min(1440, s + it["dur"])
            const = W["energy"] * it["load"] * (prefix[e] - prefix[s]) / 60 - W["urgency"] * pw * it["dur"] / 60 * (s / 1440)
            obj.append(round(const * S))
            nodes.append((i, True, s // SLOT, L, it["cat"]))
            continue
        allowed = [k for k in range(now_slot, SLOTS - L + 1) if not any(blocked_slot[k:k + L])]
        bs = {}
        for k in allowed:
            s = k * SLOT
            e = min(1440, s + it["dur"])
            score = (W["priority"] * pw * it["dur"] / 30 + W["energy"] * it["load"] * (prefix[e] - prefix[s]) / 60
                     - W["urgency"] * pw * it["dur"] / 60 * (s / 1440)
                     - (W["stability"] * abs(s - it["prev"]) / 15 if it["prev"] >= 0 else 0))
            bs[k] = m.NewBoolVar(f"b{i}_{k}")
            obj.append(round(score * S) * bs[k])
            for t in range(k, k + L):
                occ[t].append(bs[k])
        present = m.NewBoolVar(f"p{i}")
        m.Add(sum(bs.values()) == present)
        if it["prev"] >= 0:
            obj.append(round(-W["stability"] * it["dur"] / 15 * S) * present.Not())
        start = m.NewIntVar(0, SLOTS, f"st{i}")
        m.Add(start == sum(k * b for k, b in bs.items()))
        nodes.append((i, present, start, L, it["cat"]))
    for t in range(SLOTS):
        if occ[t]:
            m.Add(sum(occ[t]) <= (0 if pinned_occ[t] else 1))
    # Sequence (for context switches) via a circuit through all present blocks.
    arcs = []
    lits = {}
    N = len(nodes)
    for a in range(N):
        ia, pa, sa, la, ca = nodes[a]
        if pa is not True:
            arcs.append((a + 1, a + 1, pa.Not()))
        start_lit = m.NewBoolVar(f"d0_{a}"); end_lit = m.NewBoolVar(f"d{a}_0")
        arcs += [(0, a + 1, start_lit), (a + 1, 0, end_lit)]
        for b in range(N):
            if a == b:
                continue
            ib, pb, sb, lb, cb = nodes[b]
            lit = m.NewBoolVar(f"a{a}_{b}")
            arcs.append((a + 1, b + 1, lit))
            m.Add(sb >= sa + la).OnlyEnforceIf(lit)
            if ca != cb:
                obj.append(-W["context"] * S * lit)
            lits[a, b] = lit
    if N:
        m.AddCircuit(arcs)
    m.Maximize(sum(obj))
    solver = cp_model.CpSolver()
    solver.parameters.max_time_in_seconds = seconds
    solver.parameters.num_workers = 8
    t0 = time.perf_counter()
    status = solver.Solve(m)
    ms = (time.perf_counter() - t0) * 1000
    starts = []
    for (i, p, st, L, c) in nodes:
        if p is True:
            starts.append(items[i]["pinned"])
        else:
            starts.append(solver.Value(st) * SLOT if solver.Value(p) else -1)
    order = {nodes[k][0]: starts[k] for k in range(N)}
    return [order[i] for i in range(len(items))], ms, solver.StatusName(status), solver.BestObjectiveBound() / S


def gen_day(rng, kind):
    blocked = [(0, 7 * 60), (23 * 60 + 30, 1440), (13 * 60, 13 * 60 + 45), (19 * 60 + 30, 20 * 60 + 15)]
    for t in [4 * 60 + 50, 11 * 60 + 45, 14 * 60 + 40, 16 * 60 + 58, 18 * 60 + 18]:  # Cairo-like prayer blocks
        blocked.append((t - 10, t + 25))
    if kind != "normal":
        blocked += [(10 * 60, 10 * 60 + 15), (15 * 60, 17 * 60)]  # stand-up, client calls
    n = {"normal": 6, "busy": 10, "complex": 14}[kind]
    items = []
    for i in range(n):
        items.append(dict(dur=rng.choice([15, 30, 30, 45, 60, 90]), priority=rng.randint(1, 5), load=rng.randint(1, 3),
                          cat=rng.randrange(6), pinned=-1, prev=-1))
    if kind == "complex":
        items[0]["pinned"] = 21 * 60
        for it in items[1:]:
            if rng.random() < 0.5:
                it["prev"] = rng.randrange(8 * 60, 22 * 60) // 5 * 5
    now = 7 * 60 if kind != "complex" else 9 * 60 + 2
    return items, blocked, now


def day_flat(items):
    out = []
    for i, it in enumerate(items):
        out += [i, it["dur"], it["priority"], it["load"], it["cat"], it["pinned"], it["prev"]]
    return out


# ============================================================================ main
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("cli")
    ap.add_argument("--seconds", type=float, default=20.0)
    ap.add_argument("--runs", type=int, default=4)
    args = ap.parse_args()
    _, prefix = energy_table()
    rows = []
    for tier in ["week", "day"]:
        for kind in ["normal", "busy", "complex"]:
            for r in range(args.runs):
                rng = random.Random(f"{tier}-{kind}-{r}")
                if tier == "week":
                    cap, high, items = gen_week(rng, kind)
                    out, h_ms = run_cli(args.cli, "week", [params(), cap, high, week_flat(items)])
                    n = out[1]
                    assign = [out[9 + 3 * i] for i in range(n)]
                    assert week_feasible(items, cap, high, assign), "heuristic plan infeasible"
                    h_obj = week_objective(items, cap, assign)
                    c_assign, c_ms, status, bound = week_cpsat(items, cap, high, args.seconds)
                    assert week_feasible(items, cap, high, c_assign), "cp-sat plan infeasible"
                    c_obj = week_objective(items, cap, c_assign)
                    size = len(items)
                    h_sched = sum(1 for d in assign if d >= 0); c_sched = sum(1 for d in c_assign if d >= 0)
                    extra = f"{h_sched}/{c_sched} items"
                else:
                    items, blocked, now = gen_day(rng, kind)
                    out, h_ms = run_cli(args.cli, "day", [params(now), energy_table()[0], [v for b in blocked for v in b], day_flat(items)])
                    n = out[1]
                    starts = [out[5 + 3 * i] for i in range(n)]
                    h_obj = day_objective(items, starts, prefix)
                    c_starts, c_ms, status, bound = day_cpsat(items, blocked, now, prefix, args.seconds)
                    c_obj = day_objective(items, c_starts, prefix)
                    size = len(items)
                    extra = (f"{sum(s >= 0 for s in starts)}/{sum(s >= 0 for s in c_starts)} items, "
                             f"break-rule violations app {break_violations(items, starts)} / CP-SAT {break_violations(items, c_starts)}")
                ref = max(c_obj, bound) if status == "OPTIMAL" else bound
                gap = (ref - h_obj) / abs(ref) * 100 if ref else 0.0
                rows.append((tier, kind, r, size, h_obj, h_ms, c_obj, c_ms, status, gap, extra))
                print(f"{tier:4} {kind:7} #{r} n={size:3} | app {h_obj:9.1f} in {h_ms:6.1f} ms | "
                      f"CP-SAT {c_obj:9.1f} ({status}) in {c_ms:8.0f} ms | gap {gap:5.2f}% | placed {extra}", flush=True)
    print("\nSUMMARY (gap = how far the app's plan is below CP-SAT's optimum / bound)")
    for tier in ["week", "day"]:
        for kind in ["normal", "busy", "complex"]:
            sel = [r for r in rows if r[0] == tier and r[1] == kind]
            print(f"{tier:4} {kind:7}: mean gap {statistics.mean(r[9] for r in sel):5.2f}%  max {max(r[9] for r in sel):5.2f}%  "
                  f"app {statistics.mean(r[5] for r in sel):6.1f} ms  CP-SAT {statistics.mean(r[7] for r in sel):8.0f} ms  "
                  f"optimal proven {sum(r[8] == 'OPTIMAL' for r in sel)}/{len(sel)}")


if __name__ == "__main__":
    sys.exit(main())
