package com.abdelrahmanashraf.horizonplan.domain.planning

import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.DeferStatus
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.model.UserSettings
import com.abdelrahmanashraf.horizonplan.testing.GreedyFakeEngine
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanningCoordinatorTest {

    private val today = LocalDate.of(2026, 12, 6)
    private val t = today.toEpochDay()
    private val engine = GreedyFakeEngine()
    private val coordinator = PlanningCoordinator(engine) { 0L }
    private val sleep = Anchor(1, "Sleep", AnchorKind.SLEEP, 22 * 60, 8 * 60)

    private fun task(id: Long, minutes: Int, due: Long, priority: Int = 3, load: Int = 2) =
        Task(id, "Task $id", minutes, minutes, t + due, priority, load, Category.CODE)

    private fun snapshot(tasks: List<Task>, blocks: List<ScheduledBlock> = emptyList(), now: Int = 8 * 60, anchors: List<Anchor> = listOf(sleep)) =
        HorizonSnapshot(today, now, tasks, emptyList(), anchors, blocks, UserSettings())

    @Test
    fun `plan week schedules every task without overlaps and before deadlines`() {
        val outcome = coordinator.planWeek(snapshot(listOf(task(1, 60, 0), task(2, 150, 2), task(3, 30, 5))))
        assertEquals(7, outcome.days.size)
        assertTrue(outcome.diagnostics.isFeasible)
        val work = outcome.blocks.filter { it.type == BlockType.TASK }
        assertEquals(240, work.sumOf { it.durationMinutes })
        work.forEach { b ->
            assertTrue("in waking hours", b.startMinute >= 8 * 60 && b.endMinute <= 22 * 60)
            val task = listOf(task(1, 60, 0), task(2, 150, 2), task(3, 30, 5)).first { it.id == b.taskId }
            assertTrue("deadline", b.epochDay <= task.deadlineEpochDay)
        }
        work.groupBy { it.epochDay }.values.forEach { day ->
            day.sortedBy { it.startMinute }.zipWithNext().forEach { (a, b) -> assertTrue(a.endMinute <= b.startMinute) }
        }
    }

    @Test
    fun `overload is reported as deadline conflict with reasons`() {
        val tight = (1L..20L).map { task(it, 90, 0, priority = (it % 5 + 1).toInt()) }
        val outcome = coordinator.planWeek(snapshot(tight))
        assertFalse(outcome.diagnostics.isFeasible)
        assertTrue(outcome.diagnostics.deferred.all { it.status == DeferStatus.DEADLINE_CONFLICT })
    }

    @Test
    fun `pinned and done blocks are kept and missed blocks are marked`() {
        val pinned = ScheduledBlock(10, t, 11 * 60, 60, BlockType.TASK, "Pinned", Category.CODE, 2, 3, isPinned = true, itemKey = "T1#pin", taskId = 1)
        val done = ScheduledBlock(11, t, 8 * 60, 30, BlockType.TASK, "Done", Category.CODE, 2, 3, status = BlockStatus.DONE, itemKey = "T2#0", taskId = 2)
        val stale = ScheduledBlock(12, t, 8 * 60 + 30, 30, BlockType.TASK, "Stale", Category.CODE, 2, 3, itemKey = "T3#0", taskId = 3)
        val tasks = listOf(task(1, 60, 3), task(2, 30, 3).copy(remainingMinutes = 0, isCompleted = true), task(3, 30, 3))
        val outcome = coordinator.planWeek(snapshot(tasks, listOf(pinned, done, stale), now = 10 * 60 + 5))

        assertTrue(outcome.blocks.any { it.id == 10L && it.startMinute == 11 * 60 && it.status == BlockStatus.PLANNED })
        assertTrue(outcome.blocks.any { it.id == 11L && it.status == BlockStatus.DONE })
        assertTrue(outcome.blocks.any { it.id == 12L && it.status == BlockStatus.MISSED })
        // Task 1 is fully covered by its pinned block; task 3 is re-planned after "now".
        assertEquals(0, outcome.blocks.count { it.taskId == 1L && it.id == 0L })
        val replanned = outcome.blocks.single { it.taskId == 3L && it.status == BlockStatus.PLANNED }
        assertTrue(replanned.epochDay > t || replanned.startMinute >= 10 * 60 + 5)
    }

    @Test
    fun `reoptimize today only rewrites today and keeps pins`() {
        val pinned = ScheduledBlock(1, t, 12 * 60, 60, BlockType.TASK, "Pinned", Category.CODE, 2, 3, isPinned = true, itemKey = "T1#0", taskId = 1)
        val movable = ScheduledBlock(2, t, 9 * 60, 45, BlockType.TASK, "Movable", Category.CODE, 2, 3, itemKey = "T2#0", taskId = 2)
        val tomorrow = ScheduledBlock(3, t + 1, 9 * 60, 30, BlockType.TASK, "Tomorrow", Category.CODE, 2, 3, itemKey = "T3#0", taskId = 3)
        val tasks = listOf(task(1, 60, 2), task(2, 45, 2), task(3, 30, 2))
        val outcome = coordinator.reoptimizeDay(snapshot(tasks, listOf(pinned, movable, tomorrow), now = 11 * 60), 0)
        assertEquals(listOf(t), outcome.days)
        assertTrue(outcome.blocks.any { it.id == 1L && it.startMinute == 12 * 60 })
        assertTrue(outcome.blocks.any { it.id == 2L && it.status == BlockStatus.MISSED })
        val moved = outcome.blocks.single { it.taskId == 2L && it.status == BlockStatus.PLANNED }
        assertTrue(moved.startMinute >= 11 * 60)
        assertFalse(moved.startMinute < 13 * 60 && moved.endMinute > 12 * 60)
    }

    @Test
    fun `day overflow cascades to the next day`() {
        // Week tier sees 130 free minutes (cap 115) and puts both tasks on day 0, but the day is
        // fragmented (08:00-08:40 and 09:00-10:30), so the 50-minute task must move to day 1.
        val gap = Anchor(2, "Gap", AnchorKind.MEETING, 8 * 60 + 40, 9 * 60)
        val busy = Anchor(3, "Busy", AnchorKind.WORK, 10 * 60 + 30, 22 * 60)
        val tasks = listOf(task(1, 60, 3), task(2, 50, 3))
        val outcome = coordinator.planWeek(snapshot(tasks, anchors = listOf(sleep, gap, busy)))
        val work = outcome.blocks.filter { it.type == BlockType.TASK }
        assertEquals(2, work.size)
        assertEquals(t, work.single { it.taskId == 1L }.epochDay)
        assertEquals(t + 1, work.single { it.taskId == 2L }.epochDay)
        assertTrue(outcome.diagnostics.isFeasible)
    }

    @Test
    fun `quick options fit the window and are ranked`() {
        val tasks = listOf(task(1, 20, 1, priority = 2), task(2, 45, 1, priority = 5), task(3, 15, 1, priority = 4))
        val options = coordinator.quickOptions(snapshot(tasks), 30)
        assertTrue(options.size <= PlanningCoordinator.QUICK_TOP_K)
        assertTrue(options.all { it.minutes <= 30 })
        assertEquals(2L, options.first().taskId) // 30-minute piece of the P5 task
    }

    // ------------------------------------------------------------------ edge cases
    @Test
    fun `empty backlog plans nothing and is feasible`() {
        val outcome = coordinator.planWeek(snapshot(emptyList()))
        assertTrue(outcome.diagnostics.isFeasible)
        assertTrue(outcome.blocks.none { it.type == BlockType.TASK })
    }

    @Test
    fun `completed and finished tasks are never scheduled`() {
        val done = task(1, 60, 2).copy(isCompleted = true)
        val finished = task(2, 60, 2).copy(remainingMinutes = 0)
        val outcome = coordinator.planWeek(snapshot(listOf(done, finished)))
        assertTrue(outcome.blocks.none { it.taskId == 1L || it.taskId == 2L })
    }

    @Test
    fun `a day fully covered by anchors gets no work`() {
        val allDay = Anchor(2, "Travel", AnchorKind.OTHER, 0, 24 * 60 - 1)
        val outcome = coordinator.planWeek(snapshot(listOf(task(1, 60, 0)), anchors = listOf(allDay)))
        assertTrue(outcome.blocks.none { it.type == BlockType.TASK && it.epochDay == t })
        assertFalse(outcome.diagnostics.isFeasible)
    }

    @Test
    fun `best plan mode passes exact time limits and fast mode does not`() {
        coordinator.planWeek(snapshot(listOf(task(1, 60, 3))))
        assertEquals(0, engine.lastWeekConfig!!.exactWeekMillis)
        assertEquals(0, engine.lastDayConfig!!.exactDayMillis)
        val best = snapshot(listOf(task(1, 60, 3))).let { it.copy(settings = it.settings.copy(planMode = com.abdelrahmanashraf.horizonplan.domain.model.PlanMode.BEST)) }
        coordinator.planWeek(best)
        assertTrue(engine.lastWeekConfig!!.exactWeekMillis > 0)
        assertTrue(engine.lastDayConfig!!.exactDayMillis > 0)
    }

    @Test
    fun `task due in the past is still planned as overdue`() {
        val outcome = coordinator.planWeek(snapshot(listOf(task(1, 60, -3))))
        assertTrue(outcome.blocks.any { it.taskId == 1L })
    }

    // ------------------------------------------------------------------ splitting
    @Test
    fun `split setting and per-task flag decide which items may be split`() {
        coordinator.planWeek(snapshot(listOf(task(1, 60, 0), task(2, 60, 0).copy(allowSplit = false))))
        val byTitle = engine.allDayItems.filter { it.pinnedStart < 0 }
        assertTrue(byTitle.any { it.minPiece == 20 })
        assertTrue(byTitle.any { it.minPiece == 0 })
        val off = snapshot(listOf(task(1, 60, 0))).let { it.copy(settings = it.settings.copy(splitMinPiece = 0)) }
        engine.allDayItems.clear()
        coordinator.planWeek(off)
        assertTrue(engine.allDayItems.isNotEmpty())
        assertTrue(engine.allDayItems.all { it.minPiece == 0 })
    }

    @Test
    fun `split pieces become separate blocks of the same task`() {
        val splitting = object : com.abdelrahmanashraf.horizonplan.domain.engine.SchedulerEngine by engine {
            override fun solveDay(request: com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveRequest) =
                engine.solveDay(request).let { r ->
                    r.copy(
                        outcomes = r.outcomes.mapIndexed { i, o ->
                            val item = request.items[i]
                            if (item.minPiece > 0 && o.status == com.abdelrahmanashraf.horizonplan.domain.engine.EngineStatus.SCHEDULED && item.durationMinutes == 90) {
                                o.copy(start = 600, pieces = listOf(MinuteRange(600, 640), MinuteRange(700, 750)))
                            } else {
                                o
                            }
                        },
                    )
                }
        }
        val outcome = PlanningCoordinator(splitting) { 0L }.planWeek(snapshot(listOf(task(1, 90, 0))))
        val pieces = outcome.blocks.filter { it.taskId == 1L && it.epochDay == t }.sortedBy { it.startMinute }
        assertEquals(listOf(600 to 40, 700 to 50), pieces.map { it.startMinute to it.durationMinutes })
        assertEquals(listOf("T1#0", "T1#0~1"), pieces.map { it.itemKey })
        assertEquals(90, outcome.blocks.filter { it.taskId == 1L }.sumOf { it.durationMinutes })
    }
}
