package com.abdelrahmanashraf.horizonplan.ui.week

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.CognitiveLoad
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.PlanDiagnostics
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.model.UserSettings
import com.abdelrahmanashraf.horizonplan.domain.planning.AnchorExpander
import com.abdelrahmanashraf.horizonplan.domain.planning.HORIZON_DAYS
import com.abdelrahmanashraf.horizonplan.domain.planning.PlanItemFactory
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerAnchors
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DaySummary(
    val date: LocalDate,
    val freeMinutes: Int,
    val plannedMinutes: Int,
    val doneMinutes: Int,
    val highLoadMinutes: Int,
    val learningMinutes: Int,
)

data class GoalProgress(
    val goalId: Long,
    val name: String,
    val targetMinutes: Int,
    val completedMinutes: Int,
    val plannedMinutes: Int,
)

sealed interface WeekMessage {
    data class Planned(val diagnostics: PlanDiagnostics) : WeekMessage
    data class Failure(val detail: String) : WeekMessage
}

data class WeekUiState(
    val days: List<DaySummary> = emptyList(),
    val goals: List<GoalProgress> = emptyList(),
    val diagnostics: PlanDiagnostics? = null,
    val highLoadCap: Int = 240,
    val isBusy: Boolean = false,
    val message: WeekMessage? = null,
)

private data class WeekLocal(val isBusy: Boolean = false, val message: WeekMessage? = null)

@HiltViewModel
class WeekViewModel @Inject constructor(
    private val schedule: ScheduleRepository,
    anchors: AnchorRepository,
    learning: LearningRepository,
    settings: SettingsRepository,
    private val time: TimeProvider,
) : ViewModel() {

    /** Follows the calendar, so the page is right after midnight too. */
    private val today = flow {
        while (true) {
            emit(time.today())
            delay(30_000)
        }
    }.distinctUntilChanged()

    private val local = MutableStateFlow(WeekLocal())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val data = today.flatMapLatest { day ->
        combine(
            schedule.observeRange(day, day.plusDays(HORIZON_DAYS - 1L)),
            anchors.observePlanningAnchors(),
            learning.observeGoals(),
            settings.settings,
        ) { blocks, anchorList, goals, userSettings -> buildState(day, blocks, anchorList, goals, userSettings) }
    }

    val uiState: StateFlow<WeekUiState> = combine(data, schedule.observeLastPlan(), local) { base, plan, l ->
        base.copy(diagnostics = plan?.takeIf { it.startEpochDay == base.days.first().date.toEpochDay() }, isBusy = l.isBusy, message = l.message)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WeekUiState())

    fun planWeek() {
        viewModelScope.launch {
            local.update { it.copy(isBusy = true) }
            try {
                val result = schedule.planWeek()
                local.update { it.copy(message = WeekMessage.Planned(result)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                local.update { it.copy(message = WeekMessage.Failure(e.message.orEmpty())) }
            } finally {
                local.update { it.copy(isBusy = false) }
            }
        }
    }

    fun messageShown() = local.update { it.copy(message = null) }

    private fun buildState(
        today: LocalDate,
        blocks: List<ScheduledBlock>,
        anchorList: List<Anchor>,
        goals: List<LearningGoal>,
        userSettings: UserSettings,
    ): WeekUiState {
        val work = blocks.filter { it.type != BlockType.BREAK }
        val allAnchors = anchorList + PrayerAnchors.forRange(userSettings.prayer, today.minusDays(1), HORIZON_DAYS + 1)
        val days = (0 until HORIZON_DAYS).map { d ->
            val date = today.plusDays(d.toLong())
            val dayBlocks = work.filter { it.epochDay == date.toEpochDay() }
            val active = dayBlocks.filter { it.status != BlockStatus.MISSED }
            DaySummary(
                date = date,
                freeMinutes = AnchorExpander.freeMinutes(AnchorExpander.blockedRanges(allAnchors, date)),
                plannedMinutes = active.sumOf { it.durationMinutes },
                doneMinutes = dayBlocks.filter { it.status == BlockStatus.DONE }.sumOf { it.durationMinutes },
                highLoadMinutes = active.filter { it.cognitiveLoad >= CognitiveLoad.HIGH }.sumOf { it.durationMinutes },
                learningMinutes = active.filter { it.type == BlockType.LEARNING }.sumOf { it.durationMinutes },
            )
        }
        val weekStart = PlanItemFactory.weekStart(today, userSettings.weekStartDay)
        val weekEnd = weekStart.plusDays(6).toEpochDay()
        val goalProgress = goals.map { goal ->
            GoalProgress(
                goalId = goal.id,
                name = goal.skillName,
                targetMinutes = goal.weeklyTargetMinutes,
                completedMinutes = goal.completedIn(weekStart.toEpochDay()),
                plannedMinutes = work.filter {
                    it.goalId == goal.id && it.status == BlockStatus.PLANNED && it.epochDay <= weekEnd
                }.sumOf { it.durationMinutes },
            )
        }
        return WeekUiState(days = days, goals = goalProgress, highLoadCap = PrayerAnchors.highLoadCap(today, userSettings.highLoadCapMinutes, userSettings.prayer))
    }
}
