package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock

/**
 * A new anchor (meeting, class...) covers planned work: that work moves right after the anchor, and later
 * work slides along so nothing overlaps. Work in progress stops at the anchor and the rest continues after it.
 * Pinned work is not moved; it is reported so the user can decide.
 */
object AnchorMove {
    data class DayResult(
        /** The day's blocks after the move (overflow left out). */
        val blocks: List<ScheduledBlock>,
        /** Blocks whose time changed. */
        val moved: List<ScheduledBlock>,
        /** Work that no longer fits in the day; the planner places it. */
        val overflow: List<ScheduledBlock>,
        /** Pinned work the anchor covers (kept where it is). */
        val pinnedClashes: List<ScheduledBlock>,
    ) {
        val changed: Boolean get() = moved.isNotEmpty() || overflow.isNotEmpty()
    }

    /**
     * @param blocks all blocks of one day
     * @param anchorRanges where the new anchor sits that day
     * @param otherBusy other anchors, prayers and events that day
     * @param nowMinute now for today, 0 for a future day
     */
    fun push(blocks: List<ScheduledBlock>, anchorRanges: List<MinuteRange>, otherBusy: List<MinuteRange>, nowMinute: Int): DayResult {
        fun hits(start: Int, end: Int) = anchorRanges.any { it.start < end && it.end > start }
        val open = blocks.filter { it.status == BlockStatus.PLANNED && it.endMinute > nowMinute }
        if (anchorRanges.isEmpty() || open.none { hits(maxOf(it.startMinute, nowMinute), it.endMinute) }) {
            return DayResult(blocks, emptyList(), emptyList(), emptyList())
        }
        val untouched = blocks - open.toSet()
        val pinned = open.filter { it.isPinned }
        val clashes = pinned.filter { hits(it.startMinute, it.endMinute) }

        // Running now: keep the part before the anchor, move the rest.
        val fixed = mutableListOf<ScheduledBlock>()
        val movable = mutableListOf<ScheduledBlock>()
        for (b in open - pinned.toSet()) {
            if (b.startMinute >= nowMinute) { movable += b; continue }
            val cut = anchorRanges.filter { it.start < b.endMinute && it.end > nowMinute }.minOfOrNull { maxOf(it.start, nowMinute) }
            if (cut == null) { fixed += b; continue }
            if (cut > b.startMinute) fixed += b.copy(durationMinutes = cut - b.startMinute)
            movable += b.copy(id = 0, startMinute = cut, durationMinutes = b.endMinute - cut, itemKey = b.itemKey + "~")
        }

        val busy = AnchorExpander.merge(
            otherBusy + anchorRanges + MinuteRange(0, nowMinute) +
                (untouched.filter { it.status != BlockStatus.MISSED } + pinned + fixed).map { MinuteRange(it.startMinute, it.endMinute) },
        ).toMutableList()

        val placed = mutableListOf<ScheduledBlock>()
        val moved = mutableListOf<ScheduledBlock>()
        val overflow = mutableListOf<ScheduledBlock>()
        for (b in movable.sortedWith(compareBy<ScheduledBlock> { it.startMinute }.thenBy { it.id })) {
            val start = earliestFit(busy, b.startMinute, b.durationMinutes)
            if (start == null) { overflow += b; continue }
            val nb = b.copy(startMinute = start)
            placed += nb
            if (start != b.startMinute || b.id == 0L) moved += nb
            busy += MinuteRange(start, start + b.durationMinutes)
            busy.sortBy { it.start }
        }
        return DayResult(untouched + pinned + fixed + placed, moved, overflow, clashes)
    }

    /** First start at or after [from] where [minutes] fit before midnight without touching [busy]. */
    private fun earliestFit(busy: List<MinuteRange>, from: Int, minutes: Int): Int? {
        var t = from
        for (r in AnchorExpander.merge(busy)) {
            if (r.end <= t) continue
            if (r.start >= t + minutes) break
            t = maxOf(t, r.end)
        }
        return t.takeIf { it + minutes <= 24 * 60 }
    }
}
