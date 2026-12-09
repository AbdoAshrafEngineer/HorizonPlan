package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock

/**
 * Work marked done before its planned end (later today, a future day, or still running) moves to when it was
 * really done: ending now. History stays true and its planned slot becomes free for other work.
 */
object EarlyFinish {
    /** The done block placed at the real time, or null when it was finished on time (or later). */
    fun moved(block: ScheduledBlock, todayEpochDay: Long, nowMinute: Int): ScheduledBlock? {
        val endsLater = block.epochDay > todayEpochDay || (block.epochDay == todayEpochDay && block.endMinute > nowMinute)
        if (!endsLater) return null
        val running = block.epochDay == todayEpochDay && block.startMinute < nowMinute
        if (running) {
            // Started on time and finished early: keep the real start, end it now.
            return block.copy(
                durationMinutes = nowMinute - block.startMinute,
                plannedMinutes = block.plannedOrDuration,
                status = BlockStatus.DONE,
                isPinned = false,
            )
        }
        val start = (nowMinute - block.durationMinutes).coerceAtLeast(0)
        val duration = minOf(block.durationMinutes, nowMinute - start).coerceAtLeast(1)
        return block.copy(
            epochDay = todayEpochDay, startMinute = start, durationMinutes = duration,
            plannedMinutes = block.plannedOrDuration.takeIf { it != duration },
            status = BlockStatus.DONE, isPinned = false,
        )
    }
}
