package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class EarlyFinishTest {
    private val today = 20_000L
    private fun b(day: Long, start: Int, dur: Int) = ScheduledBlock(id = 7, epochDay = day, startMinute = start, durationMinutes = dur,
        type = BlockType.TASK, title = "t", category = Category.CODE, cognitiveLoad = 2, priority = 2, status = BlockStatus.PLANNED, isPinned = true, itemKey = "k")

    @Test fun laterTodayMovesToEndNow() {
        val m = EarlyFinish.moved(b(today, 18 * 60, 60), today, 15 * 60)!!
        assertEquals(today, m.epochDay)
        assertEquals(14 * 60, m.startMinute)
        assertEquals(15 * 60, m.endMinute)
        assertEquals(BlockStatus.DONE, m.status)
        assertFalse(m.isPinned)
    }

    @Test fun futureDayComesToToday() {
        val m = EarlyFinish.moved(b(today + 2, 9 * 60, 90), today, 13 * 60)!!
        assertEquals(today, m.epochDay)
        assertEquals(13 * 60 - 90, m.startMinute)
        assertEquals(90, m.durationMinutes)
    }

    @Test fun stillRunningKeepsItsStartAndEndsNow() {
        val m = EarlyFinish.moved(b(today, 14 * 60, 120), today, 15 * 60)!!
        assertEquals(14 * 60, m.startMinute)
        assertEquals(15 * 60, m.endMinute)
        assertEquals(120, m.plannedMinutes)
    }

    @Test fun finishedOnTimeOrLateStaysPut() {
        assertNull(EarlyFinish.moved(b(today, 13 * 60, 60), today, 14 * 60))
        assertNull(EarlyFinish.moved(b(today, 9 * 60, 60), today, 16 * 60))
        assertNull(EarlyFinish.moved(b(today - 1, 9 * 60, 60), today, 8 * 60))
    }

    @Test fun earlyMorningNeverStartsBeforeMidnight() {
        val m = EarlyFinish.moved(b(today, 10 * 60, 120), today, 30)!!
        assertEquals(0, m.startMinute)
        assertEquals(30, m.endMinute)
    }
}

class DefaultDeadlineTest {
    private val today = java.time.LocalDate.of(2026, 12, 9)
    private fun r(a: Int, b: Int) = com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange(a, b)

    @Test fun freeTimeSkipsBusyRangesAndThePast() {
        val busy = listOf(r(9 * 60, 17 * 60), r(18 * 60, 19 * 60), r(23 * 60, 24 * 60))
        // from 16:00: 17-18 (60) + 19-23 (240) = 300
        assertEquals(300, com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCapturePlanner.freeMinutes(busy, 16 * 60))
        assertEquals(0, com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCapturePlanner.freeMinutes(listOf(r(0, 24 * 60)), 600))
        assertEquals(60, com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCapturePlanner.freeMinutes(emptyList(), 23 * 60))
    }

    @Test fun todayWhenItFitsElseTomorrow() {
        val p = com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCapturePlanner
        assertEquals(today, p.defaultDeadline(today, 120, 300))
        assertEquals(today, p.defaultDeadline(today, 300, 300))
        assertEquals(today.plusDays(1), p.defaultDeadline(today, 301, 300))
    }
}

class ActualTimeTest {
    private val today = 20_000L
    private fun b(day: Long, start: Int, dur: Int, cat: com.abdelrahmanashraf.horizonplan.domain.model.Category = com.abdelrahmanashraf.horizonplan.domain.model.Category.CODE, actual: Int? = null) =
        com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock(epochDay = day, startMinute = start, durationMinutes = dur, type = com.abdelrahmanashraf.horizonplan.domain.model.BlockType.TASK, title = "t", category = cat, cognitiveLoad = 2, priority = 3, itemKey = "T1#0", actualMinutes = actual)

    @Test fun fromPlannedStartToTheTap() {
        assertEquals(75, ActualTime.of(b(today, 9 * 60, 60), today, 10 * 60 + 15))   // 15 min over
        assertEquals(40, ActualTime.of(b(today, 9 * 60, 60), today, 9 * 60 + 40))    // early
    }

    @Test fun usesThePlanWhenThereIsNoClearStart() {
        assertEquals(60, ActualTime.of(b(today, 18 * 60, 60), today, 9 * 60))        // not started yet
        assertEquals(60, ActualTime.of(b(today - 1, 9 * 60, 60), today, 12 * 60))     // missed, done later
        assertEquals(60, ActualTime.of(b(today + 1, 9 * 60, 60), today, 12 * 60))     // future day
        assertEquals(60, ActualTime.of(b(today, 9 * 60, 60), today, 12 * 60))         // tapped 2 h after the end: forgot
    }

    @Test fun paceNeedsThreeSamplesPerCategory() {
        val code = com.abdelrahmanashraf.horizonplan.domain.model.Category.CODE
        val pace = ActualTime.paceByCategory(listOf(b(today, 0, 60, actual = 90), b(today, 0, 60, actual = 75), b(today, 0, 60, actual = 75), b(today, 0, 60, com.abdelrahmanashraf.horizonplan.domain.model.Category.ADMIN, actual = 120)))
        assertEquals(133, Math.round(pace[code]!! * 100).toInt())
        assertNull(pace[com.abdelrahmanashraf.horizonplan.domain.model.Category.ADMIN])
    }

    @Test fun suggestsLongerOnlyWhenSlower() {
        assertEquals(40, ActualTime.longerSuggestion(30, 1.33))
        assertNull(ActualTime.longerSuggestion(30, 1.05))
        assertNull(ActualTime.longerSuggestion(30, 0.8))
        assertNull(ActualTime.longerSuggestion(30, null))
    }

    @Test fun asksOnlyForLateOrMissedWork() {
        assertEquals(false, ActualTime.askOnDone(b(today, 9 * 60, 60), today, 10 * 60 + 10))   // 10 min after the end: no
        assertEquals(true, ActualTime.askOnDone(b(today, 9 * 60, 60), today, 12 * 60 + 30))    // 2.5 h after the end
        assertEquals(true, ActualTime.askOnDone(b(today - 1, 9 * 60, 60), today, 8 * 60))      // from yesterday
        assertEquals(false, ActualTime.askOnDone(b(today + 1, 9 * 60, 60), today, 8 * 60))     // future: early finish
        assertEquals(210, ActualTime.prefill(b(today, 9 * 60, 60), today, 12 * 60 + 30))       // 9:00 -> 12:30
        assertEquals(60, ActualTime.prefill(b(today - 1, 9 * 60, 60), today, 12 * 60))
    }

    @Test fun stretchesToTheRealTime() {
        val s = ActualTime.stretched(b(today, 9 * 60, 60), 210, today, 12 * 60 + 30)
        assertEquals(9 * 60, s.startMinute)
        assertEquals(12 * 60 + 30, s.endMinute)
        assertEquals(60, s.plannedMinutes)
        // Said more than the time since the start: it began earlier, never ends after now.
        val e = ActualTime.stretched(b(today, 9 * 60, 60), 240, today, 12 * 60 + 30)
        assertEquals(12 * 60 + 30, e.endMinute)
        // A missed block from yesterday grows within its own day.
        val y = ActualTime.stretched(b(today - 1, 23 * 60, 30), 120, today, 9 * 60)
        assertEquals(24 * 60, y.endMinute)
    }
}
