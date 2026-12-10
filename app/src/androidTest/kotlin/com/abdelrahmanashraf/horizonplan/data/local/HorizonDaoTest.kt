package com.abdelrahmanashraf.horizonplan.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HorizonDaoTest {
    private lateinit var db: HorizonDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), HorizonDatabase::class.java).build()
    }

    @After
    fun tearDown() = db.close()

    private fun block(day: Long, start: Int, status: BlockStatus = BlockStatus.PLANNED, type: BlockType = BlockType.TASK, taskId: Long? = 1) =
        ScheduledBlockEntity(
            epochDay = day, startMinute = start, durationMinutes = 30, type = type, title = "b", category = Category.CODE,
            cognitiveLoad = 2, priority = 3, status = status, isPinned = false, itemKey = "T$taskId#$start",
            taskId = taskId, goalId = null, moduleId = null,
        )

    @Test
    fun tasksRoundTripWithEnumConverters() = runTest {
        val dao = db.taskDao()
        val id = dao.upsert(
            TaskEntity(
                title = "Ship", durationMinutes = 90, remainingMinutes = 90, deadlineEpochDay = 20_000, priority = 5,
                cognitiveLoad = 3, category = Category.WRITING, isCompleted = false, isPinned = true,
                pinnedStartMinute = 540, pinnedEpochDay = 20_000, createdAtMillis = 1,
            ),
        )
        val loaded = dao.getById(id)!!
        assertEquals(Category.WRITING, loaded.category)
        assertEquals(540, loaded.pinnedStartMinute)
        assertEquals(listOf("Ship"), dao.observeAll().first().map { it.title })
    }

    @Test
    fun goalsCascadeDeleteModules() = runTest {
        val dao = db.learningDao()
        val goalId = dao.upsertGoal(LearningGoalEntity(skillName = "OR", weeklyTargetMinutes = 120, preferredSessionMinutes = 30, priority = 3, cognitiveLoad = 3, completedMinutesThisWeek = 0, weekStartEpochDay = 0))
        val first = dao.upsertModule(LearningModuleEntity(goalId = goalId, title = "LP", orderIndex = 0, totalMinutes = 60, completedMinutes = 0, prerequisiteModuleId = null))
        dao.upsertModule(LearningModuleEntity(goalId = goalId, title = "MIP", orderIndex = 1, totalMinutes = 60, completedMinutes = 0, prerequisiteModuleId = first))
        assertEquals(2, dao.getGoals().single().modules.size)
        dao.deleteGoal(goalId)
        assertNull(dao.getModule(first))
    }

    @Test
    fun rolloverMarksPastPlannedBlocksMissed() = runTest {
        val dao = db.scheduleDao()
        dao.insertAll(listOf(block(99, 600), block(99, 700, type = BlockType.BREAK, taskId = null), block(100, 600), block(99, 800, BlockStatus.DONE)))
        assertEquals(1, dao.markMissedBefore(100))
        dao.deletePlannedBreaksBefore(100)
        val day99 = dao.getRange(99, 99)
        assertEquals(setOf(BlockStatus.MISSED, BlockStatus.DONE), day99.map { it.status }.toSet())
        assertTrue(dao.getRange(100, 100).all { it.status == BlockStatus.PLANNED })
    }

    @Test
    fun planRunStoresDeferredListAsJson() = runTest {
        val dao = db.scheduleDao()
        dao.upsertPlanRun(PlanRunEntity(runAtMillis = 1, startEpochDay = 100, totalDemandMinutes = 600, totalCapacityMinutes = 500, overCapacityMinutes = 100, scheduledMinutes = 500, solveMillis = 12, deferred = listOf(DeferredItemDto("A", 60, 2, "DEFERRED", 1))))
        val run = dao.observePlanRun().first()!!
        assertEquals("A", run.deferred.single().title)
        assertEquals(1, run.deferred.single().reason)
    }

    @Test
    fun deletingATaskRemovesItsHistoryAndUndoBringsItBack() = runTest {
        val time = object : com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider {
            override fun today() = java.time.LocalDate.of(2026, 12, 10)
            override fun nowMinute() = 600
            override fun millis() = 0L
        }
        val repo = com.abdelrahmanashraf.horizonplan.data.repository.RoomTaskRepository(db, db.taskDao(), db.scheduleDao(), time, kotlinx.coroutines.Dispatchers.IO)
        val taskId = db.taskDao().upsert(
            TaskEntity(title = "Old", durationMinutes = 90, remainingMinutes = 0, deadlineEpochDay = 20_000, priority = 3, cognitiveLoad = 2, category = Category.CODE, isCompleted = true, isPinned = false, pinnedStartMinute = null, pinnedEpochDay = null, createdAtMillis = 1),
        )
        db.scheduleDao().insertAll(
            listOf(block(20_000, 540, BlockStatus.DONE, taskId = taskId), block(20_001, 540, BlockStatus.MISSED, taskId = taskId), block(20_002, 540, taskId = taskId), block(20_000, 600, BlockStatus.DONE, taskId = 99)),
        )
        val undo = repo.delete(taskId)
        assertNull(db.taskDao().getById(taskId))
        assertEquals(listOf(99L), db.scheduleDao().getRange(0, 30_000).map { it.taskId })   // other work stays
        undo()
        assertEquals("Old", db.taskDao().getById(taskId)?.title)
        assertEquals(setOf(BlockStatus.DONE, BlockStatus.MISSED), db.scheduleDao().getAllForTask(taskId).map { it.status }.toSet())
    }
}
