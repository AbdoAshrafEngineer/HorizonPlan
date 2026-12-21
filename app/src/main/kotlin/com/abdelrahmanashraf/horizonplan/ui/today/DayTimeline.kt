@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.today

import kotlinx.coroutines.launch
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AssistChip
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.ui.common.anchorIcon
import com.abdelrahmanashraf.horizonplan.ui.common.anchorTitle
import com.abdelrahmanashraf.horizonplan.ui.common.breakIcon
import com.abdelrahmanashraf.horizonplan.ui.common.categoryIcon
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.theme.LocalHorizonPalette

/** 90 dp per hour: easy to read and tap; a 15-minute block (22 dp) still shows its title. */
private val MinuteHeight: Dp = 1.5.dp
/** Grows with the phone's text size so "10 AM" is never cut. */
private val HourLabelWidth: Dp
    @Composable get() = 46.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.7f)
private val EnergyStripWidth = 3.dp
/** Space above 00:00 so its label is not cut off. */
private val TopInset = 10.dp
/** Room at the end so the last blocks can scroll above the floating buttons. */
private val BottomInset = 96.dp

/**
 * The full day, 00:00 to 24:00: hour grid with faint half-hours, energy heat strip, anchors (muted),
 * work/learning blocks (category colours), breaks, past hours dimmed, and a "now" line with the time.
 * Opens scrolled to now; a "Now" chip brings it back when scrolled away. Mirrors in RTL (start/end padding).
 */
@Composable
fun DayTimeline(
    blocks: List<ScheduledBlock>,
    anchors: List<TimelineAnchor>,
    energy: List<Int>,
    nowMinute: Int,
    onBlockClick: (ScheduledBlock) -> Unit,
    modifier: Modifier = Modifier,
    /** Phone-use ranges (minute of day) drawn as a thin lane at the end edge. */
    phoneLane: List<Pair<Int, Int>> = emptyList(),
    /** Another day: no "now" line, no dimming; opens at its first block. */
    showNow: Boolean = true,
) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val minutePx = with(density) { MinuteHeight.toPx() }
    val topPx = with(density) { TopInset.toPx() }
    val scope = rememberCoroutineScope()
    var viewportPx by remember { mutableIntStateOf(0) }
    // Where "now" should sit when we jump to it: about a quarter from the top, so the next hours are visible.
    val anchorMinute = if (showNow) nowMinute else (blocks.minOfOrNull { it.startMinute }?.minus(30) ?: 8 * 60)
    fun nowTarget() = (topPx + anchorMinute * minutePx - viewportPx / 4f).toInt().coerceAtLeast(0)
    LaunchedEffect(viewportPx > 0) {
        if (viewportPx > 0) scroll.scrollTo(nowTarget())
    }
    val nowVisible by remember(nowMinute, viewportPx) {
        derivedStateOf {
            val y = topPx + nowMinute * minutePx
            !showNow || viewportPx == 0 || (y >= scroll.value && y <= scroll.value + viewportPx)
        }
    }
    val palette = LocalHorizonPalette.current
    val contentStart = HourLabelWidth + EnergyStripWidth + 6.dp
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val nowColor = MaterialTheme.colorScheme.error

    Box(modifier.fillMaxWidth().onSizeChanged { viewportPx = it.height }) {
        Box(
            Modifier
                .fillMaxWidth()
                .verticalScroll(scroll)
                .padding(top = TopInset, bottom = BottomInset)
                .height(MinuteHeight * MINUTES_IN_DAY)
                .testTag("timeline"),
        ) {
            // Past hours slightly dimmed, so what is left of today stands out.
            Box(
                Modifier
                    .padding(start = HourLabelWidth)
                    .fillMaxWidth()
                    .height(MinuteHeight * (if (showNow) nowMinute.coerceIn(0, MINUTES_IN_DAY) else 0))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.035f)),
            )

            // Grid: solid hour lines, faint half-hour lines (drawn once, cheap).
            Canvas(Modifier.padding(start = HourLabelWidth).fillMaxSize()) {
                for (half in 0..48) {
                    val y = half * 30 * minutePx
                    val hour = half % 2 == 0
                    drawLine(
                        color = if (hour) gridColor.copy(alpha = 0.45f) else gridColor.copy(alpha = 0.18f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = if (hour) 0.75.dp.toPx() else 0.5.dp.toPx(),
                    )
                }
            }

            // Hour labels, centred on their line.
            val labelHalf = with(density) { 7.dp.roundToPx() }
            val locale = com.abdelrahmanashraf.horizonplan.ui.common.currentLocale()
            for (hour in 0..23) {
                Text(
                    com.abdelrahmanashraf.horizonplan.ui.common.formatHour(hour, locale),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .offset { IntOffset(0, (hour * 60 * minutePx).toInt() - labelHalf) }
                        .width(HourLabelWidth)
                        .padding(end = 6.dp),
                    maxLines = 1,
                )
            }

            // Energy heat strip (one cell per hour).
            val energyDescription = stringResource(R.string.energy_strip_cd)
            Column(
                Modifier.padding(start = HourLabelWidth).width(EnergyStripWidth).semantics { contentDescription = energyDescription },
            ) {
                energy.take(24).forEach { level ->
                    Box(
                        Modifier
                            .width(EnergyStripWidth)
                            .height(MinuteHeight * 60)
                            .background(lerp(palette.energyLow, palette.energyHigh, (level - 1) / 9f).copy(alpha = 0.55f)),
                    )
                }
            }

            // Anchors (fixed times, prayers, events): quiet striped bands behind the work, so tasks stand out.
            val bandColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            val stripeColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
            val bandText = MaterialTheme.colorScheme.onSurfaceVariant
            anchors.forEach { raw ->
                val anchor = raw.copy(start = raw.start.coerceIn(0, MINUTES_IN_DAY), end = raw.end.coerceIn(0, MINUTES_IN_DAY))
                if (anchor.end <= anchor.start) return@forEach
                TimelineSlot(start = anchor.start, end = anchor.end, minutePx = minutePx, contentStart = HourLabelWidth + EnergyStripWidth, endPadding = 0.dp) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(bandColor)
                            .drawBehind {
                                val step = 10.dp.toPx()
                                var x = -size.height
                                while (x < size.width) {
                                    drawLine(stripeColor, Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 1.dp.toPx())
                                    x += step
                                }
                            },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 10.dp, end = 12.dp, top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(anchorIcon(anchor.kind), contentDescription = null, tint = bandText, modifier = Modifier.size(12.dp))
                            Text(
                                anchorTitle(anchor.title) + if (raw.end - raw.start >= 30) "  " + stringResource(R.string.time_range, clock(raw.start), clock(raw.end % MINUTES_IN_DAY)) else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = bandText,
                                modifier = Modifier.padding(start = 4.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Free time between work (30 min or more), as a small quiet label.
            freeGaps(blocks, anchors).forEach { (gs, ge) ->
                val mid = (gs + ge) / 2
                val half = with(density) { 9.dp.roundToPx() }
                Text(
                    stringResource(R.string.free_gap, durationText(ge - gs)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier
                        .offset { IntOffset(0, (mid * minutePx).toInt() - half) }
                        .padding(start = contentStart + 12.dp)
                        .testTag("free_gap"),
                )
            }

            // Planned / done / missed blocks.
            blocks.forEach { block ->
                TimelineSlot(
                    start = block.startMinute.coerceIn(0, MINUTES_IN_DAY),
                    end = block.endMinute.coerceIn(0, MINUTES_IN_DAY),
                    minutePx = minutePx,
                    contentStart = contentStart,
                ) {
                    TimelineBlock(block = block, onClick = { onBlockClick(block) })
                }
            }

            // Phone-use lane (thin bars at the end edge, behind nothing interactive).
            if (phoneLane.isNotEmpty()) {
                val phoneColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)
                val laneDescription = stringResource(R.string.phone_lane_cd)
                phoneLane.forEach { (s, e) ->
                    val start = s.coerceIn(0, MINUTES_IN_DAY)
                    val end = e.coerceIn(0, MINUTES_IN_DAY)
                    if (end > start) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .offset { IntOffset(0, (start * minutePx).toInt()) }
                                .padding(end = 4.dp)
                                .width(4.dp)
                                .height(MinuteHeight * (end - start).coerceAtLeast(2))
                                .background(phoneColor, RoundedCornerShape(2.dp))
                                .semantics { contentDescription = laneDescription },
                        )
                    }
                }
            }

            // Now: time chip in the label column + a dot and line across the day.
            if (showNow) {
            val nowLabel = stringResource(R.string.now_label)
            val nowY = (nowMinute.coerceIn(0, MINUTES_IN_DAY) * minutePx).toInt()
            val chipHalf = with(density) { 8.dp.roundToPx() }
            Surface(
                color = nowColor,
                contentColor = MaterialTheme.colorScheme.onError,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .offset { IntOffset(0, nowY - chipHalf) }
                    .padding(start = 2.dp)
                    .width(HourLabelWidth - 4.dp)
                    .height(16.dp * density.fontScale.coerceAtLeast(1f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        com.abdelrahmanashraf.horizonplan.ui.common.formatClockCompact(nowMinute, com.abdelrahmanashraf.horizonplan.ui.common.currentLocale()),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
            }
            Box(
                Modifier
                    .offset { IntOffset(0, nowY) }
                    .padding(start = HourLabelWidth)
                    .fillMaxWidth()
                    .height(1.5.dp)
                    .background(nowColor)
                    .semantics { contentDescription = nowLabel },
            )
            }
        }

        // Back to now, when it has scrolled out of view.
        if (!nowVisible) {
            AssistChip(
                onClick = { scope.launch { scroll.animateScrollTo(nowTarget()) } },
                label = { Text(stringResource(R.string.timeline_back_to_now)) },
                leadingIcon = { Icon(Icons.Outlined.Schedule, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp).testTag("timeline_now"),
            )
        }
    }
}

private const val MINUTES_IN_DAY = 1440

@Composable
private fun TimelineSlot(
    start: Int,
    end: Int,
    minutePx: Float,
    contentStart: Dp,
    endPadding: Dp = 10.dp,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .offset { IntOffset(0, (start * minutePx).toInt()) }
            .padding(start = contentStart, end = endPadding)
            .fillMaxWidth()
            // Exactly start..end on the time axis, so blocks line up with the hour grid and never overlap.
            .height(MinuteHeight * (end - start).coerceAtLeast(1)),
    ) { content() }
}

/**
 * Soft card: light category tint, a colour bar at the start, bold title, small time.
 * Done: check mark, faded. Missed: dashed outline on a clear card.
 */
@Composable
private fun TimelineBlock(block: ScheduledBlock, onClick: () -> Unit) {
    val palette = LocalHorizonPalette.current
    val colors = if (block.type == BlockType.BREAK) palette.breakColors else palette.of(block.category)
    val done = block.status == BlockStatus.DONE
    val missed = block.status == BlockStatus.MISSED
    val title = if (block.type == BlockType.BREAK) stringResource(R.string.block_break) else block.title
    val time = stringResource(R.string.time_range, clock(block.startMinute), clock(block.endMinute))
    val pinnedCd = stringResource(R.string.block_pinned_cd)
    val doneCd = stringResource(R.string.block_done_cd)
    val missedText = stringResource(R.string.block_missed)
    val minutes = block.durationMinutes
    val radius = if (minutes < 20) 6.dp else 10.dp
    val shape = RoundedCornerShape(radius)
    val status = if (missed) " · $missedText" else ""
    val dashColor = colors.accent.copy(alpha = 0.7f)
    Box(
        Modifier
            .fillMaxSize()
            .padding(vertical = if (minutes < 15) 0.5.dp else 1.5.dp)  // a hairline gap between back-to-back blocks
            .clip(shape)
            .background(if (missed) MaterialTheme.colorScheme.surface.copy(alpha = 0.6f) else colors.container.copy(alpha = if (done) 0.55f else 1f))
            .then(
                if (missed) Modifier.drawBehind {
                    drawRoundRect(
                        color = dashColor,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius.toPx()),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 1.5.dp.toPx(),
                            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                        ),
                    )
                } else Modifier,
            )
            .then(if (block.isPinned) Modifier.border(1.5.dp, colors.accent.copy(alpha = 0.6f), shape) else Modifier)
            .clickable(onClick = onClick)
            .testTag("block_${block.id}"),
    ) {
        val content = if (done || missed) colors.content.copy(alpha = 0.7f) else colors.content
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides content) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.padding(vertical = 3.dp).width(3.dp).fillMaxHeight().background(colors.accent.copy(alpha = if (done || missed) 0.5f else 1f), RoundedCornerShape(2.dp)))
                when {
                    // Tall: title (2 lines when long) and the from-to time with duration under it.
                    minutes >= 45 -> Row(
                        Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, end = 8.dp, top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (block.type == BlockType.BREAK) breakIcon else categoryIcon(block.category),
                                    tint = colors.accent,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    title,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = if (minutes >= 75) 2 else 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                            Text(
                                "$time · ${durationText(minutes)}$status",
                                style = MaterialTheme.typography.labelSmall,
                                color = content.copy(alpha = 0.75f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 20.dp, top = 1.dp),
                            )
                        }
                        BlockMarks(block.isPinned, done, pinnedCd, doneCd)
                    }
                    // Medium: one line, title then from-to time.
                    minutes >= 20 -> Row(
                        Modifier.weight(1f).fillMaxHeight().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            if (block.type == BlockType.BREAK) breakIcon else categoryIcon(block.category),
                            tint = colors.accent,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(clock(block.startMinute), style = MaterialTheme.typography.labelSmall, color = content.copy(alpha = 0.75f), maxLines = 1)
                        BlockMarks(block.isPinned, done, pinnedCd, doneCd)
                    }
                    // Short (5-19 min): the title only; the time is in the accessibility label.
                    else -> Row(
                        Modifier.weight(1f).fillMaxHeight().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (minutes >= 12) {
                            Text(
                                title,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).semantics { contentDescription = "$title, $time" },
                            )
                        }
                        if (done) Icon(Icons.Outlined.CheckCircle, contentDescription = doneCd, tint = colors.accent, modifier = Modifier.size(12.dp))
                    }
                }
            }
        }
    }
}

/** Gaps of 30 min or more between work on this day that no anchor covers. */
private fun freeGaps(blocks: List<ScheduledBlock>, anchors: List<TimelineAnchor>): List<Pair<Int, Int>> {
    val work = blocks.filter { it.status != BlockStatus.MISSED }
    if (work.size < 2) return emptyList()
    val busy = (work.map { it.startMinute to it.endMinute } + anchors.map { it.start to it.end })
        .map { (a, b) -> a.coerceIn(0, MINUTES_IN_DAY) to b.coerceIn(0, MINUTES_IN_DAY) }
        .filter { it.second > it.first }
        .sortedBy { it.first }
    val first = work.minOf { it.startMinute }
    val last = work.maxOf { it.endMinute }
    val gaps = mutableListOf<Pair<Int, Int>>()
    var cursor = first
    for ((a, b) in busy) {
        if (b <= cursor) continue
        if (a >= last) break
        if (a - cursor >= 30) gaps += cursor to a
        cursor = maxOf(cursor, b)
    }
    return gaps
}

@Composable
private fun BlockMarks(pinned: Boolean, done: Boolean, pinnedCd: String, doneCd: String) {
    if (pinned) Icon(Icons.Outlined.PushPin, contentDescription = pinnedCd, modifier = Modifier.size(16.dp))
    if (done) Icon(Icons.Outlined.CheckCircle, contentDescription = doneCd, modifier = Modifier.size(16.dp))
}

