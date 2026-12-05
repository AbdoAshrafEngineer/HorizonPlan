cmake_minimum_required(VERSION 3.22.1)
project(horizon_solver LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Pure solver logic: no JNI, reused by native-tests/ on the host.
add_library(horizon_core STATIC solver.cpp flat_codec.cpp cpsat_solver.cpp)
target_include_directories(horizon_core PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(horizon_core PRIVATE -O3 -Wall -Wextra -fvisibility=hidden)
set_target_properties(horizon_core PROPERTIES POSITION_INDEPENDENT_CODE ON)

# JNI shared library loaded by NativeSchedulerBridge: libhorizon_solver.so
add_library(horizon_solver SHARED jni_bridge.cpp)
target_link_libraries(horizon_solver PRIVATE horizon_core)
target_compile_options(horizon_solver PRIVATE -O3 -Wall -Wextra)

if(ANDROID)
    # 16 KB page-size compatibility (required for new Play submissions on Android 15+ devices).
    target_link_options(horizon_solver PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--gc-sections")
endif()
