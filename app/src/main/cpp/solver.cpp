#include "solver.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <numeric>

namespace horizon {

int priorityWeight(int priority) {
    static constexpr int kWeights[] = {1, 2, 4, 7, 11};
    const int p = std::clamp(priority, 1, 5);
    return kWeights[p - 1];
}

namespace {

using Clock = std::chrono::steady_clock;

class TimeBudget {
public:
    explicit TimeBudget(int micros) : start_(Clock::now()), micros_(micros) {}
    bool expired() const {
        if (micros_ <= 0) return false;
        const auto elapsed =
            std::chrono::duration_cast<std::chrono::microseconds>(Clock::now() - start_).count();
        return elapsed >= micros_;
    }

private:
    Clock::time_point start_;
    int micros_;
};

double temperatureAt(double t0, int iteration, int maxIterations) {
    // Geometric cooling from t0 to t0 / 1000.
    const double progress = maxIterations > 0 ? static_cast<double>(iteration) / maxIterations : 1.0;
    return t0 * std::pow(1e-3, progress);
}

bool accept(double delta, double temperature, Rng& rng) {
    if (delta >= 0.0) return true;
    if (temperature <= 1e-9) return false;
    return rng.unit() < std::exp(delta / temperature);
}

// =====================================================================================
// Tier 1 - weekly macro allocation
// =====================================================================================
class WeekModel {
public:
    WeekModel(const WeekInput& in, const Weights& w)
        : in_(in), w_(w), days_(static_cast<int>(in.capacity.size())),
          n_(static_cast<int>(in.items.size())) {
        lo_.resize(n_);
        hi_.resize(n_);
        overdue_.assign(n_, false);
        value_.resize(n_);
        dependents_.assign(n_, {});
        day_.assign(n_, kNoDay);
        dayMinutes_.assign(days_, 0);
        dayHigh_.assign(days_, 0);
        highCap_.resize(days_);
        for (int d = 0; d < days_; ++d) {
            highCap_[d] = d < static_cast<int>(in.highLoadCap.size()) ? in.highLoadCap[d] : 1 << 28;
        }
        for (int i = 0; i < n_; ++i) {
            const WeekItem& it = in.items[i];
            int lo = std::max(0, it.earliestDay);
            int hi = it.deadlineDay;
            if (hi < 0) {  // overdue: do it as soon as possible, anywhere in the horizon
                overdue_[i] = true;
                hi = days_ - 1;
            }
            hi = std::min(hi, days_ - 1);
            if (it.fixedDay >= 0 && it.fixedDay < days_) lo = hi = it.fixedDay;
            lo_[i] = lo;
            hi_[i] = hi;
            const double base = static_cast<double>(priorityWeight(it.priority)) * it.duration / 30.0;
            value_[i] = base * (it.learning ? w.learning : w.priority) * (overdue_[i] ? 1.5 : 1.0);
            if (it.prereq >= 0 && it.prereq < n_ && it.prereq != i) dependents_[it.prereq].push_back(i);
        }
        // Propagate prerequisite lower bounds along chains (bounded, cycle safe).
        for (int pass = 0; pass < n_; ++pass) {
            bool changed = false;
            for (int i = 0; i < n_; ++i) {
                const int p = prereqOf(i);
                if (p >= 0 && lo_[p] > lo_[i]) {
                    lo_[i] = lo_[p];
                    changed = true;
                }
            }
            if (!changed) break;
        }
    }

    int days() const { return days_; }
    int size() const { return n_; }
    int lo(int i) const { return lo_[i]; }
    int hi(int i) const { return hi_[i]; }
    bool windowEmpty(int i) const { return lo_[i] > hi_[i]; }
    bool fixed(int i) const { return in_.items[i].fixedDay >= 0; }
    double value(int i) const { return value_[i]; }
    int prereqOf(int i) const {
        const int p = in_.items[i].prereq;
        return (p >= 0 && p < n_ && p != i) ? p : -1;
    }
    const std::vector<int>& dependents(int i) const { return dependents_[i]; }
    const WeekItem& item(int i) const { return in_.items[i]; }
    int dayOf(int i) const { return day_[i]; }
    const std::vector<int>& days_of() const { return day_; }
    int capacity(int d) const { return in_.capacity[d]; }
    int highCap(int d) const { return highCap_[d]; }
    int dayMinutes(int d) const { return dayMinutes_[d]; }
    int dayHigh(int d) const { return dayHigh_[d]; }

    // Contribution of item i if placed on day d (d == kNoDay means deferred).
    double itemTerm(int i, int d) const {
        const WeekItem& it = in_.items[i];
        if (d == kNoDay) {
            return it.prevDay >= 0 ? -w_.stability * it.duration / 30.0 : 0.0;
        }
        double term = value_[i];
        const double urgency = w_.urgency * priorityWeight(it.priority) * it.duration / 60.0 *
                               (overdue_[i] ? 4.0 : 1.0);
        term -= urgency * static_cast<double>(d) / std::max(1, days_);
        if (it.prevDay >= 0 && it.prevDay != d) term -= w_.stability * it.duration / 30.0;
        return term;
    }

    double variancePenalty() const {
        int count = 0;
        double sum = 0.0;
        for (int d = 0; d < days_; ++d) {
            if (in_.capacity[d] < kMinBalanceCapacity) continue;
            sum += static_cast<double>(dayMinutes_[d]) / in_.capacity[d];
            ++count;
        }
        if (count == 0) return 0.0;
        const double mean = sum / count;
        double var = 0.0;
        for (int d = 0; d < days_; ++d) {
            if (in_.capacity[d] < kMinBalanceCapacity) continue;
            const double u = static_cast<double>(dayMinutes_[d]) / in_.capacity[d] - mean;
            var += u * u;
        }
        return w_.variance * var * kVarianceScale;
    }

    double objective() const {
        double total = 0.0;
        for (int i = 0; i < n_; ++i) total += itemTerm(i, day_[i]);
        return total - variancePenalty();
    }

    void set(int i, int d) {
        const WeekItem& it = in_.items[i];
        if (day_[i] != kNoDay) {
            dayMinutes_[day_[i]] -= it.duration;
            if (it.load >= kHighLoad) dayHigh_[day_[i]] -= it.duration;
        }
        day_[i] = d;
        if (d != kNoDay) {
            dayMinutes_[d] += it.duration;
            if (it.load >= kHighLoad) dayHigh_[d] += it.duration;
        }
    }

    // Day-level resource feasibility (only checks days that got worse than allowed).
    bool dayOk(int d) const {
        if (d == kNoDay) return true;
        return dayMinutes_[d] <= in_.capacity[d] && dayHigh_[d] <= highCap_[d];
    }

    // Ordering feasibility for item i at its current day.
    bool orderOk(int i) const {
        const int d = day_[i];
        const int p = prereqOf(i);
        if (d != kNoDay) {
            if (d < lo_[i] || d > hi_[i]) return false;
            if (p >= 0 && (day_[p] == kNoDay || day_[p] > d)) return false;
        }
        for (int j : dependents_[i]) {
            if (day_[j] == kNoDay) continue;
            if (d == kNoDay || d > day_[j]) return false;
        }
        return true;
    }

    // Would item i fit on day d given the current loads (ignores ordering)?
    bool fitsResources(int i, int d) const {
        const WeekItem& it = in_.items[i];
        const int extra = day_[i] == d ? 0 : it.duration;
        if (dayMinutes_[d] + extra > in_.capacity[d]) return false;
        if (it.load >= kHighLoad && dayHigh_[d] + extra > highCap_[d]) return false;
        return true;
    }

    bool fitsOrder(int i, int d) const {
        if (d < lo_[i] || d > hi_[i]) return false;
        const int p = prereqOf(i);
        if (p >= 0 && (day_[p] == kNoDay || day_[p] > d)) return false;
        for (int j : dependents_[i]) {
            if (day_[j] != kNoDay && day_[j] < d) return false;
        }
        return true;
    }

private:
    const WeekInput& in_;
    const Weights& w_;
    int days_;
    int n_;
    std::vector<int> lo_, hi_;
    std::vector<bool> overdue_;
    std::vector<double> value_;
    std::vector<std::vector<int>> dependents_;
    std::vector<int> day_;
    std::vector<int> dayMinutes_, dayHigh_, highCap_;
};

// Try to place item i on its best feasible day (by objective delta). Returns success.
bool greedyInsert(WeekModel& m, int i) {
    if (m.windowEmpty(i)) return false;
    const double before = m.objective();
    int bestDay = kNoDay;
    double bestDelta = -1e18;
    for (int d = m.lo(i); d <= m.hi(i); ++d) {
        if (!m.fitsOrder(i, d) || !m.fitsResources(i, d)) continue;
        m.set(i, d);
        const double delta = m.objective() - before;
        m.set(i, kNoDay);
        if (delta > bestDelta) {
            bestDelta = delta;
            bestDay = d;
        }
    }
    if (bestDay == kNoDay) return false;
    m.set(i, bestDay);
    return true;
}

void insertPass(WeekModel& m) {
    std::vector<int> order(m.size());
    std::iota(order.begin(), order.end(), 0);
    std::stable_sort(order.begin(), order.end(),
                     [&](int a, int b) { return m.value(a) > m.value(b); });
    // Repeat because inserting a prerequisite can unlock its dependents.
    for (int pass = 0; pass < 4; ++pass) {
        bool changed = false;
        for (int i : order) {
            if (m.dayOf(i) == kNoDay && greedyInsert(m, i)) changed = true;
        }
        if (!changed) break;
    }
}

// Greedy constraint repair with eviction: a deferred high-value item may displace
// lower-value items (which are then re-inserted elsewhere if possible).
void evictionPass(WeekModel& m) {
    std::vector<int> order;
    for (int i = 0; i < m.size(); ++i)
        if (m.dayOf(i) == kNoDay && !m.windowEmpty(i)) order.push_back(i);
    std::stable_sort(order.begin(), order.end(),
                     [&](int a, int b) { return m.value(a) > m.value(b); });

    for (int i : order) {
        if (m.dayOf(i) != kNoDay) continue;
        const WeekItem& it = m.item(i);
        double bestGain = 0.0;
        int bestDay = kNoDay;
        std::vector<int> bestEvict;
        for (int d = m.lo(i); d <= m.hi(i); ++d) {
            if (!m.fitsOrder(i, d)) continue;
            // Candidates on day d: movable, lower value, no scheduled dependents.
            std::vector<int> cands;
            for (int j = 0; j < m.size(); ++j) {
                if (m.dayOf(j) != d || m.fixed(j) || m.value(j) >= m.value(i)) continue;
                if (j == m.prereqOf(i)) continue;  // never evict the item's own prerequisite
                bool hasScheduledDependent = false;
                for (int k : m.dependents(j))
                    if (m.dayOf(k) != kNoDay) hasScheduledDependent = true;
                if (hasScheduledDependent) continue;
                cands.push_back(j);
            }
            std::stable_sort(cands.begin(), cands.end(),
                             [&](int a, int b) { return m.value(a) < m.value(b); });
            int freedMinutes = 0, freedHigh = 0;
            double lostValue = 0.0;
            std::vector<int> evict;
            auto fits = [&]() {
                const bool cap = m.dayMinutes(d) - freedMinutes + it.duration <= m.capacity(d);
                const bool high = it.load < kHighLoad ||
                                  m.dayHigh(d) - freedHigh + it.duration <= m.highCap(d);
                return cap && high;
            };
            for (int j : cands) {
                if (fits()) break;
                evict.push_back(j);
                freedMinutes += m.item(j).duration;
                if (m.item(j).load >= kHighLoad) freedHigh += m.item(j).duration;
                lostValue += m.value(j);
            }
            if (!fits()) continue;
            const double gain = m.value(i) - lostValue;
            if (gain > bestGain + 1e-9) {
                bestGain = gain;
                bestDay = d;
                bestEvict = evict;
            }
        }
        if (bestDay == kNoDay) continue;
        for (int j : bestEvict) m.set(j, kNoDay);
        m.set(i, bestDay);
        for (int j : bestEvict) greedyInsert(m, j);
    }
}

void restoreDays(WeekModel& m, const std::vector<int>& snapshot) {
    for (int i = 0; i < m.size(); ++i)
        if (m.dayOf(i) != snapshot[i]) m.set(i, kNoDay);
    for (int i = 0; i < m.size(); ++i)
        if (m.dayOf(i) != snapshot[i]) m.set(i, snapshot[i]);
}

// Free capacity on day d by deferring lower-value items (never protected chain members,
// fixed items, or items whose dependents are scheduled). Returns whether d now fits.
bool makeRoom(WeekModel& m, int d, const std::vector<char>& protect, double limit) {
    if (m.dayOk(d)) return true;
    std::vector<int> cands;
    for (int j = 0; j < m.size(); ++j) {
        if (m.dayOf(j) != d || m.fixed(j) || protect[j] || m.value(j) >= limit) continue;
        bool hasScheduledDependent = false;
        for (int k : m.dependents(j))
            if (m.dayOf(k) != kNoDay) hasScheduledDependent = true;
        if (!hasScheduledDependent) cands.push_back(j);
    }
    std::stable_sort(cands.begin(), cands.end(), [&](int a, int b) { return m.value(a) < m.value(b); });
    // First relieve the deep-work cap with high-load items only, then plain capacity.
    for (int j : cands) {
        if (m.dayHigh(d) <= m.highCap(d)) break;
        if (m.item(j).load >= kHighLoad && m.dayOf(j) == d) m.set(j, kNoDay);
    }
    for (int j : cands) {
        if (m.dayOk(d)) return true;
        if (m.dayOf(j) == d && m.dayMinutes(d) > m.capacity(d)) m.set(j, kNoDay);
    }
    return m.dayOk(d);
}

// Make sure the prerequisite chain of item i is scheduled on or before day d, moving earlier
// pieces forward (latest feasible day first) and, if needed, evicting lower-value items.
// Leaves partial moves on failure; the caller restores.
bool pullPrerequisites(WeekModel& m, int i, int d, const std::vector<char>& protect, double limit, int depth = 0) {
    const int p = m.prereqOf(i);
    if (p < 0) return true;
    if (m.dayOf(p) != kNoDay && m.dayOf(p) <= d) return true;
    if (depth > m.size() || m.fixed(p)) return false;
    const std::vector<int> before = m.days_of();
    for (int dp = std::min(d, m.hi(p)); dp >= m.lo(p); --dp) {
        m.set(p, dp);
        bool ok = makeRoom(m, dp, protect, limit);
        for (int j : m.dependents(p))
            if (j != i && m.dayOf(j) != kNoDay && m.dayOf(j) < dp) ok = false;
        if (ok && pullPrerequisites(m, p, dp, protect, limit, depth + 1)) return true;
        restoreDays(m, before);
    }
    return false;
}

// Hill-climb a small set of items (e.g. a pulled chain) over their windows, keeping order valid.
void localImprove(WeekModel& m, const std::vector<int>& members) {
    for (int pass = 0; pass < 6; ++pass) {
        bool improved = false;
        for (int j : members) {
            if (m.fixed(j) || m.dayOf(j) == kNoDay) continue;
            const int cur = m.dayOf(j);
            double best = m.objective();
            int bestDay = cur;
            for (int dd = m.lo(j); dd <= m.hi(j); ++dd) {
                if (dd == cur) continue;
                m.set(j, dd);
                if (m.dayOk(dd) && m.orderOk(j)) {
                    const double obj = m.objective();
                    if (obj > best + 1e-9) {
                        best = obj;
                        bestDay = dd;
                    }
                }
                m.set(j, cur);
            }
            if (bestDay != cur) {
                m.set(j, bestDay);
                improved = true;
            }
        }
        if (!improved) break;
    }
}

// Chain repair: a deferred item whose prerequisites sit too late can only be placed if the
// whole chain moves earlier together, which single-item moves cannot discover.
void chainPullPass(WeekModel& m) {
    std::vector<int> order;
    for (int i = 0; i < m.size(); ++i)
        if (m.dayOf(i) == kNoDay && !m.windowEmpty(i) && m.prereqOf(i) >= 0) order.push_back(i);
    std::stable_sort(order.begin(), order.end(),
                     [&](int a, int b) { return m.value(a) > m.value(b); });
    for (int i : order) {
        if (m.dayOf(i) != kNoDay) continue;
        const std::vector<int> start = m.days_of();
        double best = m.objective();
        std::vector<int> bestDays;
        // The chain (i and its ancestors) is protected from eviction.
        std::vector<char> protect(m.size(), 0);
        for (int k = i, guard = 0; k >= 0 && guard <= m.size(); k = m.prereqOf(k), ++guard) protect[k] = 1;
        const double limit = m.value(i);
        for (int d = m.hi(i); d >= m.lo(i); --d) {
            // Reserve i's slot first so the pulled chain is packed around it.
            m.set(i, d);
            if (makeRoom(m, d, protect, limit) && pullPrerequisites(m, i, d, protect, limit) && m.dayOk(d) &&
                m.orderOk(i)) {
                // Give evicted items a chance to land elsewhere.
                std::vector<int> evicted;
                for (int j = 0; j < m.size(); ++j)
                    if (start[j] != kNoDay && m.dayOf(j) == kNoDay) evicted.push_back(j);
                std::stable_sort(evicted.begin(), evicted.end(), [&](int a, int b) { return m.value(a) > m.value(b); });
                for (int j : evicted) greedyInsert(m, j);
                std::vector<int> chain;
                for (int k = i; k >= 0; k = m.prereqOf(k)) {
                    chain.push_back(k);
                    if (chain.size() > static_cast<size_t>(m.size())) break;
                }
                localImprove(m, chain);
                const double obj = m.objective();
                if (obj > best + 1e-9) {
                    best = obj;
                    bestDays = m.days_of();
                }
            }
            restoreDays(m, start);
        }
        if (!bestDays.empty()) restoreDays(m, bestDays);
    }
}

}  // namespace

namespace {
// Outputs and diagnostics for the model's current assignment.
void fillWeekResult(WeekModel& m, const WeekInput& input, WeekResult& result) {
    const int n = static_cast<int>(input.items.size());
    const int days = static_cast<int>(input.capacity.size());
    result.scheduledMinutes = 0;
    result.deferredMinutes = 0;
    for (int i = 0; i < n; ++i) {
        const int d = m.dayOf(i);
        result.day[i] = d;
        if (d != kNoDay) {
            result.status[i] = kScheduled;
            result.scheduledMinutes += input.items[i].duration;
            continue;
        }
        result.deferredMinutes += input.items[i].duration;
        const WeekItem& item = input.items[i];
        const bool deadlineInsideHorizon = item.deadlineDay >= 0 && item.deadlineDay < days;
        result.status[i] = deadlineInsideHorizon ? kDeadlineConflict : kDeferred;
        if (m.windowEmpty(i)) {
            result.status[i] = kDeadlineConflict;
            result.reason[i] = kReasonWindowEmpty;
            continue;
        }
        const int p = m.prereqOf(i);
        if (p >= 0 && m.dayOf(p) == kNoDay) {
            result.reason[i] = kReasonPrereqUnmet;
            continue;
        }
        int maxCap = 0;
        bool highBlocked = false;
        for (int d2 = m.lo(i); d2 <= m.hi(i); ++d2) {
            maxCap = std::max(maxCap, input.capacity[d2]);
            const bool capFits = m.dayMinutes(d2) + item.duration <= input.capacity[d2];
            const bool highFits = item.load < kHighLoad || m.dayHigh(d2) + item.duration <= m.highCap(d2);
            if (capFits && !highFits) highBlocked = true;
        }
        if (item.duration > maxCap) {
            result.reason[i] = kReasonTooLarge;
        } else if (highBlocked) {
            result.reason[i] = kReasonHighLoadCap;
        } else {
            result.reason[i] = kReasonOverCapacity;
        }
    }
    for (int d = 0; d < days; ++d) {
        result.dayMinutes[d] = m.dayMinutes(d);
        result.dayHighLoad[d] = m.dayHigh(d);
    }
    result.objective = m.objective();
}
}  // namespace

WeekResult solveWeek(const WeekInput& input, const SolverConfig& config) {
    WeekResult result;
    const int n = static_cast<int>(input.items.size());
    const int days = static_cast<int>(input.capacity.size());
    result.day.assign(n, kNoDay);
    result.status.assign(n, kDeferred);
    result.reason.assign(n, kReasonNone);
    result.dayMinutes.assign(days, 0);
    result.dayHighLoad.assign(days, 0);
    for (const auto& it : input.items) result.totalDemand += it.duration;
    for (int c : input.capacity) result.totalCapacity += std::max(0, c);
    result.overCapacity = std::max(0, result.totalDemand - result.totalCapacity);
    if (days == 0) {
        for (int i = 0; i < n; ++i) result.status[i] = kDeadlineConflict;
        return result;
    }

    WeekModel m(input, config.weights);
    TimeBudget budget(config.timeBudgetMicros);
    Rng rng(config.seed);

    // ---- 1. initial solution: fixed items, then warm start, then greedy by value.
    for (int i = 0; i < n; ++i) {
        if (m.fixed(i) && !m.windowEmpty(i)) m.set(i, m.lo(i));
    }
    {
        std::vector<int> order(n);
        std::iota(order.begin(), order.end(), 0);
        std::stable_sort(order.begin(), order.end(), [&](int a, int b) {
            const int pa = m.prereqOf(a) >= 0, pb = m.prereqOf(b) >= 0;
            if (pa != pb) return pa < pb;  // roots before dependents
            return m.value(a) > m.value(b);
        });
        for (int i : order) {
            const int prev = input.items[i].prevDay;
            if (m.dayOf(i) != kNoDay || prev < 0 || prev >= days) continue;
            if (m.fitsOrder(i, prev) && m.fitsResources(i, prev)) m.set(i, prev);
        }
    }
    insertPass(m);
    chainPullPass(m);
    {
        std::vector<int> everyone(n);
        std::iota(everyone.begin(), everyone.end(), 0);
        localImprove(m, everyone);
    }

    // ---- 2. simulated annealing over day assignments.
    std::vector<int> movable;
    for (int i = 0; i < n; ++i)
        if (!m.fixed(i) && !m.windowEmpty(i)) movable.push_back(i);

    double current = m.objective();
    double best = current;
    std::vector<int> bestDays = m.days_of();
    double meanValue = 0.0;
    for (int i = 0; i < n; ++i) meanValue += m.value(i);
    const double t0 = std::max(1.0, n > 0 ? 0.3 * meanValue / n : 1.0);

    int it = 0;
    if (!movable.empty()) {
        for (; it < config.maxIterations; ++it) {
            if ((it & 255) == 0 && budget.expired()) break;
            const double temp = temperatureAt(t0, it, config.maxIterations);
            const double roll = rng.unit();
            if (roll < 0.70) {
                // Relocate (or defer) one item.
                const int i = movable[rng.range(0, static_cast<int>(movable.size()) - 1)];
                const int oldDay = m.dayOf(i);
                const int newDay = rng.unit() < 0.08 ? kNoDay : rng.range(m.lo(i), m.hi(i));
                if (newDay == oldDay) continue;
                m.set(i, newDay);
                if (!m.dayOk(newDay) || !m.orderOk(i)) {
                    m.set(i, oldDay);
                    continue;
                }
                const double cand = m.objective();
                if (accept(cand - current, temp, rng)) {
                    current = cand;
                } else {
                    m.set(i, oldDay);
                }
            } else {
                // Swap the days of two scheduled items.
                const int a = movable[rng.range(0, static_cast<int>(movable.size()) - 1)];
                const int b = movable[rng.range(0, static_cast<int>(movable.size()) - 1)];
                const int da = m.dayOf(a), db = m.dayOf(b);
                if (a == b || da == db) continue;
                m.set(a, db);
                m.set(b, da);
                if (!m.dayOk(da) || !m.dayOk(db) || !m.orderOk(a) || !m.orderOk(b)) {
                    m.set(a, da);
                    m.set(b, db);
                    continue;
                }
                const double cand = m.objective();
                if (accept(cand - current, temp, rng)) {
                    current = cand;
                } else {
                    m.set(a, da);
                    m.set(b, db);
                }
            }
            if (current > best + 1e-9) {
                best = current;
                bestDays = m.days_of();
            }
        }
    }
    result.iterations = it;

    // ---- 3. restore best and run greedy constraint repair.
    for (int i = 0; i < n; ++i) m.set(i, kNoDay);
    for (int i = 0; i < n; ++i)
        if (m.fixed(i)) m.set(i, bestDays[i]);
    // Re-apply in an order that keeps prerequisites first.
    for (int pass = 0; pass < n + 1; ++pass) {
        bool changed = false;
        for (int i = 0; i < n; ++i) {
            if (m.dayOf(i) != kNoDay || bestDays[i] == kNoDay) continue;
            const int p = m.prereqOf(i);
            if (p >= 0 && bestDays[p] != kNoDay && m.dayOf(p) == kNoDay) continue;
            m.set(i, bestDays[i]);
            changed = true;
        }
        if (!changed) break;
    }
    evictionPass(m);
    insertPass(m);
    chainPullPass(m);
    insertPass(m);
    {
        // Final deterministic hill-climb: relocate any item if it improves the objective.
        std::vector<int> everyone(n);
        std::iota(everyone.begin(), everyone.end(), 0);
        localImprove(m, everyone);
    }

    fillWeekResult(m, input, result);
    return result;
}

bool weekFeasible(const WeekInput& input, const std::vector<int>& days) {
    const int n = static_cast<int>(input.items.size());
    if (static_cast<int>(days.size()) != n || input.capacity.empty()) return false;
    Weights w;
    WeekModel m(input, w);
    for (int i = 0; i < n; ++i) {
        if (days[i] != kNoDay && (days[i] < 0 || days[i] >= m.days())) return false;
        m.set(i, days[i]);
    }
    for (int d = 0; d < m.days(); ++d)
        if (!m.dayOk(d)) return false;
    for (int i = 0; i < n; ++i)
        if (!m.orderOk(i)) return false;
    return true;
}

WeekResult evaluateWeek(const WeekInput& input, const SolverConfig& config, const std::vector<int>& days) {
    WeekResult result;
    const int n = static_cast<int>(input.items.size());
    const int nd = static_cast<int>(input.capacity.size());
    result.day.assign(n, kNoDay);
    result.status.assign(n, kDeferred);
    result.reason.assign(n, kReasonNone);
    result.dayMinutes.assign(nd, 0);
    result.dayHighLoad.assign(nd, 0);
    for (const auto& it : input.items) result.totalDemand += it.duration;
    for (int c : input.capacity) result.totalCapacity += std::max(0, c);
    result.overCapacity = std::max(0, result.totalDemand - result.totalCapacity);
    WeekModel m(input, config.weights);
    for (int i = 0; i < n && i < static_cast<int>(days.size()); ++i) m.set(i, days[i]);
    fillWeekResult(m, input, result);
    return result;
}

// =====================================================================================
// Tier 2 - daily micro scheduler on a 5-minute grid
// =====================================================================================
namespace {

constexpr double kViolationPenalty = 1e6;

struct Placed {
    int start;
    int end;
    int load;
    int category;
};

class DayModel {
public:
    DayModel(const DayInput& in, const Weights& w) : in_(in), w_(w), n_(static_cast<int>(in.items.size())) {
        anchor_.assign(kSlotsPerDay, 0);
        for (const Interval& iv : in.blocked) {
            const int s = std::clamp(iv.start / kSlotMinutes, 0, kSlotsPerDay);
            const int e = std::clamp((iv.end + kSlotMinutes - 1) / kSlotMinutes, 0, kSlotsPerDay);
            for (int k = s; k < e; ++k) anchor_[k] = 1;
        }
        nowSlot_ = std::clamp((in.nowMinute + kSlotMinutes - 1) / kSlotMinutes, 0, kSlotsPerDay);
        // Energy prefix sums per minute (energy-minutes).
        energyPrefix_.assign(kMinutesPerDay + 1, 0.0);
        for (int m = 0; m < kMinutesPerDay; ++m) {
            const int h = m / 60;
            const int e = h < static_cast<int>(in.energy.size()) ? std::clamp(in.energy[h], 1, 10) : 5;
            energyPrefix_[m + 1] = energyPrefix_[m] + e;
        }
        slots_.resize(n_);
        start_.assign(n_, -1);
        occ_.assign(kSlotsPerDay, 0);
        for (int i = 0; i < n_; ++i) {
            const DayItem& it = in.items[i];
            slots_[i] = std::max(1, (it.duration + kSlotMinutes - 1) / kSlotMinutes);
            if (pinned(i)) start_[i] = std::clamp(it.pinnedStart, 0, kMinutesPerDay - 1);
        }
        for (int i = 0; i < n_; ++i)
            if (pinned(i)) markOcc(i, +1);
        buffer_.reserve(n_);
    }

    int size() const { return n_; }
    bool pinned(int i) const { return in_.items[i].pinnedStart >= 0; }
    int startOf(int i) const { return start_[i]; }
    const std::vector<int>& starts() const { return start_; }
    int slots(int i) const { return slots_[i]; }
    int nowSlot() const { return nowSlot_; }

    // Can unpinned item i start at slot s (ignoring its own current occupancy)?
    bool canPlace(int i, int s) const {
        if (s < nowSlot_ || s + slots_[i] > kSlotsPerDay) return false;
        const int own = start_[i] >= 0 ? start_[i] / kSlotMinutes : -1;
        const int ownEnd = own >= 0 ? own + slots_[i] : -1;
        for (int k = s; k < s + slots_[i]; ++k) {
            if (anchor_[k]) return false;
            const int selfOcc = (k >= own && k < ownEnd) ? 1 : 0;
            if (occ_[k] - selfOcc > 0) return false;
        }
        return true;
    }

    void place(int i, int slot) {  // slot == -1 removes
        if (start_[i] >= 0) markOcc(i, -1);
        start_[i] = slot >= 0 ? slot * kSlotMinutes : -1;
        if (start_[i] >= 0) markOcc(i, +1);
    }

    // Number of break-rule violations in the current placement.
    int violations() {
        collect();
        return countViolations(nullptr);
    }

    double objective() {
        collect();
        const int v = countViolations(nullptr);
        double score = -kViolationPenalty * v;
        for (int i = 0; i < n_; ++i) {
            const DayItem& it = in_.items[i];
            const int pw = priorityWeight(it.priority);
            if (start_[i] < 0) {
                if (it.prevStart >= 0) score -= w_.stability * it.duration / 15.0;
                continue;
            }
            const int s = start_[i];
            const int e = std::min(kMinutesPerDay, s + it.duration);
            if (!pinned(i)) score += w_.priority * pw * it.duration / 30.0;
            const double energyHours = (energyPrefix_[e] - energyPrefix_[s]) / 60.0;
            score += w_.energy * it.load * energyHours;
            score -= w_.urgency * pw * it.duration / 60.0 * (static_cast<double>(s) / kMinutesPerDay);
            if (!pinned(i)) {
                score -= todayDelayCost(w_.urgency, pw, it.duration, s, in_.nowMinute);
                score -= moveCost(w_.stability, s, it.prevStart, in_.nowMinute);
            }
        }
        for (size_t k = 1; k < buffer_.size(); ++k) {
            if (buffer_[k].category != buffer_[k - 1].category) score -= w_.context;
        }
        return score;
    }

    std::vector<Interval> breaks() {
        collect();
        std::vector<Interval> out;
        countViolations(&out);
        return out;
    }

private:
    void markOcc(int i, int delta) {
        const int s = start_[i] / kSlotMinutes;
        const int e = std::min(kSlotsPerDay, (start_[i] + in_.items[i].duration + kSlotMinutes - 1) / kSlotMinutes);
        for (int k = s; k < e; ++k) occ_[k] += delta;
    }

    void collect() {
        buffer_.clear();
        for (int i = 0; i < n_; ++i) {
            if (start_[i] < 0) continue;
            const DayItem& it = in_.items[i];
            buffer_.push_back({start_[i], std::min(kMinutesPerDay, start_[i] + it.duration), it.load, it.category});
        }
        std::sort(buffer_.begin(), buffer_.end(), [](const Placed& a, const Placed& b) {
            return a.start != b.start ? a.start < b.start : a.end < b.end;
        });
    }

    bool anchorAt(int minute) const {
        const int k = minute / kSlotMinutes;
        return k >= 0 && k < kSlotsPerDay && anchor_[k];
    }

    // Walks cognitive runs. A run is a sequence of load>=2 blocks separated by gaps
    // shorter than breakLength. Rules:
    //   (a) a run longer than breakAfter must consist of a single block;
    //   (b) after a run of >= breakAfter minutes, [end, end+breakLength) must not be
    //       occupied by another (low-load) block. Anchors/day end count as rest.
    int countViolations(std::vector<Interval>* breaksOut) const {
        int violations = 0;
        const int after = std::max(1, in_.breakAfter);
        const int len = std::max(1, in_.breakLength);
        size_t k = 0;
        while (k < buffer_.size()) {
            if (buffer_[k].load < 2) {
                ++k;
                continue;
            }
            int runMinutes = buffer_[k].end - buffer_[k].start;
            int runEnd = buffer_[k].end;
            int blocks = 1;
            size_t j = k + 1;
            while (j < buffer_.size()) {
                if (buffer_[j].load < 2) {
                    ++j;
                    continue;
                }
                if (buffer_[j].start - runEnd >= len) break;
                runMinutes += buffer_[j].end - buffer_[j].start;
                runEnd = std::max(runEnd, buffer_[j].end);
                ++blocks;
                ++j;
            }
            if (runMinutes > after && blocks > 1) ++violations;
            if (runMinutes >= after) {
                bool intruded = false;
                for (const Placed& p : buffer_) {
                    if (p.load >= 2) continue;
                    if (p.start < runEnd + len && p.end > runEnd) intruded = true;
                }
                if (intruded) ++violations;
                if (breaksOut && !intruded && runEnd + len <= kMinutesPerDay && !anchorAt(runEnd)) {
                    breaksOut->push_back({runEnd, runEnd + len});
                }
            }
            k = j;
        }
        return violations;
    }

    const DayInput& in_;
    const Weights& w_;
    int n_;
    int nowSlot_ = 0;
    std::vector<char> anchor_;
    std::vector<int> occ_;
    std::vector<int> slots_;
    std::vector<int> start_;
    std::vector<double> energyPrefix_;
    std::vector<Placed> buffer_;
};

}  // namespace

static DayResult solveDayWhole(const DayInput& input, const SolverConfig& config) {
    DayResult result;
    const int n = static_cast<int>(input.items.size());
    result.start.assign(n, -1);
    result.status.assign(n, kDeferred);
    result.reason.assign(n, kReasonNoGap);

    DayModel m(input, config.weights);
    TimeBudget budget(config.timeBudgetMicros);
    Rng rng(config.seed ^ 0xA5A5A5A5u);

    // Baseline violations created by user pins alone are tolerated.
    const int baseline = m.violations();

    // ---- 1. greedy construction: highest load*value first, best-scoring feasible slot.
    std::vector<int> order;
    for (int i = 0; i < n; ++i)
        if (!m.pinned(i)) order.push_back(i);
    std::stable_sort(order.begin(), order.end(), [&](int a, int b) {
        const DayItem& x = input.items[a];
        const DayItem& y = input.items[b];
        const int vx = priorityWeight(x.priority) * x.load * x.duration;
        const int vy = priorityWeight(y.priority) * y.load * y.duration;
        return vx > vy;
    });
    for (int i : order) {
        double bestScore = -1e18;
        int bestSlot = -1;
        for (int s = m.nowSlot(); s + m.slots(i) <= kSlotsPerDay; ++s) {
            if (!m.canPlace(i, s)) continue;
            m.place(i, s);
            if (m.violations() <= baseline) {
                const double score = m.objective();
                if (score > bestScore) {
                    bestScore = score;
                    bestSlot = s;
                }
            }
            m.place(i, -1);
        }
        if (bestSlot >= 0) m.place(i, bestSlot);
    }

    // ---- 2. simulated annealing on start slots.
    std::vector<int> movable = order;
    double current = m.objective();
    double best = current;
    std::vector<int> bestStarts = m.starts();
    const double t0 = std::max(5.0, 2.0 * config.weights.priority);
    int it = 0;
    if (!movable.empty()) {
        const int last = static_cast<int>(movable.size()) - 1;
        for (; it < config.maxIterations; ++it) {
            if ((it & 255) == 0 && budget.expired()) break;
            const double temp = temperatureAt(t0, it, config.maxIterations);
            const double roll = rng.unit();
            const int i = movable[rng.range(0, last)];
            const int oldSlot = m.startOf(i) >= 0 ? m.startOf(i) / kSlotMinutes : -1;

            if (roll < 0.70 || oldSlot < 0) {
                int target = -1;
                if (oldSlot < 0 || roll < 0.30) {
                    target = rng.range(m.nowSlot(), kSlotsPerDay - 1);                 // jump
                } else if (roll < 0.55) {
                    target = oldSlot + (rng.unit() < 0.5 ? -1 : 1) * rng.range(1, 6);  // nudge
                } else {
                    // Snap next to another placed block (encourages batching).
                    const int j = movable[rng.range(0, last)];
                    if (j == i || m.startOf(j) < 0) continue;
                    const int js = m.startOf(j) / kSlotMinutes;
                    target = rng.unit() < 0.5 ? js + m.slots(j) : js - m.slots(i);
                }
                if (target == oldSlot || !m.canPlace(i, target)) continue;
                m.place(i, target);
                const double cand = m.objective();
                if (accept(cand - current, temp, rng)) {
                    current = cand;
                } else {
                    m.place(i, oldSlot);
                }
            } else if (roll < 0.92) {
                // Swap with another placed block.
                const int j = movable[rng.range(0, last)];
                const int otherSlot = m.startOf(j) >= 0 ? m.startOf(j) / kSlotMinutes : -1;
                if (j == i || otherSlot < 0) continue;
                m.place(i, -1);
                m.place(j, -1);
                const bool ok = m.canPlace(j, oldSlot) && (m.place(j, oldSlot), m.canPlace(i, otherSlot));
                if (!ok) {
                    m.place(j, otherSlot);
                    m.place(i, oldSlot);
                    continue;
                }
                m.place(i, otherSlot);
                const double cand = m.objective();
                if (accept(cand - current, temp, rng)) {
                    current = cand;
                } else {
                    m.place(i, -1);
                    m.place(j, -1);
                    m.place(i, oldSlot);
                    m.place(j, otherSlot);
                }
            } else {
                // Unplace (rarely worth it; lets the search escape tight packings).
                m.place(i, -1);
                const double cand = m.objective();
                if (accept(cand - current, temp, rng)) {
                    current = cand;
                } else {
                    m.place(i, oldSlot);
                }
            }
            if (current > best + 1e-9) {
                best = current;
                bestStarts = m.starts();
            }
        }
    }
    result.iterations = it;

    // ---- 3. restore best, then greedily re-insert anything left out.
    for (int i : order) m.place(i, -1);
    for (int i : order)
        if (bestStarts[i] >= 0) m.place(i, bestStarts[i] / kSlotMinutes);
    for (int i : order) {
        if (m.startOf(i) >= 0) continue;
        double bestScore = m.objective();
        int bestSlot = -1;
        for (int s = m.nowSlot(); s + m.slots(i) <= kSlotsPerDay; ++s) {
            if (!m.canPlace(i, s)) continue;
            m.place(i, s);
            if (m.violations() <= baseline) {
                const double score = m.objective();
                if (score > bestScore) {
                    bestScore = score;
                    bestSlot = s;
                }
            }
            m.place(i, -1);
        }
        if (bestSlot >= 0) m.place(i, bestSlot);
    }

    for (int i = 0; i < n; ++i) {
        result.start[i] = m.startOf(i);
        if (result.start[i] >= 0) {
            result.status[i] = kScheduled;
            result.reason[i] = kReasonNone;
        }
    }
    result.violations = m.violations();
    result.breaks = m.breaks();
    result.objective = m.objective();
    return result;
}

DayResult solveDay(const DayInput& input, const SolverConfig& config) {
    return splitToFillGaps(input, config, solveDayWhole(input, config));
}

namespace {

struct Seg {
    int item;
    int start;
    int duration;
};

struct SplitEval {
    bool valid = false;
    int violations = 0;
    double score = -1e18;
    DayResult detail;
};

/** Scores a segment layout with the regular day rules: each segment is evaluated as its own item. */
SplitEval evaluateSegments(const DayInput& in, const SolverConfig& config, const std::vector<Seg>& segs) {
    DayInput x = in;
    x.items.clear();
    std::vector<int> starts;
    std::vector<int> seen(in.items.size(), 0);
    for (const Seg& sg : segs) {
        DayItem it = in.items[sg.item];
        it.duration = sg.duration;
        if (seen[sg.item]++ > 0) it.prevStart = -1;  // only the first piece carries the warm start
        x.items.push_back(it);
        starts.push_back(it.pinnedStart >= 0 ? it.pinnedStart : sg.start);
    }
    for (size_t i = 0; i < in.items.size(); ++i) {  // unplaced items still cost their warm-start penalty
        if (seen[i]) continue;
        x.items.push_back(in.items[i]);
        starts.push_back(-1);
    }
    SplitEval e;
    e.detail = evaluateDay(x, config, starts, &e.valid);
    e.violations = e.detail.violations;
    int extra = 0;
    for (size_t i = 0; i < in.items.size(); ++i) extra += std::max(0, seen[i] - 1);
    e.score = e.detail.objective - static_cast<double>(config.weights.context) * extra;
    return e;
}

std::vector<Interval> freeGaps(const DayInput& in, const std::vector<Seg>& segs) {
    std::vector<char> busy(kSlotsPerDay, 0);
    for (const Interval& b : in.blocked)
        for (int t = std::max(0, b.start / kSlotMinutes); t < std::min(kSlotsPerDay, (b.end + kSlotMinutes - 1) / kSlotMinutes); ++t) busy[t] = 1;
    for (const Seg& sg : segs)
        for (int t = sg.start / kSlotMinutes; t < std::min(kSlotsPerDay, (sg.start + sg.duration + kSlotMinutes - 1) / kSlotMinutes); ++t) busy[t] = 1;
    std::vector<Interval> gaps;
    const int from = std::clamp((in.nowMinute + kSlotMinutes - 1) / kSlotMinutes, 0, kSlotsPerDay);
    for (int t = from; t < kSlotsPerDay;) {
        if (busy[t]) {
            ++t;
            continue;
        }
        int e = t;
        while (e < kSlotsPerDay && !busy[e]) ++e;
        gaps.push_back({t * kSlotMinutes, e * kSlotMinutes});
        t = e;
    }
    return gaps;
}

int floor5(int m) { return m / kSlotMinutes * kSlotMinutes; }

}  // namespace

DayResult splitToFillGaps(const DayInput& in, const SolverConfig& config, const DayResult& plan) {
    const int n = static_cast<int>(in.items.size());
    bool any = false;
    for (const DayItem& it : in.items) any = any || (it.minPiece > 0 && it.pinnedStart < 0);
    if (!any || static_cast<int>(plan.start.size()) != n) return plan;

    std::vector<Seg> segs;
    std::vector<char> split(n, 0);
    for (const DayPiece& p : plan.pieces) {
        segs.push_back({p.item, p.start, p.duration});
        split[p.item] = 1;
    }
    for (int i = 0; i < n; ++i)
        if (!split[i] && plan.start[i] >= 0) segs.push_back({i, plan.start[i], in.items[i].duration});

    SplitEval current = evaluateSegments(in, config, segs);
    if (!current.valid) return plan;
    const int baseViolations = current.violations;

    for (int round = 0; round < 4 * n + 8; ++round) {
        const std::vector<Interval> gaps = freeGaps(in, segs);
        if (gaps.empty()) break;
        SplitEval best = current;
        std::vector<Seg> bestSegs;
        auto consider = [&](std::vector<Seg> candidate) {
            const SplitEval e = evaluateSegments(in, config, candidate);
            if (e.valid && e.violations <= baseViolations && e.score > best.score + 1e-6) {
                best = e;
                bestSegs = std::move(candidate);
            }
        };
        for (int i = 0; i < n; ++i) {
            const DayItem& it = in.items[i];
            if (it.minPiece <= 0 || it.pinnedStart >= 0) continue;
            const int m = std::max(kSlotMinutes, floor5(it.minPiece));
            std::vector<int> mine;
            for (int k = 0; k < static_cast<int>(segs.size()); ++k)
                if (segs[k].item == i) mine.push_back(k);

            if (mine.empty()) {
                // Not placed: spread it over the earliest gaps (all of it, today, or nothing).
                std::vector<Seg> candidate = segs;
                int remaining = it.duration;
                int pieces = 0;
                for (const Interval& g : gaps) {
                    if (remaining == 0 || pieces == kMaxPieces) break;
                    int take = floor5(std::min(g.end - g.start, remaining));
                    if (remaining - take > 0 && remaining - take < m) take = remaining - m;
                    if (take < m && take != remaining) continue;
                    if (take <= 0) continue;
                    candidate.push_back({i, g.start, take});
                    remaining -= take;
                    ++pieces;
                }
                if (remaining == 0 && pieces > 1) consider(std::move(candidate));
                continue;
            }

            // Placed: pull work from its earliest piece into an earlier gap.
            int first = mine.front();
            for (int k : mine)
                if (segs[k].start < segs[first].start) first = k;
            const Seg f = segs[first];
            for (const Interval& g : gaps) {
                if (g.start >= f.start) break;
                const int room = floor5(g.end - g.start);
                if (room >= f.duration) {  // the whole piece fits earlier: move it, no split needed
                    std::vector<Seg> candidate = segs;
                    candidate[first].start = g.start;
                    consider(std::move(candidate));
                    continue;
                }
                if (static_cast<int>(mine.size()) >= kMaxPieces) continue;
                const int take = std::min(room, f.duration - m);
                if (take < m) continue;
                std::vector<Seg> candidate = segs;
                candidate[first].duration = f.duration - take;  // the rest stays where it was
                candidate.push_back({i, g.start, take});
                consider(std::move(candidate));
            }
        }
        if (bestSegs.empty()) break;
        segs = std::move(bestSegs);
        current = best;
    }

    // Build the result in item terms.
    DayResult out = plan;
    out.pieces.clear();
    out.start.assign(n, -1);
    out.status.assign(n, kDeferred);
    out.reason = plan.reason;
    std::vector<std::vector<Seg>> byItem(n);
    for (const Seg& sg : segs) byItem[sg.item].push_back(sg);
    for (int i = 0; i < n; ++i) {
        auto& list = byItem[i];
        if (list.empty()) continue;
        std::sort(list.begin(), list.end(), [](const Seg& a, const Seg& b) { return a.start < b.start; });
        out.start[i] = list.front().start;
        out.status[i] = kScheduled;
        out.reason[i] = kReasonNone;
        if (list.size() > 1)
            for (const Seg& sg : list) out.pieces.push_back({i, sg.start, sg.duration});
    }
    out.breaks = current.detail.breaks;
    out.violations = current.detail.violations;
    out.objective = current.score;
    return out;
}

DayResult evaluateDay(const DayInput& input, const SolverConfig& config, const std::vector<int>& starts, bool* valid) {
    DayResult result;
    const int n = static_cast<int>(input.items.size());
    result.start.assign(n, -1);
    result.status.assign(n, kDeferred);
    result.reason.assign(n, kReasonNoGap);
    DayModel m(input, config.weights);
    bool ok = static_cast<int>(starts.size()) == n;
    for (int i = 0; ok && i < n; ++i) {
        if (m.pinned(i) || starts[i] < 0) continue;
        if (starts[i] % kSlotMinutes != 0 || !m.canPlace(i, starts[i] / kSlotMinutes)) {
            ok = false;
            break;
        }
        m.place(i, starts[i] / kSlotMinutes);
    }
    for (int i = 0; i < n; ++i) {
        result.start[i] = m.startOf(i);
        if (result.start[i] >= 0) {
            result.status[i] = kScheduled;
            result.reason[i] = kReasonNone;
        }
    }
    result.violations = m.violations();
    result.breaks = m.breaks();
    result.objective = m.objective();
    if (valid) *valid = ok;
    return result;
}

// =====================================================================================
// Quick window
// =====================================================================================
std::vector<int> rankQuickWindow(const std::vector<QuickCandidate>& candidates, int windowMinutes,
                                 int energyNow, int topK, const Weights& weights) {
    std::vector<std::pair<double, int>> scored;
    const int energy = std::clamp(energyNow, 1, 10);
    for (int i = 0; i < static_cast<int>(candidates.size()); ++i) {
        const QuickCandidate& c = candidates[i];
        if (c.duration <= 0 || c.duration > windowMinutes) continue;
        const double urgency = c.daysToDeadline < 0 ? 3.0 : 1.0 + 2.0 / (1.0 + c.daysToDeadline);
        double score = weights.priority * priorityWeight(c.priority) * c.duration / 30.0 * urgency;
        // Energy fit: reward high load at high energy, penalise high load when drained.
        score += weights.energy * c.load * (energy - 5.5) * c.duration / 30.0;
        // Fill ratio: prefer using most of the window.
        score += 20.0 * static_cast<double>(c.duration) / std::max(1, windowMinutes);
        scored.emplace_back(score, i);
    }
    std::stable_sort(scored.begin(), scored.end(),
                     [](const auto& a, const auto& b) { return a.first > b.first; });
    std::vector<int> out;
    for (int k = 0; k < static_cast<int>(scored.size()) && k < topK; ++k) out.push_back(scored[k].second);
    return out;
}

}  // namespace horizon
