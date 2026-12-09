package com.abdelrahmanashraf.horizonplan.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category

@Entity(tableName = "tasks", indices = [Index("isCompleted"), Index("deadlineEpochDay")])
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val durationMinutes: Int,
    val remainingMinutes: Int,
    val deadlineEpochDay: Long,
    val priority: Int,
    val cognitiveLoad: Int,
    val category: Category,
    val isCompleted: Boolean,
    val isPinned: Boolean,
    val pinnedStartMinute: Int?,
    val pinnedEpochDay: Long?,
    val createdAtMillis: Long,
    /** v3: may the planner split this task to fill free gaps. */
    @androidx.room.ColumnInfo(defaultValue = "1") val allowSplit: Boolean = true,
    /** v4: transcript when the task was added by voice. */
    val voiceNote: String? = null,
)

@Entity(tableName = "anchors")
data class AnchorEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val kind: AnchorKind,
    val startMinute: Int,
    val endMinute: Int,
    val dayMask: Int,
    val specificEpochDay: Long?,
    val isActive: Boolean,
)

@Entity(tableName = "learning_goals")
data class LearningGoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val skillName: String,
    val weeklyTargetMinutes: Int,
    val preferredSessionMinutes: Int,
    val priority: Int,
    val cognitiveLoad: Int,
    val completedMinutesThisWeek: Int,
    val weekStartEpochDay: Long,
)

@Entity(
    tableName = "learning_modules",
    foreignKeys = [
        ForeignKey(
            entity = LearningGoalEntity::class,
            parentColumns = ["id"],
            childColumns = ["goalId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("goalId")],
)
data class LearningModuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val goalId: Long,
    val title: String,
    val orderIndex: Int,
    val totalMinutes: Int,
    val completedMinutes: Int,
    val prerequisiteModuleId: Long?,
)

data class GoalWithModules(
    @Embedded val goal: LearningGoalEntity,
    @Relation(parentColumn = "id", entityColumn = "goalId")
    val modules: List<LearningModuleEntity>,
)

@Entity(
    tableName = "scheduled_blocks",
    indices = [Index("epochDay"), Index("taskId"), Index("moduleId")],
)
data class ScheduledBlockEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val epochDay: Long,
    val startMinute: Int,
    val durationMinutes: Int,
    val type: BlockType,
    val title: String,
    val category: Category,
    val cognitiveLoad: Int,
    val priority: Int,
    val status: BlockStatus,
    val isPinned: Boolean,
    val itemKey: String,
    val taskId: Long?,
    val goalId: Long?,
    val moduleId: Long?,
    val actualMinutes: Int? = null,
    val plannedMinutes: Int? = null,
)

/** Single-row table holding diagnostics of the last "Plan My Week" run. */
@Entity(tableName = "plan_runs")
data class PlanRunEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val runAtMillis: Long,
    val startEpochDay: Long,
    val totalDemandMinutes: Int,
    val totalCapacityMinutes: Int,
    val overCapacityMinutes: Int,
    val scheduledMinutes: Int,
    val solveMillis: Long,
    val deferred: List<DeferredItemDto>,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}

data class DeferredItemDto(
    val title: String,
    val minutes: Int,
    val priority: Int,
    val status: String,
    val reason: Int,
)
