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
        val params = NativeContract.params(request.config)
        val capacity = request.capacity.toIntArray()
        val highCap = request.highLoadCap.toIntArray()
        val items = NativeContract.weekItems(request)
        val limit = request.config.exactWeekMillis
        if (limit > 0 && items.isNotEmpty()) {
            val raw = nativeSolveWeekBest(params, capacity, highCap, items, limit)
            return NativeContract.decodeWeek(raw.copyOfRange(BEST_PREFIX, raw.size))
        }
        return NativeContract.decodeWeek(nativeSolveWeek(params, capacity, highCap, items))
    }

    override fun solveDay(request: DaySolveRequest): DaySolveResult {
        val params = NativeContract.params(
            config = request.config,
            breakAfter = request.breakAfterMinutes,
            breakLength = request.breakLengthMinutes,
            nowMinute = request.nowMinute,
        )
        val energy = request.energy.toIntArray()
        val blocked = NativeContract.blocked(request.blocked)
        val items = NativeContract.dayItems(request)
        val limit = request.config.exactDayMillis
        if (limit > 0 && items.isNotEmpty()) {
            val raw = nativeSolveDayBest(params, energy, blocked, items, limit)
            return NativeContract.decodeDay(raw.copyOfRange(BEST_PREFIX, raw.size))
        }
        return NativeContract.decodeDay(nativeSolveDay(params, energy, blocked, items))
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
    private external fun nativeSolveWeekBest(params: IntArray, capacity: IntArray, highCap: IntArray, items: IntArray, timeLimitMs: Int): IntArray
    private external fun nativeSolveDayBest(params: IntArray, energy: IntArray, blocked: IntArray, items: IntArray, timeLimitMs: Int): IntArray
    private external fun nativeExactAvailable(): Boolean
    private external fun nativeContractVersion(): Int

    private companion object {
        const val LIBRARY = "horizon_solver"
        /** [exactStatus, gapPermille, millis, available] before the normal result. */
        const val BEST_PREFIX = 4
    }
}
