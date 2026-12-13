package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock

/** How much of a planned block can be split off to another time. */
object SplitRules {
    const val MIN_PART = 15

    /** The part that must stay: 15 min, or what already ran if it is running now. */
    fun minKeep(block: ScheduledBlock, todayEpochDay: Long, nowMinute: Int): Int {
        val ran = if (block.epochDay == todayEpochDay && block.startMinute < nowMinute) nowMinute - block.startMinute else 0
        return maxOf(MIN_PART, ran)
    }

    /** Most minutes that can move; below [MIN_PART] the block cannot be split. */
    fun maxMove(block: ScheduledBlock, todayEpochDay: Long, nowMinute: Int): Int =
        block.durationMinutes - minKeep(block, todayEpochDay, nowMinute)

    fun canSplit(block: ScheduledBlock, todayEpochDay: Long, nowMinute: Int): Boolean =
        maxMove(block, todayEpochDay, nowMinute) >= MIN_PART

    /** Starts at half, rounded to 5 minutes, within the allowed range. */
    fun initialMove(block: ScheduledBlock, todayEpochDay: Long, nowMinute: Int): Int =
        ((block.durationMinutes / 2) / 5 * 5).coerceIn(MIN_PART, maxMove(block, todayEpochDay, nowMinute).coerceAtLeast(MIN_PART))
}
