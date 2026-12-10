package com.abdelrahmanashraf.horizonplan.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY isCompleted ASC, deadlineEpochDay ASC, priority DESC, id ASC")
    fun observeAll(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks")
    suspend fun getAll(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun getById(id: Long): TaskEntity?

    @Upsert
    suspend fun upsert(task: TaskEntity): Long

    @Update
    suspend fun update(task: TaskEntity)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM tasks")
    suspend fun count(): Int
}

@Dao
interface AnchorDao {
    @Query("SELECT * FROM anchors ORDER BY startMinute ASC, id ASC")
    fun observeAll(): Flow<List<AnchorEntity>>

    @Query("SELECT * FROM anchors")
    suspend fun getAll(): List<AnchorEntity>

    @Upsert
    suspend fun upsert(anchor: AnchorEntity): Long

    @Query("DELETE FROM anchors WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface LearningDao {
    @Transaction
    @Query("SELECT * FROM learning_goals ORDER BY priority DESC, id ASC")
    fun observeGoals(): Flow<List<GoalWithModules>>

    @Transaction
    @Query("SELECT * FROM learning_goals")
    suspend fun getGoals(): List<GoalWithModules>

    @Query("SELECT * FROM learning_goals WHERE id = :id")
    suspend fun getGoal(id: Long): LearningGoalEntity?

    @Query("SELECT * FROM learning_modules WHERE id = :id")
    suspend fun getModule(id: Long): LearningModuleEntity?

    @Upsert
    suspend fun upsertGoal(goal: LearningGoalEntity): Long

    @Upsert
    suspend fun upsertModule(module: LearningModuleEntity): Long

    @Update
    suspend fun updateGoal(goal: LearningGoalEntity)

    @Update
    suspend fun updateModule(module: LearningModuleEntity)

    @Query("DELETE FROM learning_modules WHERE goalId = :goalId AND id NOT IN (:keepIds)")
    suspend fun deleteModulesExcept(goalId: Long, keepIds: List<Long>)

    @Query("DELETE FROM learning_goals WHERE id = :id")
    suspend fun deleteGoal(id: Long)
}

@Dao
interface ScheduleDao {
    @Query("SELECT * FROM scheduled_blocks WHERE epochDay = :epochDay ORDER BY startMinute ASC, id ASC")
    fun observeDay(epochDay: Long): Flow<List<ScheduledBlockEntity>>

    @Query("SELECT * FROM scheduled_blocks WHERE epochDay BETWEEN :from AND :to ORDER BY epochDay ASC, startMinute ASC")
    fun observeRange(from: Long, to: Long): Flow<List<ScheduledBlockEntity>>

    @Query("SELECT * FROM scheduled_blocks WHERE epochDay BETWEEN :from AND :to")
    suspend fun getRange(from: Long, to: Long): List<ScheduledBlockEntity>

    @Query("SELECT * FROM scheduled_blocks WHERE id = :id")
    suspend fun getById(id: Long): ScheduledBlockEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(blocks: List<ScheduledBlockEntity>)

    @Insert
    suspend fun insert(block: ScheduledBlockEntity): Long

    @Update
    suspend fun update(block: ScheduledBlockEntity)

    @Query("DELETE FROM scheduled_blocks WHERE epochDay IN (:days)")
    suspend fun deleteDays(days: List<Long>)

    /** Rollover: unfinished work from earlier days is marked missed (its task keeps the remaining minutes). */
    @Query("UPDATE scheduled_blocks SET status = 'MISSED' WHERE epochDay < :epochDay AND status = 'PLANNED' AND type != 'BREAK'")
    suspend fun markMissedBefore(epochDay: Long): Int

    @Query("DELETE FROM scheduled_blocks WHERE epochDay < :epochDay AND status = 'PLANNED' AND type = 'BREAK'")
    suspend fun deletePlannedBreaksBefore(epochDay: Long)

    @Query("SELECT * FROM scheduled_blocks WHERE taskId = :taskId AND status = 'PLANNED'")
    suspend fun getPlannedForTask(taskId: Long): List<ScheduledBlockEntity>

    @Query("SELECT * FROM scheduled_blocks WHERE moduleId = :moduleId AND status = 'PLANNED'")
    suspend fun getPlannedForModule(moduleId: Long): List<ScheduledBlockEntity>

    @Query("SELECT * FROM scheduled_blocks WHERE goalId = :goalId AND status = 'PLANNED' AND epochDay BETWEEN :from AND :to")
    suspend fun getPlannedForGoal(goalId: Long, from: Long, to: Long): List<ScheduledBlockEntity>

    @Query("SELECT * FROM scheduled_blocks WHERE status = 'DONE' AND actualMinutes IS NOT NULL AND epochDay BETWEEN :from AND :to")
    suspend fun getDoneWithActual(from: Long, to: Long): List<ScheduledBlockEntity>

    @Query("DELETE FROM scheduled_blocks WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT * FROM scheduled_blocks WHERE taskId = :taskId")
    suspend fun getAllForTask(taskId: Long): List<ScheduledBlockEntity>

    @Query("DELETE FROM scheduled_blocks WHERE taskId = :taskId")
    suspend fun deleteAllForTask(taskId: Long)

    @Query("SELECT * FROM scheduled_blocks WHERE goalId = :goalId OR moduleId IN (:moduleIds)")
    suspend fun getAllForGoal(goalId: Long, moduleIds: List<Long>): List<ScheduledBlockEntity>

    @Query("DELETE FROM scheduled_blocks WHERE goalId = :goalId OR moduleId IN (:moduleIds)")
    suspend fun deleteAllForGoal(goalId: Long, moduleIds: List<Long>)

    @Query("DELETE FROM scheduled_blocks WHERE taskId = :taskId AND status = 'PLANNED'")
    suspend fun deletePlannedForTask(taskId: Long)

    @Query("DELETE FROM scheduled_blocks WHERE goalId = :goalId AND status = 'PLANNED'")
    suspend fun deletePlannedForGoal(goalId: Long)

    @Query("DELETE FROM scheduled_blocks WHERE moduleId = :moduleId AND status = 'PLANNED'")
    suspend fun deletePlannedForModule(moduleId: Long)

    @Upsert
    suspend fun upsertPlanRun(run: PlanRunEntity)

    @Query("SELECT * FROM plan_runs WHERE id = 1")
    fun observePlanRun(): Flow<PlanRunEntity?>

    @Query("SELECT * FROM plan_runs WHERE id = 1")
    suspend fun getPlanRun(): PlanRunEntity?
}
