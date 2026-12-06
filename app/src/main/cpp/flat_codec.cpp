#include "flat_codec.h"

#include <algorithm>
#include <cmath>

#include "cpsat_solver.h"

namespace horizon::flat {

namespace {
int at(const std::vector<int>& v, int index, int fallback) {
    return index >= 0 && index < static_cast<int>(v.size()) ? v[index] : fallback;
}
}  // namespace

SolverConfig decodeConfig(const std::vector<int>& params) {
    SolverConfig c;
    c.seed = static_cast<std::uint32_t>(at(params, kSeed, static_cast<int>(c.seed)));
    c.maxIterations = std::max(0, at(params, kMaxIterations, c.maxIterations));
    c.timeBudgetMicros = std::max(0, at(params, kTimeBudgetMicros, c.timeBudgetMicros));
    c.weights.priority = at(params, kWPriority, c.weights.priority);
    c.weights.learning = at(params, kWLearning, c.weights.learning);
    c.weights.variance = at(params, kWVariance, c.weights.variance);
    c.weights.energy = at(params, kWEnergy, c.weights.energy);
    c.weights.context = at(params, kWContext, c.weights.context);
    c.weights.stability = at(params, kWStability, c.weights.stability);
    c.weights.urgency = at(params, kWUrgency, c.weights.urgency);
    return c;
}

WeekInput decodeWeek(const std::vector<int>& capacity, const std::vector<int>& highCap,
                     const std::vector<int>& items) {
    WeekInput in;
    in.capacity = capacity;
    in.highLoadCap = highCap;
    const int n = static_cast<int>(items.size()) / kWeekItemStride;
    in.items.resize(n);
    for (int i = 0; i < n; ++i) {
        const int* r = items.data() + i * kWeekItemStride;
        WeekItem& it = in.items[i];
        it.id = r[0];
        it.duration = std::max(1, r[1]);
        it.priority = std::clamp(r[2], 1, 5);
        it.load = std::clamp(r[3], 1, 3);
        it.category = r[4];
        it.earliestDay = r[5];
        it.deadlineDay = r[6];
        it.prereq = (r[7] >= 0 && r[7] < n && r[7] != i) ? r[7] : -1;
        it.learning = r[8] != 0;
        it.prevDay = r[9];
        it.fixedDay = r[10];
    }
    return in;
}

std::vector<int> encodeWeek(const WeekResult& r) {
    const int n = static_cast<int>(r.day.size());
    const int days = static_cast<int>(r.dayMinutes.size());
    std::vector<int> out;
    out.reserve(kWeekHeader + n * 3 + days * 2);
    out.insert(out.end(), {kContractVersion, n, days, r.totalDemand, r.totalCapacity, r.overCapacity,
                           r.scheduledMinutes, r.deferredMinutes, r.iterations});
    for (int i = 0; i < n; ++i) out.insert(out.end(), {r.day[i], r.status[i], r.reason[i]});
    for (int d = 0; d < days; ++d) out.insert(out.end(), {r.dayMinutes[d], r.dayHighLoad[d]});
    return out;
}

DayInput decodeDay(const std::vector<int>& params, const std::vector<int>& energy,
                   const std::vector<int>& blocked, const std::vector<int>& items) {
    DayInput in;
    in.energy = energy;
    in.nowMinute = std::clamp(at(params, kNowMinute, 0), 0, kMinutesPerDay);
    in.breakAfter = std::max(1, at(params, kBreakAfter, 90));
    in.breakLength = std::max(1, at(params, kBreakLength, 10));
    for (size_t k = 0; k + 1 < blocked.size(); k += 2) {
        const int s = std::clamp(blocked[k], 0, kMinutesPerDay);
        const int e = std::clamp(blocked[k + 1], 0, kMinutesPerDay);
        if (e > s) in.blocked.push_back({s, e});
    }
    const int n = static_cast<int>(items.size()) / kDayItemStride;
    in.items.resize(n);
    for (int i = 0; i < n; ++i) {
        const int* r = items.data() + i * kDayItemStride;
        DayItem& it = in.items[i];
        it.id = r[0];
        it.duration = std::clamp(r[1], 1, kMinutesPerDay);
        it.priority = std::clamp(r[2], 1, 5);
        it.load = std::clamp(r[3], 1, 3);
        it.category = r[4];
        it.pinnedStart = r[5] >= 0 ? std::min(r[5], kMinutesPerDay - 1) : -1;
        it.prevStart = r[6] >= 0 ? std::min(r[6], kMinutesPerDay - 1) : -1;
        it.minPiece = std::clamp(r[7], 0, kMinutesPerDay);
    }
    return in;
}

std::vector<int> encodeDay(const DayResult& r) {
    const int n = static_cast<int>(r.start.size());
    const int b = static_cast<int>(r.breaks.size());
    std::vector<int> out;
    out.reserve(kDayHeader + n * 3 + b * 2);
    out.insert(out.end(), {kContractVersion, n, b, r.violations, r.iterations});
    for (int i = 0; i < n; ++i) out.insert(out.end(), {r.start[i], r.status[i], r.reason[i]});
    for (const Interval& iv : r.breaks) out.insert(out.end(), {iv.start, iv.end});
    // v2 tail: split pieces as (item, start, duration).
    out.push_back(static_cast<int>(r.pieces.size()));
    for (const DayPiece& p : r.pieces) out.insert(out.end(), {p.item, p.start, p.duration});
    return out;
}

std::vector<QuickCandidate> decodeQuick(const std::vector<int>& items) {
    const int n = static_cast<int>(items.size()) / kQuickStride;
    std::vector<QuickCandidate> out(n);
    for (int i = 0; i < n; ++i) {
        const int* r = items.data() + i * kQuickStride;
        out[i] = {r[0], r[1], std::clamp(r[2], 1, 5), std::clamp(r[3], 1, 3), r[4], r[5]};
    }
    return out;
}

std::vector<int> runWeek(const std::vector<int>& params, const std::vector<int>& capacity,
                         const std::vector<int>& highCap, const std::vector<int>& items) {
    return encodeWeek(solveWeek(decodeWeek(capacity, highCap, items), decodeConfig(params)));
}

std::vector<int> runDay(const std::vector<int>& params, const std::vector<int>& energy,
                        const std::vector<int>& blocked, const std::vector<int>& items) {
    return encodeDay(solveDay(decodeDay(params, energy, blocked, items), decodeConfig(params)));
}

namespace {
std::vector<int> withPrefix(const ExactInfo& info, std::vector<int> body) {
    int gap = 0;
    if (std::abs(info.bound) > 1e-9) gap = static_cast<int>(std::lround((info.bound - info.objective) / std::abs(info.bound) * 1000.0));
    std::vector<int> out = {info.status, std::max(0, gap), info.millis, exactSolverAvailable() ? 1 : 0};
    out.insert(out.end(), body.begin(), body.end());
    return out;
}
}  // namespace

std::vector<int> runWeekBest(const std::vector<int>& params, const std::vector<int>& capacity,
                             const std::vector<int>& highCap, const std::vector<int>& items, int timeLimitMs) {
    ExactInfo info;
    WeekResult r = solveWeekBest(decodeWeek(capacity, highCap, items), decodeConfig(params), timeLimitMs, &info);
    return withPrefix(info, encodeWeek(r));
}

std::vector<int> runDayBest(const std::vector<int>& params, const std::vector<int>& energy,
                            const std::vector<int>& blocked, const std::vector<int>& items, int timeLimitMs) {
    ExactInfo info;
    DayResult r = solveDayBest(decodeDay(params, energy, blocked, items), decodeConfig(params), timeLimitMs, &info);
    return withPrefix(info, encodeDay(r));
}

std::vector<int> runQuick(const std::vector<int>& params, const std::vector<int>& energy,
                          const std::vector<int>& items) {
    const SolverConfig c = decodeConfig(params);
    const int window = std::max(0, at(params, kWindowMinutes, 30));
    const int topK = std::max(1, at(params, kTopK, 3));
    int energyNow = at(params, kEnergyNow, -1);
    if (energyNow < 1) {
        const int hour = std::clamp(at(params, kNowMinute, 0) / 60, 0, 23);
        energyNow = at(energy, hour, 5);
    }
    const std::vector<int> ranked = rankQuickWindow(decodeQuick(items), window, energyNow, topK, c.weights);
    std::vector<int> out;
    out.push_back(static_cast<int>(ranked.size()));
    out.insert(out.end(), ranked.begin(), ranked.end());
    return out;
}

}  // namespace horizon::flat
