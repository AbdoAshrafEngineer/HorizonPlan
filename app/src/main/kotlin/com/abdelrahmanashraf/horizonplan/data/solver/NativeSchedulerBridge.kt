package com.abdelrahmanashraf.horizonplan.data.solver

import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveResult
import com.abdelrahmanashraf.horizonplan.domain.engine.QuickWindowRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.SchedulerEngine
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveResult
import javax.inject.Inject
import javax.inject.Singleton

/**
 * JNI bridge to libhorizon_solver.so. One native call per solve with flat int arrays.
 * Calls are CPU-bound and blocking: the repository runs them on Dispatchers.Default.
 */
@Singleton
class NativeSchedulerBridge @Inject constructor() : SchedulerEngine {

    init {
        System.loadLibrary(LIBRARY)
        val native = nativeContractVersion()
        check(native == NativeContract.VERSION) {
            "Native solver contract v$native does not match Kotlin v${NativeContract.VERSION}"
        }
    }

    override fun solveWeek(request: WeekSolveRequest): WeekSolveResult {
        val raw = nativeSolveWeek(
            NativeContract.params(request.config),
            request.capacity.toIntArray(),
            request.highLoadCap.toIntArray(),
            NativeContract.weekItems(request),
        )
        return NativeContract.decodeWeek(raw)
    }

    override fun solveDay(request: DaySolveRequest): DaySolveResult {
        val raw = nativeSolveDay(
            NativeContract.params(
                config = request.config,
                breakAfter = request.breakAfterMinutes,
                breakLength = request.breakLengthMinutes,
                nowMinute = request.nowMinute,
            ),
            request.energy.toIntArray(),
            NativeContract.blocked(request.blocked),
            NativeContract.dayItems(request),
        )
        return NativeContract.decodeDay(raw)
    }

    override fun rankQuickWindow(request: QuickWindowRequest): List<Int> {
        val raw = nativeRankQuickWindow(
            NativeContract.params(
                config = request.config,
                nowMinute = request.nowMinute,
                windowMinutes = request.windowMinutes,
                topK = request.topK,
            ),
            request.energy.toIntArray(),
            NativeContract.quickItems(request),
        )
        return NativeContract.decodeQuick(raw)
    }

    private external fun nativeSolveWeek(params: IntArray, capacity: IntArray, highCap: IntArray, items: IntArray): IntArray
    private external fun nativeSolveDay(params: IntArray, energy: IntArray, blocked: IntArray, items: IntArray): IntArray
    private external fun nativeRankQuickWindow(params: IntArray, energy: IntArray, items: IntArray): IntArray
    private external fun nativeContractVersion(): Int

    private companion object {
        const val LIBRARY = "horizon_solver"
    }
}
