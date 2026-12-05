#include "cpsat_solver.h"

#include <algorithm>
#include <chrono>
#include <cmath>

#ifdef HORIZON_WITH_ORTOOLS
#include "ortools/sat/cp_model.h"
#include "ortools/sat/cp_model.pb.h"
#include "ortools/sat/sat_parameters.pb.h"
#endif

namespace horizon {

#if !defined(HORIZON_WITH_ORTOOLS) && !defined(HORIZON_WITH_HIGHS)

bool exactSolverAvailable() { return false; }

WeekResult solveWeekBest(const WeekInput& input, const SolverConfig& config, int, ExactInfo* info) {
    WeekResult r = solveWeek(input, config);
    if (info) *info = ExactInfo{kExactNotRun, r.objective, r.objective, r.objective, 0};
    return r;
}

DayResult solveDayBest(const DayInput& input, const SolverConfig& config, int, ExactInfo* info) {
    DayResult r = solveDay(input, config);
    if (info) *info = ExactInfo{kExactNotRun, r.objective, r.objective, r.objective, 0};
    return r;
}

#elif defined(HORIZON_WITH_ORTOOLS)  // ------------------------------------------ OR-Tools

using operations_research::sat::BoolVar;
using operations_research::sat::CircuitConstraint;
using operations_research::sat::CpModelBuilder;
using operations_research::sat::CpSolverResponse;
using operations_research::sat::CpSolverStatus;
using operations_research::sat::IntVar;
using operations_research::sat::LinearExpr;
using operations_research::sat::SatParameters;
using operations_research::Domain;

bool exactSolverAvailable() { return true; }

namespace {

int elapsedMs(std::chrono::steady_clock::time_point t0) {
    return static_cast<int>(
        std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count());
}

SatParameters parameters(int timeLimitMs) {
    SatParameters p;
    p.set_max_time_in_seconds(std::max(0.2, timeLimitMs / 1000.0));
    p.set_num_workers(4);
    return p;
}

// Same windows as the built-in WeekModel (overdue => whole horizon, fixed days, prereq lower bounds).
void weekWindows(const WeekInput& in, std::vector<int>& lo, std::vector<int>& hi, std::vector<bool>& overdue) {
    const int n = static_cast<int>(in.items.size());
    const int days = static_cast<int>(in.capacity.size());
    lo.assign(n, 0);
    hi.assign(n, 0);
    overdue.assign(n, false);
    for (int i = 0; i < n; ++i) {
        const WeekItem& it = in.items[i];
        int l = std::max(0, it.earliestDay);
        int h = it.deadlineDay;
        if (h < 0) {
            overdue[i] = true;
            h = days - 1;
        }
        h = std::min(h, days - 1);
        if (it.fixedDay >= 0 && it.fixedDay < days) l = h = it.fixedDay;
        lo[i] = l;
        hi[i] = h;
    }
    for (int pass = 0; pass < n; ++pass) {
        bool changed = false;
        for (int i = 0; i < n; ++i) {
            const int p = in.items[i].prereq;
            if (p >= 0 && p < n && p != i && lo[p] > lo[i]) {
                lo[i] = lo[p];
                changed = true;
            }
        }
        if (!changed) break;
    }
}

}  // namespace

WeekResult solveWeekBest(const WeekInput& in, const SolverConfig& config, int timeLimitMs, ExactInfo* info) {
    const auto t0 = std::chrono::steady_clock::now();
    WeekResult heuristic = solveWeek(in, config);
    ExactInfo meta{kExactNoImprovement, heuristic.objective, heuristic.objective, heuristic.objective, 0};
    const int n = static_cast<int>(in.items.size());
    const int days = static_cast<int>(in.capacity.size());
    if (n == 0 || days == 0) {
        if (info) *info = meta;
        return heuristic;
    }
    const Weights& w = config.weights;
    std::vector<int> lo, hi;
    std::vector<bool> overdue;
    weekWindows(in, lo, hi, overdue);

    std::vector<int> active;
    for (int d = 0; d < days; ++d)
        if (in.capacity[d] >= kMinBalanceCapacity) active.push_back(d);
    const int na = static_cast<int>(active.size());
    // Scale so every objective coefficient is an integer (variance uses squared deviations).
    const double A = std::max(1, na * na) * 1e6;

    CpModelBuilder cp;
    std::vector<std::vector<BoolVar>> x(n, std::vector<BoolVar>(days));
    std::vector<std::vector<bool>> has(n, std::vector<bool>(days, false));
    std::vector<BoolVar> defer(n);
    LinearExpr objective;
    for (int i = 0; i < n; ++i) {
        const WeekItem& it = in.items[i];
        std::vector<BoolVar> row;
        for (int d = lo[i]; d <= hi[i] && d < days; ++d) {
            x[i][d] = cp.NewBoolVar();
            has[i][d] = true;
            row.push_back(x[i][d]);
        }
        defer[i] = cp.NewBoolVar();
        row.push_back(defer[i]);
        cp.AddExactlyOne(row);

        const double pw = priorityWeight(it.priority);
        const double value = pw * it.duration / 30.0 * (it.learning ? w.learning : w.priority) * (overdue[i] ? 1.5 : 1.0);
        const double urgency = w.urgency * pw * it.duration / 60.0 * (overdue[i] ? 4.0 : 1.0);
        const double stability = w.stability * it.duration / 30.0;
        for (int d = 0; d < days; ++d) {
            if (!has[i][d]) continue;
            double term = value - urgency * d / days;
            if (it.prevDay >= 0 && it.prevDay != d) term -= stability;
            objective += LinearExpr::Term(x[i][d], static_cast<int64_t>(std::llround(term * A)));
        }
        if (it.prevDay >= 0) objective += LinearExpr::Term(defer[i], -static_cast<int64_t>(std::llround(stability * A)));

        // Hint: start from the built-in plan.
        const int hd = heuristic.day[i];
        for (int d = 0; d < days; ++d)
            if (has[i][d]) cp.AddHint(x[i][d], hd == d);
        cp.AddHint(defer[i], hd == kNoDay);
    }
    auto dayExpr = [&](int i) {
        LinearExpr e;
        for (int d = 0; d < days; ++d)
            if (has[i][d]) e += LinearExpr::Term(x[i][d], d);
        return e;
    };
    for (int i = 0; i < n; ++i) {
        const int p = in.items[i].prereq;
        if (p < 0 || p >= n || p == i) continue;
        cp.AddImplication(defer[p], defer[i]);
        cp.AddLessOrEqual(dayExpr(p), dayExpr(i) + LinearExpr::Term(defer[i], days));
    }
    std::vector<LinearExpr> loads(days);
    for (int d = 0; d < days; ++d) {
        LinearExpr load, high;
        for (int i = 0; i < n; ++i) {
            if (!has[i][d]) continue;
            load += LinearExpr::Term(x[i][d], in.items[i].duration);
            if (in.items[i].load >= kHighLoad) high += LinearExpr::Term(x[i][d], in.items[i].duration);
        }
        cp.AddLessOrEqual(load, std::max(0, in.capacity[d]));
        const int hc = d < static_cast<int>(in.highLoadCap.size()) ? in.highLoadCap[d] : (1 << 28);
        cp.AddLessOrEqual(high, hc);
        loads[d] = load;
    }
    // Exact variance of utilisation over "active" days: e_d = floor(1000 load / cap).
    if (na > 0) {
        std::vector<IntVar> es;
        LinearExpr sumE;
        for (int d : active) {
            IntVar e = cp.NewIntVar(Domain(0, 1000));
            IntVar scaled = cp.NewIntVar(Domain(0, 1000LL * in.capacity[d]));
            cp.AddEquality(scaled, loads[d] * 1000);
            cp.AddDivisionEquality(e, scaled, in.capacity[d]);
            es.push_back(e);
            sumE += e;
        }
        const int64_t var = static_cast<int64_t>(std::llround(w.variance * kVarianceScale));
        for (const IntVar& e : es) {
            IntVar dev = cp.NewIntVar(Domain(-1000LL * na, 1000LL * na));
            cp.AddEquality(dev, LinearExpr::Term(e, na) - sumE);
            IntVar sq = cp.NewIntVar(Domain(0, 1000000LL * na * na));
            cp.AddMultiplicationEquality(sq, {dev, dev});
            objective += LinearExpr::Term(sq, -var);
        }
    }
    cp.Maximize(objective);

    const CpSolverResponse response = SolveWithParameters(cp.Build(), parameters(timeLimitMs));
    meta.millis = elapsedMs(t0);
    if (response.status() != CpSolverStatus::OPTIMAL && response.status() != CpSolverStatus::FEASIBLE) {
        if (info) *info = meta;
        return heuristic;
    }
    std::vector<int> plan(n, kNoDay);
    for (int i = 0; i < n; ++i)
        for (int d = 0; d < days; ++d)
            if (has[i][d] && SolutionBooleanValue(response, x[i][d])) plan[i] = d;
    meta.bound = response.best_objective_bound() / A;
    const bool optimal = response.status() == CpSolverStatus::OPTIMAL;
    if (!weekFeasible(in, plan)) {
        if (info) *info = meta;
        return heuristic;
    }
    WeekResult exact = evaluateWeek(in, config, plan);
    exact.iterations = heuristic.iterations;
    if (exact.objective > heuristic.objective + 1e-6) {
        meta.status = optimal ? kExactOptimal : kExactImproved;
        meta.objective = exact.objective;
        if (info) *info = meta;
        return exact;
    }
    // Built-in plan is at least as good; if CP-SAT proved optimality, so is ours.
    if (optimal && heuristic.objective >= exact.objective - 1e-6) meta.status = kExactOptimal;
    if (info) *info = meta;
    return heuristic;
}

DayResult solveDayBest(const DayInput& in, const SolverConfig& config, int timeLimitMs, ExactInfo* info) {
    const auto t0 = std::chrono::steady_clock::now();
    DayResult heuristic = solveDay(in, config);
    ExactInfo meta{kExactNoImprovement, heuristic.objective, heuristic.objective, heuristic.objective, 0};
    const int n = static_cast<int>(in.items.size());
    if (n == 0) {
        if (info) *info = meta;
        return heuristic;
    }
    const Weights& w = config.weights;
    constexpr double S = 1000.0;

    std::vector<char> blocked(kSlotsPerDay, 0), pinnedOcc(kSlotsPerDay, 0), pinnedCog(kSlotsPerDay, 0);
    for (const Interval& iv : in.blocked) {
        const int s = std::clamp(iv.start / kSlotMinutes, 0, kSlotsPerDay);
        const int e = std::clamp((iv.end + kSlotMinutes - 1) / kSlotMinutes, 0, kSlotsPerDay);
        for (int k = s; k < e; ++k) blocked[k] = 1;
    }
    std::vector<double> prefix(kMinutesPerDay + 1, 0.0);
    for (int m = 0; m < kMinutesPerDay; ++m) {
        const int h = m / 60;
        const int e = h < static_cast<int>(in.energy.size()) ? std::clamp(in.energy[h], 1, 10) : 5;
        prefix[m + 1] = prefix[m] + e;
    }
    const int nowSlot = std::clamp((in.nowMinute + kSlotMinutes - 1) / kSlotMinutes, 0, kSlotsPerDay);

    CpModelBuilder cp;
    LinearExpr objective;
    std::vector<std::vector<BoolVar>> cover(kSlotsPerDay), cogCover(kSlotsPerDay);
    struct Node {
        bool pinned;
        BoolVar present;
        LinearExpr startMinute;
        int category;
        std::vector<std::pair<int, BoolVar>> slots;
    };
    std::vector<Node> nodes(n);
    for (int i = 0; i < n; ++i) {
        const DayItem& it = in.items[i];
        const int L = std::max(1, (it.duration + kSlotMinutes - 1) / kSlotMinutes);
        const double pw = priorityWeight(it.priority);
        Node& node = nodes[i];
        node.category = it.category;
        if (it.pinnedStart >= 0) {
            node.pinned = true;
            const int s = std::min(it.pinnedStart, kMinutesPerDay - 1);
            const int e = std::min(kMinutesPerDay, s + it.duration);
            for (int k = s / kSlotMinutes; k < std::min(kSlotsPerDay, (s + it.duration + kSlotMinutes - 1) / kSlotMinutes); ++k) {
                pinnedOcc[k] = 1;
                if (it.load >= 2) pinnedCog[k] = 1;
            }
            const double c = w.energy * it.load * (prefix[e] - prefix[s]) / 60.0 -
                             w.urgency * pw * it.duration / 60.0 * (static_cast<double>(s) / kMinutesPerDay);
            objective += static_cast<int64_t>(std::llround(c * S));
            node.startMinute = LinearExpr(s);
            continue;
        }
        node.pinned = false;
        node.present = cp.NewBoolVar();
        LinearExpr sum;
        for (int k = nowSlot; k + L <= kSlotsPerDay; ++k) {
            bool free = true;
            for (int t = k; t < k + L; ++t)
                if (blocked[t]) free = false;
            if (!free) continue;
            const int s = k * kSlotMinutes;
            const int e = std::min(kMinutesPerDay, s + it.duration);
            double score = w.priority * pw * it.duration / 30.0 + w.energy * it.load * (prefix[e] - prefix[s]) / 60.0 -
                           w.urgency * pw * it.duration / 60.0 * (static_cast<double>(s) / kMinutesPerDay);
            if (it.prevStart >= 0) score -= w.stability * std::abs(s - it.prevStart) / 15.0;
            BoolVar b = cp.NewBoolVar();
            node.slots.emplace_back(k, b);
            sum += b;
            node.startMinute += LinearExpr::Term(b, s);
            objective += LinearExpr::Term(b, static_cast<int64_t>(std::llround(score * S)));
            for (int t = k; t < k + L; ++t) {
                cover[t].push_back(b);
                if (it.load >= 2) cogCover[t].push_back(b);
            }
            cp.AddHint(b, heuristic.start[i] == s);
        }
        cp.AddEquality(sum, node.present);
        cp.AddHint(node.present, heuristic.start[i] >= 0);
        if (it.prevStart >= 0) {
            objective += LinearExpr::Term(node.present, static_cast<int64_t>(std::llround(w.stability * it.duration / 15.0 * S)));
            objective += static_cast<int64_t>(-std::llround(w.stability * it.duration / 15.0 * S));
        }
    }
    // No overlap with each other or pinned blocks.
    for (int t = 0; t < kSlotsPerDay; ++t) {
        if (cover[t].empty()) continue;
        LinearExpr c;
        for (const BoolVar& b : cover[t]) c += b;
        cp.AddLessOrEqual(c, pinnedOcc[t] ? 0 : 1);
    }
    // Break rule (relaxed form): at most breakAfter minutes of focus work in any window of
    // breakAfter + breakLength minutes. Exact validation happens afterwards.
    const int win = std::max(2, (in.breakAfter + in.breakLength) / kSlotMinutes);
    const int maxCog = std::max(1, in.breakAfter / kSlotMinutes);
    for (int t0s = 0; t0s + win <= kSlotsPerDay; ++t0s) {
        LinearExpr c;
        int pinned = 0;
        bool any = false;
        for (int t = t0s; t < t0s + win; ++t) {
            pinned += pinnedCog[t];
            for (const BoolVar& b : cogCover[t]) {
                c += b;
                any = true;
            }
        }
        if (any) cp.AddLessOrEqual(c, std::max(maxCog, pinned) - pinned);
    }
    // Sequence through all blocks to count category switches.
    CircuitConstraint circuit = cp.AddCircuitConstraint();
    for (int a = 0; a < n; ++a) {
        if (!nodes[a].pinned) circuit.AddArc(a + 1, a + 1, nodes[a].present.Not());
        circuit.AddArc(0, a + 1, cp.NewBoolVar());
        circuit.AddArc(a + 1, 0, cp.NewBoolVar());
        for (int b = 0; b < n; ++b) {
            if (a == b) continue;
            BoolVar arc = cp.NewBoolVar();
            circuit.AddArc(a + 1, b + 1, arc);
            cp.AddGreaterOrEqual(nodes[b].startMinute, nodes[a].startMinute).OnlyEnforceIf(arc);
            if (nodes[a].category != nodes[b].category) {
                objective += LinearExpr::Term(arc, -static_cast<int64_t>(std::llround(w.context * S)));
            }
        }
    }
    cp.Maximize(objective);

    const CpSolverResponse response = SolveWithParameters(cp.Build(), parameters(timeLimitMs));
    meta.millis = elapsedMs(t0);
    if (response.status() != CpSolverStatus::OPTIMAL && response.status() != CpSolverStatus::FEASIBLE) {
        if (info) *info = meta;
        return heuristic;
    }
    std::vector<int> starts(n, -1);
    for (int i = 0; i < n; ++i) {
        if (nodes[i].pinned) {
            starts[i] = in.items[i].pinnedStart;
            continue;
        }
        for (const auto& [k, b] : nodes[i].slots)
            if (SolutionBooleanValue(response, b)) starts[i] = k * kSlotMinutes;
    }
    meta.bound = response.best_objective_bound() / S;
    bool valid = false;
    DayResult exact = evaluateDay(in, config, starts, &valid);
    exact.iterations = heuristic.iterations;
    const bool optimal = response.status() == CpSolverStatus::OPTIMAL;
    if (valid && exact.violations <= heuristic.violations && exact.objective > heuristic.objective + 1e-6) {
        meta.status = optimal ? kExactOptimal : kExactImproved;
        meta.objective = exact.objective;
        if (info) *info = meta;
        return exact;
    }
    if (info) *info = meta;
    return heuristic;
}

#endif  // exact backends (HiGHS lives in highs_solver.cpp)

}  // namespace horizon
