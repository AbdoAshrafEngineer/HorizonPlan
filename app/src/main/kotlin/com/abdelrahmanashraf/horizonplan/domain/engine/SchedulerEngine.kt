package com.abdelrahmanashraf.horizonplan.domain.engine

import com.abdelrahmanashraf.horizonplan.domain.model.SolverWeights

/**
 * Optimisation engine contract. The production implementation is the native C++ solver
 * (NativeSchedulerBridge); JVM tests use a pure Kotlin fake. Calls are blocking and CPU bound:
 * invoke them on Dispatchers.Default.
 */
interface SchedulerEngine {
    fun solveWeek(request: WeekSolveRequest): WeekSolveResult
    fun solveDay(request: DaySolveRequest): DaySolveResult
    /** Indices into [QuickWindowRequest.candidates], best first. */
    fun rankQuickWindow(request: QuickWindowRequest): List<Int>
}

data class EngineConfig(
    val seed: Int = 20_261_205,
    val maxIterations: Int = 12_000,
    val timeBudgetMicros: Int = 15_000,
    val weights: SolverWeights = SolverWeights(),
    /** >0 enables Best-plan mode (HiGHS exact solver) with this time limit. */
    val exactWeekMillis: Int = 0,
    val exactDayMillis: Int = 0,
)

object EngineStatus {
    const val SCHEDULED = 0
    const val DEFERRED = 1
    const val DEADLINE_CONFLICT = 2
}

const val NO_DAY = -1

data class WeekSolveItem(
    val id: Int,
    val durationMinutes: Int,
    val priority: Int,
    val load: Int,
    val categoryId: Int,
    val earliestDay: Int,
    val deadlineDay: Int,
    /** Index of the prerequisite item in the request list, or -1. */
    val prereqIndex: Int,
    val isLearning: Boolean,
    val prevDay: Int = NO_DAY,
    val fixedDay: Int = NO_DAY,
)

data class WeekSolveRequest(
    val config: EngineConfig,
    val capacity: List<Int>,
    val highLoadCap: List<Int>,
    val items: List<WeekSolveItem>,
)

data class WeekItemOutcome(val day: Int, val status: Int, val reason: Int)

data class WeekSolveResult(
    val outcomes: List<WeekItemOutcome>,
    val dayMinutes: List<Int>,
    val dayHighLoadMinutes: List<Int>,
    val totalDemand: Int,
    val totalCapacity: Int,
    val overCapacity: Int,
    val scheduledMinutes: Int,
    val deferredMinutes: Int,
    val iterations: Int,
)

data class DaySolveItem(
    val id: Int,
    val durationMinutes: Int,
    val priority: Int,
    val load: Int,
    val categoryId: Int,
    val pinnedStart: Int = -1,
    val prevStart: Int = -1,
    /** > 0 lets the solver split this item into pieces of at least this many minutes. */
    val minPiece: Int = 0,
)

data class MinuteRange(val start: Int, val end: Int) {
    val length: Int get() = end - start
}

data class DaySolveRequest(
    val config: EngineConfig,
    val energy: List<Int>,
    val blocked: List<MinuteRange>,
    val items: List<DaySolveItem>,
    val nowMinute: Int,
    val breakAfterMinutes: Int,
    val breakLengthMinutes: Int,
)

data class DayItemOutcome(
    val start: Int,
    val status: Int,
    val reason: Int,
    /** When the item was split to fill gaps: its pieces in time order (empty = one block). */
    val pieces: List<MinuteRange> = emptyList(),
)

data class DaySolveResult(
    val outcomes: List<DayItemOutcome>,
    val breaks: List<MinuteRange>,
    val violations: Int,
    val iterations: Int,
)

data class QuickCandidate(
    val id: Int,
    val durationMinutes: Int,
    val priority: Int,
    val load: Int,
    val categoryId: Int,
    val daysToDeadline: Int,
)

data class QuickWindowRequest(
    val config: EngineConfig,
    val energy: List<Int>,
    val nowMinute: Int,
    val windowMinutes: Int,
    val topK: Int,
    val candidates: List<QuickCandidate>,
)
