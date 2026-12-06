// Flat int-array contract shared by jni_bridge.cpp and the Kotlin NativeSchedulerBridge.
// Keeping encode/decode here (JNI-free) lets the exact wire format be tested on the host.
//
// Any change here MUST be mirrored in
// app/src/main/kotlin/com/abdelrahmanashraf/horizonplan/data/solver/NativeContract.kt
#pragma once

#include <vector>

#include "solver.h"

namespace horizon::flat {

constexpr int kContractVersion = 2;  // v2: day items carry minPiece, day results carry pieces

// ---- params[] (shared by all entry points)
enum Param : int {
    kSeed = 0,
    kMaxIterations,
    kTimeBudgetMicros,
    kWPriority,
    kWLearning,
    kWVariance,
    kWEnergy,
    kWContext,
    kWStability,
    kWUrgency,
    kBreakAfter,
    kBreakLength,
    kNowMinute,
    kWindowMinutes,
    kTopK,
    kEnergyNow,
    kParamCount
};

// ---- week items: stride 11
constexpr int kWeekItemStride = 11;
// id, duration, priority, load, category, earliestDay, deadlineDay, prereqIndex,
// isLearning, prevDay, fixedDay

// ---- day items: stride 8 [id, duration, priority, load, category, pinnedStart, prevStart, minPiece]
constexpr int kDayItemStride = 8;
// id, duration, priority, load, category, pinnedStart, prevStart

// ---- quick-window candidates: stride 6
constexpr int kQuickStride = 6;
// id, duration, priority, load, category, daysToDeadline

// ---- week output
//   [0] version  [1] n  [2] days  [3] totalDemand  [4] totalCapacity  [5] overCapacity
//   [6] scheduledMinutes  [7] deferredMinutes  [8] iterations
//   then n * (day, status, reason), then days * (minutes, highLoadMinutes)
constexpr int kWeekHeader = 9;

// ---- day output
//   [0] version  [1] n  [2] breakCount  [3] violations  [4] iterations
//   then n * (start, status, reason), then breakCount * (start, end)
constexpr int kDayHeader = 5;

SolverConfig decodeConfig(const std::vector<int>& params);

WeekInput decodeWeek(const std::vector<int>& capacity, const std::vector<int>& highCap,
                     const std::vector<int>& items);
std::vector<int> encodeWeek(const WeekResult& r);

DayInput decodeDay(const std::vector<int>& params, const std::vector<int>& energy,
                   const std::vector<int>& blocked, const std::vector<int>& items);
std::vector<int> encodeDay(const DayResult& r);

std::vector<QuickCandidate> decodeQuick(const std::vector<int>& items);

// Convenience end-to-end calls used by the JNI layer and the host tests.
std::vector<int> runWeek(const std::vector<int>& params, const std::vector<int>& capacity,
                         const std::vector<int>& highCap, const std::vector<int>& items);
std::vector<int> runDay(const std::vector<int>& params, const std::vector<int>& energy,
                        const std::vector<int>& blocked, const std::vector<int>& items);
// "Best plan" (CP-SAT on top of the built-in solver). Output = 4-int prefix
//   [exactStatus, gapPermille, millis, available] followed by the normal week/day output.
constexpr int kBestPrefix = 4;
std::vector<int> runWeekBest(const std::vector<int>& params, const std::vector<int>& capacity,
                             const std::vector<int>& highCap, const std::vector<int>& items, int timeLimitMs);
std::vector<int> runDayBest(const std::vector<int>& params, const std::vector<int>& energy,
                            const std::vector<int>& blocked, const std::vector<int>& items, int timeLimitMs);

std::vector<int> runQuick(const std::vector<int>& params, const std::vector<int>& energy,
                          const std::vector<int>& items);

}  // namespace horizon::flat
