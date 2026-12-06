@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.today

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
import androidx.compose.material3.HorizontalDivider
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

private val MinuteHeight: Dp = 2.dp
private val HourLabelWidth = 56.dp
private val EnergyStripWidth = 6.dp

/**
 * Vertical 24h timeline: hour grid, energy heat strip, anchors (muted), work/learning blocks
 * (category colours), recovery breaks, and a "now" line. Uses start/end padding so it mirrors in RTL.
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
) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val minutePx = with(density) { MinuteHeight.toPx() }
    // Show waking hours only: from the end of the overnight anchor (or first block) to the
    // start of the evening sleep anchor (or last block), always including "now".
    val windowStart = remember(blocks, anchors, nowMinute) {
        val wake = anchors.filter { it.start == 0 }.maxOfOrNull { it.end } ?: (6 * 60)
        val first = blocks.minOfOrNull { it.startMinute } ?: wake
        (minOf(wake, first, nowMinute) / 60) * 60
    }
    val windowEnd = remember(blocks, anchors, nowMinute) {
        val sleep = anchors.filter { it.end >= MINUTES_IN_DAY }.minOfOrNull { it.start } ?: MINUTES_IN_DAY
        val last = blocks.maxOfOrNull { it.endMinute } ?: sleep
        (((maxOf(sleep, last, nowMinute + 30) + 59) / 60) * 60).coerceAtMost(MINUTES_IN_DAY)
    }
    LaunchedEffect(Unit) {
        scroll.scrollTo(((nowMinute - windowStart - 60).coerceAtLeast(0) * minutePx).toInt())
    }
    val palette = LocalHorizonPalette.current
    val contentStart = HourLabelWidth + EnergyStripWidth + 8.dp

    Box(
        modifier
            .fillMaxWidth()
            .verticalScroll(scroll)
            // Room at the end so the last blocks can scroll above the floating buttons.
            .padding(bottom = 128.dp)
            .height(MinuteHeight * (windowEnd - windowStart))
            .testTag("timeline"),
    ) {
        // Hour grid + labels.
        for (hour in windowStart / 60 until windowEnd / 60) {
            Row(
                Modifier.offset { IntOffset(0, ((hour * 60 - windowStart) * minutePx).toInt()) }.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    clock(hour * 60),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(HourLabelWidth).padding(horizontal = 8.dp),
                    maxLines = 1,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }

        // Energy heat strip (one cell per hour).
        val energyDescription = stringResource(R.string.energy_strip_cd)
        Column(
            Modifier.padding(start = HourLabelWidth).width(EnergyStripWidth).semantics { contentDescription = energyDescription },
        ) {
            energy.subList(windowStart / 60, (windowEnd / 60).coerceAtMost(energy.size)).forEach { level ->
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
            val anchor = raw.copy(start = maxOf(raw.start, windowStart), end = minOf(raw.end, windowEnd))
            if (anchor.end <= anchor.start) return@forEach
            TimelineSlot(start = anchor.start - windowStart, end = anchor.end - windowStart, minutePx = minutePx, contentStart = contentStart) {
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
                        if (raw.end - raw.start >= 20) {
                            Text(
                                stringResource(R.string.time_range, clock(raw.start), clock(raw.end)),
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
            TimelineSlot(start = block.startMinute - windowStart, end = block.endMinute - windowStart, minutePx = minutePx, contentStart = contentStart) {
                TimelineBlock(block = block, onClick = { onBlockClick(block) })
            }
        }

        // Phone-use lane (thin bars at the end edge, behind nothing interactive).
        if (phoneLane.isNotEmpty()) {
            val phoneColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.7f)
            val laneDescription = stringResource(R.string.phone_lane_cd)
            phoneLane.forEach { (s, e) ->
                val start = (s - windowStart).coerceAtLeast(0)
                val end = (e - windowStart).coerceAtMost(windowEnd - windowStart)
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

        // Now line.
        val nowLabel = stringResource(R.string.now_label)
        Box(
            Modifier
                .offset { IntOffset(0, ((nowMinute - windowStart) * minutePx).toInt()) }
                .padding(start = HourLabelWidth)
                .fillMaxWidth()
                .height(2.dp)
                .background(MaterialTheme.colorScheme.error)
                .semantics { contentDescription = nowLabel },
        )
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
            .padding(start = contentStart, end = 14.dp)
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
    val radius = if (minutes < 20) 6.dp else 12.dp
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
                    Modifier.weight(1f).fillMaxHeight().padding(horizontal = 10.dp, vertical = 6.dp),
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
                            maxLines = if (minutes >= 60) 2 else 1,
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
                    if (minutes >= 10) {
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

