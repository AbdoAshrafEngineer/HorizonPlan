package com.abdelrahmanashraf.horizonplan.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.PlanningStyle
import com.abdelrahmanashraf.horizonplan.domain.model.SolverWeights
import com.abdelrahmanashraf.horizonplan.domain.model.WeightKey
import com.abdelrahmanashraf.horizonplan.domain.model.WeightLevel
import com.abdelrahmanashraf.horizonplan.domain.model.Weights
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.SegmentedChoice

/** One-tap planning styles, plus plain-language fine tuning (Off … Max) for each preference. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeightsEditor(
    weights: SolverWeights,
    onChange: (SolverWeights) -> Unit,
    onReset: () -> Unit,
    showDetails: Boolean,
) {
    val current = Weights.style(weights)
    Card(Modifier.fillMaxWidth(), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.style_hint), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PlanningStyle.entries.forEach { style ->
                    FilterChip(
                        selected = current == style,
                        onClick = { onChange(style.weights()) },
                        label = { Text(styleName(style)) },
                    )
                }
                if (current == null) FilterChip(selected = true, onClick = {}, label = { Text(stringResource(R.string.style_custom)) })
            }
            current?.let {
                Text(styleDescription(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            if (showDetails) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(stringResource(R.string.fine_tune_title), style = MaterialTheme.typography.titleSmall)
                WeightKey.entries.forEach { key ->
                    val (title, hint) = keyText(key)
                    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SegmentedChoice(
                            options = WeightLevel.entries.toList(),
                            selected = Weights.level(weights, key),
                            label = { levelName(it) },
                            onSelect = { onChange(Weights.with(weights, key, it)) },
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                OutlinedButton(onClick = onReset) { FitText(stringResource(R.string.reset_defaults)) }
            }
        }
    }
}

@Composable
private fun styleName(s: PlanningStyle) = stringResource(
    when (s) {
        PlanningStyle.BALANCED -> R.string.style_balanced
        PlanningStyle.DEADLINES -> R.string.style_deadlines
        PlanningStyle.LEARNING -> R.string.style_learning
        PlanningStyle.CALM -> R.string.style_calm
        PlanningStyle.DEEP_FOCUS -> R.string.style_focus
    },
)

@Composable
private fun styleDescription(s: PlanningStyle) = stringResource(
    when (s) {
        PlanningStyle.BALANCED -> R.string.style_balanced_desc
        PlanningStyle.DEADLINES -> R.string.style_deadlines_desc
        PlanningStyle.LEARNING -> R.string.style_learning_desc
        PlanningStyle.CALM -> R.string.style_calm_desc
        PlanningStyle.DEEP_FOCUS -> R.string.style_focus_desc
    },
)

@Composable
private fun levelName(l: WeightLevel) = stringResource(
    when (l) {
        WeightLevel.OFF -> R.string.level_off
        WeightLevel.LOW -> R.string.level_low
        WeightLevel.NORMAL -> R.string.level_normal
        WeightLevel.HIGH -> R.string.level_high
        WeightLevel.MAX -> R.string.level_max
    },
)

private fun keyText(k: WeightKey): Pair<Int, Int> = when (k) {
    WeightKey.PRIORITY -> R.string.weight_priority to R.string.weight_priority_hint
    WeightKey.URGENCY -> R.string.weight_urgency to R.string.weight_urgency_hint
    WeightKey.LEARNING -> R.string.weight_learning to R.string.weight_learning_hint
    WeightKey.EVEN_WEEK -> R.string.weight_variance to R.string.weight_variance_hint
    WeightKey.ENERGY -> R.string.weight_energy to R.string.weight_energy_hint
    WeightKey.FOCUS -> R.string.weight_context to R.string.weight_context_hint
    WeightKey.STABILITY -> R.string.weight_stability to R.string.weight_stability_hint
}
