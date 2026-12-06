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

data class InsightsUiState(
    val period: InsightsPeriod = InsightsPeriod.WEEK,
    val insights: Insights? = null,
)

@HiltViewModel
class InsightsViewModel @Inject constructor(
    schedule: ScheduleRepository,
    time: TimeProvider,
) : ViewModel() {

    private val today = time.today()
    private val period = MutableStateFlow(InsightsPeriod.WEEK)

    val uiState: StateFlow<InsightsUiState> = combine(
        schedule.observeRange(today.minusDays(InsightsCalculator.HISTORY_DAYS - 1L), today),
        period,
    ) { blocks, p -> InsightsUiState(p, InsightsCalculator.compute(blocks, today, p)) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InsightsUiState())

    fun selectPeriod(p: InsightsPeriod) {
        period.value = p
    }
}
