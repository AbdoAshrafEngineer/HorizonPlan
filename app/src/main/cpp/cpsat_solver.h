// "Best plan" mode: an exact solver on top of the fast built-in solver.
// Backends: HiGHS MIP (HORIZON_WITH_HIGHS, shipped in the app) or OR-Tools CP-SAT
// (HORIZON_WITH_ORTOOLS, used on desktop/CI).
//
// 1. The built-in solver (simulated annealing + repair) produces a plan in milliseconds.
// 2. The exact solver gets the same model and objective, starts from that plan (solution hint), and
//    improves it or proves it optimal within a time limit.
// 3. Its plan is re-checked with the built-in rules (incl. the 90-minute break rule)
//    and only used if it is valid and strictly better.
//
// Without a backend the functions return the built-in plan.
#pragma once

#include "solver.h"

namespace horizon {

enum ExactStatus : int {
    kExactNotRun = 0,      // OR-Tools not available in this build
    kExactNoImprovement = 1,  // CP-SAT ran; built-in plan kept (it was as good or CP-SAT's was invalid)
    kExactImproved = 2,    // CP-SAT found a better plan (not proven optimal)
    kExactOptimal = 3,     // returned plan is proven optimal
};

struct ExactInfo {
    int status = kExactNotRun;
    double heuristicObjective = 0.0;
    double objective = 0.0;
    double bound = 0.0;    // CP-SAT upper bound on the objective
    int millis = 0;
};

bool exactSolverAvailable();

WeekResult solveWeekBest(const WeekInput& input, const SolverConfig& config, int timeLimitMs, ExactInfo* info);
DayResult solveDayBest(const DayInput& input, const SolverConfig& config, int timeLimitMs, ExactInfo* info);

}  // namespace horizon
