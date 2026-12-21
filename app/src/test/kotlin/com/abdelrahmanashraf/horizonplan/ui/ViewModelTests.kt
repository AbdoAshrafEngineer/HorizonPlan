package com.abdelrahmanashraf.horizonplan.ui

import app.cash.turbine.test
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.planning.QuickOption
import com.abdelrahmanashraf.horizonplan.testing.FakeAnchorRepository
import com.abdelrahmanashraf.horizonplan.testing.FakeLearningRepository
import com.abdelrahmanashraf.horizonplan.testing.FakeScheduleRepository
import com.abdelrahmanashraf.horizonplan.testing.FakePhoneUsageRepository
import com.abdelrahmanashraf.horizonplan.testing.FakeSettingsRepository
import com.abdelrahmanashraf.horizonplan.testing.FakeTaskRepository
import com.abdelrahmanashraf.horizonplan.testing.FakeTimeProvider
import com.abdelrahmanashraf.horizonplan.testing.MainDispatcherRule
import com.abdelrahmanashraf.horizonplan.ui.backlog.BacklogMessage
import com.abdelrahmanashraf.horizonplan.ui.backlog.BacklogViewModel
import com.abdelrahmanashraf.horizonplan.ui.today.TodayMessage
import com.abdelrahmanashraf.horizonplan.ui.today.TodayViewModel
import com.abdelrahmanashraf.horizonplan.ui.week.WeekMessage
import com.abdelrahmanashraf.horizonplan.ui.week.WeekViewModel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Today's clock ticks forever, so these tests use runCurrent() rather than advanceUntilIdle(). */
class TodayViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val time = FakeTimeProvider()
    private val schedule = FakeScheduleRepository()
    private val settingsRepo = FakeSettingsRepository()
    private val phoneRepo = FakePhoneUsageRepository()
    private fun vm() = TodayViewModel(schedule, FakeAnchorRepository(), settingsRepo, time, phoneRepo, FakeTaskRepository())

    private val block = ScheduledBlock(
        id = 5, epochDay = time.date.toEpochDay(), startMinute = 600, durationMinutes = 45, type = BlockType.TASK,
        title = "Deep work", category = Category.CODE, cognitiveLoad = 3, priority = 4, itemKey = "T1#0", taskId = 1,
    )

    @Test
    fun `state exposes today's blocks`() = runTest(main.dispatcher) {
        schedule.blocks.value = listOf(block, block.copy(id = 6, epochDay = block.epochDay + 1))
        val viewModel = vm()
        viewModel.uiState.test {
            var state = awaitItem()
            while (state.blocks.isEmpty()) state = awaitItem()
            assertEquals(listOf(5L), state.blocks.map { it.id })
            assertEquals(time.date, state.date)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `phone tracking off means no phone card`() = runTest(main.dispatcher) {
        vm().uiState.test {
            assertNull(awaitItem().phone)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `phone time today, lane and goal are exposed`() = runTest(main.dispatcher) {
        settingsRepo.setPhone(com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings(enabled = true, dailyGoalMinutes = 90))
        val day = time.date.toEpochDay()
        phoneRepo.sessions.value = listOf(
            com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSession(day, "a", 400, 430),
            com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSession(day, "b", 431, 440),
            com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSession(day - 1, "a", 0, 300),
        )
        vm().uiState.test {
            var state = awaitItem()
            while (state.phone?.minutes != 39) state = awaitItem()
            assertEquals(90, state.phone!!.goalMinutes)
            assertEquals(listOf(400 to 440), state.phone!!.lane)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `missing usage access is reported`() = runTest(main.dispatcher) {
        settingsRepo.setPhone(com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings(enabled = true))
        phoneRepo.access = false
        vm().uiState.test {
            var state = awaitItem()
            while (state.phone == null) state = awaitItem()
            assertEquals(false, state.phone!!.hasAccess)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `reoptimize calls the repository and reports the result`() = runTest(main.dispatcher) {
        val viewModel = vm()
        viewModel.uiState.test {
            awaitItem()
            viewModel.reoptimize()
            runCurrent()
            val message = expectMostRecentItem().message
            assertTrue(message is TodayMessage.Reoptimized)
            assertTrue(schedule.calls.contains("reoptimize:${time.date}"))
            viewModel.messageShown()
            runCurrent()
            assertNull(expectMostRecentItem().message)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `block actions go to the repository`() = runTest(main.dispatcher) {
        val viewModel = vm()
        viewModel.complete(5)
        viewModel.togglePin(block)
        viewModel.shift(block, 15)
        runCurrent()
        assertEquals(listOf("complete:5", "pin:5:true", "shift:5:615"), schedule.calls)
    }

    @Test
    fun `quick window loads options and applying inserts one`() = runTest(main.dispatcher) {
        val option = QuickOption("T9#q", "Inbox zero", 15, Category.ADMIN, 1, 3, BlockType.TASK, null, 9, null, null)
        schedule.quick = listOf(option)
        val viewModel = vm()
        viewModel.uiState.test {
            awaitItem()
            viewModel.setQuickMinutes(30)
            runCurrent()
            val quick = expectMostRecentItem().quick
            assertNotNull(quick)
            assertEquals(listOf(option), quick!!.options)
            viewModel.applyQuick(option)
            runCurrent()
            assertNull(expectMostRecentItem().quick)
            assertTrue(schedule.calls.contains("apply:T9#q"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `failures surface as a message instead of crashing`() = runTest(main.dispatcher) {
        schedule.failWith = IllegalStateException("boom")
        val viewModel = vm()
        viewModel.uiState.test {
            awaitItem()
            viewModel.reoptimize()
            runCurrent()
            assertEquals(TodayMessage.Failure("boom"), expectMostRecentItem().message)
            cancelAndIgnoreRemainingEvents()
        }
    }
}

class WeekViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `plan my week stores diagnostics and reports them`() = runTest(main.dispatcher) {
        val time = FakeTimeProvider()
        val schedule = FakeScheduleRepository()
        schedule.nextDiagnostics = schedule.nextDiagnostics.copy(startEpochDay = time.date.toEpochDay())
        val viewModel = WeekViewModel(schedule, FakeAnchorRepository(), FakeLearningRepository(), FakeSettingsRepository(), time)
        viewModel.uiState.test {
            awaitItem()
            viewModel.planWeek()
            runCurrent()
            val state = expectMostRecentItem()
            assertEquals(7, state.days.size)
            assertNotNull(state.diagnostics)
            assertTrue(state.message is WeekMessage.Planned)
            cancelAndIgnoreRemainingEvents()
        }
    }
}

class BacklogViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `saving a task persists it and re-plans the week`() = runTest(main.dispatcher) {
        val tasks = FakeTaskRepository()
        val schedule = FakeScheduleRepository()
        val viewModel = BacklogViewModel(tasks, FakeLearningRepository(), schedule, FakeSettingsRepository(), FakeTimeProvider())
        viewModel.uiState.test {
            awaitItem()
            viewModel.newTask()
            viewModel.updateTaskDraft { it.copy(title = "Write report", durationMinutes = 120, priority = 5) }
            viewModel.saveTask()
            advanceUntilIdle()
            val state = expectMostRecentItem()
            assertEquals(listOf("Write report"), state.tasks.map { it.title })
            assertEquals(120, state.tasks.single().durationMinutes)
            assertNull(state.taskDraft)
            assertEquals(BacklogMessage.Replanned, state.message)
            assertEquals(listOf("planWeek"), schedule.calls)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `blank titles cannot be saved`() = runTest(main.dispatcher) {
        val tasks = FakeTaskRepository()
        val schedule = FakeScheduleRepository()
        val viewModel = BacklogViewModel(tasks, FakeLearningRepository(), schedule, FakeSettingsRepository(), FakeTimeProvider())
        viewModel.newTask()
        viewModel.saveTask()
        advanceUntilIdle()
        assertTrue(tasks.tasks.value.isEmpty())
        assertTrue(schedule.calls.isEmpty())
    }

    @Test
    fun `quick add is due today, or tomorrow when today is full`() = runTest(main.dispatcher) {
        val tasks = FakeTaskRepository()
        val schedule = FakeScheduleRepository()
        val time = FakeTimeProvider()
        val viewModel = BacklogViewModel(tasks, FakeLearningRepository(), schedule, FakeSettingsRepository(), time)
        viewModel.quickAdd("Call bank")
        advanceUntilIdle()
        schedule.freeToday = 10
        viewModel.quickAdd("Buy milk")
        advanceUntilIdle()
        assertEquals(
            mapOf("Call bank" to time.date.toEpochDay(), "Buy milk" to time.date.toEpochDay() + 1),
            tasks.tasks.value.associate { it.title to it.deadlineEpochDay },
        )
    }

    @Test
    fun `ticking a task asks how long it took before completing it`() = runTest(main.dispatcher) {
        val schedule = FakeScheduleRepository()
        val viewModel = BacklogViewModel(FakeTaskRepository(), FakeLearningRepository(), schedule, FakeSettingsRepository(), FakeTimeProvider())
        val task = com.abdelrahmanashraf.horizonplan.domain.model.Task(id = 3, title = "Report", durationMinutes = 60, deadlineEpochDay = 1, priority = 3, cognitiveLoad = 2, category = Category.ADMIN)
        viewModel.toggleCompleted(task)
        advanceUntilIdle()
        assertTrue(schedule.calls.isEmpty())
        viewModel.confirmComplete(75)
        advanceUntilIdle()
        assertEquals(listOf("completeTask:3:75", "planWeek"), schedule.calls)
    }

    @Test
    fun `learning goals save with ordered modules`() = runTest(main.dispatcher) {
        val learning = FakeLearningRepository()
        val viewModel = BacklogViewModel(FakeTaskRepository(), learning, FakeScheduleRepository(), FakeSettingsRepository(), FakeTimeProvider())
        viewModel.newGoal()
        viewModel.updateGoalDraft {
            it.copy(
                skillName = "Compose",
                modules = listOf(
                    com.abdelrahmanashraf.horizonplan.ui.backlog.ModuleDraft(title = "Layouts", requiresPrevious = false),
                    com.abdelrahmanashraf.horizonplan.ui.backlog.ModuleDraft(title = "State"),
                ),
            )
        }
        viewModel.saveGoal()
        advanceUntilIdle()
        val goal = learning.goals.value.single()
        assertEquals(listOf("Layouts", "State"), goal.modules.map { it.title })
        assertNull(goal.modules[0].prerequisiteModuleId)
        assertEquals(com.abdelrahmanashraf.horizonplan.domain.model.LearningModule.PREVIOUS_MODULE, goal.modules[1].prerequisiteModuleId)
    }
}
