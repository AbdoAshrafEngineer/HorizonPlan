// Thin JNI layer: copies jintArrays into std::vector, calls the pure C++ codec/solver,
// copies the flat result back. One JNI crossing per solve, no object graphs.
#include <jni.h>

#include <exception>
#include <vector>

#include "cpsat_solver.h"
#include "flat_codec.h"

namespace {

std::vector<int> toVector(JNIEnv* env, jintArray array) {
    if (array == nullptr) return {};
    const jsize len = env->GetArrayLength(array);
    std::vector<int> out(static_cast<size_t>(len));
    if (len > 0) env->GetIntArrayRegion(array, 0, len, reinterpret_cast<jint*>(out.data()));
    return out;
}

jintArray toJava(JNIEnv* env, const std::vector<int>& values) {
    jintArray out = env->NewIntArray(static_cast<jsize>(values.size()));
    if (out != nullptr && !values.empty()) {
        env->SetIntArrayRegion(out, 0, static_cast<jsize>(values.size()),
                               reinterpret_cast<const jint*>(values.data()));
    }
    return out;
}

void throwSolverError(JNIEnv* env, const char* message) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls != nullptr) env->ThrowNew(cls, message);
}

}  // namespace

extern "C" {

JNIEXPORT jintArray JNICALL
Java_com_abdelrahmanashraf_horizonplan_data_solver_NativeSchedulerBridge_nativeSolveWeek(
    JNIEnv* env, jobject /*thiz*/, jintArray params, jintArray capacity, jintArray highCap,
    jintArray items) {
    try {
        return toJava(env, horizon::flat::runWeek(toVector(env, params), toVector(env, capacity),
                                                  toVector(env, highCap), toVector(env, items)));
    } catch (const std::exception& e) {
        throwSolverError(env, e.what());
        return nullptr;
    }
}

JNIEXPORT jintArray JNICALL
Java_com_abdelrahmanashraf_horizonplan_data_solver_NativeSchedulerBridge_nativeSolveDay(
    JNIEnv* env, jobject /*thiz*/, jintArray params, jintArray energy, jintArray blocked,
    jintArray items) {
    try {
        return toJava(env, horizon::flat::runDay(toVector(env, params), toVector(env, energy),
                                                 toVector(env, blocked), toVector(env, items)));
    } catch (const std::exception& e) {
        throwSolverError(env, e.what());
        return nullptr;
    }
}

JNIEXPORT jintArray JNICALL
Java_com_abdelrahmanashraf_horizonplan_data_solver_NativeSchedulerBridge_nativeRankQuickWindow(
    JNIEnv* env, jobject /*thiz*/, jintArray params, jintArray energy, jintArray items) {
    try {
        return toJava(env, horizon::flat::runQuick(toVector(env, params), toVector(env, energy),
                                                   toVector(env, items)));
    } catch (const std::exception& e) {
        throwSolverError(env, e.what());
        return nullptr;
    }
}

JNIEXPORT jintArray JNICALL
Java_com_abdelrahmanashraf_horizonplan_data_solver_NativeSchedulerBridge_nativeSolveWeekBest(
    JNIEnv* env, jobject /*thiz*/, jintArray params, jintArray capacity, jintArray highCap, jintArray items,
    jint timeLimitMs) {
    try {
        return toJava(env, horizon::flat::runWeekBest(toVector(env, params), toVector(env, capacity),
                                                      toVector(env, highCap), toVector(env, items), timeLimitMs));
    } catch (const std::exception& e) {
        throwSolverError(env, e.what());
        return nullptr;
    }
}

JNIEXPORT jintArray JNICALL
Java_com_abdelrahmanashraf_horizonplan_data_solver_NativeSchedulerBridge_nativeSolveDayBest(
    JNIEnv* env, jobject /*thiz*/, jintArray params, jintArray energy, jintArray blocked, jintArray items,
    jint timeLimitMs) {
    try {
        return toJava(env, horizon::flat::runDayBest(toVector(env, params), toVector(env, energy),
                                                     toVector(env, blocked), toVector(env, items), timeLimitMs));
    } catch (const std::exception& e) {
        throwSolverError(env, e.what());
        return nullptr;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_abdelrahmanashraf_horizonplan_data_solver_NativeSchedulerBridge_nativeExactAvailable(
    JNIEnv* /*env*/, jobject /*thiz*/) {
    return horizon::exactSolverAvailable() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_abdelrahmanashraf_horizonplan_data_solver_NativeSchedulerBridge_nativeContractVersion(
    JNIEnv* /*env*/, jobject /*thiz*/) {
    return horizon::flat::kContractVersion;
}

}  // extern "C"
