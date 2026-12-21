package com.abdelrahmanashraf.horizonplan.ui.today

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.categoryIcon
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.theme.LocalHorizonPalette

/**
 * One compact header above the timeline: a progress ring with "Planned · Did" (taps open Insights on this day),
 * phone time folded in, "Add work done", and on today one slim Now/Next line with its main action.
 */
@Composable
internal fun DayHeader(
    state: TodayUiState,
    current: ScheduledBlock?,
    next: ScheduledBlock?,
    actions: TodayActions,
) {
    val shape = MaterialTheme.shapes.large
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = shape,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("day_header"),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { actions.onOpenDayInsights(state.date) }
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                    .testTag("day_summary"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val planned = state.plannedMinutes
                val did = state.didMinutes
                ProgressRing(fraction = if (planned > 0) did / planned.toFloat() else 0f, label = if (planned > 0) com.abdelrahmanashraf.horizonplan.ui.common.percentText(Math.round(100.0 * did / planned).toInt(), com.abdelrahmanashraf.horizonplan.ui.common.currentLocale()) else "–")
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Stat(stringResource(R.string.headline_planned), durationText(planned))
                        Stat(stringResource(R.string.headline_did), durationText(did))
                    }
                    PhoneLine(state, actions)
                }
                if (!state.date.isAfter(state.today)) {
                    IconButton(onClick = actions.onLogWork, modifier = Modifier.testTag("log_work")) {
                        Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.log_work))
                    }
                }
            }
            if (state.isToday) {
                state.phone?.reclaimMinutes?.let { usual ->
                    Row(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp).testTag("phone_reclaim"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.phone_reclaim, durationText(usual)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = actions.onQuickWindow) { FitText(stringResource(R.string.phone_reclaim_action)) }
                    }
                }
                NowLine(current, next, actions)
            }
        }
    }
}

/** Phone time in one short line (or the one-tap access request). */
@Composable
private fun PhoneLine(state: TodayUiState, actions: TodayActions) {
    val phone = state.phone ?: return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (!phone.hasAccess) {
        Text(
            stringResource(R.string.phone_access_needed),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable(onClick = actions.onAllowUsageAccess),
        )
        return
    }
    val over = phone.goalMinutes > 0 && phone.minutes > phone.goalMinutes
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("phone_today")) {
        Icon(Icons.Outlined.PhoneAndroid, contentDescription = null, tint = if (over) MaterialTheme.colorScheme.tertiary else muted, modifier = Modifier.size(12.dp))
        Text(
            if (phone.goalMinutes > 0) stringResource(R.string.phone_today_goal, durationText(phone.minutes), durationText(phone.goalMinutes))
            else stringResource(R.string.phone_today, durationText(phone.minutes)),
            style = MaterialTheme.typography.labelSmall,
            color = if (over) MaterialTheme.colorScheme.tertiary else muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

/** "Now · until 10:00  Write proposal  [Done]" or "Next 10:30 ... [Start]" in one slim row. */
@Composable
private fun NowLine(current: ScheduledBlock?, next: ScheduledBlock?, actions: TodayActions) {
    val haptics = LocalHapticFeedback.current
    val block = current ?: next
    val palette = LocalHorizonPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp))
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
            .testTag("focus_card"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (block == null) {
            Text(
                stringResource(R.string.today_nothing_left),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = actions.onQuickWindow) {
                Icon(Icons.Outlined.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                FitText(stringResource(R.string.today_free_time))
            }
            return@Row
        }
        val colors = palette.of(block.category)
        Box(Modifier.width(3.dp).height(32.dp).background(colors.accent, RoundedCornerShape(2.dp)))
        Column(
            Modifier.weight(1f).padding(start = 10.dp).clickable { actions.onBlockClick(block) },
        ) {
            Text(
                if (current != null) stringResource(R.string.now_until, clock(block.endMinute))
                else stringResource(R.string.next_at, clock(block.startMinute)),
                style = MaterialTheme.typography.labelSmall,
                color = colors.accent,
                fontWeight = FontWeight.SemiBold,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(categoryIcon(block.category), contentDescription = null, tint = colors.accent, modifier = Modifier.size(14.dp))
                Text(
                    block.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
        if (current != null) {
            FilledTonalButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    actions.onComplete(block)
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(36.dp).testTag("focus_done"),
            ) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.done_short), maxLines = 1)
            }
        } else {
            FilledTonalButton(
                onClick = { actions.onStartNow(block) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(36.dp).testTag("focus_start"),
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.quick_window_start), maxLines = 1)
            }
        }
    }
}

/** "Planned" over "1h 30m": label small and muted, value bold. */
@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Small ring: done share of the plan, with the percent inside. */
@Composable
private fun ProgressRing(fraction: Float, label: String) {
    val track = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val color = MaterialTheme.colorScheme.primary
    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 4.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            drawArc(color, -90f, 360f * fraction.coerceIn(0f, 1f), false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
    }
}
