package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One occurrence read from the phone calendar. */
data class CalendarInstance(
    val eventId: Long,
    val title: String,
    val beginMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    /** False when the event is marked "free" (it does not block time). */
    val busy: Boolean = true,
    val declined: Boolean = false,
)

/**
 * Pure: turns calendar occurrences into dated MEETING anchors the planner must avoid.
 * All-day, free and declined events are skipped (a birthday should not block a whole day).
 * Events crossing midnight are cut into one anchor per day; a piece that runs to midnight
 * gets endMinute 0, which the expander reads as "until 24:00".
 */
object CalendarAnchors {
    /** Ids live far below prayer anchors' negative range so they never collide with saved anchors. */
    private const val ID_BASE = -4_000_000_000_000L

    fun toAnchors(instances: List<CalendarInstance>, zone: ZoneId, from: LocalDate, toInclusive: LocalDate): List<Anchor> {
        val out = mutableListOf<Anchor>()
        for (i in instances) {
            if (i.allDay || !i.busy || i.declined || i.endMillis <= i.beginMillis) continue
            var start = Instant.ofEpochMilli(i.beginMillis).atZone(zone).toLocalDateTime()
            val end = Instant.ofEpochMilli(i.endMillis).atZone(zone).toLocalDateTime()
            var guard = 0
            while (start < end && guard++ < 62) {
                val day = start.toLocalDate()
                val dayEnd = day.plusDays(1).atStartOfDay()
                val pieceEnd = if (end < dayEnd) end else dayEnd
                if (!day.isBefore(from) && !day.isAfter(toInclusive)) {
                    val s = start.hour * 60 + start.minute
                    val e = if (pieceEnd == dayEnd) 0 else pieceEnd.hour * 60 + pieceEnd.minute
                    if (e == 0 || e > s) {
                        out += Anchor(
                            id = ID_BASE - i.eventId * 1_000 - Math.floorMod(day.toEpochDay(), 1_000L),
                            title = i.title.trim().ifBlank { "📅" },
                            kind = AnchorKind.MEETING,
                            startMinute = s,
                            endMinute = e,
                            specificEpochDay = day.toEpochDay(),
                        )
                    }
                }
                start = pieceEnd
            }
        }
        return out.distinctBy { it.id to it.startMinute }
    }

    fun isCalendar(anchor: Anchor): Boolean = anchor.id <= ID_BASE
}
