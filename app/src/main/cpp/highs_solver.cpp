// "Best plan" backend using the HiGHS MIP solver (MIT licence, no external dependencies).
//
// Week tier: exact model of the built-in objective; the quadratic "even week" term is replaced
// by a tight piecewise-linear outer approximation (tangents of x^2 every 0.05).
// Day tier: time-indexed MIP (5-minute slots) with energy, priority, lateness and stability;
// the break rule is added in relaxed window form and category switches are left to the final
// check. Every plan is re-scored with the built-in rules and only used if valid and better.
#if defined(HORIZON_WITH_HIGHS) && !defined(HORIZON_WITH_ORTOOLS)

#include <algorithm>
#include <chrono>
#include <cmath>
#include <utility>
#include <vector>

// HiGHS headers have unused parameters; keep our own code at -Werror without touching theirs.
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wunused-parameter"
#include "Highs.h"
#pragma GCC diagnostic pop
#include "cpsat_solver.h"

namespace horizon {

namespace {

int elapsedMs(std::chrono::steady_clock::time_point t0) {
    return static_cast<int>(
        std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count());
}

/** Small row-wise MIP builder on top of HighsLp. */
class Mip {
public:
    int addVar(double lower, double upper, bool integer, double cost) {
        lower_.push_back(lower);
        upper_.push_back(upper);
        cost_.push_back(cost);
        integrality_.push_back(integer ? HighsVarType::kInteger : HighsVarType::kContinuous);
        return static_cast<int>(cost_.size()) - 1;
    }
    int addBinary(double cost) { return addVar(0.0, 1.0, true, cost); }
    void addCost(int var, double cost) { cost_[var] += cost; }

    // HiGHS rejects repeated columns in a row, so equal indices are merged first.
    void addRow(double lower, double upper, std::vector<std::pair<int, double>> terms) {
        std::sort(terms.begin(), terms.end(), [](const auto& a, const auto& b) { return a.first < b.first; });
        rowLower_.push_back(lower);
        rowUpper_.push_back(upper);
        for (size_t k = 0; k < terms.size();) {
            const int v = terms[k].first;
            double c = 0.0;
            for (; k < terms.size() && terms[k].first == v; ++k) c += terms[k].second;
            if (c == 0.0) continue;
            index_.push_back(v);
            value_.push_back(c);
        }
        start_.push_back(static_cast<HighsInt>(index_.size()));
    }

    struct Result {
        bool hasSolution = false;
        bool optimal = false;
        double bound = 0.0;
        std::vector<double> values;
    };

    Result solve(double seconds, const std::vector<double>& hint) {
        HighsLp lp;
        lp.num_col_ = static_cast<HighsInt>(cost_.size());
        lp.num_row_ = static_cast<HighsInt>(rowLower_.size());
        lp.col_cost_ = cost_;
        lp.col_lower_ = lower_;
        lp.col_upper_ = upper_;
        lp.row_lower_ = rowLower_;
        lp.row_upper_ = rowUpper_;
        lp.integrality_ = integrality_;
        lp.sense_ = ObjSense::kMaximize;
        lp.a_matrix_.format_ = MatrixFormat::kRowwise;
        lp.a_matrix_.num_col_ = lp.num_col_;
        lp.a_matrix_.num_row_ = lp.num_row_;
        lp.a_matrix_.start_ = start_;
        lp.a_matrix_.index_ = index_;
        lp.a_matrix_.value_ = value_;

        Highs highs;
        highs.setOptionValue("output_flag", false);
        highs.setOptionValue("time_limit", std::max(0.2, seconds));
        highs.setOptionValue("mip_rel_gap", 1e-6);
        Result result;
        if (highs.passModel(lp) != HighsStatus::kOk) return result;
        if (hint.size() == cost_.size()) {
            HighsSolution start;
            start.col_value = hint;
            start.value_valid = true;
            highs.setSolution(start);
        }
        highs.run();
        const HighsInfo& info = highs.getInfo();
        result.optimal = highs.getModelStatus() == HighsModelStatus::kOptimal;
        result.hasSolution = info.primal_solution_status == kSolutionStatusFeasible;
        result.bound = info.mip_dual_bound;
        if (result.hasSolution) result.values = highs.getSolution().col_value;
        return result;
    }

    int size() const { return static_cast<int>(cost_.size()); }

private:
    std::vector<double> lower_, upper_, cost_;
    std::vector<HighsVarType> integrality_;
    std::vector<double> rowLower_, rowUpper_, value_;
    std::vector<HighsInt> start_{0}, index_;
};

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

bool exactSolverAvailable() { return true; }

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

    Mip mip;
    std::vector<std::vector<int>> x(n, std::vector<int>(days, -1));
    std::vector<int> defer(n);
    for (int i = 0; i < n; ++i) {
        const WeekItem& it = in.items[i];
        const double pw = priorityWeight(it.priority);
        const double value = pw * it.duration / 30.0 * (it.learning ? w.learning : w.priority) * (overdue[i] ? 1.5 : 1.0);
        const double urgency = w.urgency * pw * it.duration / 60.0 * (overdue[i] ? 4.0 : 1.0);
        const double stability = w.stability * it.duration / 30.0;
        std::vector<std::pair<int, double>> one;
        for (int d = lo[i]; d <= hi[i] && d < days; ++d) {
            double term = value - urgency * d / days;
            if (it.prevDay >= 0 && it.prevDay != d) term -= stability;
            x[i][d] = mip.addBinary(term);
            one.emplace_back(x[i][d], 1.0);
        }
        defer[i] = mip.addBinary(it.prevDay >= 0 ? -stability : 0.0);
        one.emplace_back(defer[i], 1.0);
        mip.addRow(1.0, 1.0, one);
    }
    for (int i = 0; i < n; ++i) {
        const int p = in.items[i].prereq;
        if (p < 0 || p >= n || p == i) continue;
        mip.addRow(-kHighsInf, 0.0, {{defer[p], 1.0}, {defer[i], -1.0}});  // p deferred => i deferred
        std::vector<std::pair<int, double>> order;  // day(p) <= day(i) + days * defer(i)
        for (int d = 0; d < days; ++d) {
            if (x[p][d] >= 0) order.emplace_back(x[p][d], d);
            if (x[i][d] >= 0) order.emplace_back(x[i][d], -d);
        }
        order.emplace_back(defer[i], -static_cast<double>(days));
        mip.addRow(-kHighsInf, 0.0, order);
    }
    for (int d = 0; d < days; ++d) {
        std::vector<std::pair<int, double>> load, high;
        for (int i = 0; i < n; ++i) {
            if (x[i][d] < 0) continue;
            load.emplace_back(x[i][d], in.items[i].duration);
            if (in.items[i].load >= kHighLoad) high.emplace_back(x[i][d], in.items[i].duration);
        }
        mip.addRow(-kHighsInf, std::max(0, in.capacity[d]), load);
        const int hc = d < static_cast<int>(in.highLoadCap.size()) ? in.highLoadCap[d] : (1 << 28);
        if (!high.empty()) mip.addRow(-kHighsInf, hc, high);
    }
    // Even week: sum over active days of (u_d - mean)^2, outer-approximated by tangents.
    std::vector<int> active;
    for (int d = 0; d < days; ++d)
        if (in.capacity[d] >= kMinBalanceCapacity) active.push_back(d);
    const int na = static_cast<int>(active.size());
    if (na > 1) {
        const double penalty = w.variance * kVarianceScale;
        for (int d : active) {
            const int sq = mip.addVar(0.0, 1.0, false, -penalty);
            // dev_d = u_d - mean as linear terms over x.
            std::vector<std::pair<int, double>> dev;
            for (int a : active) {
                for (int i = 0; i < n; ++i) {
                    if (x[i][a] < 0) continue;
                    double c = -static_cast<double>(in.items[i].duration) / (in.capacity[a] * na);
                    if (a == d) c += static_cast<double>(in.items[i].duration) / in.capacity[d];
                    dev.emplace_back(x[i][a], c);
                }
            }
            for (int k = -20; k <= 20; ++k) {
                const double t = k * 0.05;
                // sq >= 2 t dev - t^2   <=>   sq - 2t*dev >= -t^2
                std::vector<std::pair<int, double>> row = {{sq, 1.0}};
                for (const auto& [v, c] : dev) row.emplace_back(v, -2.0 * t * c);
                mip.addRow(-t * t, kHighsInf, row);
            }
        }
    }
    // Warm start from the built-in plan (deviation variables left free: HiGHS completes them).
    std::vector<double> hint;
    {
        hint.assign(mip.size(), 0.0);
        for (int i = 0; i < n; ++i) {
            const int hd = heuristic.day[i];
            if (hd >= 0 && x[i][hd] >= 0) hint[x[i][hd]] = 1.0;
            else hint[defer[i]] = 1.0;
        }
        // Squared-deviation variables: set to the exact value of the hint plan (feasible, >= tangents).
        if (na > 1) {
            std::vector<double> u(days, 0.0);
            double mean = 0.0;
            for (int d : active) {
                for (int i = 0; i < n; ++i)
                    if (heuristic.day[i] == d) u[d] += static_cast<double>(in.items[i].duration) / in.capacity[d];
                mean += u[d];
            }
            mean /= na;
            int var = mip.size() - na;
            for (int d : active) hint[var++] = (u[d] - mean) * (u[d] - mean);
        }
    }
    const Mip::Result r = mip.solve(timeLimitMs / 1000.0, hint);
    meta.millis = elapsedMs(t0);
    if (!r.hasSolution) {
        if (info) *info = meta;
        return heuristic;
    }
    std::vector<int> plan(n, kNoDay);
    for (int i = 0; i < n; ++i)
        for (int d = 0; d < days; ++d)
            if (x[i][d] >= 0 && r.values[x[i][d]] > 0.5) plan[i] = d;
    meta.bound = r.bound;
    if (!weekFeasible(in, plan)) {
        if (info) *info = meta;
        return heuristic;
    }
    WeekResult exact = evaluateWeek(in, config, plan);
    exact.iterations = heuristic.iterations;
    // The tangent approximation never overestimates the true penalty, so the MIP bound stays a
    // valid upper bound up to the 0.05 grid; treat "optimal" as proven within that tolerance.
    if (exact.objective > heuristic.objective + 1e-6) {
        meta.status = r.optimal ? kExactOptimal : kExactImproved;
        meta.objective = exact.objective;
        if (info) *info = meta;
        return exact;
    }
    if (r.optimal) meta.status = kExactOptimal;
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
    for (const DayItem& it : in.items) {
        if (it.pinnedStart < 0) continue;
        const int s = std::min(it.pinnedStart, kMinutesPerDay - 1);
        for (int k = s / kSlotMinutes; k < std::min(kSlotsPerDay, (s + it.duration + kSlotMinutes - 1) / kSlotMinutes); ++k) {
            pinnedOcc[k] = 1;
            if (it.load >= 2) pinnedCog[k] = 1;
        }
    }

    Mip mip;
    std::vector<std::vector<std::pair<int, int>>> slotsOf(n);  // (slot, var)
    std::vector<std::vector<int>> cover(kSlotsPerDay), cogCover(kSlotsPerDay);
    std::vector<double> hint;
    for (int i = 0; i < n; ++i) {
        const DayItem& it = in.items[i];
        if (it.pinnedStart >= 0) continue;
        const int L = std::max(1, (it.duration + kSlotMinutes - 1) / kSlotMinutes);
        const double pw = priorityWeight(it.priority);
        // Unplaced with a previous start costs stability; model as constant minus "present" bonus.
        const double unplacedCost = it.prevStart >= 0 ? w.stability * it.duration / 15.0 : 0.0;
        std::vector<std::pair<int, double>> one;
        for (int k = nowSlot; k + L <= kSlotsPerDay; ++k) {
            bool free = true;
            for (int t = k; t < k + L; ++t)
                if (blocked[t] || pinnedOcc[t]) free = false;
            if (!free) continue;
            const int s = k * kSlotMinutes;
            const int e = std::min(kMinutesPerDay, s + it.duration);
            double score = w.priority * pw * it.duration / 30.0 + w.energy * it.load * (prefix[e] - prefix[s]) / 60.0 -
                           w.urgency * pw * it.duration / 60.0 * (static_cast<double>(s) / kMinutesPerDay);
            score -= todayDelayCost(w.urgency, pw, it.duration, s, in.nowMinute);
            score -= moveCost(w.stability, s, it.prevStart, in.nowMinute);
            const int v = mip.addBinary(score + unplacedCost);
            slotsOf[i].emplace_back(k, v);
            one.emplace_back(v, 1.0);
            for (int t = k; t < k + L; ++t) {
                cover[t].push_back(v);
                if (it.load >= 2) cogCover[t].push_back(v);
            }
        }
        if (!one.empty()) mip.addRow(0.0, 1.0, one);
    }
    for (int t = 0; t < kSlotsPerDay; ++t) {
        if (cover[t].size() < 2) continue;
        std::vector<std::pair<int, double>> row;
        for (int v : cover[t]) row.emplace_back(v, 1.0);
        mip.addRow(-kHighsInf, 1.0, row);
    }
    // Relaxed break rule: at most breakAfter minutes of focus work in any breakAfter+breakLength window.
    const int win = std::max(2, (in.breakAfter + in.breakLength) / kSlotMinutes);
    const int maxCog = std::max(1, in.breakAfter / kSlotMinutes);
    for (int s0 = 0; s0 + win <= kSlotsPerDay; ++s0) {
        std::vector<std::pair<int, double>> row;
        int pinned = 0;
        for (int t = s0; t < s0 + win; ++t) {
            pinned += pinnedCog[t];
            for (int v : cogCover[t]) row.emplace_back(v, 1.0);
        }
        if (row.empty()) continue;
        mip.addRow(-kHighsInf, std::max(maxCog, pinned) - pinned, row);
    }
    hint.assign(mip.size(), 0.0);
    for (int i = 0; i < n; ++i)
        for (const auto& [k, v] : slotsOf[i])
            if (heuristic.start[i] == k * kSlotMinutes) hint[v] = 1.0;

    const Mip::Result r = mip.solve(timeLimitMs / 1000.0, hint);
    meta.millis = elapsedMs(t0);
    if (!r.hasSolution) {
        if (info) *info = meta;
        return heuristic;
    }
    std::vector<int> starts(n, -1);
    for (int i = 0; i < n; ++i) {
        if (in.items[i].pinnedStart >= 0) {
            starts[i] = in.items[i].pinnedStart;
            continue;
        }
        for (const auto& [k, v] : slotsOf[i])
            if (r.values[v] > 0.5) starts[i] = k * kSlotMinutes;
    }
    bool valid = false;
    DayResult exact = evaluateDay(in, config, starts, &valid);
    if (valid) exact = splitToFillGaps(in, config, exact);  // same gap-filling as the fast plan
    exact.iterations = heuristic.iterations;
    meta.bound = exact.objective;  // the MIP ignores switch penalties, so its bound is not comparable
    if (valid && exact.violations <= heuristic.violations && exact.objective > heuristic.objective + 1e-6) {
        meta.status = kExactImproved;
        meta.objective = exact.objective;
        if (info) *info = meta;
        return exact;
    }
    if (info) *info = meta;
    return heuristic;
}

}  // namespace horizon

#endif  // HORIZON_WITH_HIGHS
