// Command-line wrapper around the app's solver (same code as libhorizon_solver.so),
// used by cpsat_benchmark.py to compare against Google OR-Tools CP-SAT.
//
// stdin:  "week" or "day", then arrays as "<length> v1 v2 ...":
//   week: params capacity highCap items
//   day:  params energy blocked items
// stdout: the flat result array (see flat_codec.h), space separated.
#include <cstdlib>
#include <iostream>
#include <string>
#include <vector>

#include "flat_codec.h"

namespace {
std::vector<int> readArray(std::istream& in) {
    int n = 0;
    in >> n;
    std::vector<int> v(n > 0 ? n : 0);
    for (int& x : v) in >> x;
    return v;
}
}  // namespace

int main(int argc, char** argv) {
    const int limitMs = argc > 1 ? std::atoi(argv[1]) : 3000;
    std::string mode;
    std::cin >> mode;
    const std::vector<int> params = readArray(std::cin);
    const std::vector<int> a = readArray(std::cin);
    const std::vector<int> b = readArray(std::cin);
    const std::vector<int> items = readArray(std::cin);
    std::vector<int> out;
    if (mode == "week") {
        out = horizon::flat::runWeek(params, a, b, items);
    } else if (mode == "day") {
        out = horizon::flat::runDay(params, a, b, items);
    } else if (mode == "weekbest") {
        out = horizon::flat::runWeekBest(params, a, b, items, limitMs);
    } else if (mode == "daybest") {
        out = horizon::flat::runDayBest(params, a, b, items, limitMs);
    } else {
        std::cerr << "unknown mode " << mode << "\n";
        return 2;
    }
    for (size_t i = 0; i < out.size(); ++i) std::cout << (i ? " " : "") << out[i];
    std::cout << "\n";
    return 0;
}
