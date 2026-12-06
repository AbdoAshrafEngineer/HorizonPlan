#include <gtest/gtest.h>

#include <algorithm>
#include <chrono>

#include "solver.h"

using namespace horizon;

namespace {

#if defined(__SANITIZE_ADDRESS__)
constexpr long long kSpeedBudgetMicros = 400000;  // ASan/UBSan builds run ~10-20x slower
#else
constexpr long long kSpeedBudgetMicros = 20000;
#endif

WeekItem task(int id, int duration, int priority, int load, int deadline, int earliest = 0) {
    WeekItem it;
    it.id = id;
    it.duration = duration;
    it.priority = priority;
    it.load = load;
    it.deadlineDay = deadline;
    it.earliestDay = earliest;
    return it;
}

WeekInput uniformWeek(int capacityPerDay, int highCap = 10000) {
    WeekInput in;
    in.capacity.assign(7, capacityPerDay);
    in.highLoadCap.assign(7, highCap);
    return in;
}

void expectHardConstraints(const WeekInput& in, const WeekResult& r) {
    std::vector<int> minutes(in.capacity.size(), 0), high(in.capacity.size(), 0);
    for (size_t i = 0; i < in.items.size(); ++i) {
        const int d = r.day[i];
        if (d == kNoDay) continue;
        const WeekItem& it = in.items[i];
        minutes[d] += it.duration;
        if (it.load >= 3) high[d] += it.duration;
        if (it.deadlineDay >= 0) {
            EXPECT_LE(d, it.deadlineDay) << "item " << it.id << " after its deadline";
        }
        EXPECT_GE(d, it.earliestDay);
        if (it.prereq >= 0) {
            ASSERT_NE(r.day[it.prereq], kNoDay) << "dependent scheduled without prerequisite";
            EXPECT_LE(r.day[it.prereq], d) << "prerequisite after dependent";
        }
    }
    for (size_t d = 0; d < in.capacity.size(); ++d) {
        EXPECT_LE(minutes[d], in.capacity[d]) << "capacity exceeded on day " << d;
        EXPECT_LE(high[d], in.highLoadCap[d]) << "high-load cap exceeded on day " << d;
        EXPECT_EQ(minutes[d], r.dayMinutes[d]);
    }
}

}  // namespace

TEST(WeekSolver, SchedulesEverythingWhenCapacityAllows) {
    WeekInput in = uniformWeek(240);
    for (int i = 0; i < 14; ++i) in.items.push_back(task(i, 60, 1 + i % 5, 1 + i % 3, 6));
    const WeekResult r = solveWeek(in, SolverConfig{});
    expectHardConstraints(in, r);
    for (int s : r.status) EXPECT_EQ(s, kScheduled);
    EXPECT_EQ(r.scheduledMinutes, 14 * 60);
    EXPECT_EQ(r.overCapacity, 0);
}

TEST(WeekSolver, BalancesLoadAcrossDays) {
    WeekInput in = uniformWeek(300);
    for (int i = 0; i < 14; ++i) in.items.push_back(task(i, 60, 3, 2, 6));
    const WeekResult r = solveWeek(in, SolverConfig{});
    expectHardConstraints(in, r);
    const auto [mn, mx] = std::minmax_element(r.dayMinutes.begin(), r.dayMinutes.end());
    EXPECT_LE(*mx - *mn, 60) << "variance penalty should spread equal work evenly";
}

TEST(WeekSolver, RespectsDeadlinesAndEarliestDays) {
    WeekInput in = uniformWeek(120);
    in.items.push_back(task(1, 90, 5, 3, 0));      // due today
    in.items.push_back(task(2, 60, 2, 1, 6, 4));   // not before day 4
    in.items.push_back(task(3, 120, 4, 2, 2));
    const WeekResult r = solveWeek(in, SolverConfig{});
    expectHardConstraints(in, r);
    EXPECT_EQ(r.day[0], 0);
    EXPECT_GE(r.day[1], 4);
    EXPECT_LE(r.day[2], 2);
}

TEST(WeekSolver, KeepsPrerequisiteOrder) {
    WeekInput in = uniformWeek(60);
    // Chain of 6 learning sessions, each 45 min: one per day at most.
    for (int i = 0; i < 6; ++i) {
        WeekItem it = task(100 + i, 45, 3, 3, 6);
        it.learning = true;
        it.prereq = i == 0 ? -1 : i - 1;
        in.items.push_back(it);
    }
    const WeekResult r = solveWeek(in, SolverConfig{});
    expectHardConstraints(in, r);
    for (int i = 1; i < 6; ++i) EXPECT_LE(r.day[i - 1], r.day[i]);
}

TEST(WeekSolver, EnforcesHighLoadBurnoutCap) {
    WeekInput in = uniformWeek(600, 120);
    for (int i = 0; i < 10; ++i) in.items.push_back(task(i, 60, 5, 3, 6));
    const WeekResult r = solveWeek(in, SolverConfig{});
    expectHardConstraints(in, r);
    for (int h : r.dayHighLoad) EXPECT_LE(h, 120);
    int scheduled = std::count(r.status.begin(), r.status.end(), kScheduled);
    EXPECT_EQ(scheduled, 10);  // 7 days * 120 = 840 >= 600
}

TEST(WeekSolver, DefersLowestPriorityWhenOverCapacity) {
    WeekInput in = uniformWeek(60);
    for (int i = 0; i < 7; ++i) in.items.push_back(task(i, 60, 5, 2, 10));   // fill everything
    for (int i = 7; i < 10; ++i) in.items.push_back(task(i, 60, 1, 2, 10));  // low priority
    const WeekResult r = solveWeek(in, SolverConfig{});
    expectHardConstraints(in, r);
    for (int i = 0; i < 7; ++i) EXPECT_EQ(r.status[i], kScheduled);
    for (int i = 7; i < 10; ++i) {
        EXPECT_EQ(r.status[i], kDeferred);  // deadline beyond horizon -> plain deferral
        EXPECT_EQ(r.reason[i], kReasonOverCapacity);
    }
    EXPECT_EQ(r.overCapacity, 180);
    EXPECT_EQ(r.deferredMinutes, 180);
}

TEST(WeekSolver, ReportsDeadlineConflicts) {
    WeekInput in = uniformWeek(60);
    in.items.push_back(task(1, 60, 5, 2, 1));
    in.items.push_back(task(2, 60, 5, 2, 1));
    in.items.push_back(task(3, 60, 1, 2, 1));     // third item cannot fit by day 1
    in.items.push_back(task(4, 30, 3, 2, 2, 4));  // earliest after deadline
    in.items.push_back(task(5, 500, 3, 2, 6));    // bigger than any day
    const WeekResult r = solveWeek(in, SolverConfig{});
    expectHardConstraints(in, r);
    EXPECT_EQ(r.status[2], kDeadlineConflict);
    EXPECT_EQ(r.reason[2], kReasonOverCapacity);
    EXPECT_EQ(r.status[3], kDeadlineConflict);
    EXPECT_EQ(r.reason[3], kReasonWindowEmpty);
    EXPECT_EQ(r.reason[4], kReasonTooLarge);
}

TEST(WeekSolver, HighValueItemEvictsLowValueItems) {
    WeekInput in;
    in.capacity = {120};
    in.highLoadCap = {120};
    in.items.push_back(task(1, 60, 1, 1, 0));
    in.items.push_back(task(2, 60, 1, 1, 0));
    in.items.push_back(task(3, 120, 5, 1, 0));
    SolverConfig cfg;
    cfg.maxIterations = 0;  // repair alone must find it
    const WeekResult r = solveWeek(in, cfg);
    EXPECT_EQ(r.status[2], kScheduled);
    EXPECT_EQ(r.dayMinutes[0], 120);
}

TEST(WeekSolver, OverdueItemsAreScheduledEarly) {
    WeekInput in = uniformWeek(180);
    WeekItem overdue = task(1, 60, 3, 2, -2);
    in.items.push_back(overdue);
    for (int i = 0; i < 6; ++i) in.items.push_back(task(10 + i, 60, 3, 2, 6));
    const WeekResult r = solveWeek(in, SolverConfig{});
    EXPECT_EQ(r.status[0], kScheduled);
    EXPECT_LE(r.day[0], 1);
}

TEST(WeekSolver, WarmStartKeepsPreviousDays) {
    WeekInput in = uniformWeek(240);
    for (int i = 0; i < 7; ++i) {
        WeekItem it = task(i, 60, 3, 2, 6);
        it.prevDay = 6 - i;
        in.items.push_back(it);
    }
    SolverConfig cfg;
    cfg.weights.stability = 50;
    const WeekResult r = solveWeek(in, cfg);
    for (int i = 0; i < 7; ++i) EXPECT_EQ(r.day[i], 6 - i);
}

TEST(WeekSolver, FixedDaysAreHonoured) {
    WeekInput in = uniformWeek(240);
    WeekItem pinned = task(1, 60, 1, 1, 6);
    pinned.fixedDay = 5;
    in.items.push_back(pinned);
    in.items.push_back(task(2, 60, 5, 3, 6));
    const WeekResult r = solveWeek(in, SolverConfig{});
    EXPECT_EQ(r.day[0], 5);
}

TEST(WeekSolver, DeterministicForSameSeed) {
    WeekInput in = uniformWeek(200, 120);
    for (int i = 0; i < 40; ++i) {
        WeekItem it = task(i, 15 * (1 + i % 6), 1 + i % 5, 1 + i % 3, i % 9 - 1);
        if (i % 7 == 3) it.prereq = i - 1;
        in.items.push_back(it);
    }
    SolverConfig reproducible;  // see DaySolver.DeterministicAndFast
    reproducible.timeBudgetMicros = 60 * 1000 * 1000;
    const WeekResult a = solveWeek(in, reproducible);
    const WeekResult b = solveWeek(in, reproducible);
    expectHardConstraints(in, a);
    EXPECT_EQ(a.day, b.day);
    EXPECT_EQ(a.status, b.status);
}

TEST(WeekSolver, FinishesWithinBudgetForRealisticWeek) {
    WeekInput in = uniformWeek(420, 240);
    for (int i = 0; i < 80; ++i) in.items.push_back(task(i, 30 + 15 * (i % 5), 1 + i % 5, 1 + i % 3, 2 + i % 6));
    const auto t0 = std::chrono::steady_clock::now();
    const WeekResult r = solveWeek(in, SolverConfig{});
    const auto us = std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now() - t0).count();
    expectHardConstraints(in, r);
    std::printf("[ info ] week: 80 items, %d iterations in %lld us\n", r.iterations, static_cast<long long>(us));
    EXPECT_LT(us, kSpeedBudgetMicros);
}

TEST(WeekSolver, PullsWholePrerequisiteChainForward) {
    // Chain A -> B -> C -> D where D has an earlier deadline than its predecessors:
    // D can only be placed if A, B and C all move to early days together.
    WeekInput in = uniformWeek(200, 200);
    WeekItem a = task(1, 90, 3, 3, 5);
    WeekItem b = task(2, 90, 1, 3, 6);  b.prereq = 0;
    WeekItem c = task(3, 90, 1, 3, 6);  c.prereq = 1;
    WeekItem d = task(4, 90, 5, 3, 3);  d.prereq = 2;
    a.prevDay = 4; b.prevDay = 5; c.prevDay = 6;  // previous plan put the chain late
    in.items = {a, b, c, d};
    SolverConfig cfg;
    cfg.maxIterations = 0;  // repair alone must find it
    const WeekResult r = solveWeek(in, cfg);
    expectHardConstraints(in, r);
    EXPECT_EQ(r.status[3], kScheduled);
    EXPECT_LE(r.day[3], 3);
}
