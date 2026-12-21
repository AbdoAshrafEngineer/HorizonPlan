package com.abdelrahmanashraf.horizonplan.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abdelrahmanashraf.horizonplan.data.calendar.CalendarAnchorSource
import com.abdelrahmanashraf.horizonplan.data.local.HorizonDatabase
import com.abdelrahmanashraf.horizonplan.data.prefs.DataStoreSettingsRepository
import com.abdelrahmanashraf.horizonplan.data.repository.RoomLearningRepository
import com.abdelrahmanashraf.horizonplan.data.repository.RoomScheduleRepository
import com.abdelrahmanashraf.horizonplan.data.repository.RoomTaskRepository
import com.abdelrahmanashraf.horizonplan.data.solver.NativeSchedulerBridge
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.LearningModule
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.planning.PlanningCoordinator
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What the user does to a plan, end to end: real database, real planner, a clock we control. */
@RunWith(AndroidJUnit4::class)
class PlanActionsTest {
    private val today = LocalDate.of(2026, 12, 9)  // a Wednesday
    private var now = 10 * 60
    private val clock = object : TimeProvider {
        override fun today() = this@PlanActionsTest.today
        override fun nowMinute() = now
        override fun millis() = System.currentTimeMillis()
    }
    private lateinit var db: HorizonDatabase
    private lateinit var tasks: RoomTaskRepository
    private lateinit var learning: RoomLearningRepository
    private lateinit var schedule: RoomScheduleRepository

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        db = Room.inMemoryDatabaseBuilder(context, HorizonDatabase::class.java).build()
        val prefs = File(context.cacheDir, "plan_actions_${System.nanoTime()}.preferences_pb")
        val settings = DataStoreSettingsRepository(PreferenceDataStoreFactory.create { prefs })
        val io = Dispatchers.IO
        tasks = RoomTaskRepository(db, db.taskDao(), db.scheduleDao(), clock, io)
        learning = RoomLearningRepository(db, db.learningDao(), db.scheduleDao(), io)
        schedule = RoomScheduleRepository(
            db, db.scheduleDao(), db.taskDao(), db.learningDao(), db.anchorDao(), settings,
            PlanningCoordinator(NativeSchedulerBridge()), CalendarAnchorSource(context, settings, clock, io), clock, io, Dispatchers.Default,
        )
    }

    @After fun tearDown() = db.close()

    private fun task(title: String, minutes: Int, inDays: Long = 0) =
        Task(title = title, durationMinutes = minutes, deadlineEpochDay = today.plusDays(inDays).toEpochDay(), priority = 3, cognitiveLoad = 1, category = Category.ADMIN)

    private suspend fun planned(taskId: Long): List<ScheduledBlock> =
        schedule.observeRange(today, today.plusDays(6)).first().filter { it.taskId == taskId && it.status == BlockStatus.PLANNED }

    @Test fun splitStaysSplitAfterTheNextPlan() = runBlocking<Unit> {
        val id = tasks.save(task("Report", 90))
        schedule.planWeek()
        val block = planned(id).single()
        val result = schedule.splitBlock(block.id, 30, today.plusDays(2))
        assertEquals(today.plusDays(2), result.day)
        assertEquals(today.plusDays(2), result.newDeadline)
        schedule.planWeek()   // any later change runs this
        val parts = planned(id).sortedBy { it.epochDay }
        assertEquals(listOf(today.toEpochDay() to 60, today.plusDays(2).toEpochDay() to 30), parts.map { it.epochDay to it.durationMinutes })
        assertEquals(block.startMinute, parts.first().startMinute)
    }

    @Test fun splittingAShortBlockIsRefusedNotCrashed() = runBlocking<Unit> {
        val id = tasks.save(task("Call", 20))
        schedule.planWeek()
        assertNull(schedule.splitBlock(planned(id).single().id, 15, today.plusDays(1)).day)
        assertEquals(20, planned(id).sumOf { it.durationMinutes })
    }

    @Test fun aTaskWithAFixedTimeCanBeMovedToAnotherDay() = runBlocking<Unit> {
        val id = tasks.save(task("Dentist", 30).copy(isPinned = true, pinnedStartMinute = 15 * 60, pinnedEpochDay = today.toEpochDay()))
        schedule.planWeek()
        val result = schedule.moveToDay(planned(id).single().id, today.plusDays(1))
        assertEquals(today.plusDays(1), result.day)
        assertEquals(today.plusDays(1).toEpochDay(), planned(id).single().epochDay)
        assertEquals(false, tasks.observeTasks().first().single().isPinned)
    }

    @Test fun tickingATaskCountsItsRealTime() = runBlocking<Unit> {
        val id = tasks.save(task("Invoices", 60))
        schedule.planWeek()
        schedule.completeTask(id, 45)
        val mine = schedule.observeDay(today).first().filter { it.taskId == id }
        assertEquals(BlockStatus.DONE, mine.single().status)
        assertEquals(45, mine.single().actualMinutes)
        assertEquals(60, mine.single().plannedOrDuration)
        assertEquals(now, mine.single().endMinute)
        assertTrue(tasks.observeTasks().first().single().isCompleted)
    }

    @Test fun aTimeAlreadyOverStartsNowInsteadOfBeingMissed() = runBlocking<Unit> {
        val id = tasks.save(task("Email", 30))
        schedule.planWeek()
        schedule.shiftBlock(planned(id).single().id, 8 * 60)
        assertEquals(now, planned(id).single().startMinute)
        assertTrue(schedule.observeDay(today).first().none { it.status == BlockStatus.MISSED })
    }

    @Test fun lastWeeksLessonDoneNowDoesNotCountForThisWeek() = runBlocking<Unit> {
        val goalId = learning.save(
            LearningGoal(skillName = "Kotlin", weeklyTargetMinutes = 60, preferredSessionMinutes = 60, modules = listOf(LearningModule(title = "Flows", orderIndex = 0, totalMinutes = 300))),
        )
        val module = learning.observeGoals().first().single().modules.single()
        val id = db.scheduleDao().insert(
            com.abdelrahmanashraf.horizonplan.data.local.ScheduledBlockEntity(
                epochDay = today.minusDays(7).toEpochDay(), startMinute = 600, durationMinutes = 60, type = BlockType.LEARNING, title = "Flows",
                category = Category.LEARNING, cognitiveLoad = 3, priority = 3, status = BlockStatus.MISSED, isPinned = false, itemKey = "L1#0",
                taskId = null, goalId = goalId, moduleId = module.id,
            ),
        )
        schedule.completeBlock(id, 60)
        val goal = learning.observeGoals().first().single()
        assertEquals(0, goal.completedMinutesThisWeek)
        assertEquals(60, goal.modules.single().completedMinutes)
    }

    @Test fun deletingWhileThePlanIsRunningIsNotUndoneByIt() = runBlocking<Unit> {
        val gone = tasks.save(task("Old", 60))
        schedule.planWeek()
        schedule.completeBlock(planned(gone).single().id, 60)
        repeat(8) { tasks.save(task("T$it", 60, inDays = 5)) }
        val plan = async(Dispatchers.Default) { schedule.planWeek() }
        val delete = async(Dispatchers.Default) { tasks.delete(gone) }
        plan.await(); delete.await()
        assertTrue(schedule.observeRange(today, today.plusDays(6)).first().none { it.taskId == gone })
    }

    @Test fun workLoggedForTodayNeverEndsInTheFuture() = runBlocking<Unit> {
        schedule.logWork(today, 20 * 60, 60, null, "Reading", Category.STUDY)
        assertEquals(now, schedule.observeDay(today).first().single { it.type == BlockType.TASK }.endMinute)
    }
}
