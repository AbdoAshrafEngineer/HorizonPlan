// Edge cases and randomized property tests for both solver tiers and the exact "Best plan" mode.
// Properties checked on every plan: hard constraints hold, Best plan is never worse than the
// fast plan, results are deterministic, and nothing crashes on degenerate input.
#include <gtest/gtest.h>

#include <algorithm>
#include <random>

#include "cpsat_solver.h"
#include "flat_codec.h"
#include "solver.h"

using namespace horizon;

namespace {

void checkWeek(const WeekInput& in, const WeekResult& r) {
    const int days = static_cast<int>(in.capacity.size());
    ASSERT_EQ(r.day.size(), in.items.size());
    std::vector<int> minutes(days, 0), high(days, 0);
    for (size_t i = 0; i < in.items.size(); ++i) {
        const int d = r.day[i];
        if (d == kNoDay) continue;
        ASSERT_GE(d, 0);
        ASSERT_LT(d, days);
        const WeekItem& it = in.items[i];
        minutes[d] += it.duration;
        if (it.load >= kHighLoad) high[d] += it.duration;
        if (it.fixedDay >= 0 && it.fixedDay < days) EXPECT_EQ(d, it.fixedDay);
        if (it.deadlineDay >= 0 && it.fixedDay < 0) EXPECT_LE(d, it.deadlineDay) << "after deadline";
        if (it.fixedDay < 0) EXPECT_GE(d, it.earliestDay);
        const int p = it.prereq;
        if (p >= 0 && p < static_cast<int>(in.items.size()) && p != static_cast<int>(i)) {
            ASSERT_NE(r.day[p], kNoDay) << "dependent scheduled without its prerequisite";
            EXPECT_LE(r.day[p], d);
        }
    }
    for (int d = 0; d < days; ++d) {
        EXPECT_LE(minutes[d], std::max(0, in.capacity[d])) << "capacity exceeded on day " << d;
        if (d < static_cast<int>(in.highLoadCap.size())) EXPECT_LE(high[d], std::max(0, in.highLoadCap[d]));
    }
}

void checkDay(const DayInput& in, const DayResult& r) {
    ASSERT_EQ(r.start.size(), in.items.size());
    std::vector<std::pair<int, int>> spans;
    for (size_t i = 0; i < in.items.size(); ++i) {
        const DayItem& it = in.items[i];
        const int s = r.start[i];
        if (it.pinnedStart >= 0) {
            EXPECT_EQ(s, it.pinnedStart) << "pinned block moved";
            continue;
        }
        if (s < 0) continue;
        EXPECT_GE(s, in.nowMinute) << "scheduled in the past";
        EXPECT_EQ(s % kSlotMinutes, 0) << "off the 5-minute grid";
        EXPECT_LE(s + it.duration, kMinutesPerDay);
        for (const Interval& b : in.blocked) EXPECT_TRUE(s + it.duration <= b.start || s >= b.end) << "overlaps an anchor";
        spans.emplace_back(s, s + it.duration);
    }
    std::sort(spans.begin(), spans.end());
    for (size_t k = 1; k < spans.size(); ++k) EXPECT_LE(spans[k - 1].second, spans[k].first) << "blocks overlap";
}

// The 15 ms time budget is a safety net; with it out of the way the search stops on the
// iteration cap, which makes results reproducible even under slow sanitizer builds.
SolverConfig reproducible() {
    SolverConfig c;
    c.timeBudgetMicros = 60 * 1000 * 1000;
    return c;
}

std::vector<int> energyCurve() {
    std::vector<int> e(24, 3);
    for (int h = 8; h < 13; ++h) e[h] = 9;
    for (int h = 13; h < 18; ++h) e[h] = 6;
    return e;
}

WeekInput randomWeek(std::mt19937& rng) {
    std::uniform_int_distribution<int> cap(0, 360), n(0, 30), dur(1, 18), pr(1, 5), ld(1, 3), day(-2, 9), coin(0, 9);
    WeekInput in;
    for (int d = 0; d < 7; ++d) {
        in.capacity.push_back(coin(rng) == 0 ? 0 : cap(rng));
        in.highLoadCap.push_back(coin(rng) < 3 ? 60 : 240);
    }
    const int count = n(rng);
    for (int i = 0; i < count; ++i) {
        WeekItem it;
        it.id = i;
        it.duration = dur(rng) * 5;
        it.priority = pr(rng);
        it.load = ld(rng);
        it.category = i % 4;
        it.earliestDay = std::max(0, day(rng) / 2);
        it.deadlineDay = day(rng);
        if (it.deadlineDay >= 0 && it.deadlineDay < it.earliestDay) it.deadlineDay = it.earliestDay;
        if (i > 0 && coin(rng) < 3) it.prereq = std::uniform_int_distribution<int>(0, i - 1)(rng);
        it.learning = coin(rng) < 2;
        if (coin(rng) < 2) it.prevDay = std::uniform_int_distribution<int>(0, 6)(rng);
        in.items.push_back(it);
    }
    return in;
}

DayInput randomDay(std::mt19937& rng) {
    std::uniform_int_distribution<int> n(0, 12), dur(1, 24), pr(1, 5), ld(1, 3), coin(0, 9), at(0, 280);
    DayInput in;
    in.energy = energyCurve();
    in.nowMinute = coin(rng) < 5 ? 0 : at(rng) * 5;
    for (int b = 0, nb = coin(rng) % 4; b < nb; ++b) {
        const int s = at(rng) * 5;
        in.blocked.push_back({s, std::min(kMinutesPerDay, s + 30 + 5 * coin(rng))});
    }
    const int count = n(rng);
    for (int i = 0; i < count; ++i) {
        DayItem it;
        it.id = i;
        it.duration = dur(rng) * 5;
        it.priority = pr(rng);
        it.load = ld(rng);
        it.category = i % 3;
        if (coin(rng) < 2) it.prevStart = at(rng) * 5;
        in.items.push_back(it);
    }
    return in;
}

}  // namespace

// ------------------------------------------------------------------ week edge cases
TEST(WeekEdge, EmptyInputs) {
    WeekInput none;
    WeekResult r = solveWeek(none, SolverConfig{});
    EXPECT_TRUE(r.day.empty());
    WeekInput noItems;
    noItems.capacity.assign(7, 300);
    noItems.highLoadCap.assign(7, 240);
    EXPECT_TRUE(solveWeekBest(noItems, SolverConfig{}, 200, nullptr).day.empty());
}

TEST(WeekEdge, ZeroCapacityDefersEverything) {
    WeekInput in;
    in.capacity.assign(7, 0);
    in.highLoadCap.assign(7, 0);
    for (int i = 0; i < 5; ++i) in.items.push_back(WeekItem{i, 60, 3, 2, 0, 0, 6});
    for (const WeekResult& r : {solveWeek(in, SolverConfig{}), solveWeekBest(in, SolverConfig{}, 500, nullptr)}) {
        checkWeek(in, r);
        for (int d : r.day) EXPECT_EQ(d, kNoDay);
        EXPECT_EQ(r.scheduledMinutes, 0);
        EXPECT_EQ(r.deferredMinutes, 300);
    }
}

TEST(WeekEdge, ItemLargerThanAnyDayIsDeferred) {
    WeekInput in;
    in.capacity.assign(7, 120);
    in.highLoadCap.assign(7, 240);
    in.items.push_back(WeekItem{1, 180, 5, 1, 0, 0, 6});
    WeekResult r = solveWeekBest(in, SolverConfig{}, 500, nullptr);
    EXPECT_EQ(r.day[0], kNoDay);
}

TEST(WeekEdge, DeferredPrerequisiteDefersItsDependent) {
    WeekInput in;
    in.capacity.assign(7, 100);
    in.highLoadCap.assign(7, 240);
    in.items.push_back(WeekItem{0, 300, 1, 1, 0, 0, 6});  // cannot fit anywhere
    WeekItem dep{1, 30, 5, 1, 0, 0, 6};
    dep.prereq = 0;
    in.items.push_back(dep);
    for (const WeekResult& r : {solveWeek(in, SolverConfig{}), solveWeekBest(in, SolverConfig{}, 500, nullptr)}) {
        checkWeek(in, r);
        EXPECT_EQ(r.day[1], kNoDay);
    }
}

TEST(WeekEdge, SelfAndOutOfRangePrerequisitesAreIgnored) {
    WeekInput in;
    in.capacity.assign(7, 200);
    in.highLoadCap.assign(7, 240);
    WeekItem a{0, 30, 3, 1, 0, 0, 6};
    a.prereq = 0;
    WeekItem b{1, 30, 3, 1, 0, 0, 6};
    b.prereq = 99;
    in.items = {a, b};
    WeekResult r = solveWeekBest(in, SolverConfig{}, 500, nullptr);
    EXPECT_NE(r.day[0], kNoDay);
    EXPECT_NE(r.day[1], kNoDay);
}

TEST(WeekEdge, OverdueItemsAreScheduled) {
    WeekInput in;
    in.capacity.assign(7, 120);
    in.highLoadCap.assign(7, 240);
    in.items.push_back(WeekItem{0, 60, 4, 2, 0, 0, -1});
    WeekResult r = solveWeekBest(in, SolverConfig{}, 500, nullptr);
    ASSERT_NE(r.day[0], kNoDay);
    EXPECT_EQ(r.day[0], 0) << "overdue work should land as early as possible";
}

TEST(WeekEdge, FixedDayAndSingleDayHorizon) {
    WeekInput in;
    in.capacity = {240};
    in.highLoadCap = {240};
    WeekItem f{0, 60, 3, 2, 0, 0, 6};
    f.fixedDay = 0;
    in.items = {f, WeekItem{1, 150, 3, 2, 0, 0, 6}};  // both fit: the day-0-only item must land on day 0
    WeekResult r = solveWeekBest(in, SolverConfig{}, 500, nullptr);
    checkWeek(in, r);
    EXPECT_EQ(r.day[0], 0);
}

TEST(WeekEdge, TinyTimeLimitStillReturnsValidPlan) {
    std::mt19937 rng(7);
    WeekInput in = randomWeek(rng);
    WeekResult r = solveWeekBest(in, SolverConfig{}, 1, nullptr);
    checkWeek(in, r);
}

// ------------------------------------------------------------------ day edge cases
TEST(DayEdge, EmptyAndFullyBlockedDay) {
    DayInput in;
    in.energy = energyCurve();
    EXPECT_TRUE(solveDayBest(in, SolverConfig{}, 200, nullptr).start.empty());
    in.blocked = {{0, kMinutesPerDay}};
    in.items.push_back(DayItem{0, 30, 3, 2, 0, -1, -1});
    for (const DayResult& r : {solveDay(in, SolverConfig{}), solveDayBest(in, SolverConfig{}, 300, nullptr)}) {
        checkDay(in, r);
        EXPECT_EQ(r.start[0], -1);
    }
}

TEST(DayEdge, NowAtEndOfDayPlacesNothingNew) {
    DayInput in;
    in.energy = energyCurve();
    in.nowMinute = kMinutesPerDay - 10;
    in.items.push_back(DayItem{0, 30, 5, 1, 0, -1, -1});
    DayResult r = solveDayBest(in, SolverConfig{}, 300, nullptr);
    EXPECT_EQ(r.start[0], -1);
}

TEST(DayEdge, PinnedBlocksAreKeptEvenWhenOverlappingAnchors) {
    DayInput in;
    in.energy = energyCurve();
    in.blocked = {{600, 660}};
    in.items.push_back(DayItem{0, 60, 3, 3, 0, 610, -1});
    in.items.push_back(DayItem{1, 45, 3, 2, 1, -1, -1});
    DayResult r = solveDayBest(in, SolverConfig{}, 300, nullptr);
    EXPECT_EQ(r.start[0], 610);
    checkDay(in, r);
}

TEST(DayEdge, MissingEnergyCurveFallsBackSafely) {
    DayInput in;  // energy left empty on purpose
    in.items.push_back(DayItem{0, 60, 3, 2, 0, -1, -1});
    DayResult r = solveDayBest(in, SolverConfig{}, 300, nullptr);
    checkDay(in, r);
    EXPECT_GE(r.start[0], 0);
}

// ------------------------------------------------------------------ codec edge cases
TEST(CodecEdge, BestModePrefixAndPayload) {
    std::vector<int> params(16, 0);
    params[1] = 2000;
    params[2] = 15000;
    params[3] = 10;
    params[5] = 60;
    params[10] = 90;
    params[11] = 10;
    const std::vector<int> cap(7, 240), high(7, 240);
    std::vector<int> items = {1, 60, 3, 2, 0, 0, 6, -1, 0, -1, -1};
    const std::vector<int> best = flat::runWeekBest(params, cap, high, items, 300);
    const std::vector<int> fast = flat::runWeek(params, cap, high, items);
    ASSERT_GT(best.size(), static_cast<size_t>(flat::kBestPrefix));
    EXPECT_GE(best[0], kExactNotRun);
    EXPECT_LE(best[0], kExactOptimal);
    EXPECT_EQ(best[3], exactSolverAvailable() ? 1 : 0);
    EXPECT_EQ(best.size() - flat::kBestPrefix, fast.size()) << "payload layout must match the fast result";
}

TEST(CodecEdge, MalformedArraysDoNotCrash) {
    std::vector<int> params(16, 0);
    const std::vector<int> cap(7, 240), high(7, 240);
    std::vector<int> partial = {1, 60, 3};  // not a multiple of the item stride
    EXPECT_NO_FATAL_FAILURE(flat::runWeek(params, cap, high, partial));
    EXPECT_NO_FATAL_FAILURE(flat::runWeek({}, {}, {}, {}));
    EXPECT_NO_FATAL_FAILURE(flat::runDay(params, {}, {1}, partial));
    EXPECT_NO_FATAL_FAILURE(flat::runDay(params, {}, {}, {1, 60, 3, 2, 0, -1, -1, 9999}));
}

// ------------------------------------------------------------------ randomized properties
TEST(Property, RandomWeeksValidNeverWorseAndDeterministic) {
    std::mt19937 rng(20261205);
    const SolverConfig config = reproducible();
    for (int round = 0; round < 60; ++round) {
        SCOPED_TRACE("round " + std::to_string(round));
        const WeekInput in = randomWeek(rng);
        const WeekResult fast = solveWeek(in, config);
        checkWeek(in, fast);
        EXPECT_EQ(fast.day, solveWeek(in, config).day) << "fast plan not deterministic";
        ExactInfo info;
        const WeekResult best = solveWeekBest(in, config, 400, &info);
        checkWeek(in, best);
        EXPECT_GE(best.objective, fast.objective - 1e-6) << "Best plan worse than fast";
        EXPECT_EQ(best.scheduledMinutes + best.deferredMinutes, best.totalDemand);
    }
}

TEST(Property, RandomDaysValidAndNeverWorse) {
    std::mt19937 rng(42);
    const SolverConfig config = reproducible();
    for (int round = 0; round < 60; ++round) {
        SCOPED_TRACE("round " + std::to_string(round));
        const DayInput in = randomDay(rng);
        const DayResult fast = solveDay(in, config);
        checkDay(in, fast);
        EXPECT_EQ(fast.start, solveDay(in, config).start) << "fast day not deterministic";
        const DayResult best = solveDayBest(in, config, 300, nullptr);
        checkDay(in, best);
        EXPECT_GE(best.objective, fast.objective - 1e-6);
        EXPECT_LE(best.violations, fast.violations);
    }
}
