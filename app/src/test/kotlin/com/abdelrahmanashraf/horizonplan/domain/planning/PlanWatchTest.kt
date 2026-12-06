package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.DeferReason
import com.abdelrahmanashraf.horizonplan.domain.model.DeferStatus
import com.abdelrahmanashraf.horizonplan.domain.model.DeferredItem
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanWatchTest {
    private fun b(start: Int, dur: Int, type: BlockType = BlockType.TASK, status: BlockStatus = BlockStatus.PLANNED, pinned: Boolean = false, title: String = "T$start") =
        ScheduledBlock(epochDay = 0, startMinute = start, durationMinutes = dur, type = type, title = title, category = Category.CODE,
            cognitiveLoad = 2, priority = 2, status = status, isPinned = pinned, itemKey = "k$start")

    @Test fun missedOnlyCountsFinishedPlannedWork() {
        val day = listOf(b(480, 60), b(540, 10, BlockType.BREAK), b(560, 60, status = BlockStatus.DONE), b(600, 60))
        assertEquals(listOf(480), PlanWatch.missed(day, 620).map { it.startMinute }) // 600-660 still running
        assertTrue(PlanWatch.missed(day, 479).isEmpty())
        assertEquals(listOf(480), PlanWatch.missed(day, 540).map { it.startMinute }) // ends exactly now
    }

    @Test fun clashIgnoresPastPinnedAndTouchingBlocks() {
        val meeting = listOf(MinuteRange(600, 660))
        assertTrue(PlanWatch.clashes(listOf(b(630, 60)), meeting, 500))
        assertFalse(PlanWatch.clashes(listOf(b(660, 60)), meeting, 500)) // touches, no overlap
        assertFalse(PlanWatch.clashes(listOf(b(630, 60, pinned = true)), meeting, 500))
        assertFalse(PlanWatch.clashes(listOf(b(630, 60)), meeting, 640)) // already started
        assertFalse(PlanWatch.clashes(listOf(b(600, 30, BlockType.BREAK)), meeting, 500))
    }

    @Test fun risksAlertOncePerTitle() {
        val d = listOf(
            DeferredItem("Payroll", 120, 3, DeferStatus.DEADLINE_CONFLICT, DeferReason.OVER_CAPACITY),
            DeferredItem("Payroll", 60, 3, DeferStatus.DEADLINE_CONFLICT, DeferReason.OVER_CAPACITY),
            DeferredItem("Read", 60, 1, DeferStatus.DEFERRED, DeferReason.OVER_CAPACITY),
            DeferredItem("Report", 60, 2, DeferStatus.DEADLINE_CONFLICT, DeferReason.NO_GAP),
        )
        assertEquals(listOf("Payroll", "Report"), PlanWatch.newRisks(d, emptySet()).map { it.title })
        assertEquals(listOf("Report"), PlanWatch.newRisks(d, setOf("Payroll")).map { it.title })
    }

    @Test fun nextSkipsBreaksAndDone() {
        val day = listOf(b(600, 10, BlockType.BREAK), b(620, 30, status = BlockStatus.DONE), b(700, 30, title = "Next"), b(650, 60, title = "Now"))
        assertEquals("Now", PlanWatch.next(day, 655)?.title)
        assertEquals(null, PlanWatch.next(day, 800))
    }
}
