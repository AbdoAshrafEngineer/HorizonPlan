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

    @Test fun stillRunningEndsNow() {
        val m = EarlyFinish.moved(b(today, 14 * 60, 120), today, 15 * 60)!!
        assertEquals(15 * 60, m.endMinute)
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
