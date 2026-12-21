package com.abdelrahmanashraf.horizonplan.ui.insights

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.insights.DayStats
import com.abdelrahmanashraf.horizonplan.domain.insights.Insights
import com.abdelrahmanashraf.horizonplan.domain.insights.InsightsPeriod
import com.abdelrahmanashraf.horizonplan.domain.insights.PlanVsActual
import com.abdelrahmanashraf.horizonplan.ui.common.SectionTitle
import com.abdelrahmanashraf.horizonplan.ui.common.SegmentedChoice
import com.abdelrahmanashraf.horizonplan.ui.common.categoryIcon
import com.abdelrahmanashraf.horizonplan.ui.common.categoryLabel
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.dayShortName
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.common.formatDate
import com.abdelrahmanashraf.horizonplan.ui.theme.BrandGradient
import com.abdelrahmanashraf.horizonplan.ui.theme.LocalHorizonPalette

@Composable
fun InsightsRoute(viewModel: InsightsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Every visit opens on Today; the other ranges are one tap away.
    // Opened from a day page: that day; otherwise Today.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val day = InsightsDayRequest.take()
        if (day != null) viewModel.selectCustom(day, day) else viewModel.selectPeriod(InsightsPeriod.DAY)
    }
    InsightsScreen(state, viewModel::selectPeriod, viewModel::selectCustom)
}

/** Choices in the range selector: the presets plus a custom from-to range. */
private enum class RangeChoice(val preset: InsightsPeriod?) {
    DAY(InsightsPeriod.DAY), WEEK(InsightsPeriod.WEEK), MONTH(InsightsPeriod.MONTH), QUARTER(InsightsPeriod.QUARTER), CUSTOM(null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsightsScreen(
    state: InsightsUiState,
    onPeriod: (InsightsPeriod) -> Unit,
    onCustom: (java.time.LocalDate, java.time.LocalDate) -> Unit = { _, _ -> },
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val range = state.range
    if (picking && range != null && state.today != null) {
        RangePickerDialog(
            initial = range,
            today = state.today,
            onDismiss = { picking = false },
            onConfirm = { from, to ->
                picking = false
                onCustom(from, to)
            },
        )
    }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.insights_title)) }) }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SegmentedChoice(
                    options = RangeChoice.entries.toList(),
                    selected = RangeChoice.entries.firstOrNull { it.preset != null && it.preset == range?.preset } ?: RangeChoice.CUSTOM,
                    label = {
                        when (it) {
                            RangeChoice.DAY -> stringResource(R.string.insights_today)
                            RangeChoice.CUSTOM -> stringResource(R.string.insights_custom)
                            else -> stringResource(R.string.insights_last_days, it.preset!!.days)
                        }
                    },
                    onSelect = { choice -> choice.preset?.let(onPeriod) ?: run { picking = true } },
                )
            }
            if (range != null) item { RangeLabel(range, onEdit = { picking = true }) }
            val insights = state.insights ?: return@LazyColumn
            val phone = state.phone
            if (insights.isEmpty) {
                item { EmptyInsights() }
            } else {
                // 1. The headline: planned vs what really happened.
                item { HeadlineCard(insights) }
                // 2. Per task and per category: planned vs real time.
                if (insights.byTask.isNotEmpty()) item { TaskPaceCard(insights) }
                if (insights.categoryPace.isNotEmpty()) item { CategoryPaceCard(insights) }
                if (insights.overdue.isNotEmpty()) item { OverdueCard(insights) }
            }
            // 3. Phone time against the work time.
            if (phone != null) {
                item { PhoneCard(phone, insights.actualMinutes) }
                if (phone.apps.isNotEmpty()) item { PhoneAppsCard(phone) }
            }
            if (!insights.isEmpty) {
                // 4. Best focus hours, then the day-by-day chart.
                insights.bestHour?.let { hour -> item { BestTimeCard(insights, hour) } }
                item { DailyChartCard(insights) }
            }
            val history = insights.days.filter { it.hasActivity || (phone?.stats?.minutesByDay?.get(it.date.toEpochDay()) ?: 0) > 0 }.asReversed()
            if (history.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.history_title)) }
                items(history, key = { it.date.toEpochDay() }) { HistoryDay(it, phone?.stats?.minutesByDay?.get(it.date.toEpochDay())) }
            }
        }
    }
}

// ---------------------------------------------------------------------------- headline
/** "Planned 6h · Did 7h" with two small bars and one or two short sentences. */
@Composable
private fun HeadlineCard(i: Insights) {
    val shape = MaterialTheme.shapes.large
    val pace = i.pacePercent
    val sentence = when {
        pace == null -> null
        pace >= 105 -> stringResource(R.string.pace_longer, pace - 100)
        pace <= 95 -> stringResource(R.string.pace_faster, 100 - pace)
        else -> stringResource(R.string.pace_on_plan)
    }
    val max = maxOf(i.plannedMinutes, i.actualMinutes, 1).toFloat()
    Column(
        Modifier.fillMaxWidth().background(Brush.linearGradient(BrandGradient), shape).padding(16.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            HeadlineNumber(stringResource(R.string.headline_planned), durationText(i.plannedMinutes), Modifier.weight(1f))
            HeadlineNumber(stringResource(R.string.headline_did), durationText(i.actualMinutes), Modifier.weight(1f))
            if (i.plannedMinutes > 0) {
                Text(
                    com.abdelrahmanashraf.horizonplan.ui.common.percentText(Math.round(100.0 * i.actualMinutes / i.plannedMinutes).toInt(), com.abdelrahmanashraf.horizonplan.ui.common.currentLocale()),
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                )
            }
        }
        SmallBar(i.plannedMinutes / max, Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.15f))
        SmallBar(i.actualMinutes / max, Color.White, Color.White.copy(alpha = 0.15f))
        sentence?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White) }
        if (i.missedMinutes > 0) {
            Text(stringResource(R.string.headline_missed, durationText(i.missedMinutes)), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f))
        }
        if (i.currentStreak > 1) {
            Text(stringResource(R.string.headline_streak, i.currentStreak), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f))
        }
    }
}

@Composable
private fun HeadlineNumber(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.8f))
        Text(value, style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 1)
    }
}

/** A thin rounded bar filled to [fraction]. */
@Composable
private fun SmallBar(fraction: Float, color: Color, track: Color, modifier: Modifier = Modifier.fillMaxWidth()) {
    LinearProgressIndicator(
        progress = { fraction.coerceIn(0f, 1f) },
        color = color,
        trackColor = track,
        strokeCap = StrokeCap.Round,
        drawStopIndicator = {},
        gapSize = 0.dp,
        modifier = modifier.height(6.dp),
    )
}

/** "+15m", "−10m" or "on plan" for one row. */
@Composable
private fun diffText(diff: Int): String = when {
    diff > 0 -> stringResource(R.string.diff_over, durationText(diff))
    diff < 0 -> stringResource(R.string.diff_under, durationText(-diff))
    else -> stringResource(R.string.diff_on_plan)
}

/** One row: name, "1h of 45m planned", the gap, and planned/real bars. */
@Composable
private fun PaceRow(row: PlanVsActual, label: String, max: Float) {
    val colors = LocalHorizonPalette.current.of(row.category)
    val diffColor = when {
        row.diff > 0 -> MaterialTheme.colorScheme.tertiary
        row.diff < 0 -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(categoryIcon(row.category), contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(diffText(row.diff), style = MaterialTheme.typography.labelLarge, color = diffColor)
        }
        Text(
            stringResource(R.string.pace_row, durationText(row.actual), durationText(row.planned)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SmallBar(row.planned / max, colors.accent.copy(alpha = 0.35f), colors.container)
        SmallBar(row.actual / max, colors.accent, colors.container)
    }
}

@Composable
private fun TaskPaceCard(i: Insights) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val rows = if (showAll) i.byTask else i.byTask.take(5)
    val max = i.byTask.maxOf { maxOf(it.planned, it.actual) }.coerceAtLeast(1).toFloat()
    ChartCard(stringResource(R.string.pace_tasks_title)) {
        Text(stringResource(R.string.pace_legend), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        rows.forEach { PaceRow(it, it.label, max) }
        if (i.byTask.size > 5) {
            androidx.compose.material3.TextButton(onClick = { showAll = !showAll }) {
                Text(if (showAll) stringResource(R.string.phone_show_less) else stringResource(R.string.pace_show_all, i.byTask.size))
            }
        }
    }
}

/** Tasks finished after their deadline: how late, and the extra time they took. */
@Composable
private fun OverdueCard(i: Insights) {
    val accent = MaterialTheme.colorScheme.tertiary
    val maxDays = i.overdue.maxOf { it.daysLate }.toFloat()
    ChartCard(stringResource(R.string.overdue_title)) {
        Text(
            androidx.compose.ui.res.pluralStringResource(R.plurals.overdue_summary, i.overdue.size, i.overdue.size, durationText(i.overdue.sumOf { it.extra })),
            style = MaterialTheme.typography.bodyMedium,
        )
        i.overdue.take(8).forEach { t ->
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(categoryIcon(t.category), contentDescription = null, tint = LocalHorizonPalette.current.of(t.category).accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(t.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (t.extra > 0) Text(diffText(t.extra), style = MaterialTheme.typography.labelLarge, color = accent)
                }
                val real = stringResource(R.string.pace_row, durationText(t.actual), durationText(t.planned))
                Text(
                    androidx.compose.ui.res.pluralStringResource(R.plurals.overdue_row, t.daysLate, t.daysLate, real),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SmallBar(t.daysLate / maxDays, accent, accent.copy(alpha = 0.15f))
            }
        }
    }
}

@Composable
private fun CategoryPaceCard(i: Insights) {
    val max = i.categoryPace.maxOf { maxOf(it.planned, it.actual) }.coerceAtLeast(1).toFloat()
    // The one sentence worth reading: the kind of work furthest from its plan.
    val off = i.categoryPace.filter { it.planned >= 30 }.maxByOrNull { kotlin.math.abs(it.percent - 100) }?.takeIf { kotlin.math.abs(it.percent - 100) >= 10 }
    ChartCard(stringResource(R.string.chart_category_title)) {
        off?.let { c ->
            Text(
                if (c.percent > 100) stringResource(R.string.pace_category_longer, categoryLabel(c.category), c.percent - 100)
                else stringResource(R.string.pace_category_faster, categoryLabel(c.category), 100 - c.percent),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        i.categoryPace.forEach { PaceRow(it, categoryLabel(it.category), max) }
    }
}

// ---------------------------------------------------------------------------- charts
@Composable
private fun ChartCard(title: String, content: @Composable () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun DailyChartCard(i: Insights) {
    val locale = currentLocale()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val missedColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val singleDay = i.days.size == 1
    // One day: a bar per hour. Longer ranges: a bar per day.
    val bars: List<Pair<Int, Int>> = if (singleDay) {
        (0 until 24).map { i.byHour[it] to i.missedByHour[it] }
    } else {
        i.days.map { it.doneMinutes to it.missedMinutes }
    }
    val max = bars.maxOf { it.first + it.second }.coerceAtLeast(if (singleDay) 30 else 60)
    val summary = stringResource(R.string.chart_daily_cd, durationText(i.doneMinutes), durationText(i.missedMinutes))
    ChartCard(stringResource(if (singleDay) R.string.chart_hourly_title else R.string.chart_daily_title)) {
        Canvas(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = summary }) {
            val n = bars.size
            val slot = size.width / n
            val barWidth = (slot * if (n <= 7) 0.5f else 0.7f).coerceAtLeast(2f)
            val radius = CornerRadius(barWidth / 2, barWidth / 2)
            drawLine(trackColor, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            bars.forEachIndexed { index, (done, missed) ->
                val pos = if (rtl) n - 1 - index else index
                val x = pos * slot + (slot - barWidth) / 2
                val doneH = size.height * done / max
                val missedH = size.height * missed / max
                if (missedH > 0) {
                    drawRoundRect(missedColor, Offset(x, size.height - doneH - missedH), Size(barWidth, missedH), radius)
                }
                if (doneH > 0) {
                    drawRoundRect(
                        Brush.verticalGradient(BrandGradient.reversed(), startY = size.height - doneH, endY = size.height),
                        Offset(x, size.height - doneH),
                        Size(barWidth, doneH),
                        radius,
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            val labelStyle = MaterialTheme.typography.labelSmall
            val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
            when {
                singleDay -> listOf(0, 6, 12, 18).forEach { h ->
                    Text(clock(h * 60), style = labelStyle, color = labelColor, modifier = Modifier.weight(1f))
                }
                i.days.size <= 7 -> i.days.forEach { d ->
                    Text(
                        dayShortName(d.date.dayOfWeek, locale),
                        style = labelStyle,
                        color = labelColor,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
                else -> {
                    Text(formatDate(i.days.first().date, locale, "d MMM"), style = labelStyle, color = labelColor)
                    Spacer(Modifier.weight(1f))
                    Text(formatDate(i.days.last().date, locale, "d MMM"), style = labelStyle, color = labelColor)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Legend(Brush.linearGradient(BrandGradient), stringResource(R.string.legend_done))
            Legend(androidx.compose.ui.graphics.SolidColor(missedColor), stringResource(R.string.legend_missed))
        }
    }
}

@Composable
private fun Legend(brush: Brush, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(brush, RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BestTimeCard(i: Insights, bestHour: Int) {
    val primary = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val max = i.byHour.max().toFloat()
    ChartCard(stringResource(R.string.chart_best_time_title)) {
        Text(
            stringResource(R.string.chart_best_time_text, clock(bestHour * 60)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val gap = 2.dp.toPx()
            val cell = (size.width - gap * 23) / 24
            i.byHour.forEachIndexed { hour, minutes ->
                val pos = if (rtl) 23 - hour else hour
                val alpha = if (minutes == 0) 0f else 0.25f + 0.75f * minutes / max
                drawRoundRect(
                    if (minutes == 0) empty else primary.copy(alpha = alpha),
                    Offset(pos * (cell + gap), 0f),
                    Size(cell, size.height),
                    CornerRadius(4.dp.toPx()),
                )
            }
        }
        Row(Modifier.fillMaxWidth()) {
            listOf(0, 6, 12, 18).forEach { h ->
                Text(clock(h * 60), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            }
        }
    }
}

// ---------------------------------------------------------------------------- history
@Composable
private fun HistoryDay(day: DayStats, phoneMinutes: Int? = null) {
    val locale = currentLocale()
    var open by rememberSaveable(day.date.toEpochDay()) { mutableStateOf(false) }
    val total = day.doneMinutes + day.missedMinutes
    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.clickable { open = !open }.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(formatDate(day.date, locale, "EEEE d MMM"), style = MaterialTheme.typography.titleSmall)
                    Text(
                        (day.doneBlocks.size + day.missedBlocks.size).let { n -> androidx.compose.ui.res.pluralStringResource(R.plurals.history_day_summary, n, durationText(day.doneMinutes), n) } +
                            (phoneMinutes?.takeIf { it > 0 }?.let { " · " + stringResource(R.string.history_phone, durationText(it)) } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    if (total == 0) "—" else com.abdelrahmanashraf.horizonplan.ui.common.percentText(Math.round(100.0 * day.doneMinutes / total).toInt(), locale),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (day.doneBlocks.map { it to true } + day.missedBlocks.map { it to false })
                        .sortedBy { it.first.startMinute }
                        .forEach { (block, done) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (done) Icons.Outlined.CheckCircle else Icons.Outlined.HighlightOff,
                                    contentDescription = stringResource(if (done) R.string.legend_done else R.string.legend_missed),
                                    tint = if (done) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(clock(block.startMinute), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(56.dp))
                                Text(block.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(durationText(block.durationMinutes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun EmptyInsights() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(72.dp).background(Brush.linearGradient(BrandGradient), RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Insights, contentDescription = null, tint = Color.White, modifier = Modifier.size(36.dp))
        }
        Text(stringResource(R.string.insights_empty_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.insights_empty_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

// ---------------------------------------------------------------------------- phone time
/** Phone time in two sentences and two bars: phone vs real work time. */
@Composable
private fun PhoneCard(phone: PhoneInsightsUi, workMinutes: Int) {
    val s = phone.stats
    val accent = MaterialTheme.colorScheme.tertiary
    val max = maxOf(s.totalMinutes, workMinutes, 1).toFloat()
    ChartCard(stringResource(R.string.phone_section_title)) {
        Text(
            if (workMinutes > 0) stringResource(R.string.phone_vs_work, durationText(s.totalMinutes), Math.round(100.0 * s.totalMinutes / workMinutes).toInt())
            else stringResource(R.string.phone_only, durationText(s.totalMinutes)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.phone_bar_phone), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(56.dp))
            SmallBar(s.totalMinutes / max, accent, accent.copy(alpha = 0.15f), Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.phone_bar_work), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(56.dp))
            SmallBar(workMinutes / max, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), Modifier.weight(1f))
        }
        if (s.duringPlannedWork > 0) {
            Text(stringResource(R.string.phone_during_work, durationText(s.duringPlannedWork)), style = MaterialTheme.typography.bodySmall, color = accent)
        }
        Text(
            stringResource(R.string.phone_avg_line, durationText(s.dailyAverageMinutes)) +
                if (s.goalMinutes > 0) " · " + stringResource(R.string.phone_within_goal, s.daysWithinGoal, s.trackedDays) else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PhoneAppsCard(phone: PhoneInsightsUi) {
    var showAll by rememberSaveable { mutableStateOf(false) }
    val top = phone.apps.first().minutes.toFloat().coerceAtLeast(1f)
    val shown = if (showAll) phone.apps else phone.apps.take(8)
    val accent = MaterialTheme.colorScheme.tertiary
    ChartCard(stringResource(R.string.phone_apps_title, phone.apps.size)) {
        shown.forEach { app ->
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(app.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(durationText(app.minutes), style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(
                        progress = { app.minutes / top },
                        color = accent,
                        trackColor = accent.copy(alpha = 0.15f),
                        strokeCap = StrokeCap.Round,
                        drawStopIndicator = {},
                        modifier = Modifier.weight(1f).height(6.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.phone_opens, app.opens),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (phone.apps.size > 8) {
            androidx.compose.material3.TextButton(onClick = { showAll = !showAll }) {
                com.abdelrahmanashraf.horizonplan.ui.common.FitText(
                    if (showAll) stringResource(R.string.phone_show_less) else stringResource(R.string.phone_show_all, phone.apps.size),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------- range
@Composable
private fun RangeLabel(range: com.abdelrahmanashraf.horizonplan.domain.insights.InsightsRange, onEdit: () -> Unit) {
    val locale = currentLocale()
    val text = if (range.days == 1) {
        formatDate(range.from, locale, "EEEE d MMM yyyy")
    } else {
        stringResource(R.string.insights_range, formatDate(range.from, locale, "d MMM yyyy"), formatDate(range.to, locale, "d MMM yyyy"))
    }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(onClick = onEdit).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.DateRange, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        Text(stringResource(R.string.insights_change), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangePickerDialog(
    initial: com.abdelrahmanashraf.horizonplan.domain.insights.InsightsRange,
    today: java.time.LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (java.time.LocalDate, java.time.LocalDate) -> Unit,
) {
    fun millis(d: java.time.LocalDate) = d.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
    fun date(m: Long) = java.time.Instant.ofEpochMilli(m).atZone(java.time.ZoneOffset.UTC).toLocalDate()
    val todayMillis = millis(today)
    val state = androidx.compose.material3.rememberDateRangePickerState(
        initialSelectedStartDateMillis = millis(initial.from),
        initialSelectedEndDateMillis = millis(initial.to),
        yearRange = (today.year - 5)..today.year,
        selectableDates = object : androidx.compose.material3.SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= todayMillis
            override fun isSelectableYear(year: Int) = year <= today.year
        },
    )
    val start = state.selectedStartDateMillis
    androidx.compose.material3.DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            androidx.compose.material3.TextButton(
                enabled = start != null,
                onClick = { start?.let { onConfirm(date(it), date(state.selectedEndDateMillis ?: it)) } },
            ) { com.abdelrahmanashraf.horizonplan.ui.common.FitText(stringResource(R.string.insights_apply)) }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                com.abdelrahmanashraf.horizonplan.ui.common.FitText(stringResource(R.string.cancel))
            }
        },
    ) {
        androidx.compose.material3.DateRangePicker(
            state = state,
            title = { Text(stringResource(R.string.insights_pick_range), modifier = Modifier.padding(start = 24.dp, top = 16.dp)) },
            showModeToggle = true,
            modifier = Modifier.weight(1f),
        )
    }
}
