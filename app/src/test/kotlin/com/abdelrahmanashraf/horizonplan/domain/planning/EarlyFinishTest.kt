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
        assertEquals(false, ActualTime.askOnDone(b(today, 9 * 60, 60), today, 10 * 60))        // right at the end: no
        assertEquals(true, ActualTime.askOnDone(b(today, 9 * 60, 60), today, 9 * 60 + 58))     // 2 min early: ask
        assertEquals(40, ActualTime.prefill(b(today, 9 * 60, 60), today, 9 * 60 + 40))         // prefilled with the real time
        assertEquals(60, ActualTime.prefill(b(today, 18 * 60, 60), today, 9 * 60 + 40))        // not started yet: the plan
        assertEquals(true, ActualTime.askOnDone(b(today, 9 * 60, 60), today, 12 * 60 + 30))    // 2.5 h after the end
        assertEquals(true, ActualTime.askOnDone(b(today - 1, 9 * 60, 60), today, 8 * 60))      // from yesterday
        assertEquals(true, ActualTime.askOnDone(b(today + 1, 9 * 60, 60), today, 8 * 60))      // future day: ask, prefilled with the plan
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

class AnchorMoveTest {
    private fun r(a: Int, b: Int) = com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange(a, b)
    private fun b(id: Long, start: Int, dur: Int, pinned: Boolean = false, status: com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus = com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus.PLANNED) =
        com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock(id = id, epochDay = 1, startMinute = start, durationMinutes = dur, type = com.abdelrahmanashraf.horizonplan.domain.model.BlockType.TASK, title = "t$id", category = com.abdelrahmanashraf.horizonplan.domain.model.Category.CODE, cognitiveLoad = 2, priority = 3, itemKey = "T$id#0", isPinned = pinned, status = status)

    @Test fun coveredWorkGoesRightAfterAndLaterWorkSlides() {
        // Meeting 14-16 over a task 14:30-15:30; next task 16:00-17:00 slides to 17:00.
        val res = AnchorMove.push(listOf(b(1, 870, 60), b(2, 960, 60), b(3, 600, 60)), listOf(r(840, 960)), emptyList(), 0)
        val byId = res.blocks.associateBy { it.id }
        assertEquals(960, byId[1]!!.startMinute)
        assertEquals(1020, byId[2]!!.startMinute)
        assertEquals(600, byId[3]!!.startMinute)   // before the meeting: untouched
        assertEquals(2, res.moved.size)
    }

    @Test fun skipsOtherBusyTimeAndReportsOverflow() {
        val res = AnchorMove.push(listOf(b(1, 840, 60), b(2, 1380, 50)), listOf(r(840, 900)), listOf(r(900, 960)), 0)
        assertEquals(960, res.blocks.first { it.id == 1L }.startMinute)          // after the meeting and the prayer/event
        val late = AnchorMove.push(listOf(b(1, 1380, 50)), listOf(r(1380, 1420)), emptyList(), 0)
        assertEquals(1, late.overflow.size)                                      // no room before midnight
    }

    @Test fun pinnedStaysAndIsReported() {
        val res = AnchorMove.push(listOf(b(1, 840, 60, pinned = true)), listOf(r(840, 960)), emptyList(), 0)
        assertEquals(840, res.blocks.single().startMinute)
        assertEquals(1, res.pinnedClashes.size)
    }

    @Test fun runningWorkSplitsAtTheAnchor() {
        // Task 13:00-15:00, now 13:30, meeting 14:00-15:00: 13:00-14:00 kept, 60 min continue at 15:00.
        val res = AnchorMove.push(listOf(b(1, 780, 120)), listOf(r(840, 900)), emptyList(), 810)
        val parts = res.blocks.sortedBy { it.startMinute }
        assertEquals(listOf(780 to 60, 900 to 60), parts.map { it.startMinute to it.durationMinutes })
    }

    @Test fun nothingCoveredNothingChanges() {
        val res = AnchorMove.push(listOf(b(1, 600, 60)), listOf(r(840, 900)), emptyList(), 0)
        assertEquals(false, res.changed)
    }
}

class DoneAheadTest {
    private val today = 20_000L
    private fun b(day: Long, start: Int, dur: Int) =
        com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock(epochDay = day, startMinute = start, durationMinutes = dur, type = com.abdelrahmanashraf.horizonplan.domain.model.BlockType.TASK, title = "t", category = com.abdelrahmanashraf.horizonplan.domain.model.Category.CODE, cognitiveLoad = 2, priority = 3, itemKey = "T1#0")

    @Test fun notStartedWorkEndsNowWithTheSaidTime() {
        val m = ActualTime.doneAhead(b(today + 2, 9 * 60, 60), 45, today, 15 * 60)!!
        assertEquals(today, m.epochDay)
        assertEquals(15 * 60 - 45, m.startMinute)
        assertEquals(15 * 60, m.endMinute)
        assertEquals(60, m.plannedMinutes)
        assertNull(ActualTime.doneAhead(b(today, 9 * 60, 60), 45, today, 9 * 60 + 40))   // already running: stays in place
    }

    @Test fun moreThanPassedMeansItStartedEarlier() {
        val s = ActualTime.stretched(b(today, 9 * 60, 60), 60, today, 9 * 60 + 40)
        assertEquals(8 * 60 + 40, s.startMinute)
        assertEquals(9 * 60 + 40, s.endMinute)
        val shorter = ActualTime.stretched(b(today, 9 * 60, 60), 40, today, 9 * 60 + 40)
        assertEquals(9 * 60, shorter.startMinute)
        assertEquals(9 * 60 + 40, shorter.endMinute)
    }
}

class SplitRulesTest {
    private val today = 20_000L
    private fun b(day: Long, start: Int, dur: Int) =
        com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock(epochDay = day, startMinute = start, durationMinutes = dur, type = com.abdelrahmanashraf.horizonplan.domain.model.BlockType.TASK, title = "t", category = com.abdelrahmanashraf.horizonplan.domain.model.Category.CODE, cognitiveLoad = 2, priority = 3, itemKey = "T1#0")

    @Test fun halfByDefaultAndPartsOfAtLeast15() {
        assertEquals(90, SplitRules.initialMove(b(today + 1, 540, 180), today, 600))
        assertEquals(165, SplitRules.maxMove(b(today + 1, 540, 180), today, 600))
        assertEquals(false, SplitRules.canSplit(b(today + 1, 540, 25), today, 600))
        assertEquals(true, SplitRules.canSplit(b(today + 1, 540, 30), today, 600))
    }

    @Test fun runningKeepsWhatAlreadyRan() {
        // 9:00-12:00, now 10:30: at least 90 min stay, at most 90 move.
        assertEquals(90, SplitRules.maxMove(b(today, 540, 180), today, 630))
        assertEquals(false, SplitRules.canSplit(b(today, 540, 60), today, 590))
    }
}
