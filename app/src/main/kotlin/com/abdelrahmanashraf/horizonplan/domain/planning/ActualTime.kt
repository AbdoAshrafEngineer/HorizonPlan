package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import kotlin.math.roundToInt

/** How long done work really took, and how the user's pace compares with the plan. */
object ActualTime {
    /** Done tapped this long after the planned end means "forgot to tap": the plan is used instead. */
    const val FORGOT_AFTER_MINUTES = 60

    /**
     * Real minutes for a block marked done now: from its planned start to the Done tap.
     * Not started yet, another day, or tapped long after the end: the planned minutes.
     */
    fun of(block: ScheduledBlock, todayEpochDay: Long, nowMinute: Int): Int {
        val planned = block.plannedOrDuration
        if (block.epochDay != todayEpochDay || nowMinute <= block.startMinute) return planned
        if (nowMinute > block.startMinute + planned + FORGOT_AFTER_MINUTES) return planned
        return (nowMinute - block.startMinute).coerceAtLeast(1)
    }

    const val MIN_SAMPLES = 3

    /** actual / planned per category, from done work that has both. Needs [MIN_SAMPLES] blocks; kept within 0.5..2. */
    fun paceByCategory(done: List<ScheduledBlock>): Map<Category, Double> =
        done.filter { it.actualMinutes != null && it.plannedOrDuration > 0 }
            .groupBy { it.category }
            .filterValues { it.size >= MIN_SAMPLES }
            .mapValues { (_, b) -> (b.sumOf { it.actualMinutes!! }.toDouble() / b.sumOf { it.plannedOrDuration }).coerceIn(0.5, 2.0) }

    /** A longer duration to suggest when the user is usually slower (10% or more); null otherwise. Rounded to 5 min. */
    fun longerSuggestion(minutes: Int, pace: Double?): Int? {
        if (pace == null || pace < 1.1) return null
        val s = ((minutes * pace) / 5.0).roundToInt() * 5
        return s.takeIf { it > minutes }
    }
}
