// HorizonPlan native Operations Research engine.
//
// Pure C++17, no Android or JNI dependencies, so it can be unit-tested on the host
// (see native-tests/). The JNI layer (jni_bridge.cpp) only flattens/unflattens arrays.
//
// Two tiers:
//   * solveWeek  - macro allocation of items to days 0..N-1 (simulated annealing over
//                  day assignments + greedy constraint repair with eviction).
//   * solveDay   - exact start minutes for one day on a 5-minute grid (simulated
//                  annealing over start slots, energy alignment, batching, warm start).
// plus rankQuickWindow - picks the best items that fit into "I have X minutes now".
//
// Determinism: a fixed seed + a fixed iteration budget give identical output on every
// device. The wall-clock budget is only a safety net and normally never triggers.
#pragma once

#include <cstdint>
#include <vector>

namespace horizon {

// ---------------------------------------------------------------- status & reasons
enum Status : int {
    kScheduled = 0,
    kDeferred = 1,          // deferred / over capacity (can be planned later)
    kDeadlineConflict = 2,  // cannot be done before its deadline inside the horizon
};

enum Reason : int {
    kReasonNone = 0,
    kReasonOverCapacity = 1,   // capacity was used by higher-value items
    kReasonHighLoadCap = 2,    // daily anti-burnout cap for high cognitive load blocked it
    kReasonPrereqUnmet = 3,    // its prerequisite could not be scheduled first
    kReasonWindowEmpty = 4,    // earliest allowed day is after the deadline
    kReasonTooLarge = 5,       // longer than any free day in its window
    kReasonNoGap = 6,          // (day tier) no free gap that respects anchors/breaks
};

constexpr int kNoDay = -1;
constexpr int kMinutesPerDay = 1440;
constexpr int kSlotMinutes = 5;
constexpr int kSlotsPerDay = kMinutesPerDay / kSlotMinutes;  // 288
constexpr int kHighLoad = 3;
// Week balance: only days with at least this much free time count, with a small scale so
// that spreading work never outweighs doing it.
constexpr int kMinBalanceCapacity = 120;
// Today only: cost per hour of leaving free time unused before a block, relative to the urgency
// weight. Idle time now is lost for good, so "later today" must earn its place (better energy).
constexpr double kTodayDelayFactor = 1.5;
// Today only: moving a block EARLIER into free time is cheap; moving it later keeps full cost.
constexpr double kEarlierMoveStability = 0.25;

/** Shared day-tier placement terms (fast solver, exact check and HiGHS use the same numbers). */
inline double todayDelayCost(int urgencyWeight, int priorityW, int duration, int start, int nowMinute) {
    if (nowMinute <= 0 || start <= nowMinute) return 0.0;
    return urgencyWeight * kTodayDelayFactor * priorityW * duration / 60.0 * (start - nowMinute) / 60.0;
}
inline double moveCost(int stabilityWeight, int start, int prevStart, int nowMinute) {
    if (prevStart < 0) return 0.0;
    const double moved = (start > prevStart ? start - prevStart : prevStart - start) / 15.0;
    const bool earlierToday = nowMinute > 0 && start < prevStart;
    return stabilityWeight * moved * (earlierToday ? kEarlierMoveStability : 1.0);
}
constexpr double kVarianceScale = 2.0;

// ---------------------------------------------------------------- tunables
struct Weights {
    int priority = 10;   // value of completing work, scaled by priority weight
    int learning = 8;    // value per learning session minute (scaled like priority)
    int variance = 60;   // penalty on uneven daily utilisation (week tier)
    int energy = 3;      // energy-alignment reward (day tier)
    int context = 12;    // penalty per category switch between consecutive blocks
    int stability = 2;   // warm-start penalty for moving already planned items
    int urgency = 2;     // small preference for earlier placement of important work
};

struct SolverConfig {
    std::uint32_t seed = 20261205u;
    int maxIterations = 20000;
    int timeBudgetMicros = 15000;  // hard stop (safety net), 15 ms
    Weights weights;
};

// Priority 1..5 -> weight 1, 2, 4, 7, 11 (convex: one P5 beats two P3 items).
int priorityWeight(int priority);

// ---------------------------------------------------------------- tier 1: week
struct WeekItem {
    int id = 0;
    int duration = 30;        // minutes
    int priority = 3;         // 1..5
    int load = 2;             // 1..3
    int category = 0;
    int earliestDay = 0;      // first allowed day index
    int deadlineDay = 6;      // last allowed day index (may be < 0 for overdue, > horizon)
    int prereq = -1;          // index into items (must be on same or earlier day)
    bool learning = false;
    int prevDay = kNoDay;     // warm start: day it had in the previous plan
    int fixedDay = kNoDay;    // if >= 0 the item is locked to this day
};

struct WeekInput {
    std::vector<int> capacity;      // free minutes per day (after anchors and pins)
    std::vector<int> highLoadCap;   // remaining high-load minutes per day
    std::vector<WeekItem> items;
};

struct WeekResult {
    std::vector<int> day;      // per item, kNoDay when not scheduled
    std::vector<int> status;   // Status
    std::vector<int> reason;   // Reason
    std::vector<int> dayMinutes;
    std::vector<int> dayHighLoad;
    int totalDemand = 0;
    int totalCapacity = 0;
    int overCapacity = 0;      // max(0, demand - capacity)
    int scheduledMinutes = 0;
    int deferredMinutes = 0;
    int iterations = 0;
    double objective = 0.0;
};

WeekResult solveWeek(const WeekInput& input, const SolverConfig& config);

// ---------------------------------------------------------------- tier 2: day
struct Interval {
    int start = 0;  // minute from midnight, inclusive
    int end = 0;    // exclusive
};

struct DayItem {
    int id = 0;
    int duration = 30;
    int priority = 3;
    int load = 2;
    int category = 0;
    int pinnedStart = -1;  // >= 0 locks the start minute
    int prevStart = -1;    // warm start, -1 if new
    int minPiece = 0;      // > 0: may be split into pieces of at least this many minutes
};

/** One piece of a split day item. */
struct DayPiece {
    int item = 0;
    int start = 0;
    int duration = 0;
};

struct DayInput {
    std::vector<Interval> blocked;  // anchors and already-done blocks
    std::vector<int> energy;        // 24 values 1..10
    std::vector<DayItem> items;
    int nowMinute = 0;              // nothing unpinned may start before this
    int breakAfter = 90;            // continuous cognitive minutes before a break
    int breakLength = 10;           // break length; a gap this long resets the counter
};

struct DayResult {
    std::vector<int> start;    // per item, -1 if unplaced
    std::vector<int> status;   // Status (kScheduled or kDeferred)
    std::vector<int> reason;
    std::vector<Interval> breaks;
    int violations = 0;        // break-rule violations caused by user pins only
    int iterations = 0;
    double objective = 0.0;
    /** Pieces of items that were split (two or more per such item); start[] holds the first piece. */
    std::vector<DayPiece> pieces;
};

DayResult solveDay(const DayInput& input, const SolverConfig& config);

/**
 * Preemption pass ("exploit every minute"): splits items that allow it (minPiece > 0) so that
 * free gaps are used — pulls part of a later block into an earlier gap, or places a block that
 * fits no single gap across several gaps. Every piece is at least minPiece long, items get at
 * most kMaxPieces pieces, and each extra piece costs like a context switch. A move is kept only
 * if the full objective improves and no break-rule violation is added.
 */
DayResult splitToFillGaps(const DayInput& input, const SolverConfig& config, const DayResult& plan);
constexpr int kMaxPieces = 4;

// ---------------------------------------------------------------- plan evaluation
// Score / validate a plan produced elsewhere (e.g. by CP-SAT) with exactly the same rules,
// objective and diagnostics as the built-in solvers.
bool weekFeasible(const WeekInput& input, const std::vector<int>& days);
WeekResult evaluateWeek(const WeekInput& input, const SolverConfig& config, const std::vector<int>& days);
// valid == false if a block overlaps an anchor/another block, starts before now, or is off-grid.
DayResult evaluateDay(const DayInput& input, const SolverConfig& config, const std::vector<int>& starts, bool* valid);

// ---------------------------------------------------------------- quick window
struct QuickCandidate {
    int id = 0;
    int duration = 30;
    int priority = 3;
    int load = 2;
    int category = 0;
    int daysToDeadline = 7;  // negative if overdue
};

// Returns up to topK candidate indices (best first) that fit into windowMinutes.
std::vector<int> rankQuickWindow(const std::vector<QuickCandidate>& candidates,
                                 int windowMinutes, int energyNow, int topK,
                                 const Weights& weights);

// ---------------------------------------------------------------- utilities
// Deterministic, platform-independent RNG (xorshift32 + Lemire-free modulo bound).
class Rng {
public:
    explicit Rng(std::uint32_t seed) : state_(seed == 0 ? 0x9E3779B9u : seed) {}
    std::uint32_t next() {
        std::uint32_t x = state_;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        state_ = x;
        return x;
    }
    // Uniform integer in [lo, hi] (inclusive). Requires lo <= hi.
    int range(int lo, int hi) {
        const std::uint32_t span = static_cast<std::uint32_t>(hi - lo) + 1u;
        return lo + static_cast<int>(next() % span);
    }
    // Uniform double in [0, 1).
    double unit() { return (next() >> 8) * (1.0 / 16777216.0); }

private:
    std::uint32_t state_;
};

}  // namespace horizon
