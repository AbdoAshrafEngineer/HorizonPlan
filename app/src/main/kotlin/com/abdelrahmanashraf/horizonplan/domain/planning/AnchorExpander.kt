package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import java.time.LocalDate

const val MINUTES_PER_DAY = 1440

/** Expands recurring / dated / overnight anchors into merged minute ranges for a date. */
object AnchorExpander {

    data class AnchorSpan(val anchor: Anchor, val range: MinuteRange)

    /** Anchor pieces visible on [date]: same-day parts plus the after-midnight tail of yesterday's overnight anchors. */
    fun spansOn(anchors: List<Anchor>, date: LocalDate): List<AnchorSpan> {
        val yesterday = date.minusDays(1)
        val spans = mutableListOf<AnchorSpan>()
        for (a in anchors) {
            if (a.occursOn(date)) {
                val end = if (a.crossesMidnight) MINUTES_PER_DAY else a.endMinute
                if (end > a.startMinute) spans += AnchorSpan(a, MinuteRange(a.startMinute, end))
            }
            if (a.crossesMidnight && a.occursOn(yesterday) && a.endMinute > 0) {
                spans += AnchorSpan(a, MinuteRange(0, a.endMinute))
            }
        }
        return spans.sortedBy { it.range.start }
    }

    fun blockedRanges(anchors: List<Anchor>, date: LocalDate): List<MinuteRange> =
        merge(spansOn(anchors, date).map { it.range })

    fun merge(ranges: List<MinuteRange>): List<MinuteRange> {
        val sorted = ranges
            .map { MinuteRange(it.start.coerceIn(0, MINUTES_PER_DAY), it.end.coerceIn(0, MINUTES_PER_DAY)) }
            .filter { it.end > it.start }
            .sortedBy { it.start }
        val out = mutableListOf<MinuteRange>()
        for (r in sorted) {
            val last = out.lastOrNull()
            if (last != null && r.start <= last.end) {
                out[out.lastIndex] = MinuteRange(last.start, maxOf(last.end, r.end))
            } else {
                out += r
            }
        }
        return out
    }

    fun coveredMinutes(ranges: List<MinuteRange>): Int = merge(ranges).sumOf { it.length }

    fun freeMinutes(ranges: List<MinuteRange>): Int = MINUTES_PER_DAY - coveredMinutes(ranges)
}
