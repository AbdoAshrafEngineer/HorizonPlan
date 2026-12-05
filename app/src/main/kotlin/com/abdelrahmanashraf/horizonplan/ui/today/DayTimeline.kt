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
import androidx.compose.runtime.LaunchedEffect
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
import com.abdelrahmanashraf.horizonplan.ui.common.breakIcon
import com.abdelrahmanashraf.horizonplan.ui.common.categoryIcon
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.theme.LocalHorizonPalette

private val MinuteHeight: Dp = 1.5.dp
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
) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val minutePx = with(density) { MinuteHeight.toPx() }
    LaunchedEffect(Unit) {
        scroll.scrollTo(((nowMinute - 90).coerceAtLeast(0) * minutePx).toInt())
    }
    val palette = LocalHorizonPalette.current
    val contentStart = HourLabelWidth + EnergyStripWidth + 8.dp

    Box(
        modifier
            .fillMaxWidth()
            .verticalScroll(scroll)
            .height(MinuteHeight * MINUTES_IN_DAY)
            .testTag("timeline"),
    ) {
        // Hour grid + labels.
        for (hour in 0 until 24) {
            Row(
                Modifier.offset { IntOffset(0, (hour * 60 * minutePx).toInt()) }.fillMaxWidth(),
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
            energy.forEach { level ->
                Box(
                    Modifier
                        .width(EnergyStripWidth)
                        .height(MinuteHeight * 60)
                        .background(lerp(palette.energyLow, palette.energyHigh, (level - 1) / 9f)),
                )
            }
        }

        // Anchors.
        anchors.forEach { anchor ->
            TimelineSlot(start = anchor.start, end = anchor.end, minutePx = minutePx, contentStart = contentStart) {
                Surface(
                    color = palette.anchor.container,
                    contentColor = palette.anchor.content,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().height(MinuteHeight * (anchor.end - anchor.start)).alpha(0.9f),
                ) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.Top) {
                        Icon(anchorIcon(anchor.kind), contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(
                            anchor.title,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(start = 6.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Planned / done / missed blocks.
        blocks.forEach { block ->
            TimelineSlot(start = block.startMinute, end = block.endMinute, minutePx = minutePx, contentStart = contentStart) {
                TimelineBlock(block = block, onClick = { onBlockClick(block) })
            }
        }

        // Now line.
        val nowLabel = stringResource(R.string.now_label)
        Box(
            Modifier
                .offset { IntOffset(0, (nowMinute * minutePx).toInt()) }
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
            .padding(start = contentStart, end = 12.dp)
            .fillMaxWidth()
            .height(MinuteHeight * (end - start).coerceAtLeast(10)),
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
    Surface(
        color = colors.container,
        contentColor = colors.content,
        shape = RoundedCornerShape(10.dp),
        border = if (block.isPinned) BorderStroke(2.dp, colors.content.copy(alpha = 0.6f)) else null,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp)
            .alpha(if (missed) 0.45f else if (done) 0.7f else 1f)
            .clickable(onClick = onClick)
            .testTag("block_${block.id}"),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                if (block.type == BlockType.BREAK) breakIcon else categoryIcon(block.category),
                contentDescription = null,
                modifier = Modifier.size(18.dp).padding(top = 2.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = if (block.durationMinutes >= 45) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                )
                if (block.durationMinutes >= 30) {
                    Text(
                        "$time · ${durationText(block.durationMinutes)}" + if (missed) " · $missedText" else "",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
            }
            if (block.isPinned) Icon(Icons.Outlined.PushPin, contentDescription = pinnedCd, modifier = Modifier.size(16.dp))
            if (done) Icon(Icons.Outlined.CheckCircle, contentDescription = doneCd, modifier = Modifier.size(16.dp))
        }
    }
}

