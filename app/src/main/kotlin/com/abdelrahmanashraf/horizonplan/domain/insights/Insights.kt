package com.abdelrahmanashraf.horizonplan.domain.insights

import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import java.time.LocalDate

enum class InsightsPeriod(val days: Int) { DAY(1), WEEK(7), MONTH(30), QUARTER(90) }

/** The days an Insights view covers, inclusive. [preset] is null for a custom range. */
data class InsightsRange(val from: LocalDate, val to: LocalDate, val preset: InsightsPeriod?) {
    val days: Int get() = (to.toEpochDay() - from.toEpochDay() + 1).toInt()

    companion object {
        /** Longest custom range, to keep charts readable and queries cheap. */
        const val MAX_DAYS = 366

        fun of(preset: InsightsPeriod, today: LocalDate) = InsightsRange(today.minusDays(preset.days - 1L), today, preset)

        /** A user-picked range: ordered, never in the future, at most [MAX_DAYS] long. */
        fun custom(start: LocalDate, end: LocalDate, today: LocalDate): InsightsRange {
            var from = minOf(start, end)
            val to = minOf(maxOf(start, end), today)
            if (from > to) from = to
            if (to.toEpochDay() - from.toEpochDay() + 1 > MAX_DAYS) from = to.minusDays(MAX_DAYS - 1L)
            return InsightsRange(from, to, null)
        }
    }
}

data class DayStats(
    val date: LocalDate,
    val doneMinutes: Int,
    val missedMinutes: Int,
    val plannedMinutes: Int,
    val doneBlocks: List<ScheduledBlock>,
    val missedBlocks: List<ScheduledBlock>,
) {
    val hasActivity: Boolean get() = doneMinutes > 0 || missedMinutes > 0
}

/** Planned against real minutes for one task or category (done work only). */
data class PlanVsActual(val label: String, val category: Category, val planned: Int, val actual: Int) {
    val diff: Int get() = actual - planned
    /** Real time as a percent of the plan (100 = on plan). */
    val percent: Int get() = if (planned == 0) 100 else Math.round(100.0 * actual / planned).toInt()
}

/** A task finished after its deadline: how late, and planned vs real time. */
data class OverdueTask(val title: String, val category: Category, val daysLate: Int, val planned: Int, val actual: Int) {
    val extra: Int get() = (actual - planned).coerceAtLeast(0)
}

data class Insights(
    val range: InsightsRange,
    val days: List<DayStats>,          // oldest -> newest, one entry per day of the period
    val doneMinutes: Int,
    val missedMinutes: Int,
    /** done / (done + missed) in 0..100, or null when nothing was due yet. */
    val completionPercent: Int?,
    val currentStreak: Int,
    val bestStreak: Int,
    val activeDays: Int,
    val dailyAverageMinutes: Int,      // over active days
    val byCategory: List<Pair<Category, Int>>,  // done minutes, largest first
    val byHour: List<Int>,             // done minutes per start hour (24)
    val missedByHour: List<Int>,       // missed minutes per start hour (24)
    val learningMinutes: Int,
    /** Change in done minutes vs the previous period of the same length, in percent; null if no data. */
    val trendPercent: Int?,
    /** Everything that was due: planned minutes of done and missed work, plus the rest of today's plan. */
    val plannedMinutes: Int = 0,
    /** Real minutes spent on done work. */
    val actualMinutes: Int = 0,
    /** Planned minutes of the done work only (to compare speed with [actualMinutes]). */
    val donePlannedMinutes: Int = 0,
    /** Done tasks, the biggest gap between plan and reality first. */
    val byTask: List<PlanVsActual> = emptyList(),
    /** Done work per category, most time first. */
    val categoryPace: List<PlanVsActual> = emptyList(),
    /** Finished tasks whose last work came after their deadline, latest first. */
    val overdue: List<OverdueTask> = emptyList(),
) {
    /** Real time of done work vs its plan, in percent (120 = took 20% longer); null when nothing is done. */
    val pacePercent: Int? get() = if (donePlannedMinutes == 0) null else Math.round(100.0 * actualMinutes / donePlannedMinutes).toInt()
    val bestHour: Int? get() = byHour.indices.maxByOrNull { byHour[it] }?.takeIf { byHour[it] > 0 }
    val isEmpty: Boolean get() = doneMinutes == 0 && missedMinutes == 0
}

/**
 * Turns the stored schedule history into statistics. Pure and deterministic: [blocks] must cover
 * at least the period and the one before it (for the trend); breaks are ignored.
 */
object InsightsCalculator {

    const val HISTORY_DAYS = 2 * 90

    fun compute(blocks: List<ScheduledBlock>, today: LocalDate, period: InsightsPeriod): Insights =
        compute(blocks, InsightsRange.of(period, today), today)

    /**
     * Statistics for [range]. The streak always counts back from [today]; the trend compares with
     * the same number of days just before the range.
     */
    fun compute(blocks: List<ScheduledBlock>, range: InsightsRange, today: LocalDate, deadlines: Map<Long, Long> = emptyMap()): Insights {
        val work = blocks.filter { it.type != BlockType.BREAK }
        val byDay = work.groupBy { it.epochDay }
        val start = range.from
        val length = range.days
        val days = (0 until length).map { offset ->
            val date = start.plusDays(offset.toLong())
            val list = byDay[date.toEpochDay()].orEmpty()
            val done = list.filter { it.status == BlockStatus.DONE }
            val missed = list.filter { it.status == BlockStatus.MISSED }
            DayStats(
                date = date,
                doneMinutes = done.sumOf { it.durationMinutes },
                missedMinutes = missed.sumOf { it.durationMinutes },
                plannedMinutes = list.filter { it.status == BlockStatus.PLANNED }.sumOf { it.durationMinutes },
                doneBlocks = done.sortedBy { it.startMinute },
                missedBlocks = missed.sortedBy { it.startMinute },
            )
        }
        val doneBlocks = days.flatMap { it.doneBlocks }
        val done = days.sumOf { it.doneMinutes }
        val missed = days.sumOf { it.missedMinutes }
        val active = days.count { it.doneMinutes > 0 }
        val hours = IntArray(24)
        doneBlocks.forEach { hours[(it.startMinute / 60).coerceIn(0, 23)] += it.durationMinutes }
        val missedHours = IntArray(24)
        days.flatMap { it.missedBlocks }.forEach { missedHours[(it.startMinute / 60).coerceIn(0, 23)] += it.durationMinutes }

        val previousDone = work.filter {
            it.status == BlockStatus.DONE &&
                it.epochDay in start.minusDays(length.toLong()).toEpochDay() until start.toEpochDay()
        }.sumOf { it.durationMinutes }

        return Insights(
            range = range,
            days = days,
            doneMinutes = done,
            missedMinutes = missed,
            completionPercent = if (done + missed == 0) null else Math.round(100.0 * done / (done + missed)).toInt(),
            currentStreak = currentStreak(byDay, today),
            bestStreak = bestStreak(days),
            activeDays = active,
            dailyAverageMinutes = if (active == 0) 0 else done / active,
            byCategory = doneBlocks.groupBy { it.category }
                .map { (c, l) -> c to l.sumOf { it.durationMinutes } }
                .sortedWith(compareByDescending<Pair<Category, Int>> { it.second }.thenBy { it.first.ordinal }),
            byHour = hours.toList(),
            missedByHour = missedHours.toList(),
            learningMinutes = doneBlocks.filter { it.type == BlockType.LEARNING }.sumOf { it.durationMinutes },
            trendPercent = if (previousDone == 0) null else Math.round(100.0 * (done - previousDone) / previousDone).toInt(),
            // Done and missed work, plus what is still ahead today: "Planned 6h, did 2h" makes sense all day long.
            plannedMinutes = doneBlocks.sumOf { it.plannedOrDuration } + days.sumOf { d -> d.missedBlocks.sumOf { it.plannedOrDuration } } +
                days.filter { it.date == today }.sumOf { it.plannedMinutes },
            actualMinutes = doneBlocks.sumOf { actualOf(it) },
            donePlannedMinutes = doneBlocks.sumOf { it.plannedOrDuration },
            byTask = doneBlocks.groupBy { it.taskId?.let { id -> "T$id" } ?: it.moduleId?.let { id -> "M$id" } ?: it.title }
                .map { (_, l) -> PlanVsActual(nameOf(l.last()), l.first().category, l.sumOf { it.plannedOrDuration }, l.sumOf { actualOf(it) }) }
                .sortedWith(compareByDescending<PlanVsActual> { kotlin.math.abs(it.diff) }.thenByDescending { it.actual }),
            categoryPace = doneBlocks.groupBy { it.category }
                .map { (c, l) -> PlanVsActual(c.name, c, l.sumOf { it.plannedOrDuration }, l.sumOf { actualOf(it) }) }
                .sortedWith(compareByDescending<PlanVsActual> { it.actual }.thenBy { it.category.ordinal }),
            overdue = doneBlocks.filter { it.taskId != null && it.taskId in deadlines }.groupBy { it.taskId!! }
                .mapNotNull { (id, l) ->
                    val late = (l.maxOf { it.epochDay } - deadlines.getValue(id)).toInt()
                    if (late <= 0) null else OverdueTask(nameOf(l.maxBy { it.epochDay }), l.first().category, late, l.sumOf { it.plannedOrDuration }, l.sumOf { actualOf(it) })
                }
                .sortedWith(compareByDescending<OverdueTask> { it.daysLate }.thenByDescending { it.actual }),
        )
    }

    /** The task's own name: long tasks are planned as "Report (1/3)", "Report (2/3)"... */
    private fun nameOf(b: ScheduledBlock): String = if (b.taskId != null) b.title.replace(CHUNK_SUFFIX, "") else b.title
    private val CHUNK_SUFFIX = Regex(""" \(\d+/\d+\)$""")

    /** Real minutes of a done block; older history without a record counts as its timeline length. */
    private fun actualOf(b: ScheduledBlock): Int = b.actualMinutes ?: b.durationMinutes

    /** Consecutive days with finished work ending today (or yesterday, if today has none yet). */
    private fun currentStreak(byDay: Map<Long, List<ScheduledBlock>>, today: LocalDate): Int {
        fun doneOn(day: Long) = byDay[day].orEmpty().any { it.status == BlockStatus.DONE }
        var day = today.toEpochDay()
        if (!doneOn(day)) day -= 1
        var streak = 0
        while (doneOn(day)) {
            streak++
            day--
        }
        return streak
    }

    private fun bestStreak(days: List<DayStats>): Int {
        var best = 0
        var run = 0
        days.forEach { d ->
            run = if (d.doneMinutes > 0) run + 1 else 0
            best = maxOf(best, run)
        }
        return best
    }
}
