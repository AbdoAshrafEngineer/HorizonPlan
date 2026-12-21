package com.abdelrahmanashraf.horizonplan.ui.backlog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.CognitiveLoad
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.LearningModule
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCapturePlanner
import com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
import com.abdelrahmanashraf.horizonplan.domain.planning.PlanItemFactory
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TaskDraft(
    val id: Long = 0,
    val title: String = "",
    val durationMinutes: Int = 30,
    val priority: Int = 3,
    val load: Int = CognitiveLoad.MEDIUM,
    val category: Category = Category.CODE,
    val deadline: LocalDate,
    val pinned: Boolean = false,
    val pinDate: LocalDate = deadline,
    val pinMinute: Int = 9 * 60,
    val isCompleted: Boolean = false,
    val allowSplit: Boolean = true,
    val voiceNote: String? = null,
) {
    val isValid: Boolean get() = title.isNotBlank() && durationMinutes > 0
}

data class ModuleDraft(
    val id: Long = 0,
    val title: String = "",
    val totalMinutes: Int = 60,
    val completedMinutes: Int = 0,
    val requiresPrevious: Boolean = true,
)

data class GoalDraft(
    val id: Long = 0,
    val skillName: String = "",
    val weeklyTargetMinutes: Int = 120,
    val sessionMinutes: Int = 45,
    val priority: Int = 3,
    val load: Int = CognitiveLoad.HIGH,
    val modules: List<ModuleDraft> = listOf(ModuleDraft(requiresPrevious = false)),
    val completedMinutesThisWeek: Int = 0,
    val weekStartEpochDay: Long = 0,
) {
    val isValid: Boolean get() = skillName.isNotBlank() && modules.isNotEmpty() && modules.all { it.title.isNotBlank() }
}

sealed interface BacklogMessage {
    data object Replanned : BacklogMessage
    data class Failure(val detail: String) : BacklogMessage
    /** A task or goal was deleted with its history; the snackbar offers Undo. */
    data object Deleted : BacklogMessage
}

data class BacklogUiState(
    val today: LocalDate,
    val tasks: List<Task> = emptyList(),
    val goals: List<LearningGoal> = emptyList(),
    val taskDraft: TaskDraft? = null,
    val goalDraft: GoalDraft? = null,
    /** Task being ticked off: waiting for "how long did it take?". */
    val completing: Task? = null,
    val isBusy: Boolean = false,
    val message: BacklogMessage? = null,
    /** Start of the calendar week used for weekly learning progress. */
    val weekStartEpochDay: Long = 0,
)

private data class BacklogLocal(
    val taskDraft: TaskDraft? = null,
    val goalDraft: GoalDraft? = null,
    /** Task being ticked off: waiting for "how long did it take?". */
    val completing: Task? = null,
    val isBusy: Boolean = false,
    val message: BacklogMessage? = null,
)

@HiltViewModel
class BacklogViewModel @Inject constructor(
    private val tasks: TaskRepository,
    private val learning: LearningRepository,
    private val schedule: ScheduleRepository,
    settings: SettingsRepository,
    private val time: TimeProvider,
) : ViewModel() {

    private val local = MutableStateFlow(BacklogLocal())

    val uiState: StateFlow<BacklogUiState> = combine(
        tasks.observeTasks(),
        learning.observeGoals(),
        settings.settings,
        local,
    ) { t, g, userSettings, l ->
        val today = time.today()
        BacklogUiState(
            today = today,
            tasks = t,
            goals = g,
            taskDraft = l.taskDraft,
            goalDraft = l.goalDraft,
            completing = l.completing,
            isBusy = l.isBusy,
            message = l.message,
            weekStartEpochDay = PlanItemFactory.weekStart(today, userSettings.weekStartDay).toEpochDay(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BacklogUiState(time.today()))

    // ---------------------------------------------------------------- tasks
    /** Due today, or tomorrow when today has no room left (same rule as adding by voice). */
    fun newTask() {
        val today = time.today()
        local.update { it.copy(taskDraft = TaskDraft(deadline = today)) }
        viewModelScope.launch {
            val deadline = defaultDeadline(TaskDraft(deadline = today).durationMinutes)
            updateTaskDraft { if (it.id == 0L && it.deadline == today) it.copy(deadline = deadline) else it }
        }
    }

    private suspend fun defaultDeadline(minutes: Int): LocalDate = try {
        VoiceCapturePlanner.defaultDeadline(time.today(), minutes, schedule.freeMinutesToday())
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        time.today()
    }

    fun editTask(task: Task) = local.update {
        it.copy(
            taskDraft = TaskDraft(
                id = task.id,
                title = task.title,
                durationMinutes = task.durationMinutes,
                priority = task.priority,
                load = task.cognitiveLoad,
                category = task.category,
                deadline = LocalDate.ofEpochDay(task.deadlineEpochDay),
                pinned = task.isPinned,
                pinDate = task.pinnedEpochDay?.let(LocalDate::ofEpochDay) ?: LocalDate.ofEpochDay(task.deadlineEpochDay),
                pinMinute = task.pinnedStartMinute ?: 9 * 60,
                isCompleted = task.isCompleted,
                allowSplit = task.allowSplit,
                voiceNote = task.voiceNote,
            ),
        )
    }

    fun updateTaskDraft(transform: (TaskDraft) -> TaskDraft) =
        local.update { state -> state.copy(taskDraft = state.taskDraft?.let(transform)) }

    fun closeTaskEditor() = local.update { it.copy(taskDraft = null) }

    fun saveTask() {
        val draft = local.value.taskDraft ?: return
        if (!draft.isValid) return
        local.update { it.copy(taskDraft = null) }
        mutateAndReplan {
            tasks.save(
                Task(
                    id = draft.id,
                    title = draft.title.trim(),
                    durationMinutes = draft.durationMinutes,
                    deadlineEpochDay = draft.deadline.toEpochDay(),
                    priority = draft.priority,
                    cognitiveLoad = draft.load,
                    category = draft.category,
                    isCompleted = draft.isCompleted,
                    isPinned = draft.pinned,
                    pinnedStartMinute = if (draft.pinned) draft.pinMinute else null,
                    pinnedEpochDay = if (draft.pinned) draft.pinDate.toEpochDay() else null,
                    allowSplit = draft.allowSplit,
                    voiceNote = draft.voiceNote,
                ),
            )
        }
    }

    /** One-line capture: 30 min, normal priority, medium load, due today (tomorrow if today is full). Details can be edited later. */
    fun quickAdd(title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        mutateAndReplan {
            tasks.save(
                Task(
                    title = clean,
                    durationMinutes = 30,
                    deadlineEpochDay = defaultDeadline(30).toEpochDay(),
                    priority = 3,
                    cognitiveLoad = CognitiveLoad.MEDIUM,
                    category = Category.ADMIN,
                ),
            )
        }
    }

    /** Undo for the last delete (cleared when the snackbar goes away). */
    private var lastUndo: com.abdelrahmanashraf.horizonplan.domain.repository.Undo? = null

    fun deleteTask(taskId: Long) {
        local.update { it.copy(taskDraft = null) }
        mutateAndReplan(BacklogMessage.Deleted) { lastUndo = tasks.delete(taskId) }
    }

    /** Puts the deleted task or goal back, with its done and missed history, and re-plans. */
    fun undoDelete() {
        val undo = lastUndo ?: return
        lastUndo = null
        mutateAndReplan { undo() }
    }

    /** Ticking a task asks how long it took (so Insights counts it); unticking opens it again. */
    fun toggleCompleted(task: Task) {
        if (task.isCompleted) mutateAndReplan { tasks.save(task.copy(isCompleted = false)) }
        else local.update { it.copy(completing = task) }
    }

    fun cancelComplete() = local.update { it.copy(completing = null) }

    fun confirmComplete(minutes: Int) {
        val task = local.value.completing ?: return
        local.update { it.copy(completing = null) }
        mutateAndReplan { schedule.completeTask(task.id, minutes) }
    }

    // ---------------------------------------------------------------- learning goals
    fun newGoal() = local.update { it.copy(goalDraft = GoalDraft()) }

    fun editGoal(goal: LearningGoal) = local.update {
        it.copy(
            goalDraft = GoalDraft(
                id = goal.id,
                skillName = goal.skillName,
                weeklyTargetMinutes = goal.weeklyTargetMinutes,
                sessionMinutes = goal.preferredSessionMinutes,
                priority = goal.priority,
                load = goal.cognitiveLoad,
                modules = goal.modules.mapIndexed { index, m ->
                    ModuleDraft(m.id, m.title, m.totalMinutes, m.completedMinutes, requiresPrevious = index > 0 && m.prerequisiteModuleId != null)
                },
                completedMinutesThisWeek = goal.completedMinutesThisWeek,
                weekStartEpochDay = goal.weekStartEpochDay,
            ),
        )
    }

    fun updateGoalDraft(transform: (GoalDraft) -> GoalDraft) =
        local.update { state -> state.copy(goalDraft = state.goalDraft?.let(transform)) }

    fun closeGoalEditor() = local.update { it.copy(goalDraft = null) }

    fun saveGoal() {
        val draft = local.value.goalDraft ?: return
        if (!draft.isValid) return
        local.update { it.copy(goalDraft = null) }
        mutateAndReplan {
            learning.save(
                LearningGoal(
                    id = draft.id,
                    skillName = draft.skillName.trim(),
                    weeklyTargetMinutes = draft.weeklyTargetMinutes,
                    preferredSessionMinutes = draft.sessionMinutes,
                    priority = draft.priority,
                    cognitiveLoad = draft.load,
                    completedMinutesThisWeek = draft.completedMinutesThisWeek,
                    weekStartEpochDay = draft.weekStartEpochDay,
                    modules = draft.modules.mapIndexed { index, m ->
                        LearningModule(
                            id = m.id,
                            title = m.title.trim(),
                            orderIndex = index,
                            totalMinutes = m.totalMinutes,
                            completedMinutes = m.completedMinutes.coerceAtMost(m.totalMinutes),
                            prerequisiteModuleId = if (index > 0 && m.requiresPrevious) LearningModule.PREVIOUS_MODULE else null,
                        )
                    },
                ),
            )
        }
    }

    fun deleteGoal(goalId: Long) {
        local.update { it.copy(goalDraft = null) }
        mutateAndReplan(BacklogMessage.Deleted) { lastUndo = learning.delete(goalId) }
    }

    fun messageShown() = local.update { it.copy(message = null) }

    /** Saves, then re-plans the week so Today/Week reflect the change immediately. */
    private fun mutateAndReplan(done: BacklogMessage = BacklogMessage.Replanned, block: suspend () -> Unit) {
        viewModelScope.launch {
            local.update { it.copy(isBusy = true) }
            try {
                block()
                schedule.planWeek()
                local.update { it.copy(message = done) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                local.update { it.copy(message = BacklogMessage.Failure(e.message.orEmpty())) }
            } finally {
                local.update { it.copy(isBusy = false) }
            }
        }
    }

    companion object {
        val DURATION_PRESETS = listOf(15, 30, 45, 60, 90)
        val SESSION_PRESETS = listOf(30, 45, 60, 90)
    }
}
