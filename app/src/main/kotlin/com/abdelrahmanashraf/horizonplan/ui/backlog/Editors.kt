@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.backlog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.planning.TaskChunker
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.DatePickerSheet
import com.abdelrahmanashraf.horizonplan.ui.common.SegmentedChoice
import com.abdelrahmanashraf.horizonplan.ui.common.Stepper
import com.abdelrahmanashraf.horizonplan.ui.common.TimePickerDialog
import com.abdelrahmanashraf.horizonplan.ui.common.categoryIcon
import com.abdelrahmanashraf.horizonplan.ui.common.categoryLabel
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.common.formatDate
import com.abdelrahmanashraf.horizonplan.ui.common.loadLabel
import com.abdelrahmanashraf.horizonplan.ui.common.priorityName
import java.time.LocalDate

@Composable
private fun FieldLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaskEditorSheet(
    draft: TaskDraft,
    today: LocalDate,
    onChange: ((TaskDraft) -> TaskDraft) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pickDeadline by rememberSaveable { mutableStateOf(false) }
    var pickPinDate by rememberSaveable { mutableStateOf(false) }
    var pickPinTime by rememberSaveable { mutableStateOf(false) }
    val locale = currentLocale()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            OutlinedTextField(
                value = draft.title,
                onValueChange = { v -> onChange { it.copy(title = v) } },
                label = { Text(stringResource(R.string.task_title_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().testTag("task_title"),
            )
            draft.voiceNote?.takeIf { it.isNotBlank() }?.let { said ->
                Text(
                    stringResource(R.string.voice_you_said, said),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp).testTag("task_voice_note"),
                )
            }

            FieldLabel(stringResource(R.string.task_duration))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BacklogViewModel.DURATION_PRESETS.forEach { minutes ->
                    FilterChip(
                        selected = draft.durationMinutes == minutes,
                        onClick = { onChange { it.copy(durationMinutes = minutes) } },
                        label = { Text(durationText(minutes)) },
                    )
                }
            }
            Stepper(
                valueText = durationText(draft.durationMinutes),
                onDecrease = { onChange { it.copy(durationMinutes = (it.durationMinutes - 15).coerceAtLeast(15)) } },
                onIncrease = { onChange { it.copy(durationMinutes = (it.durationMinutes + 15).coerceAtMost(12 * 60)) } },
                canDecrease = draft.durationMinutes > 15,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (draft.durationMinutes > TaskChunker.MAX_CHUNK) {
                Text(
                    stringResource(R.string.task_split_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            FieldLabel(stringResource(R.string.task_priority) + ": " + priorityName(draft.priority))
            SegmentedChoice(options = (1..5).toList(), selected = draft.priority, label = { it.toLocaleString() }, onSelect = { p ->
                onChange { it.copy(priority = p) }
            })

            FieldLabel(stringResource(R.string.task_load))
            SegmentedChoice(options = listOf(1, 2, 3), selected = draft.load, label = { loadLabel(it) }, onSelect = { l ->
                onChange { it.copy(load = l) }
            })

            FieldLabel(stringResource(R.string.task_category))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Category.taskCategories.forEach { category ->
                    FilterChip(
                        selected = draft.category == category,
                        onClick = { onChange { it.copy(category = category) } },
                        leadingIcon = { Icon(categoryIcon(category), contentDescription = null) },
                        label = { Text(categoryLabel(category)) },
                    )
                }
            }

            FieldLabel(stringResource(R.string.task_deadline) + ": " + formatDate(draft.deadline, locale, "EEEE d MMMM"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    R.string.deadline_today to today,
                    R.string.deadline_tomorrow to today.plusDays(1),
                    R.string.deadline_week to today.plusDays(7),
                ).forEach { (label, date) ->
                    FilterChip(
                        selected = draft.deadline == date,
                        onClick = { onChange { it.copy(deadline = date) } },
                        label = { Text(stringResource(label)) },
                    )
                }
                AssistChip(
                    onClick = { pickDeadline = true },
                    leadingIcon = { Icon(Icons.Outlined.CalendarMonth, contentDescription = null) },
                    label = { Text(stringResource(R.string.deadline_pick)) },
                )
            }

            if (!draft.pinned) {
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(stringResource(R.string.task_allow_split), style = MaterialTheme.typography.labelLarge)
                        Text(
                            stringResource(R.string.task_allow_split_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = draft.allowSplit,
                        onCheckedChange = { v -> onChange { it.copy(allowSplit = v) } },
                        modifier = Modifier.testTag("task_allow_split"),
                    )
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.task_pin), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Switch(checked = draft.pinned, onCheckedChange = { v -> onChange { it.copy(pinned = v) } })
            }
            if (draft.pinned) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = { pickPinDate = true },
                        leadingIcon = { Icon(Icons.Outlined.CalendarMonth, contentDescription = stringResource(R.string.task_pin_day)) },
                        label = { Text(formatDate(draft.pinDate, locale)) },
                    )
                    AssistChip(
                        onClick = { pickPinTime = true },
                        leadingIcon = { Icon(Icons.Outlined.Schedule, contentDescription = stringResource(R.string.task_pin_time)) },
                        label = { Text(clock(draft.pinMinute)) },
                    )
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draft.id != 0L) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { FitText(stringResource(R.string.cancel)) }
                Button(onClick = onSave, enabled = draft.isValid, modifier = Modifier.testTag("save_task")) {
                    FitText(stringResource(R.string.save))
                }
            }
        }
    }

    if (pickDeadline) {
        DatePickerSheet(initial = draft.deadline, onDismiss = { pickDeadline = false }) { date ->
            pickDeadline = false
            onChange { it.copy(deadline = if (date.isBefore(today)) today else date) }
        }
    }
    if (pickPinDate) {
        DatePickerSheet(initial = draft.pinDate, onDismiss = { pickPinDate = false }) { date ->
            pickPinDate = false
            onChange { it.copy(pinDate = date) }
        }
    }
    if (pickPinTime) {
        TimePickerDialog(initialMinute = draft.pinMinute, onDismiss = { pickPinTime = false }) { minute ->
            pickPinTime = false
            onChange { it.copy(pinMinute = minute) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalEditorSheet(
    draft: GoalDraft,
    onChange: ((GoalDraft) -> GoalDraft) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            OutlinedTextField(
                value = draft.skillName,
                onValueChange = { v -> onChange { it.copy(skillName = v) } },
                label = { Text(stringResource(R.string.goal_name_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("goal_name"),
            )

            FieldLabel(stringResource(R.string.goal_weekly_target))
            Stepper(
                valueText = durationText(draft.weeklyTargetMinutes),
                onDecrease = { onChange { it.copy(weeklyTargetMinutes = (it.weeklyTargetMinutes - 30).coerceAtLeast(30)) } },
                onIncrease = { onChange { it.copy(weeklyTargetMinutes = (it.weeklyTargetMinutes + 30).coerceAtMost(40 * 60)) } },
                canDecrease = draft.weeklyTargetMinutes > 30,
            )

            FieldLabel(stringResource(R.string.goal_session_length))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BacklogViewModel.SESSION_PRESETS.forEach { minutes ->
                    FilterChip(
                        selected = draft.sessionMinutes == minutes,
                        onClick = { onChange { it.copy(sessionMinutes = minutes) } },
                        label = { Text(durationText(minutes)) },
                    )
                }
            }

            FieldLabel(stringResource(R.string.task_priority) + ": " + priorityName(draft.priority))
            SegmentedChoice(options = (1..5).toList(), selected = draft.priority, label = { it.toLocaleString() }, onSelect = { p ->
                onChange { it.copy(priority = p) }
            })
            FieldLabel(stringResource(R.string.task_load))
            SegmentedChoice(options = listOf(1, 2, 3), selected = draft.load, label = { loadLabel(it) }, onSelect = { l ->
                onChange { it.copy(load = l) }
            })

            FieldLabel(stringResource(R.string.goal_modules))
            draft.modules.forEachIndexed { index, module ->
                ModuleRow(
                    index = index,
                    module = module,
                    onChange = { updated -> onChange { g -> g.copy(modules = g.modules.toMutableList().also { it[index] = updated }) } },
                    onRemove = { onChange { g -> g.copy(modules = g.modules.filterIndexed { i, _ -> i != index }) } },
                    canRemove = draft.modules.size > 1,
                )
            }
            TextButton(onClick = { onChange { it.copy(modules = it.modules + ModuleDraft()) } }) {
                FitText(stringResource(R.string.goal_add_module))
            }

            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (draft.id != 0L) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { FitText(stringResource(R.string.cancel)) }
                Button(onClick = onSave, enabled = draft.isValid, modifier = Modifier.testTag("save_goal")) {
                    FitText(stringResource(R.string.save))
                }
            }
        }
    }
}

@Composable
private fun ModuleRow(
    index: Int,
    module: ModuleDraft,
    onChange: (ModuleDraft) -> Unit,
    onRemove: () -> Unit,
    canRemove: Boolean,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = module.title,
                onValueChange = { onChange(module.copy(title = it)) },
                label = { Text("${(index + 1).toLocaleString()}. " + stringResource(R.string.goal_module_title_hint)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRemove, enabled = canRemove) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.goal_module_remove_cd))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Text(stringResource(R.string.goal_module_minutes), style = MaterialTheme.typography.labelMedium)
            Stepper(
                valueText = durationText(module.totalMinutes),
                onDecrease = { onChange(module.copy(totalMinutes = (module.totalMinutes - 15).coerceAtLeast(15))) },
                onIncrease = { onChange(module.copy(totalMinutes = module.totalMinutes + 15)) },
                canDecrease = module.totalMinutes > 15,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        if (index > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = module.requiresPrevious, onCheckedChange = { onChange(module.copy(requiresPrevious = it)) })
                Text(stringResource(R.string.goal_module_requires_previous), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Formats with the locale's digits (Arabic-Indic for ar). */
@Composable
private fun Int.toLocaleString(): String = java.text.NumberFormat.getIntegerInstance(currentLocale()).format(this)
