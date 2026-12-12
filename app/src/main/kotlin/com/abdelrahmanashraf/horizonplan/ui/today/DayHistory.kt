package com.abdelrahmanashraf.horizonplan.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.ui.common.DurationStepper
import com.abdelrahmanashraf.horizonplan.ui.common.TimePickerDialog
import com.abdelrahmanashraf.horizonplan.ui.common.categoryIcon
import com.abdelrahmanashraf.horizonplan.ui.common.categoryLabel
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.durationText

/** "Planned 6h · Did 5h · 83%" for the day on screen (opens Insights on that day) and "Add work done". */
@Composable
internal fun DaySummaryBar(planned: Int, did: Int, canLog: Boolean, onOpenInsights: () -> Unit, onLogWork: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.weight(1f).clickable(onClick = onOpenInsights).testTag("day_summary"),
        ) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Insights, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(
                    stringResource(R.string.day_summary, durationText(planned), durationText(did)) +
                        if (planned > 0) " · ${Math.round(100.0 * did / planned)}%" else "",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        if (canLog) {
            TextButton(onClick = onLogWork, modifier = Modifier.testTag("log_work")) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.log_work), modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
}

/** Fix done work: when it started and how long it really took. */
@Composable
internal fun EditDoneDialog(block: ScheduledBlock, onDismiss: () -> Unit, onSave: (start: Int, minutes: Int) -> Unit) {
    var start by rememberSaveable(block.id) { mutableIntStateOf(block.startMinute) }
    var minutes by rememberSaveable(block.id) { mutableIntStateOf(block.actualMinutes ?: block.durationMinutes) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_done_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(block.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                OutlinedButton(onClick = { pickTime = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.edit_done_start, clock(start)))
                }
                DurationStepper(label = stringResource(R.string.how_long_label), minutes = minutes, onChange = { minutes = it })
                Text(
                    stringResource(R.string.pace_row, durationText(minutes), durationText(block.plannedOrDuration)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(start, minutes) }, modifier = Modifier.testTag("edit_done_save")) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (pickTime) {
        TimePickerDialog(initialMinute = start, onDismiss = { pickTime = false }, onConfirm = { start = it; pickTime = false })
    }
}

/** Work done on this day that was never planned: pick a task or type a new one, then when and how long. */
@Composable
internal fun LogWorkDialog(
    tasks: List<Task>,
    initialStart: Int,
    onDismiss: () -> Unit,
    onSave: (start: Int, minutes: Int, taskId: Long?, title: String, category: Category) -> Unit,
) {
    var taskId by rememberSaveable { mutableStateOf<Long?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(Category.CODE) }
    var start by rememberSaveable { mutableIntStateOf(initialStart) }
    var minutes by rememberSaveable { mutableIntStateOf(60) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    val open = tasks.filter { !it.isCompleted }.take(12)
    val ready = taskId != null || title.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.log_work_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (open.isNotEmpty()) {
                    Text(stringResource(R.string.log_work_pick), style = MaterialTheme.typography.labelLarge)
                    open.forEach { t ->
                        FilterChip(
                            selected = taskId == t.id,
                            onClick = { taskId = if (taskId == t.id) null else t.id; if (taskId != null) title = "" },
                            label = { Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(categoryIcon(t.category), contentDescription = null, modifier = Modifier.size(16.dp)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; if (it.isNotBlank()) taskId = null },
                    label = { Text(stringResource(R.string.log_work_new)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("log_work_title"),
                )
                if (taskId == null && title.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(Category.CODE, Category.STUDY, Category.WRITING, Category.ADMIN, Category.ERRAND).forEach { c ->
                            FilterChip(
                                selected = category == c,
                                onClick = { category = c },
                                label = { Icon(categoryIcon(c), contentDescription = categoryLabel(c), modifier = Modifier.size(16.dp)) },
                            )
                        }
                    }
                }
                OutlinedButton(onClick = { pickTime = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.edit_done_start, clock(start)))
                }
                DurationStepper(label = stringResource(R.string.how_long_label), minutes = minutes, onChange = { minutes = it })
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(start, minutes, taskId, title, category) }, enabled = ready, modifier = Modifier.testTag("log_work_save")) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (pickTime) {
        TimePickerDialog(initialMinute = start, onDismiss = { pickTime = false }, onConfirm = { start = it; pickTime = false })
    }
}
