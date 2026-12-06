package com.abdelrahmanashraf.horizonplan.ui.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.domain.insights.Insights
import com.abdelrahmanashraf.horizonplan.domain.insights.InsightsCalculator
import com.abdelrahmanashraf.horizonplan.domain.insights.InsightsPeriod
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
import kotlinx.coroutines.flow.stateIn

/** An app row with its display name resolved. */
data class NamedAppUsage(val name: String, val minutes: Int, val opens: Int)

data class PhoneInsightsUi(
    val stats: com.abdelrahmanashraf.horizonplan.domain.phone.PhonePeriod,
    val apps: List<NamedAppUsage>,
)

data class InsightsUiState(
    val period: InsightsPeriod = InsightsPeriod.WEEK,
    val insights: Insights? = null,
    /** Null when phone tracking is off or not allowed. */
    val phone: PhoneInsightsUi? = null,
)

@HiltViewModel
class InsightsViewModel @Inject constructor(
    schedule: ScheduleRepository,
    time: TimeProvider,
    phoneUsage: com.abdelrahmanashraf.horizonplan.domain.repository.PhoneUsageRepository,
    settings: com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository,
) : ViewModel() {

    private val today = time.today()
    private val period = MutableStateFlow(InsightsPeriod.WEEK)

    val uiState: StateFlow<InsightsUiState> = combine(
        schedule.observeRange(today.minusDays(InsightsCalculator.HISTORY_DAYS - 1L), today),
        period,
        phoneUsage.observeSessions(today.minusDays(InsightsPeriod.QUARTER.days - 1L), today),
        settings.settings,
    ) { blocks, p, sessions, s ->
        val phone = if (s.phone.enabled && phoneUsage.hasAccess()) {
            val stats = com.abdelrahmanashraf.horizonplan.domain.phone.PhoneUsageCalculator
                .period(sessions, blocks, today, p.days, s.phone.dailyGoalMinutes)
            PhoneInsightsUi(stats, stats.apps.map { NamedAppUsage(phoneUsage.appName(it.packageName), it.minutes, it.opens) })
        } else {
            null
        }
        InsightsUiState(p, InsightsCalculator.compute(blocks, today, p), phone)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InsightsUiState())

    fun selectPeriod(p: InsightsPeriod) {
        period.value = p
    }
}
