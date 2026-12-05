package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.LearningModule
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanItemFactoryTest {

    private val today = LocalDate.of(2026, 12, 6) // Sunday

    @Test
    fun `short tasks stay whole and long tasks split into 30-90 minute chunks`() {
        assertEquals(listOf(45), TaskChunker.chunkSizes(45))
        assertEquals(listOf(90), TaskChunker.chunkSizes(90))
        assertEquals(listOf(25), TaskChunker.chunkSizes(22)) // rounded up to the 5-minute grid
        for (total in listOf(95, 120, 150, 179, 240, 300, 600)) {
            val sizes = TaskChunker.chunkSizes(total)
            assertTrue("chunks of $total: $sizes", sizes.all { it in 30..90 && it % 5 == 0 })
            assertTrue("sum of $total: $sizes", sizes.sum() in total..total + 5)
        }
        assertTrue(TaskChunker.chunkSizes(0).isEmpty())
    }

    @Test
    fun `task chunks are chained and carry the relative deadline`() {
        val task = Task(7, "Refactor", 150, 150, today.toEpochDay() + 3, 4, 3, Category.CODE)
        val items = PlanItemFactory.taskItems(listOf(task), today, emptyMap())
        assertEquals(2, items.size)
        assertNull(items[0].prereqKey)
        assertEquals(items[0].key, items[1].prereqKey)
        assertTrue(items.all { it.deadlineDay == 3 && it.taskId == 7L })
        assertEquals("Refactor (1/2)", items[0].title)
    }

    @Test
    fun `locked minutes and completed tasks produce no extra work`() {
        val done = Task(1, "Done", 60, 0, today.toEpochDay(), 3, 2, Category.ADMIN, isCompleted = true)
        val partlyPinned = Task(2, "Pinned", 90, 90, today.toEpochDay() + 1, 3, 2, Category.CODE)
        val items = PlanItemFactory.taskItems(listOf(done, partlyPinned), today, mapOf(2L to 60L.toInt()))
        assertEquals(1, items.size)
        assertEquals(30, items.single().durationMinutes)
    }

    @Test
    fun `week segments split the rolling horizon at the configured week start`() {
        // Sunday today, Saturday start: Sun..Fri (0..5) then Sat (6).
        val segments = PlanItemFactory.weekSegments(today, DayOfWeek.SATURDAY)
        assertEquals(listOf(PlanItemFactory.Segment(0, 5), PlanItemFactory.Segment(6, 6)), segments)
        // Sunday start: the whole horizon is one calendar week.
        assertEquals(listOf(PlanItemFactory.Segment(0, 6)), PlanItemFactory.weekSegments(today, DayOfWeek.SUNDAY))
    }

    @Test
    fun `learning sessions respect target, session length, module order and remaining minutes`() {
        val goal = LearningGoal(
            id = 1, skillName = "Kotlin", weeklyTargetMinutes = 120, preferredSessionMinutes = 45, priority = 4,
            modules = listOf(
                LearningModule(11, 1, "A", 0, totalMinutes = 60),
                LearningModule(12, 1, "B", 1, totalMinutes = 200, prerequisiteModuleId = 11),
            ),
        )
        val items = PlanItemFactory.learningItems(listOf(goal), today, DayOfWeek.SUNDAY, emptyMap(), emptyMap())
        assertEquals(120, items.sumOf { it.durationMinutes })
        assertEquals(listOf(45, 15, 45, 15), items.map { it.durationMinutes })
        assertEquals(listOf(11L, 11L, 12L, 12L), items.map { it.moduleId })
        // Each session depends on the previous one (prerequisite chain).
        items.zipWithNext().forEach { (a, b) -> assertEquals(a.key, b.prereqKey) }
        assertTrue(items.all { it.earliestDay == 0 && it.deadlineDay == 6 && it.category == Category.LEARNING })
    }

    @Test
    fun `progress already made this week reduces generated sessions`() {
        val weekStart = PlanItemFactory.weekStart(today, DayOfWeek.SUNDAY).toEpochDay()
        val goal = LearningGoal(
            id = 1, skillName = "OR", weeklyTargetMinutes = 90, preferredSessionMinutes = 30,
            completedMinutesThisWeek = 60, weekStartEpochDay = weekStart,
            modules = listOf(LearningModule(5, 1, "LP", 0, totalMinutes = 300)),
        )
        val items = PlanItemFactory.learningItems(listOf(goal), today, DayOfWeek.SUNDAY, emptyMap(), emptyMap())
        assertEquals(30, items.sumOf { it.durationMinutes })
        // Stale progress from an older week does not count.
        val stale = goal.copy(weekStartEpochDay = weekStart - 7)
        assertEquals(90, PlanItemFactory.learningItems(listOf(stale), today, DayOfWeek.SUNDAY, emptyMap(), emptyMap()).sumOf { it.durationMinutes })
    }

    @Test
    fun `modules are ordered by prerequisite even when order indices disagree`() {
        val ordered = PlanItemFactory.orderedModules(
            listOf(
                LearningModule(2, 1, "Second", 0, 60, prerequisiteModuleId = 1),
                LearningModule(1, 1, "First", 1, 60),
            ),
        )
        assertEquals(listOf(1L, 2L), ordered.map { it.id })
    }
}
