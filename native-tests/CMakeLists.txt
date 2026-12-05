cmake_minimum_required(VERSION 3.22.1)
project(horizon_solver_tests LANGUAGES CXX)

# Host-side unit tests for the pure C++ solver (no Android/JNI needed).
#   cmake -S native-tests -B build/native-tests && cmake --build build/native-tests
#   ctest --test-dir build/native-tests --output-on-failure

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

include(FetchContent)
FetchContent_Declare(
    googletest
    GIT_REPOSITORY https://github.com/google/googletest.git
    GIT_TAG v1.15.2
)
set(gtest_force_shared_crt ON CACHE BOOL "" FORCE)
set(INSTALL_GTEST OFF CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(googletest)

set(SOLVER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../app/src/main/cpp)
add_library(horizon_core STATIC ${SOLVER_DIR}/solver.cpp ${SOLVER_DIR}/flat_codec.cpp ${SOLVER_DIR}/cpsat_solver.cpp ${SOLVER_DIR}/highs_solver.cpp)
target_include_directories(horizon_core PUBLIC ${SOLVER_DIR})
target_compile_options(horizon_core PRIVATE -O3 -Wall -Wextra -Werror)

add_executable(solver_tests week_solver_test.cpp day_solver_test.cpp codec_quick_test.cpp)
target_link_libraries(solver_tests PRIVATE horizon_core GTest::gtest_main)
target_compile_options(solver_tests PRIVATE -Wall -Wextra)

include(GoogleTest)
gtest_discover_tests(solver_tests)

# Command-line solver used by benchmark/cpsat_benchmark.py (CP-SAT comparison).
add_executable(solver_cli benchmark/solver_cli.cpp)
target_link_libraries(solver_cli PRIVATE horizon_core)
