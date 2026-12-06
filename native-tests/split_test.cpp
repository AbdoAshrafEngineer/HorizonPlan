// Preemption ("exploit every minute"): items with minPiece > 0 may be split to use free gaps.
#include <gtest/gtest.h>

#include <algorithm>
#include <map>
#include <random>

#include "cpsat_solver.h"
#include "flat_codec.h"
#include "solver.h"

using namespace horizon;

namespace {

DayInput afternoon() {
    DayInput in;
    in.energy.assign(24, 5);
    in.nowMinute = 15 * 60;
    in.blocked = {{0, 7 * 60}, {15 * 60 + 40, 16 * 60 + 20}, {23 * 60, kMinutesPerDay}};  // a 40-min gap now, then prayer
    return in;
}

/** Every piece/block: inside the day, after now, on the grid, outside anchors, no overlaps, pieces >= minPiece. */
void checkLayout(const DayInput& in, const DayResult& r) {
    std::map<int, int> total;
    std::vector<std::pair<int, int>> spans;
    auto add = [&](int item, int start, int dur) {
        EXPECT_EQ(start % kSlotMinutes, 0);
        EXPECT_GE(start, in.nowMinute);
        EXPECT_LE(start + dur, kMinutesPerDay);
        for (const Interval& b : in.blocked) EXPECT_TRUE(start + dur <= b.start || start >= b.end) << "piece on an anchor";
        spans.emplace_back(start, start + dur);
        total[item] += dur;
    };
    std::vector<char> hasPieces(in.items.size(), 0);
    for (const DayPiece& p : r.pieces) {
        hasPieces[p.item] = 1;
        EXPECT_GE(p.duration, in.items[p.item].minPiece) << "piece shorter than allowed";
        add(p.item, p.start, p.duration);
    }
    for (size_t i = 0; i < in.items.size(); ++i) {
        if (hasPieces[i]) {
            EXPECT_EQ(total[static_cast<int>(i)], in.items[i].duration) << "pieces must add up to the item";
            EXPECT_LE(std::count_if(r.pieces.begin(), r.pieces.end(), [&](const DayPiece& p) { return p.item == static_cast<int>(i); }), kMaxPieces);
        } else if (r.start[i] >= 0) {
            add(static_cast<int>(i), r.start[i], in.items[i].duration);
        }
    }
    std::sort(spans.begin(), spans.end());
    for (size_t k = 1; k < spans.size(); ++k) EXPECT_LE(spans[k - 1].second, spans[k].first) << "pieces overlap";
}

}  // namespace

TEST(Split, FillsTheGapNowWithPartOfALongerTask) {
    DayInput in = afternoon();
    DayItem report{1, 90, 4, 2, 0, -1, -1, 20};
    in.items = {report};
    for (bool best : {false, true}) {
        const DayResult r = best ? solveDayBest(in, SolverConfig{}, 500, nullptr) : solveDay(in, SolverConfig{});
        checkLayout(in, r);
        ASSERT_EQ(r.start[0], 15 * 60) << "work should start in the free 40 minutes now";
        EXPECT_EQ(r.pieces.size(), 2u);
    }
}

TEST(Split, KeepWholeTasksAreNeverSplit) {
    DayInput in = afternoon();
    in.items = {DayItem{1, 90, 4, 2, 0, -1, -1, 0}};  // minPiece 0 = keep in one block
    const DayResult r = solveDay(in, SolverConfig{});
    checkLayout(in, r);
    EXPECT_TRUE(r.pieces.empty());
    EXPECT_GE(r.start[0], 16 * 60 + 20);
}

TEST(Split, PlacesATaskThatFitsNoSingleGap) {
    DayInput in;
    in.energy.assign(24, 5);
    in.nowMinute = 9 * 60;
    // Only two 45-minute gaps left today.
    in.blocked = {{0, 9 * 60}, {9 * 60 + 45, 13 * 60}, {13 * 60 + 45, kMinutesPerDay}};
    in.items = {DayItem{1, 80, 3, 2, 0, -1, -1, 25}};
    const DayResult fast = solveDay(in, SolverConfig{});
    checkLayout(in, fast);
    ASSERT_EQ(fast.status[0], kScheduled) << "80 minutes fit into 45 + 45 when split";
    EXPECT_EQ(fast.pieces.size(), 2u);
    in.items[0].minPiece = 0;
    EXPECT_EQ(solveDay(in, SolverConfig{}).status[0], kDeferred);
}

TEST(Split, NoPieceShorterThanTheMinimum) {
    DayInput in = afternoon();
    in.items = {DayItem{1, 50, 4, 2, 0, -1, -1, 30}};  // 40-min gap could only hold a 20-min piece + 30
    const DayResult r = solveDay(in, SolverConfig{});
    checkLayout(in, r);
    EXPECT_TRUE(r.pieces.empty()) << "a split would leave a 10..20 minute piece";
}

TEST(Split, NoSplitWhenTheWholeTaskAlreadyFits) {
    DayInput in = afternoon();
    in.items = {DayItem{1, 30, 3, 2, 0, -1, 17 * 60, 15}};
    const DayResult r = solveDay(in, SolverConfig{});
    checkLayout(in, r);
    EXPECT_TRUE(r.pieces.empty());
    EXPECT_EQ(r.start[0], 15 * 60) << "moved whole into the gap, not split";
}

TEST(Split, CodecReturnsPieces) {
    std::vector<int> params(16, 0);
    params[1] = 2000;
    params[2] = 15000;
    params[3] = 10;
    params[5] = 60;
    params[10] = 90;
    params[11] = 10;
    params[12] = 15 * 60;  // now
    const std::vector<int> energy(24, 5);
    const std::vector<int> blocked = {0, 7 * 60, 15 * 60 + 40, 16 * 60 + 20, 23 * 60, 1440};
    const std::vector<int> items = {1, 90, 4, 2, 0, -1, -1, 20};
    const std::vector<int> out = flat::runDay(params, energy, blocked, items);
    const int n = out[1], b = out[2];
    const size_t tail = flat::kDayHeader + n * 3 + b * 2;
    ASSERT_LT(tail, out.size());
    const int pieces = out[tail];
    ASSERT_EQ(out.size(), tail + 1 + pieces * 3);
    int minutes = 0;
    for (int p = 0; p < pieces; ++p) minutes += out[tail + 1 + p * 3 + 2];
    if (pieces > 0) {
        EXPECT_EQ(minutes, 90);
    }
}

TEST(Split, RandomDaysStayValid) {
    std::mt19937 rng(7);
    std::uniform_int_distribution<int> n(1, 10), dur(2, 24), pr(1, 5), ld(1, 3), at(0, 280), coin(0, 9);
    SolverConfig config;
    config.timeBudgetMicros = 60 * 1000 * 1000;
    for (int round = 0; round < 60; ++round) {
        SCOPED_TRACE("round " + std::to_string(round));
        DayInput in;
        in.energy.assign(24, 5);
        in.nowMinute = at(rng) * 5;
        for (int k = 0, nb = coin(rng) % 5; k < nb; ++k) {
            const int s = at(rng) * 5;
            in.blocked.push_back({s, std::min(kMinutesPerDay, s + 20 + 5 * coin(rng))});
        }
        for (int i = 0, c = n(rng); i < c; ++i)
            in.items.push_back(DayItem{i, dur(rng) * 5, pr(rng), ld(rng), i % 3, -1, coin(rng) < 3 ? at(rng) * 5 : -1, coin(rng) < 6 ? 15 + 5 * (coin(rng) % 3) : 0});
        const DayResult whole = [&] {
            DayInput copy = in;
            for (auto& it : copy.items) it.minPiece = 0;
            return solveDay(copy, config);
        }();
        const DayResult r = solveDay(in, config);
        checkLayout(in, r);
        EXPECT_GE(r.objective, whole.objective - 1e-6) << "splitting must never make the plan worse";
        EXPECT_LE(r.violations, whole.violations);
        const DayResult again = solveDay(in, config);
        ASSERT_EQ(again.pieces.size(), r.pieces.size()) << "not deterministic";
        for (size_t k = 0; k < r.pieces.size(); ++k) EXPECT_EQ(again.pieces[k].start, r.pieces[k].start);
    }
}
