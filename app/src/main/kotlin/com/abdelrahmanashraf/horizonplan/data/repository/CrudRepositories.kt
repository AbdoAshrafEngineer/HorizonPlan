package com.abdelrahmanashraf.horizonplan.data.repository

import androidx.room.withTransaction
import com.abdelrahmanashraf.horizonplan.data.local.AnchorDao
import com.abdelrahmanashraf.horizonplan.data.local.HorizonDatabase
import com.abdelrahmanashraf.horizonplan.data.local.LearningDao
import com.abdelrahmanashraf.horizonplan.data.local.ScheduleDao
import com.abdelrahmanashraf.horizonplan.data.local.TaskDao
import com.abdelrahmanashraf.horizonplan.data.local.toDomain
import com.abdelrahmanashraf.horizonplan.data.local.toEntity
import com.abdelrahmanashraf.horizonplan.di.IoDispatcher
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.LearningModule
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class RoomTaskRepository @Inject constructor(
    private val db: HorizonDatabase,
    private val taskDao: TaskDao,
    private val scheduleDao: ScheduleDao,
    private val time: TimeProvider,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : TaskRepository {

    override fun observeTasks(): Flow<List<Task>> = taskDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun save(task: Task): Long = withContext(io) {
        db.withTransaction {
            val existing = if (task.id != 0L) taskDao.getById(task.id) else null
            val toSave = if (existing == null) {
                task.copy(
                    remainingMinutes = task.durationMinutes,
                    createdAtMillis = if (task.createdAtMillis == 0L) time.millis() else task.createdAtMillis,
                )
            } else {
                // Keep progress: shift remaining by the change in estimate.
                val reopened = existing.isCompleted && !task.isCompleted
                val remaining = if (reopened && existing.remainingMinutes == 0) {
                    task.durationMinutes
                } else {
                    (existing.remainingMinutes + task.durationMinutes - existing.durationMinutes).coerceIn(0, task.durationMinutes)
                }
                task.copy(remainingMinutes = remaining, isCompleted = task.isCompleted || remaining == 0, createdAtMillis = existing.createdAtMillis)
            }
            // Planned blocks are derived data; they are rebuilt by the next plan run.
            if (existing != null) scheduleDao.deletePlannedForTask(task.id)
            val id = taskDao.upsert(toSave.toEntity())
            if (task.id != 0L) task.id else id
        }
    }

    override suspend fun delete(taskId: Long) = withContext(io) {
        db.withTransaction {
            scheduleDao.deletePlannedForTask(taskId)
            taskDao.delete(taskId)
        }
    }
}

@Singleton
class RoomLearningRepository @Inject constructor(
    private val db: HorizonDatabase,
    private val learningDao: LearningDao,
    private val scheduleDao: ScheduleDao,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : LearningRepository {

    override fun observeGoals(): Flow<List<LearningGoal>> =
        learningDao.observeGoals().map { list -> list.map { it.toDomain() } }

    override suspend fun save(goal: LearningGoal): Long = withContext(io) {
        db.withTransaction {
            val upserted = learningDao.upsertGoal(goal.toEntity())
            val goalId = if (goal.id != 0L) goal.id else upserted
            val keptIds = mutableListOf<Long>()
            var previousId: Long? = null
            goal.modules.sortedBy { it.orderIndex }.forEachIndexed { index, module ->
                val prereq = when (module.prerequisiteModuleId) {
                    LearningModule.PREVIOUS_MODULE -> previousId
                    else -> module.prerequisiteModuleId
                }
                val entity = module.copy(orderIndex = index, prerequisiteModuleId = prereq).toEntity(goalId)
                val newId = learningDao.upsertModule(entity)
                val id = if (module.id != 0L) module.id else newId
                keptIds += id
                previousId = id
            }
            learningDao.deleteModulesExcept(goalId, keptIds)
            scheduleDao.deletePlannedForGoal(goalId)
            goalId
        }
    }

    override suspend fun delete(goalId: Long) = withContext(io) {
        db.withTransaction {
            scheduleDao.deletePlannedForGoal(goalId)
            learningDao.deleteGoal(goalId)
        }
    }
}

@Singleton
class RoomAnchorRepository @Inject constructor(
    private val anchorDao: AnchorDao,
    private val calendar: com.abdelrahmanashraf.horizonplan.data.calendar.CalendarAnchorSource,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : AnchorRepository {

    override fun observeAnchors(): Flow<List<Anchor>> = anchorDao.observeAll().map { list -> list.map { it.toDomain() } }

    override fun observePlanningAnchors(): Flow<List<Anchor>> =
        kotlinx.coroutines.flow.combine(observeAnchors(), calendar.observe()) { mine, events -> mine + events }

    override suspend fun save(anchor: Anchor): Long = withContext(io) {
        val id = anchorDao.upsert(anchor.toEntity())
        if (anchor.id != 0L) anchor.id else id
    }

    override suspend fun delete(anchorId: Long) = withContext(io) { anchorDao.delete(anchorId) }
}
