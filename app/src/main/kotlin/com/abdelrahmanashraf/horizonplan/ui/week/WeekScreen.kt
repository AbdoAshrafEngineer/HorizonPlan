@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.week

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.DeferStatus
import com.abdelrahmanashraf.horizonplan.domain.model.PlanDiagnostics
import com.abdelrahmanashraf.horizonplan.ui.common.SectionTitle
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.common.formatDate
import com.abdelrahmanashraf.horizonplan.ui.common.reasonLabel

@Composable
fun WeekRoute(onOpenDay: (java.time.LocalDate) -> Unit = {}, viewModel: WeekViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    WeekScreen(state = state, onPlanWeek = viewModel::planWeek, onMessageShown = viewModel::messageShown, onOpenDay = onOpenDay)
}

@Composable
fun WeekScreen(state: WeekUiState, onPlanWeek: () -> Unit, onMessageShown: () -> Unit, onOpenDay: (java.time.LocalDate) -> Unit = {}) {
    val snackbar = remember { SnackbarHostState() }
    val resources = androidx.compose.ui.platform.LocalResources.current
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val text = when (message) {
            is WeekMessage.Planned -> if (message.diagnostics.isFeasible) {
                resources.getString(R.string.replanned)
            } else {
                resources.getQuantityString(R.plurals.week_not_placed, message.diagnostics.deferred.size, message.diagnostics.deferred.size)
            }
            is WeekMessage.Failure -> resources.getString(R.string.error_generic, message.detail)
        }
        snackbar.showSnackbar(text)
        onMessageShown()
    }
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.week_title)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (!state.isBusy) onPlanWeek() },
                icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
                text = { Text(stringResource(if (state.isBusy) R.string.optimizing else R.string.plan_my_week)) },
                modifier = Modifier.testTag("plan_week"),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.isBusy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            item { DiagnosticsBanner(state.diagnostics) }
            items(state.days, key = { it.date.toEpochDay() }) { day -> DayCapacityCard(day, state.highLoadCap, onClick = { onOpenDay(day.date) }) }
            if (state.goals.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.week_learning_title)) }
                items(state.goals, key = { it.goalId }) { goal -> GoalProgressRow(goal) }
            }
        }
    }
}

@Composable
private fun DiagnosticsBanner(diagnostics: PlanDiagnostics?) {
    when {
        diagnostics == null -> Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(stringResource(R.string.week_never_planned), modifier = Modifier.padding(16.dp))
        }
        diagnostics.isFeasible -> Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.week_plan_ok, durationText(diagnostics.scheduledMinutes)))
            }
        }
        else -> Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("bottleneck_banner"),
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null)
                    Spacer(Modifier.width(12.dp))
                    Text(
                        androidx.compose.ui.res.pluralStringResource(R.plurals.week_not_placed, diagnostics.deferred.size, diagnostics.deferred.size),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                if (diagnostics.overCapacityMinutes > 0) {
                    Text(
                        stringResource(R.string.week_over_capacity, durationText(diagnostics.overCapacityMinutes)),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                diagnostics.deferred.take(MAX_BANNER_ITEMS).forEach { item ->
                    val status = stringResource(
                        if (item.status == DeferStatus.DEADLINE_CONFLICT) R.string.status_deadline_conflict else R.string.status_deferred,
                    )
                    Text(
                        "• ${com.abdelrahmanashraf.horizonplan.ui.common.bidi(item.title)} (${durationText(item.minutes)}) — $status: ${reasonLabel(item.reason)}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (diagnostics.deferred.size > MAX_BANNER_ITEMS) {
                    Text("…", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private const val MAX_BANNER_ITEMS = 6

@Composable
private fun DayCapacityCard(day: DaySummary, highLoadCap: Int, onClick: () -> Unit) {
    val locale = currentLocale()
    val offset = day.date.toEpochDay() - java.time.LocalDate.now().toEpochDay()
    val label = when (offset) {
        0L -> stringResource(R.string.deadline_today) + " · " + formatDate(day.date, locale, "d MMM")
        1L -> stringResource(R.string.deadline_tomorrow) + " · " + formatDate(day.date, locale, "d MMM")
        else -> formatDate(day.date, locale)
    }
    val isToday = offset == 0L
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = if (isToday) androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).background(
                        if (isToday) androidx.compose.ui.graphics.Brush.linearGradient(com.abdelrahmanashraf.horizonplan.ui.theme.BrandGradient)
                        else androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primaryContainer),
                        RoundedCornerShape(12.dp),
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        formatDate(day.date, locale, "d"),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isToday) Color.White else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.week_free_of, durationText(day.plannedMinutes), durationText(day.freeMinutes)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { if (day.freeMinutes == 0) 0f else (day.plannedMinutes.toFloat() / day.freeMinutes).coerceIn(0f, 1f) },
                color = MaterialTheme.colorScheme.secondary,
                trackColor = MaterialTheme.colorScheme.secondaryContainer,
                strokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
                modifier = Modifier.fillMaxWidth().height(8.dp),
            )
            Spacer(Modifier.height(10.dp))
            val loadFraction = if (highLoadCap == 0) 0f else (day.highLoadMinutes.toFloat() / highLoadCap).coerceIn(0f, 1f)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.week_load, durationText(day.highLoadMinutes), durationText(highLoadCap)),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                LoadMeter(loadFraction)
            }
        }
    }
}

/** Five-segment cognitive load meter (green -> amber -> red). */
@Composable
private fun LoadMeter(fraction: Float) {
    val segments = 5
    val filled = (fraction * segments + 0.001f).toInt().coerceIn(0, segments)
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(segments) { i ->
            val color = when {
                i >= filled -> MaterialTheme.colorScheme.surfaceVariant
                i < 3 -> MaterialTheme.colorScheme.secondary
                i == 3 -> Color(0xFFE0A100)
                else -> MaterialTheme.colorScheme.error
            }
            Box(Modifier.size(width = 14.dp, height = 8.dp).background(color, RoundedCornerShape(4.dp)))
        }
    }
}

@Composable
private fun GoalProgressRow(goal: GoalProgress) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(goal.name, style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(
                    R.string.week_learning_progress,
                    durationText(goal.completedMinutes),
                    durationText(goal.targetMinutes),
                    durationText(goal.plannedMinutes),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
            val target = goal.targetMinutes.coerceAtLeast(1).toFloat()
            LinearProgressIndicator(
                progress = { (goal.completedMinutes / target).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { ((goal.completedMinutes + goal.plannedMinutes) / target).coerceIn(0f, 1f) },
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
