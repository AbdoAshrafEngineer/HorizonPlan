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

    /** Done tapped more than this after the planned end: ask how long it really took. */
    const val ASK_AFTER_MINUTES = 15

    /**
     * Ask for the real time unless Done is tapped right at the planned end (up to [ASK_AFTER_MINUTES] after it):
     * finished early (or not started yet), late, missed, or another day.
     */
    fun askOnDone(block: ScheduledBlock, todayEpochDay: Long, nowMinute: Int): Boolean =
        block.status == com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus.MISSED ||
            block.epochDay != todayEpochDay ||
            nowMinute < block.endMinute ||
            nowMinute > block.endMinute + ASK_AFTER_MINUTES

    /** Done with a said time before the work's planned start (later today or another day ahead): it is placed ending now. */
    fun doneAhead(block: ScheduledBlock, actual: Int, todayEpochDay: Long, nowMinute: Int): ScheduledBlock? {
        val notStarted = block.epochDay > todayEpochDay || (block.epochDay == todayEpochDay && block.startMinute >= nowMinute)
        if (!notStarted) return null
        val start = (nowMinute - actual).coerceAtLeast(0)
        return block.copy(
            epochDay = todayEpochDay, startMinute = start, durationMinutes = (nowMinute - start).coerceAtLeast(1),
            plannedMinutes = block.plannedOrDuration, status = com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus.DONE, isPinned = false,
        )
    }

    /** What the "how long did it take?" sheet starts with: planned start to now for today, else the plan. */
    fun prefill(block: ScheduledBlock, todayEpochDay: Long, nowMinute: Int): Int =
        if (block.epochDay == todayEpochDay && nowMinute > block.startMinute) nowMinute - block.startMinute else block.plannedOrDuration

    /**
     * The done block drawn at its real length: same start (moved earlier if it would end after now today),
     * kept inside its day. The plan is remembered in plannedMinutes.
     */
    fun stretched(block: ScheduledBlock, actual: Int, todayEpochDay: Long, nowMinute: Int): ScheduledBlock {
        val endsAfterNow = block.epochDay == todayEpochDay && block.startMinute + actual > nowMinute
        if (actual == block.durationMinutes && !endsAfterNow) return block
        var start = block.startMinute
        if (block.epochDay == todayEpochDay && start + actual > nowMinute) start = (nowMinute - actual).coerceAtLeast(0)
        val duration = actual.coerceAtMost(24 * 60 - start).coerceAtLeast(1)
        return block.copy(startMinute = start, durationMinutes = duration, plannedMinutes = block.plannedOrDuration)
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
