@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.theme.LocalHorizonPalette
import kotlin.math.roundToInt

/**
 * Interactive 24-bar energy editor. Drag or tap to set each hour's energy (1..10).
 * Changes are committed once per gesture via [onCommit]. Mirrors in RTL, and each bar is
 * exposed to accessibility services as an adjustable value.
 */
@Composable
fun EnergyCurveEditor(
    values: List<Int>,
    onCommit: (List<Int>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val working = remember { mutableStateListOf<Int>().apply { addAll(values) } }
    LaunchedEffect(values) {
        working.clear()
        working.addAll(values)
    }
    val commit by rememberUpdatedState(onCommit)
    val palette = LocalHorizonPalette.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val track = MaterialTheme.colorScheme.surfaceVariant

    fun setAt(x: Float, y: Float, width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        var index = ((x / width) * 24).toInt().coerceIn(0, 23)
        if (rtl) index = 23 - index
        val value = (((height - y) / height) * 10f).roundToInt().coerceIn(1, 10)
        if (working[index] != value) working[index] = value
    }

    val editorDescription = stringResource(R.string.energy_editor_hint)
    Column(modifier) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(160.dp)
                .testTag("energy_editor")
                .pointerInput(rtl) {
                    detectTapGestures { pos ->
                        setAt(pos.x, pos.y, size.width.toFloat(), size.height.toFloat())
                        commit(working.toList())
                    }
                }
                .pointerInput(rtl) {
                    detectDragGestures(
                        onDragEnd = { commit(working.toList()) },
                        onDragCancel = { commit(working.toList()) },
                    ) { change, _ ->
                        setAt(change.position.x, change.position.y, size.width.toFloat(), size.height.toFloat())
                    }
                }
                .semantics { contentDescription = editorDescription },
        ) {
            val slot = size.width / 24f
            val barWidth = slot * 0.7f
            for (i in 0 until 24) {
                val visual = if (rtl) 23 - i else i
                val x = visual * slot + (slot - barWidth) / 2f
                drawRoundRect(track, Offset(x, 0f), Size(barWidth, size.height), CornerRadius(6f, 6f))
                val h = size.height * working[i] / 10f
                drawRoundRect(
                    color = lerp(palette.energyLow, palette.energyHigh, (working[i] - 1) / 9f),
                    topLeft = Offset(x, size.height - h),
                    size = Size(barWidth, h),
                    cornerRadius = CornerRadius(6f, 6f),
                )
            }
        }
        // Hour ticks every 6 hours.
        Row(Modifier.fillMaxWidth()) {
            listOf(0, 6, 12, 18).forEach { hour ->
                Text(
                    clock(hour * 60),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        // TalkBack: one adjustable node per hour (swipe up/down to change the value).
        AccessibleHourValues(working = working, onCommit = { commit(working.toList()) })
    }
}

/** 1dp-tall row of semantics nodes so every hour can be adjusted without precise dragging. */
@Composable
private fun AccessibleHourValues(working: MutableList<Int>, onCommit: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(1.dp)) {
        for (i in 0 until 24) {
            val label = stringResource(R.string.energy_bar_cd, clock(i * 60), working[i])
            Canvas(
                Modifier
                    .weight(1f)
                    .height(1.dp)
                    .semantics {
                        contentDescription = label
                        progressBarRangeInfo = ProgressBarRangeInfo(working[i].toFloat(), 1f..10f, steps = 8)
                        setProgress { target ->
                            val v = target.roundToInt().coerceIn(1, 10)
                            working[i] = v
                            onCommit()
                            true
                        }
                    },
            ) {}
        }
    }
}
