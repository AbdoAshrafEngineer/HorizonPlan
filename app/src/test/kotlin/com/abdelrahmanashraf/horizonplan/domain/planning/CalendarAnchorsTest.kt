package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarAnchorsTest {
    private val zone = ZoneId.of("Africa/Cairo")
    private val day = LocalDate.of(2026, 12, 7)
    private fun ms(h: Int, m: Int, d: LocalDate = day) = LocalDateTime.of(d, java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
    private fun ev(id: Long, b: Long, e: Long, allDay: Boolean = false, busy: Boolean = true, declined: Boolean = false, title: String = "Meeting") =
        CalendarInstance(id, title, b, e, allDay, busy, declined)
    private fun map(vararg i: CalendarInstance) = CalendarAnchors.toAnchors(i.toList(), zone, day.minusDays(1), day.plusDays(7))

    @Test fun plainEventBecomesDatedMeetingAnchor() {
        val a = map(ev(1, ms(10, 0), ms(11, 30))).single()
        assertEquals(AnchorKind.MEETING, a.kind)
        assertEquals(600, a.startMinute); assertEquals(690, a.endMinute)
        assertEquals(day.toEpochDay(), a.specificEpochDay)
        assertTrue(CalendarAnchors.isCalendar(a))
    }

    @Test fun allDayFreeDeclinedAndEmptyAreSkipped() {
        assertTrue(map(
            ev(1, ms(0, 0), ms(0, 0, day.plusDays(1)), allDay = true),
            ev(2, ms(9, 0), ms(10, 0), busy = false),
            ev(3, ms(9, 0), ms(10, 0), declined = true),
            ev(4, ms(9, 0), ms(9, 0)),
            ev(5, ms(10, 0), ms(9, 0)),
        ).isEmpty())
    }

    @Test fun overnightEventSplitsAtMidnight() {
        val list = map(ev(7, ms(22, 0), ms(1, 0, day.plusDays(1)))).sortedBy { it.specificEpochDay }
        assertEquals(2, list.size)
        assertEquals(1320, list[0].startMinute); assertEquals(0, list[0].endMinute) // 22:00 → midnight
        assertEquals(0, list[1].startMinute); assertEquals(60, list[1].endMinute)
        val spans = AnchorExpander.blockedRanges(list, day)
        assertEquals(listOf(com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange(1320, 1440)), spans)
        assertTrue(list[0].id != list[1].id)
    }

    @Test fun outsideHorizonIsDroppedAndBlankTitleGetsIcon() {
        assertTrue(map(ev(8, ms(9, 0, day.plusDays(30)), ms(10, 0, day.plusDays(30)))).isEmpty())
        assertEquals("📅", map(ev(9, ms(9, 0), ms(10, 0), title = "  ")).single().title)
    }

    @Test fun repeatsOfOneEventOnDifferentDaysHaveDistinctIds() {
        val list = map(ev(3, ms(9, 0), ms(10, 0)), ev(3, ms(9, 0, day.plusDays(1)), ms(10, 0, day.plusDays(1))))
        assertEquals(2, list.map { it.id }.toSet().size)
    }
}
