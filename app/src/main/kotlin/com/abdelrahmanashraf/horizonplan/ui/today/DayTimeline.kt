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

/** 75 dp per hour: tight, yet a 15-minute block (19 dp) still fits one line of title; the day is ~1,800 dp. */
private val MinuteHeight: Dp = 1.25.dp
private val HourLabelWidth = 48.dp
private val EnergyStripWidth = 4.dp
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
            for (hour in 0..23) {
                Text(
                    clock(hour * 60),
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
                            .background(lerp(palette.energyLow, palette.energyHigh, (level - 1) / 9f)),
                    )
                }
            }

            // Anchors.
            anchors.forEach { raw ->
                val anchor = raw.copy(start = raw.start.coerceIn(0, MINUTES_IN_DAY), end = raw.end.coerceIn(0, MINUTES_IN_DAY))
                if (anchor.end <= anchor.start) return@forEach
                TimelineSlot(start = anchor.start, end = anchor.end, minutePx = minutePx, contentStart = contentStart) {
                    Surface(
                        color = palette.anchor.container,
                        contentColor = palette.anchor.content,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxSize().padding(vertical = 1.dp).alpha(0.9f),
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.Top) {
                            Icon(anchorIcon(anchor.kind), contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                anchorTitle(anchor.title),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(start = 6.dp).weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (raw.end - raw.start >= 30) {
                                Text(
                                    stringResource(R.string.time_range, clock(raw.start), clock(raw.end % MINUTES_IN_DAY)),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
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
                    .height(16.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(clock(nowMinute), style = MaterialTheme.typography.labelSmall, maxLines = 1)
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
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .offset { IntOffset(0, (start * minutePx).toInt()) }
            .padding(start = contentStart, end = 8.dp)
            .fillMaxWidth()
            // Exactly start..end on the time axis, so blocks line up with the hour grid and never overlap.
            .height(MinuteHeight * (end - start).coerceAtLeast(1)),
    ) { content() }
}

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
    val status = if (missed) " · $missedText" else ""
    val decoration = if (done) TextDecoration.LineThrough else null
    Surface(
        color = colors.container,
        contentColor = colors.content,
        shape = RoundedCornerShape(radius),
        border = if (block.isPinned) BorderStroke(2.dp, colors.content.copy(alpha = 0.6f)) else null,
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = if (minutes < 15) 0.5.dp else 1.dp)  // hairline gap between back-to-back blocks
            .alpha(if (missed) 0.45f else if (done) 0.7f else 1f)
            .clickable(onClick = onClick)
            .testTag("block_${block.id}"),
    ) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(colors.accent))
            when {
                // Tall: icon, title (2 lines for long blocks) and the from-to time with duration.
                minutes >= 40 -> Row(
                    Modifier.weight(1f).fillMaxHeight().padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        if (block.type == BlockType.BREAK) breakIcon else categoryIcon(block.category),
                        tint = colors.accent,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp).padding(top = 2.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            title,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = if (minutes >= 70) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                            textDecoration = decoration,
                        )
                        Text(
                            "$time · ${durationText(minutes)}$status",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BlockMarks(block.isPinned, done, pinnedCd, doneCd)
                }
                // Medium: one line, title then from-to time.
                minutes >= 20 -> Row(
                    Modifier.weight(1f).fillMaxHeight().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        if (block.type == BlockType.BREAK) breakIcon else categoryIcon(block.category),
                        tint = colors.accent,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        title,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textDecoration = decoration,
                        modifier = Modifier.weight(1f),
                    )
                    Text("$time$status", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    BlockMarks(block.isPinned, done, pinnedCd, doneCd)
                }
                // Short (5-15 min): a thin bar with the title only; the time is in the accessibility label.
                else -> Row(
                    Modifier.weight(1f).fillMaxHeight().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (minutes >= 14) {
                        Text(
                            title,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textDecoration = decoration,
                            modifier = Modifier.weight(1f).semantics { contentDescription = "$title, $time" },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockMarks(pinned: Boolean, done: Boolean, pinnedCd: String, doneCd: String) {
    if (pinned) Icon(Icons.Outlined.PushPin, contentDescription = pinnedCd, modifier = Modifier.size(16.dp))
    if (done) Icon(Icons.Outlined.CheckCircle, contentDescription = doneCd, modifier = Modifier.size(16.dp))
}

