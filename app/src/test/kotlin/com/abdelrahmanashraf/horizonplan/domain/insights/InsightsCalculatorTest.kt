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
}
