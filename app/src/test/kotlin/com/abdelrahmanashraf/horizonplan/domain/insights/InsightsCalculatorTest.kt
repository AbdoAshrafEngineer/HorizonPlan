package com.abdelrahmanashraf.horizonplan.domain.insights

import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsCalculatorTest {

    private val today = LocalDate.of(2026, 12, 6)

    private fun block(
        daysAgo: Int,
        minutes: Int,
        status: BlockStatus,
        start: Int = 9 * 60,
        category: Category = Category.CODE,
        type: BlockType = BlockType.TASK,
    ) = ScheduledBlock(
        epochDay = today.toEpochDay() - daysAgo,
        startMinute = start,
        durationMinutes = minutes,
        type = type,
        title = "b",
        category = category,
        cognitiveLoad = 2,
        priority = 3,
        status = status,
        itemKey = "k$daysAgo$start",
    )

    @Test
    fun `no history gives an empty, safe result`() {
        val i = InsightsCalculator.compute(emptyList(), today, InsightsPeriod.WEEK)
        assertTrue(i.isEmpty)
        assertEquals(7, i.days.size)
        assertNull(i.completionPercent)
        assertNull(i.trendPercent)
        assertNull(i.bestHour)
        assertEquals(0, i.currentStreak)
        assertEquals(0, i.dailyAverageMinutes)
    }

    @Test
    fun `totals, completion and averages`() {
        val blocks = listOf(
            block(0, 60, BlockStatus.DONE),
            block(1, 90, BlockStatus.DONE, category = Category.STUDY),
            block(1, 30, BlockStatus.MISSED),
            block(2, 60, BlockStatus.PLANNED),
            block(3, 15, BlockStatus.DONE, type = BlockType.BREAK), // breaks never count
        )
        val i = InsightsCalculator.compute(blocks, today, InsightsPeriod.WEEK)
        assertEquals(150, i.doneMinutes)
        assertEquals(30, i.missedMinutes)
        assertEquals(83, i.completionPercent)
        assertEquals(2, i.activeDays)
        assertEquals(75, i.dailyAverageMinutes)
        assertEquals(listOf(Category.STUDY to 90, Category.CODE to 60), i.byCategory)
        assertEquals(today, i.days.last().date)
        assertEquals(60, i.days[i.days.size - 3].plannedMinutes)
    }

    @Test
    fun `streak counts back from today, or from yesterday before today's first block`() {
        val history = listOf(1, 2, 3, 5).map { block(it, 30, BlockStatus.DONE) }
        assertEquals(3, InsightsCalculator.compute(history, today, InsightsPeriod.WEEK).currentStreak)
        val withToday = history + block(0, 30, BlockStatus.DONE)
        assertEquals(4, InsightsCalculator.compute(withToday, today, InsightsPeriod.WEEK).currentStreak)
        val broken = listOf(block(2, 30, BlockStatus.DONE))
        assertEquals(0, InsightsCalculator.compute(broken, today, InsightsPeriod.WEEK).currentStreak)
    }

    @Test
    fun `best streak and best hour`() {
        val blocks = listOf(6, 5, 4, 2, 1).map { block(it, 30, BlockStatus.DONE, start = 20 * 60) } +
            block(1, 200, BlockStatus.DONE, start = 8 * 60 + 30)
        val i = InsightsCalculator.compute(blocks, today, InsightsPeriod.WEEK)
        assertEquals(3, i.bestStreak)
        assertEquals(8, i.bestHour)
        assertEquals(150, i.byHour[20])
    }

    @Test
    fun `trend compares with the previous period of the same length`() {
        val blocks = listOf(block(1, 120, BlockStatus.DONE), block(8, 60, BlockStatus.DONE), block(20, 999, BlockStatus.DONE))
        assertEquals(100, InsightsCalculator.compute(blocks, today, InsightsPeriod.WEEK).trendPercent)
    }

    @Test
    fun `blocks outside the period are ignored and learning is tracked`() {
        val blocks = listOf(
            block(7, 60, BlockStatus.DONE),
            block(0, 45, BlockStatus.DONE, type = BlockType.LEARNING, category = Category.LEARNING),
        )
        val i = InsightsCalculator.compute(blocks, today, InsightsPeriod.WEEK)
        assertEquals(45, i.doneMinutes)
        assertEquals(45, i.learningMinutes)
        assertEquals(90, InsightsCalculator.compute(blocks, today, InsightsPeriod.QUARTER).days.size)
    }

    @Test
    fun `one day shows hours, and the trend compares with yesterday`() {
        val blocks = listOf(
            block(0, 60, BlockStatus.DONE, start = 9 * 60),
            block(0, 30, BlockStatus.MISSED, start = 14 * 60),
            block(1, 30, BlockStatus.DONE),
        )
        val i = InsightsCalculator.compute(blocks, today, InsightsPeriod.DAY)
        assertEquals(1, i.days.size)
        assertEquals(60, i.byHour[9])
        assertEquals(30, i.missedByHour[14])
        assertEquals(100, i.trendPercent)
        assertEquals(2, i.currentStreak)
    }

    @Test
    fun `custom range covers exactly the picked days and keeps today's streak`() {
        val blocks = (0..20).map { block(it, 30, BlockStatus.DONE) }
        val range = InsightsRange.custom(today.minusDays(14), today.minusDays(10), today)
        val i = InsightsCalculator.compute(blocks, range, today)
        assertEquals(5, i.days.size)
        assertEquals(today.minusDays(14), i.days.first().date)
        assertEquals(150, i.doneMinutes)
        assertEquals(21, i.currentStreak)
        assertEquals(0, i.trendPercent)   // the 5 days before had the same work
    }

    @Test
    fun `custom ranges are ordered, never in the future and capped`() {
        val swapped = InsightsRange.custom(today, today.minusDays(3), today)
        assertEquals(today.minusDays(3), swapped.from)
        assertEquals(today, swapped.to)
        val future = InsightsRange.custom(today.plusDays(2), today.plusDays(9), today)
        assertEquals(today, future.to)
        assertEquals(1, future.days)
        val huge = InsightsRange.custom(today.minusYears(3), today, today)
        assertEquals(InsightsRange.MAX_DAYS, huge.days)
        assertEquals(1, InsightsRange.of(InsightsPeriod.DAY, today).days)
    }

    @Test
    fun `planned vs actual uses the real minutes`() {
        val blocks = listOf(
            block(0, 60, BlockStatus.DONE).copy(actualMinutes = 90, taskId = 1, title = "Report"),
            block(1, 60, BlockStatus.DONE, start = 600).copy(actualMinutes = 60, taskId = 2, title = "Email", category = Category.ADMIN),
            block(1, 30, BlockStatus.DONE, start = 700).copy(actualMinutes = 20, taskId = 1, title = "Report"),
            block(2, 30, BlockStatus.MISSED),
            // Finished early and cut short on the timeline: the plan is kept separately.
            block(0, 20, BlockStatus.DONE, start = 800).copy(plannedMinutes = 45, actualMinutes = 20, taskId = 3, title = "Bug"),
        )
        val i = InsightsCalculator.compute(blocks, today, InsightsPeriod.WEEK)
        assertEquals(60 + 60 + 30 + 30 + 45, i.plannedMinutes)
        assertEquals(90 + 60 + 20 + 20, i.actualMinutes)
        assertEquals(195, i.donePlannedMinutes)
        assertEquals(97, i.pacePercent)
        assertEquals(listOf("Bug", "Report", "Email"), i.byTask.map { it.label })   // biggest gaps first: -25, +20, 0
        assertEquals(20, i.byTask[1].diff)
        assertEquals(Category.CODE, i.categoryPace.first().category)
    }

    @Test
    fun `tasks finished after their deadline are listed with the extra time`() {
        val blocks = listOf(
            block(0, 60, BlockStatus.DONE).copy(actualMinutes = 150, taskId = 7, title = "Thesis"),
            block(1, 60, BlockStatus.DONE, start = 600).copy(actualMinutes = 60, taskId = 8, title = "On time"),
        )
        val deadlines = mapOf(7L to today.toEpochDay() - 3, 8L to today.toEpochDay())
        val i = InsightsCalculator.compute(blocks, InsightsRange.of(InsightsPeriod.WEEK, today), today, deadlines)
        assertEquals(1, i.overdue.size)
        assertEquals("Thesis", i.overdue[0].title)
        assertEquals(3, i.overdue[0].daysLate)
        assertEquals(90, i.overdue[0].extra)
    }

    @Test
    fun `planned includes the rest of today and long tasks keep their own name`() {
        val i = InsightsCalculator.compute(
            listOf(
                block(0, 60, BlockStatus.DONE).copy(taskId = 1, title = "Report (1/2)"),
                block(0, 60, BlockStatus.PLANNED, start = 900).copy(taskId = 1, title = "Report (2/2)"),
            ),
            today, InsightsPeriod.DAY,
        )
        assertEquals(120, i.plannedMinutes)
        assertEquals(60, i.actualMinutes)
        assertEquals("Report", i.byTask.single().label)
    }
}
