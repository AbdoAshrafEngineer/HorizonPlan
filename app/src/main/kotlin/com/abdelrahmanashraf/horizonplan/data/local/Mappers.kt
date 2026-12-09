package com.abdelrahmanashraf.horizonplan.data.local

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.DeferReason
import com.abdelrahmanashraf.horizonplan.domain.model.DeferStatus
import com.abdelrahmanashraf.horizonplan.domain.model.DeferredItem
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.LearningModule
import com.abdelrahmanashraf.horizonplan.domain.model.PlanDiagnostics
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.model.Task

fun TaskEntity.toDomain() = Task(
    id = id, title = title, durationMinutes = durationMinutes, remainingMinutes = remainingMinutes,
    deadlineEpochDay = deadlineEpochDay, priority = priority, cognitiveLoad = cognitiveLoad, category = category,
    isCompleted = isCompleted, isPinned = isPinned, pinnedStartMinute = pinnedStartMinute,
    pinnedEpochDay = pinnedEpochDay, createdAtMillis = createdAtMillis, allowSplit = allowSplit, voiceNote = voiceNote,
)

fun Task.toEntity() = TaskEntity(
    id = id, title = title, durationMinutes = durationMinutes, remainingMinutes = remainingMinutes,
    deadlineEpochDay = deadlineEpochDay, priority = priority, cognitiveLoad = cognitiveLoad, category = category,
    isCompleted = isCompleted, isPinned = isPinned, pinnedStartMinute = pinnedStartMinute,
    pinnedEpochDay = pinnedEpochDay, createdAtMillis = createdAtMillis, allowSplit = allowSplit, voiceNote = voiceNote,
)

fun AnchorEntity.toDomain() = Anchor(id, title, kind, startMinute, endMinute, dayMask, specificEpochDay, isActive)

fun Anchor.toEntity() = AnchorEntity(id, title, kind, startMinute, endMinute, dayMask, specificEpochDay, isActive)

fun LearningModuleEntity.toDomain() =
    LearningModule(id, goalId, title, orderIndex, totalMinutes, completedMinutes, prerequisiteModuleId)

fun LearningModule.toEntity(goalId: Long) =
    LearningModuleEntity(id, goalId, title, orderIndex, totalMinutes, completedMinutes, prerequisiteModuleId)

fun GoalWithModules.toDomain() = LearningGoal(
    id = goal.id,
    skillName = goal.skillName,
    weeklyTargetMinutes = goal.weeklyTargetMinutes,
    preferredSessionMinutes = goal.preferredSessionMinutes,
    priority = goal.priority,
    cognitiveLoad = goal.cognitiveLoad,
    completedMinutesThisWeek = goal.completedMinutesThisWeek,
    weekStartEpochDay = goal.weekStartEpochDay,
    modules = modules.sortedBy { it.orderIndex }.map { it.toDomain() },
)

fun LearningGoal.toEntity() = LearningGoalEntity(
    id = id, skillName = skillName, weeklyTargetMinutes = weeklyTargetMinutes,
    preferredSessionMinutes = preferredSessionMinutes, priority = priority, cognitiveLoad = cognitiveLoad,
    completedMinutesThisWeek = completedMinutesThisWeek, weekStartEpochDay = weekStartEpochDay,
)

fun ScheduledBlockEntity.toDomain() = ScheduledBlock(
    id = id, epochDay = epochDay, startMinute = startMinute, durationMinutes = durationMinutes, type = type,
    title = title, category = category, cognitiveLoad = cognitiveLoad, priority = priority, status = status,
    isPinned = isPinned, itemKey = itemKey, taskId = taskId, goalId = goalId, moduleId = moduleId,
    actualMinutes = actualMinutes, plannedMinutes = plannedMinutes,
)

fun ScheduledBlock.toEntity() = ScheduledBlockEntity(
    id = id, epochDay = epochDay, startMinute = startMinute, durationMinutes = durationMinutes, type = type,
    title = title, category = category, cognitiveLoad = cognitiveLoad, priority = priority, status = status,
    isPinned = isPinned, itemKey = itemKey, taskId = taskId, goalId = goalId, moduleId = moduleId,
    actualMinutes = actualMinutes, plannedMinutes = plannedMinutes,
)

fun PlanRunEntity.toDomain() = PlanDiagnostics(
    runAtMillis = runAtMillis,
    startEpochDay = startEpochDay,
    totalDemandMinutes = totalDemandMinutes,
    totalCapacityMinutes = totalCapacityMinutes,
    overCapacityMinutes = overCapacityMinutes,
    scheduledMinutes = scheduledMinutes,
    deferred = deferred.map {
        DeferredItem(
            title = it.title,
            minutes = it.minutes,
            priority = it.priority,
            status = runCatching { DeferStatus.valueOf(it.status) }.getOrDefault(DeferStatus.DEFERRED),
            reason = DeferReason.fromCode(it.reason),
        )
    },
    solveMillis = solveMillis,
)

fun PlanDiagnostics.toEntity() = PlanRunEntity(
    runAtMillis = runAtMillis,
    startEpochDay = startEpochDay,
    totalDemandMinutes = totalDemandMinutes,
    totalCapacityMinutes = totalCapacityMinutes,
    overCapacityMinutes = overCapacityMinutes,
    scheduledMinutes = scheduledMinutes,
    solveMillis = solveMillis,
    deferred = deferred.map { DeferredItemDto(it.title, it.minutes, it.priority, it.status.name, it.reason.code) },
)
