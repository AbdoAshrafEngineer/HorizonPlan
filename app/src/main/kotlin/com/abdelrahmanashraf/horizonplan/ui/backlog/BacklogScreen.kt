@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.backlog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.abdelrahmanashraf.horizonplan.ui.common.priorityName
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.ui.common.categoryIcon
import com.abdelrahmanashraf.horizonplan.ui.common.categoryLabel
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.common.formatDate
import com.abdelrahmanashraf.horizonplan.ui.theme.LocalHorizonPalette
import java.time.LocalDate

@Composable
fun BacklogRoute(viewModel: BacklogViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    // Delete removes history too, so it is confirmed first (and can still be undone from the snackbar).
    var confirmDelete by remember { androidx.compose.runtime.mutableStateOf<(() -> Unit)?>(null) }
    confirmDelete?.let { doDelete ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.delete_history_title)) },
            text = { Text(stringResource(R.string.delete_history_text)) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        confirmDelete = null
                        doDelete()
                    },
                    modifier = Modifier.testTag("confirm_delete"),
                ) { Text(stringResource(R.string.delete), color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val resources = androidx.compose.ui.platform.LocalResources.current
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        if (message == BacklogMessage.Deleted) {
            viewModel.messageShown()
            val result = snackbar.showSnackbar(
                resources.getString(R.string.deleted_with_history),
                actionLabel = resources.getString(R.string.voice_undo),
                duration = androidx.compose.material3.SnackbarDuration.Long,
            )
            if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) viewModel.undoDelete()
            return@LaunchedEffect
        }
        snackbar.showSnackbar(
            when (message) {
                BacklogMessage.Replanned -> resources.getString(R.string.replanned)
                is BacklogMessage.Failure -> resources.getString(R.string.error_generic, message.detail)
                BacklogMessage.Deleted -> ""
            },
        )
        viewModel.messageShown()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.backlog_title)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (tab == 0) viewModel.newTask() else viewModel.newGoal() },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(if (tab == 0) R.string.add_task else R.string.add_goal)) },
                modifier = Modifier.testTag("add_item"),
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.tab_tasks)) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, modifier = Modifier.testTag("tab_learning"), text = { Text(stringResource(R.string.tab_learning)) })
            }
            if (state.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (tab == 0) {
                TaskList(state.tasks, state.today, onEdit = viewModel::editTask, onToggle = viewModel::toggleCompleted, onQuickAdd = viewModel::quickAdd)
            } else {
                GoalList(state.goals, state.weekStartEpochDay, onEdit = viewModel::editGoal)
            }
        }
    }

    state.completing?.let { task ->
        com.abdelrahmanashraf.horizonplan.ui.today.HowLongDialog(
            id = task.id, title = task.title, planned = task.remainingMinutes, initialMinutes = task.remainingMinutes,
            onDismiss = viewModel::cancelComplete, onConfirm = viewModel::confirmComplete,
        )
    }
    state.taskDraft?.let { draft ->
        TaskEditorSheet(
            draft = draft,
            today = state.today,
            onChange = viewModel::updateTaskDraft,
            onSave = viewModel::saveTask,
            onDelete = { confirmDelete = { viewModel.deleteTask(draft.id) } },
            onDismiss = viewModel::closeTaskEditor,
        )
    }
    state.goalDraft?.let { draft ->
        GoalEditorSheet(
            draft = draft,
            onChange = viewModel::updateGoalDraft,
            onSave = viewModel::saveGoal,
            onDelete = { confirmDelete = { viewModel.deleteGoal(draft.id) } },
            onDismiss = viewModel::closeGoalEditor,
        )
    }
}

private enum class TaskSection(val title: Int) {
    OVERDUE(R.string.section_overdue),
    TODAY(R.string.section_today),
    WEEK(R.string.section_week),
    LATER(R.string.section_later),
    DONE(R.string.section_done),
}

private fun sectionOf(task: Task, today: LocalDate): TaskSection {
    val days = task.deadlineEpochDay - today.toEpochDay()
    return when {
        task.isCompleted -> TaskSection.DONE
        days < 0 -> TaskSection.OVERDUE
        days == 0L -> TaskSection.TODAY
        days <= 7 -> TaskSection.WEEK
        else -> TaskSection.LATER
    }
}

@Composable
private fun QuickAddField(onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val submit = {
        if (text.isNotBlank()) {
            onAdd(text)
            text = ""
        }
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text(stringResource(R.string.quick_add_hint)) },
        leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
        trailingIcon = {
            if (text.isNotBlank()) {
                IconButton(onClick = submit) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.add)) }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("quick_add"),
    )
}

@Composable
private fun TaskList(
    tasks: List<Task>,
    today: LocalDate,
    onEdit: (Task) -> Unit,
    onToggle: (Task) -> Unit,
    onQuickAdd: (String) -> Unit,
) {
    val locale = currentLocale()
    val palette = LocalHorizonPalette.current
    val grouped = tasks.groupBy { sectionOf(it, today) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
        item { QuickAddField(onQuickAdd) }
        if (tasks.isEmpty()) {
            item { Text(stringResource(R.string.tasks_empty), modifier = Modifier.padding(24.dp)) }
        }
        TaskSection.entries.forEach { section ->
            val sectionTasks = grouped[section].orEmpty()
            if (sectionTasks.isEmpty()) return@forEach
            item(key = "header_${section.name}") {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(if (section == TaskSection.DONE) Modifier.clickable { showDone = !showDone } else Modifier)
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(section.title) + String.format(locale, " (%d)", sectionTasks.size),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (section == TaskSection.OVERDUE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    if (section == TaskSection.DONE) {
                        Icon(if (showDone) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                    }
                }
            }
            if (section == TaskSection.DONE && !showDone) return@forEach
            items(sectionTasks, key = { it.id }) { task ->
                val deadline = LocalDate.ofEpochDay(task.deadlineEpochDay)
                val remaining = if (task.remainingMinutes in 1 until task.durationMinutes) {
                    " · " + stringResource(R.string.task_remaining, durationText(task.remainingMinutes))
                } else ""
                ListItem(
                    modifier = Modifier.clickable { onEdit(task) },
                    leadingContent = {
                        Icon(categoryIcon(task.category), contentDescription = categoryLabel(task.category), tint = palette.of(task.category).content)
                    },
                    headlineContent = {
                        Text(task.title, textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null)
                    },
                    supportingContent = {
                        Text(
                            "${durationText(task.durationMinutes)} · ${priorityName(task.priority)} · " +
                                stringResource(R.string.task_due, formatDate(deadline, locale, "EEE d MMM")) + remaining,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailingContent = {
                        Checkbox(
                            checked = task.isCompleted,
                            onCheckedChange = { onToggle(task) },
                            modifier = Modifier.testTag("task_done_${task.id}"),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun GoalList(goals: List<LearningGoal>, weekStartEpochDay: Long, onEdit: (LearningGoal) -> Unit) {
    if (goals.isEmpty()) {
        Text(stringResource(R.string.goals_empty), modifier = Modifier.padding(24.dp))
        return
    }
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)) {
        items(goals, key = { it.id }) { goal ->
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp).clickable { onEdit(goal) }) {
                Column(Modifier.padding(16.dp)) {
                    Text(goal.skillName, style = MaterialTheme.typography.titleMedium)
                    val done = goal.completedIn(weekStartEpochDay)
                    Text(
                        stringResource(R.string.goal_progress, durationText(done), durationText(goal.weeklyTargetMinutes)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    goal.modules.forEach { module ->
                        Text(
                            String.format(currentLocale(), "%d. ", module.orderIndex + 1) + com.abdelrahmanashraf.horizonplan.ui.common.bidi(module.title) + " — " +
                                stringResource(R.string.goal_module_progress, durationText(module.completedMinutes), durationText(module.totalMinutes)),
                            style = MaterialTheme.typography.bodyMedium,
                            textDecoration = if (module.isComplete) TextDecoration.LineThrough else null,
                        )
                        LinearProgressIndicator(
                            progress = { module.completedMinutes / module.totalMinutes.coerceAtLeast(1).toFloat() },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}
