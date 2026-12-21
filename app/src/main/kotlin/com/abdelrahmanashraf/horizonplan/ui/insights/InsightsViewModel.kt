package com.abdelrahmanashraf.horizonplan.ui.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.domain.insights.Insights
import com.abdelrahmanashraf.horizonplan.domain.insights.InsightsCalculator
import com.abdelrahmanashraf.horizonplan.domain.insights.InsightsPeriod
import com.abdelrahmanashraf.horizonplan.domain.insights.InsightsRange
import kotlinx.coroutines.flow.flatMapLatest
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** An app row with its display name resolved. */
data class NamedAppUsage(val name: String, val minutes: Int, val opens: Int)

data class PhoneInsightsUi(
    val stats: com.abdelrahmanashraf.horizonplan.domain.phone.PhonePeriod,
    val apps: List<NamedAppUsage>,
)

data class InsightsUiState(
    val range: InsightsRange? = null,
    val insights: Insights? = null,
    /** Null when phone tracking is off or not allowed. */
    val phone: PhoneInsightsUi? = null,
    val today: java.time.LocalDate? = null,
)

@HiltViewModel
class InsightsViewModel @Inject constructor(
    schedule: ScheduleRepository,
    private val time: TimeProvider,
    phoneUsage: com.abdelrahmanashraf.horizonplan.domain.repository.PhoneUsageRepository,
    settings: com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository,
    tasks: com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository,
) : ViewModel() {

    private val today get() = time.today()
    private val range = MutableStateFlow(InsightsRange.of(InsightsPeriod.DAY, today))  // opens on Today

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val blocks = range.flatMapLatest { r ->
        // The range itself plus the same span before it (for the trend), and back far enough for the streak.
        val from = minOf(r.from.minusDays(r.days.toLong()), today.minusDays(InsightsCalculator.HISTORY_DAYS - 1L))
        schedule.observeRange(from, maxOf(r.to, today))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val sessions = range.flatMapLatest { r -> phoneUsage.observeSessions(r.from, r.to) }

    /** Deadlines of finished tasks, to list the ones done late. */
    private val deadlines = tasks.observeTasks().map { list -> list.filter { it.isCompleted }.associate { it.id to it.deadlineEpochDay } }

    val uiState: StateFlow<InsightsUiState> = combine(blocks, range, sessions, settings.settings, deadlines) { blockList, r, sessionList, s, due ->
        val phone = if (s.phone.enabled && phoneUsage.hasAccess()) {
            val stats = com.abdelrahmanashraf.horizonplan.domain.phone.PhoneUsageCalculator
                .period(sessionList, blockList, r.from, r.to, s.phone.dailyGoalMinutes)
            PhoneInsightsUi(stats, stats.apps.map { NamedAppUsage(phoneUsage.appName(it.packageName), it.minutes, it.opens) })
        } else {
            null
        }
        InsightsUiState(r, InsightsCalculator.compute(blockList, r, today, due), phone, today)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InsightsUiState())

    fun selectPeriod(p: InsightsPeriod) {
        range.value = InsightsRange.of(p, today)
    }

    fun selectCustom(from: java.time.LocalDate, to: java.time.LocalDate) {
        range.value = InsightsRange.custom(from, to, today)
    }
}
