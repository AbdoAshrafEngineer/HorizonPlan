#include <gtest/gtest.h>

#include <algorithm>
#include <chrono>

#include "cpsat_solver.h"
#include "solver.h"

using namespace horizon;

namespace {

#if defined(__SANITIZE_ADDRESS__)
constexpr long long kSpeedBudgetMicros = 400000;  // ASan/UBSan builds run ~10-20x slower
#else
constexpr long long kSpeedBudgetMicros = 20000;
#endif

DayItem block(int id, int duration, int load, int category = 0, int priority = 3) {
    DayItem it;
    it.id = id;
    it.duration = duration;
    it.load = load;
    it.category = category;
    it.priority = priority;
    return it;
}

std::vector<int> flatEnergy(int value) { return std::vector<int>(24, value); }

std::vector<int> larkEnergy() {
    std::vector<int> e(24, 2);
    for (int h = 7; h < 12; ++h) e[h] = 9;
    for (int h = 12; h < 14; ++h) e[h] = 6;
    for (int h = 14; h < 16; ++h) e[h] = 3;
    for (int h = 16; h < 20; ++h) e[h] = 6;
    return e;
}

DayInput workday() {
    DayInput in;
    in.energy = larkEnergy();
    in.blocked = {{0, 7 * 60}, {13 * 60, 13 * 60 + 30}, {22 * 60, 1440}};  // sleep, lunch, sleep
    return in;
}

bool overlaps(int s1, int e1, int s2, int e2) { return s1 < e2 && s2 < e1; }

void expectHardConstraints(const DayInput& in, const DayResult& r) {
    for (size_t i = 0; i < in.items.size(); ++i) {
        if (r.start[i] < 0) continue;
        const int s = r.start[i], e = s + in.items[i].duration;
        EXPECT_LE(e, 1440);
        if (in.items[i].pinnedStart >= 0) {
            EXPECT_EQ(s, in.items[i].pinnedStart);
            continue;
        }
        EXPECT_EQ(s % kSlotMinutes, 0);
        EXPECT_GE(s, in.nowMinute);
        for (const Interval& b : in.blocked) EXPECT_FALSE(overlaps(s, e, b.start, b.end)) << "anchor overlap";
        for (size_t j = 0; j < in.items.size(); ++j) {
            if (j == i || r.start[j] < 0) continue;
            EXPECT_FALSE(overlaps(s, e, r.start[j], r.start[j] + in.items[j].duration)) << "block overlap";
        }
    }
}

}  // namespace

TEST(DaySolver, PlacesAllItemsWithoutOverlap) {
    DayInput in = workday();
    for (int i = 0; i < 8; ++i) in.items.push_back(block(i, 30 + 15 * (i % 4), 1 + i % 3, i % 5));
    const DayResult r = solveDay(in, SolverConfig{});
    expectHardConstraints(in, r);
    for (int s : r.status) EXPECT_EQ(s, kScheduled);
    EXPECT_EQ(r.violations, 0);
}

TEST(DaySolver, PutsHighLoadInPeakEnergy) {
    DayInput in = workday();
    in.items.push_back(block(1, 60, 3));
    in.items.push_back(block(2, 60, 1));
    const DayResult r = solveDay(in, SolverConfig{});
    expectHardConstraints(in, r);
    const int hour = r.start[0] / 60;
    EXPECT_GE(hour, 7);
    EXPECT_LT(hour, 12) << "deep work should land in the 07:00-12:00 peak";
}

TEST(DaySolver, PinnedBlocksStayPut) {
    DayInput in = workday();
    DayItem pinned = block(1, 45, 2);
    pinned.pinnedStart = 9 * 60 + 7;  // odd minute on purpose
    in.items.push_back(pinned);
    for (int i = 0; i < 5; ++i) in.items.push_back(block(10 + i, 45, 3));
    const DayResult r = solveDay(in, SolverConfig{});
    expectHardConstraints(in, r);
    EXPECT_EQ(r.start[0], 9 * 60 + 7);
}

TEST(DaySolver, EnforcesBreakAfterNinetyContinuousMinutes) {
    DayInput in;
    in.energy = flatEnergy(8);
    in.blocked = {{0, 8 * 60}, {12 * 60, 1440}};  // only a 4 hour window
    for (int i = 0; i < 4; ++i) in.items.push_back(block(i, 45, 3));  // 180 min of deep work
    const DayResult r = solveDay(in, SolverConfig{});
    expectHardConstraints(in, r);
    EXPECT_EQ(r.violations, 0);

    // Re-derive cognitive runs and check none exceeds 90 minutes.
    std::vector<std::pair<int, int>> spans;
    for (size_t i = 0; i < in.items.size(); ++i)
        if (r.start[i] >= 0) spans.push_back({r.start[i], r.start[i] + in.items[i].duration});
    std::sort(spans.begin(), spans.end());
    int run = 0, lastEnd = -1000;
    for (auto [s, e] : spans) {
        run = (s - lastEnd >= 10) ? (e - s) : run + (e - s);
        lastEnd = e;
        EXPECT_LE(run, 90);
    }
    EXPECT_FALSE(r.breaks.empty()) << "a break block should be emitted after a 90 minute run";
    for (const Interval& b : r.breaks) EXPECT_EQ(b.end - b.start, 10);
}

TEST(DaySolver, BatchesSameCategoryBlocks) {
    DayInput in;
    in.energy = flatEnergy(5);
    in.blocked = {{0, 9 * 60}, {13 * 60, 1440}};
    // Alternating categories, low load so breaks do not interfere.
    for (int i = 0; i < 6; ++i) in.items.push_back(block(i, 30, 1, i % 2 == 0 ? 0 : 3));
    SolverConfig cfg;
    cfg.weights.context = 40;
    const DayResult r = solveDay(in, cfg);
    expectHardConstraints(in, r);
    std::vector<std::pair<int, int>> order;
    for (size_t i = 0; i < in.items.size(); ++i) order.push_back({r.start[i], in.items[i].category});
    std::sort(order.begin(), order.end());
    int switches = 0;
    for (size_t k = 1; k < order.size(); ++k) switches += order[k].second != order[k - 1].second;
    EXPECT_LE(switches, 1);
}

TEST(DaySolver, WarmStartAvoidsUnneededMoves) {
    DayInput in;
    in.energy = flatEnergy(5);
    in.blocked = {{0, 8 * 60}, {20 * 60, 1440}};
    for (int i = 0; i < 4; ++i) {
        DayItem it = block(i, 30, 1, 0);
        it.prevStart = 9 * 60 + i * 120;
        in.items.push_back(it);
    }
    SolverConfig cfg;
    cfg.weights.stability = 20;
    cfg.weights.urgency = 0;
    const DayResult r = solveDay(in, cfg);
    for (size_t i = 0; i < in.items.size(); ++i) EXPECT_EQ(r.start[i], in.items[i].prevStart);
}

TEST(DaySolver, RespectsNowCutoff) {
    DayInput in = workday();
    in.nowMinute = 15 * 60 + 2;
    for (int i = 0; i < 3; ++i) in.items.push_back(block(i, 30, 2));
    const DayResult r = solveDay(in, SolverConfig{});
    expectHardConstraints(in, r);
    for (int s : r.start) EXPECT_GE(s, 15 * 60 + 5);
}

TEST(DaySolver, DefersWhatDoesNotFit) {
    DayInput in;
    in.energy = flatEnergy(5);
    in.blocked = {{0, 9 * 60}, {10 * 60, 1440}};  // one free hour
    in.items.push_back(block(1, 45, 1, 0, 5));
    in.items.push_back(block(2, 45, 1, 0, 1));
    const DayResult r = solveDay(in, SolverConfig{});
    expectHardConstraints(in, r);
    EXPECT_EQ(r.status[0], kScheduled);
    EXPECT_EQ(r.status[1], kDeferred);
    EXPECT_EQ(r.reason[1], kReasonNoGap);
}

TEST(DaySolver, DeterministicAndFast) {
    DayInput in = workday();
    for (int i = 0; i < 14; ++i) in.items.push_back(block(i, 30 + 15 * (i % 3), 1 + i % 3, i % 5, 1 + i % 5));
    const auto t0 = std::chrono::steady_clock::now();
    const DayResult a = solveDay(in, SolverConfig{});
    const auto us = std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now() - t0).count();
    expectHardConstraints(in, a);
    std::printf("[ info ] day: 14 items, %d iterations in %lld us\n", a.iterations, static_cast<long long>(us));
    EXPECT_LT(us, kSpeedBudgetMicros);
    // Determinism is checked with the time cap out of the way: the 15 ms cap is only a safety
    // net, and slow (sanitizer) builds can hit it at different iterations.
    SolverConfig reproducible;
    reproducible.timeBudgetMicros = 60 * 1000 * 1000;
    EXPECT_EQ(solveDay(in, reproducible).start, solveDay(in, reproducible).start);
}

// Regression (user report): with free time now, re-optimizing today must not leave a normal task
// hours later just because it was planned there earlier or energy is a bit better later.
TEST(DaySolver, TodayUsesFreeTimeNowInsteadOfLater) {
    DayInput in;
    in.energy.assign(24, 5);
    for (int h = 14; h < 17; ++h) in.energy[h] = 3;  // afternoon dip
    in.nowMinute = 15 * 60 + 25;
    in.blocked = {{16 * 60 + 50, 17 * 60 + 25}};    // prayer anchor
    DayItem workout{1, 30, 3, 2, 3, -1, 17 * 60 + 30};  // planned this morning for 17:30
    in.items = {workout};
    for (bool exact : {false, true}) {
        const DayResult r = exact ? solveDayBest(in, SolverConfig{}, 500, nullptr) : solveDay(in, SolverConfig{});
        ASSERT_GE(r.start[0], 0);
        EXPECT_LT(r.start[0], 16 * 60 + 50) << (exact ? "best" : "fast") << " plan left the free time unused";
    }
}

TEST(DaySolver, FutureDaysKeepEnergyAlignment) {
    DayInput in;
    in.energy.assign(24, 3);
    for (int h = 9; h < 12; ++h) in.energy[h] = 9;
    in.nowMinute = 0;  // not today
    in.items = {DayItem{1, 60, 3, 3, 0, -1, -1}};
    const DayResult r = solveDay(in, SolverConfig{});
    EXPECT_GE(r.start[0], 9 * 60);
    EXPECT_LE(r.start[0] + 60, 12 * 60);
}
