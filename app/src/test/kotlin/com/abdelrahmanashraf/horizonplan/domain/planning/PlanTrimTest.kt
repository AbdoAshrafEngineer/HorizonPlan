package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanTrimTest {
    private fun b(id: Long, day: Long, start: Int, dur: Int, pinned: Boolean = false, status: BlockStatus = BlockStatus.PLANNED) =
        ScheduledBlock(id = id, epochDay = day, startMinute = start, durationMinutes = dur, type = BlockType.TASK, title = "t",
            category = Category.CODE, cognitiveLoad = 2, priority = 2, status = status, isPinned = pinned, itemKey = "k")

    @Test fun nothingToTrimWhenPlanMatchesWhatIsLeft() {
        val r = PlanTrim.trim(listOf(b(1, 10, 600, 60), b(2, 11, 600, 60)), 120)
        assertTrue(r.delete.isEmpty() && r.shorten.isEmpty())
    }

    @Test fun removesTheLatestCopyFirst() {
        // 2h planned, 1h left (the missed hour was done after all): tomorrow's copy goes, today's stays.
        val r = PlanTrim.trim(listOf(b(1, 10, 600, 60), b(2, 11, 540, 60)), 60)
        assertEquals(listOf(2L), r.delete)
        assertTrue(r.shorten.isEmpty())
    }

    @Test fun shortensWhenOnlyPartIsExtra() {
        val r = PlanTrim.trim(listOf(b(1, 10, 600, 90)), 60)
        assertEquals(60, r.shorten.single().durationMinutes)
    }

    @Test fun tinyLeftoversAreDeletedNotKept() {
        val r = PlanTrim.trim(listOf(b(1, 10, 600, 60)), 5)
        assertEquals(listOf(1L), r.delete)
    }

    @Test fun pinnedAndNonPlannedBlocksAreNeverTouched() {
        val r = PlanTrim.trim(listOf(b(1, 10, 600, 60, pinned = true), b(2, 10, 700, 60, status = BlockStatus.DONE)), 0)
        assertTrue(r.delete.isEmpty() && r.shorten.isEmpty())
    }

    @Test fun nothingLeftRemovesAllUnpinned() {
        val r = PlanTrim.trim(listOf(b(1, 10, 600, 30), b(2, 11, 600, 45)), 0)
        assertEquals(setOf(1L, 2L), r.delete.toSet())
    }
}
