package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock

/**
 * After work is marked done late (e.g. a missed block the user did anyway), the plan may still hold a moved
 * copy of that work. This removes the excess from the latest planned blocks first, so nothing else moves.
 */
object PlanTrim {
    data class Result(val delete: List<Long>, val shorten: List<ScheduledBlock>)

    /** [planned] = this item's planned blocks; [remainingMinutes] = work actually left for it. */
    fun trim(planned: List<ScheduledBlock>, remainingMinutes: Int): Result {
        val open = planned.filter { it.status == BlockStatus.PLANNED }
        var excess = open.sumOf { it.durationMinutes } - remainingMinutes.coerceAtLeast(0)
        if (excess <= 0) return Result(emptyList(), emptyList())
        val delete = mutableListOf<Long>()
        val shorten = mutableListOf<ScheduledBlock>()
        for (b in open.sortedWith(compareByDescending<ScheduledBlock> { it.epochDay }.thenByDescending { it.startMinute })) {
            if (excess <= 0) break
            if (b.isPinned) continue // the user placed it on purpose
            if (excess >= b.durationMinutes || b.durationMinutes - excess < MIN_LEFT) {
                delete += b.id
                excess -= b.durationMinutes
            } else {
                shorten += b.copy(durationMinutes = b.durationMinutes - excess)
                excess = 0
            }
        }
        return Result(delete, shorten)
    }

    /** Shorter than this is not worth a block: delete instead. */
    private const val MIN_LEFT = 10
}
