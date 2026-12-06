package com.abdelrahmanashraf.horizonplan.data.solver

import com.abdelrahmanashraf.horizonplan.domain.engine.DayItemOutcome
import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveResult
import com.abdelrahmanashraf.horizonplan.domain.engine.EngineConfig
import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.engine.QuickWindowRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekItemOutcome
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveResult

/**
 * Flat IntArray wire format shared with app/src/main/cpp/flat_codec.h.
 * Pure Kotlin so the encoding is covered by JVM unit tests.
 */
object NativeContract {
    const val VERSION = 2

    // params[] indices
    const val P_SEED = 0
    const val P_MAX_ITERATIONS = 1
    const val P_TIME_BUDGET_US = 2
    const val P_W_PRIORITY = 3
    const val P_W_LEARNING = 4
    const val P_W_VARIANCE = 5
    const val P_W_ENERGY = 6
    const val P_W_CONTEXT = 7
    const val P_W_STABILITY = 8
    const val P_W_URGENCY = 9
    const val P_BREAK_AFTER = 10
    const val P_BREAK_LENGTH = 11
    const val P_NOW_MINUTE = 12
    const val P_WINDOW_MINUTES = 13
    const val P_TOP_K = 14
    const val P_ENERGY_NOW = 15
    const val PARAM_COUNT = 16

    const val WEEK_ITEM_STRIDE = 11
    const val DAY_ITEM_STRIDE = 8
    const val QUICK_STRIDE = 6
    const val WEEK_HEADER = 9
    const val DAY_HEADER = 5

    fun params(
        config: EngineConfig,
        breakAfter: Int = 90,
        breakLength: Int = 10,
        nowMinute: Int = 0,
        windowMinutes: Int = 0,
        topK: Int = 3,
        energyNow: Int = -1,
    ): IntArray = IntArray(PARAM_COUNT).also { p ->
        p[P_SEED] = config.seed
        p[P_MAX_ITERATIONS] = config.maxIterations
        p[P_TIME_BUDGET_US] = config.timeBudgetMicros
        p[P_W_PRIORITY] = config.weights.priority
        p[P_W_LEARNING] = config.weights.learning
        p[P_W_VARIANCE] = config.weights.variance
        p[P_W_ENERGY] = config.weights.energy
        p[P_W_CONTEXT] = config.weights.context
        p[P_W_STABILITY] = config.weights.stability
        p[P_W_URGENCY] = config.weights.urgency
        p[P_BREAK_AFTER] = breakAfter
        p[P_BREAK_LENGTH] = breakLength
        p[P_NOW_MINUTE] = nowMinute
        p[P_WINDOW_MINUTES] = windowMinutes
        p[P_TOP_K] = topK
        p[P_ENERGY_NOW] = energyNow
    }

    fun weekItems(request: WeekSolveRequest): IntArray {
        val out = IntArray(request.items.size * WEEK_ITEM_STRIDE)
        request.items.forEachIndexed { i, it ->
            val o = i * WEEK_ITEM_STRIDE
            out[o] = it.id
            out[o + 1] = it.durationMinutes
            out[o + 2] = it.priority
            out[o + 3] = it.load
            out[o + 4] = it.categoryId
            out[o + 5] = it.earliestDay
            out[o + 6] = it.deadlineDay
            out[o + 7] = it.prereqIndex
            out[o + 8] = if (it.isLearning) 1 else 0
            out[o + 9] = it.prevDay
            out[o + 10] = it.fixedDay
        }
        return out
    }

    fun decodeWeek(raw: IntArray): WeekSolveResult {
        require(raw.size >= WEEK_HEADER && raw[0] == VERSION) { "Unexpected native week result" }
        val n = raw[1]
        val days = raw[2]
        val outcomes = List(n) { i ->
            val o = WEEK_HEADER + i * 3
            WeekItemOutcome(day = raw[o], status = raw[o + 1], reason = raw[o + 2])
        }
        val dayBase = WEEK_HEADER + n * 3
        return WeekSolveResult(
            outcomes = outcomes,
            dayMinutes = List(days) { raw[dayBase + it * 2] },
            dayHighLoadMinutes = List(days) { raw[dayBase + it * 2 + 1] },
            totalDemand = raw[3],
            totalCapacity = raw[4],
            overCapacity = raw[5],
            scheduledMinutes = raw[6],
            deferredMinutes = raw[7],
            iterations = raw[8],
        )
    }

    fun dayItems(request: DaySolveRequest): IntArray {
        val out = IntArray(request.items.size * DAY_ITEM_STRIDE)
        request.items.forEachIndexed { i, it ->
            val o = i * DAY_ITEM_STRIDE
            out[o] = it.id
            out[o + 1] = it.durationMinutes
            out[o + 2] = it.priority
            out[o + 3] = it.load
            out[o + 4] = it.categoryId
            out[o + 5] = it.pinnedStart
            out[o + 6] = it.prevStart
            out[o + 7] = it.minPiece
        }
        return out
    }

    fun blocked(ranges: List<MinuteRange>): IntArray {
        val out = IntArray(ranges.size * 2)
        ranges.forEachIndexed { i, r ->
            out[i * 2] = r.start
            out[i * 2 + 1] = r.end
        }
        return out
    }

    fun decodeDay(raw: IntArray): DaySolveResult {
        require(raw.size >= DAY_HEADER && raw[0] == VERSION) { "Unexpected native day result" }
        val n = raw[1]
        val breaks = raw[2]
        val outcomes = List(n) { i ->
            val o = DAY_HEADER + i * 3
            DayItemOutcome(start = raw[o], status = raw[o + 1], reason = raw[o + 2])
        }
        val base = DAY_HEADER + n * 3
        // v2 tail after the breaks: piece count, then (item, start, duration) per piece.
        val tail = base + breaks * 2
        val pieceCount = raw.getOrElse(tail) { 0 }
        val pieces = List(pieceCount) { p -> Triple(raw[tail + 1 + p * 3], raw[tail + 2 + p * 3], raw[tail + 3 + p * 3]) }
            .groupBy({ it.first }, { MinuteRange(it.second, it.second + it.third) })
        return DaySolveResult(
            outcomes = outcomes.mapIndexed { i, o -> pieces[i]?.let { o.copy(pieces = it.sortedBy { r -> r.start }) } ?: o },
            breaks = List(breaks) { MinuteRange(raw[base + it * 2], raw[base + it * 2 + 1]) },
            violations = raw[3],
            iterations = raw[4],
        )
    }

    fun quickItems(request: QuickWindowRequest): IntArray {
        val out = IntArray(request.candidates.size * QUICK_STRIDE)
        request.candidates.forEachIndexed { i, c ->
            val o = i * QUICK_STRIDE
            out[o] = c.id
            out[o + 1] = c.durationMinutes
            out[o + 2] = c.priority
            out[o + 3] = c.load
            out[o + 4] = c.categoryId
            out[o + 5] = c.daysToDeadline
        }
        return out
    }

    fun decodeQuick(raw: IntArray): List<Int> {
        if (raw.isEmpty()) return emptyList()
        val count = raw[0].coerceIn(0, raw.size - 1)
        return List(count) { raw[1 + it] }
    }
}
