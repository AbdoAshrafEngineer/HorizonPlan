#include <gtest/gtest.h>

#include "flat_codec.h"
#include "solver.h"

using namespace horizon;
using namespace horizon::flat;

namespace {
std::vector<int> defaultParams() {
    std::vector<int> p(kParamCount, 0);
    p[kSeed] = 42;
    p[kMaxIterations] = 4000;
    p[kTimeBudgetMicros] = 15000;
    p[kWPriority] = 10;
    p[kWLearning] = 8;
    p[kWVariance] = 60;
    p[kWEnergy] = 3;
    p[kWContext] = 12;
    p[kWStability] = 2;
    p[kWUrgency] = 2;
    p[kBreakAfter] = 90;
    p[kBreakLength] = 10;
    p[kNowMinute] = 0;
    p[kWindowMinutes] = 30;
    p[kTopK] = 3;
    p[kEnergyNow] = -1;
    return p;
}
}  // namespace

TEST(FlatCodec, WeekRoundTripLayout) {
    const std::vector<int> capacity(7, 120);
    const std::vector<int> high(7, 60);
    // id, dur, prio, load, cat, earliest, deadline, prereq, learning, prevDay, fixedDay
    const std::vector<int> items = {
        7, 60, 5, 3, 0, 0, 6, -1, 0, -1, -1,
        8, 45, 3, 3, 1, 0, 6, 0, 1, -1, -1,
    };
    const std::vector<int> out = runWeek(defaultParams(), capacity, high, items);
    ASSERT_EQ(out.size(), static_cast<size_t>(kWeekHeader + 2 * 3 + 7 * 2));
    EXPECT_EQ(out[0], kContractVersion);
    EXPECT_EQ(out[1], 2);
    EXPECT_EQ(out[2], 7);
    EXPECT_EQ(out[3], 105);       // demand
    EXPECT_EQ(out[4], 840);       // capacity
    EXPECT_EQ(out[6], 105);       // scheduled
    const int d0 = out[kWeekHeader + 0], d1 = out[kWeekHeader + 3];
    EXPECT_EQ(out[kWeekHeader + 1], kScheduled);
    EXPECT_EQ(out[kWeekHeader + 4], kScheduled);
    EXPECT_LE(d0, d1);            // prerequisite respected
    EXPECT_NE(d0, d1);            // 60+45 high-load minutes would break the 60 min cap
}

TEST(FlatCodec, DayRoundTripLayout) {
    std::vector<int> params = defaultParams();
    params[kNowMinute] = 8 * 60;
    const std::vector<int> energy(24, 6);
    const std::vector<int> blocked = {0, 7 * 60, 12 * 60, 13 * 60, 23 * 60, 1440};
    // id, dur, prio, load, cat, pinnedStart, prevStart, minPiece
    const std::vector<int> items = {
        1, 60, 3, 3, 0, -1, -1, 0,
        2, 30, 2, 1, 3, 10 * 60, -1, 0,
    };
    const std::vector<int> out = runDay(params, energy, blocked, items);
    ASSERT_GE(out.size(), static_cast<size_t>(kDayHeader + 2 * 3));
    EXPECT_EQ(out[0], kContractVersion);
    EXPECT_EQ(out[1], 2);
    const int breaks = out[2];
    EXPECT_EQ(out.size(), static_cast<size_t>(kDayHeader + 2 * 3 + breaks * 2 + 1));
    EXPECT_EQ(out.back(), 0) << "no pieces when nothing may be split";
    EXPECT_GE(out[kDayHeader + 0], 8 * 60);
    EXPECT_EQ(out[kDayHeader + 3], 10 * 60);  // pinned
}

TEST(QuickWindow, OnlyItemsThatFitBestFirst) {
    std::vector<QuickCandidate> c = {
        {1, 45, 5, 3, 0, 0},   // too long for 30
        {2, 30, 5, 2, 0, 0},   // urgent, important
        {3, 15, 1, 1, 3, 9},
        {4, 25, 3, 2, 1, 2},
        {5, 20, 2, 1, 4, 5},
    };
    const std::vector<int> top = rankQuickWindow(c, 30, 8, 3, Weights{});
    ASSERT_EQ(top.size(), 3u);
    EXPECT_EQ(top[0], 1);  // index of id 2
    for (int idx : top) EXPECT_LE(c[idx].duration, 30);
}

TEST(QuickWindow, CodecUsesEnergyFromNowWhenNotGiven) {
    std::vector<int> params = defaultParams();
    params[kNowMinute] = 9 * 60;
    params[kWindowMinutes] = 60;
    std::vector<int> energy(24, 2);
    energy[9] = 10;
    const std::vector<int> items = {1, 60, 3, 3, 0, 3, 2, 60, 3, 1, 3, 3};
    const std::vector<int> out = runQuick(params, energy, items);
    ASSERT_EQ(out[0], 2);
    EXPECT_EQ(out[1], 0) << "high-load item should win at peak energy";
}
