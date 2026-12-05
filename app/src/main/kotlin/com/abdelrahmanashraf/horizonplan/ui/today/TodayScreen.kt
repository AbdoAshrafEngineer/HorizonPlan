@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.planning.QuickOption
import com.abdelrahmanashraf.horizonplan.ui.common.TimePickerDialog
import com.abdelrahmanashraf.horizonplan.ui.common.categoryIcon
import com.abdelrahmanashraf.horizonplan.ui.common.categoryLabel
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.common.formatDate

@Composable
fun TodayRoute(viewModel: TodayViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TodayScreen(
        state = state,
        actions = TodayActions(
            onReoptimize = viewModel::reoptimize,
            onQuickWindow = viewModel::openQuickWindow,
            onBlockClick = { viewModel.selectBlock(it.id) },
            onDismissBlock = { viewModel.selectBlock(null) },
            onComplete = { viewModel.complete(it.id) },
            onTogglePin = viewModel::togglePin,
            onShift = viewModel::shift,
            onSetStart = viewModel::setStart,
            onQuickMinutes = viewModel::setQuickMinutes,
            onApplyQuick = viewModel::applyQuick,
            onCloseQuick = viewModel::closeQuickWindow,
            onMessageShown = viewModel::messageShown,
        ),
    )
}

/** All callbacks of the stateless screen (keeps the signature small and testable). */
data class TodayActions(
    val onReoptimize: () -> Unit = {},
    val onQuickWindow: () -> Unit = {},
    val onBlockClick: (ScheduledBlock) -> Unit = {},
    val onDismissBlock: () -> Unit = {},
    val onComplete: (ScheduledBlock) -> Unit = {},
    val onTogglePin: (ScheduledBlock) -> Unit = {},
    val onShift: (ScheduledBlock, Int) -> Unit = { _, _ -> },
    val onSetStart: (ScheduledBlock, Int) -> Unit = { _, _ -> },
    val onQuickMinutes: (Int) -> Unit = {},
    val onApplyQuick: (QuickOption) -> Unit = {},
    val onCloseQuick: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
)

@Composable
fun TodayScreen(state: TodayUiState, actions: TodayActions) {
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val text = when (message) {
            is TodayMessage.Reoptimized -> if (message.deferredCount > 0) {
                context.getString(R.string.reopt_result_deferred, message.deferredCount)
            } else {
                context.getString(R.string.reopt_result, message.millis.toInt())
            }
            is TodayMessage.Failure -> context.getString(R.string.error_generic, message.detail)
        }
        snackbar.showSnackbar(text)
        actions.onMessageShown()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.today_title))
                        Text(
                            formatDate(state.date, currentLocale(), "EEEE d MMMM"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = actions.onQuickWindow, modifier = Modifier.testTag("quick_window")) {
                        Icon(Icons.Outlined.Bolt, contentDescription = stringResource(R.string.quick_window_cd))
                    }
                    FilledTonalButton(
                        onClick = actions.onReoptimize,
                        enabled = !state.isBusy,
                        modifier = Modifier.padding(end = 8.dp).testTag("reoptimize"),
                    ) {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(stringResource(R.string.reoptimize_today))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.isBusy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                Spacer(Modifier.height(4.dp))
            }
            if (state.blocks.none { it.type != BlockType.BREAK }) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(stringResource(R.string.today_empty), modifier = Modifier.padding(16.dp))
                }
            }
            DayTimeline(
                blocks = state.blocks,
                anchors = state.anchors,
                energy = state.energy,
                nowMinute = state.nowMinute,
                onBlockClick = actions.onBlockClick,
                modifier = Modifier.weight(1f),
            )
        }
    }

    state.selectedBlock?.let { block ->
        BlockActionsSheet(block = block, actions = actions)
    }
    state.quick?.let { quick ->
        QuickWindowSheet(quick = quick, actions = actions)
    }
}

@Composable
private fun BlockActionsSheet(block: ScheduledBlock, actions: TodayActions) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pickTime by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = actions.onDismissBlock, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(
                if (block.type == BlockType.BREAK) stringResource(R.string.block_break) else block.title,
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                stringResource(R.string.time_range, clock(block.startMinute), clock(block.endMinute)) +
                    " · " + durationText(block.durationMinutes) +
                    if (block.type != BlockType.BREAK) " · " + categoryLabel(block.category) else "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
            val actionable = block.status == BlockStatus.PLANNED
            if (actionable && block.type != BlockType.BREAK) {
                Button(onClick = { actions.onComplete(block) }, modifier = Modifier.fillMaxWidth().testTag("mark_done")) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.block_mark_done))
                }
            }
            if (actionable) {
                OutlinedButton(onClick = { actions.onTogglePin(block) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Icon(if (block.isPinned) Icons.Outlined.LockOpen else Icons.Outlined.PushPin, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(if (block.isPinned) R.string.block_unpin else R.string.block_pin))
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { actions.onShift(block, -15) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.block_earlier))
                    }
                    OutlinedButton(onClick = { actions.onShift(block, 15) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.block_later))
                    }
                }
                OutlinedButton(onClick = { pickTime = true }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Icon(Icons.Outlined.Schedule, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.block_set_time))
                }
            }
        }
    }
    if (pickTime) {
        TimePickerDialog(
            initialMinute = block.startMinute,
            onDismiss = { pickTime = false },
            onConfirm = {
                pickTime = false
                actions.onSetStart(block, it)
            },
        )
    }
}

@Composable
private fun QuickWindowSheet(quick: QuickWindowState, actions: TodayActions) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = actions.onCloseQuick, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(stringResource(R.string.quick_window_title), style = MaterialTheme.typography.titleLarge)
            QuickPresets(selected = quick.minutes, onSelect = actions.onQuickMinutes)
            when {
                quick.loading -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(24.dp))
                quick.options.isEmpty() -> Text(
                    stringResource(R.string.quick_window_empty),
                    modifier = Modifier.padding(vertical = 24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyColumn {
                    items(quick.options, key = { it.key }) { option ->
                        ListItem(
                            leadingContent = { Icon(categoryIcon(option.category), contentDescription = null) },
                            headlineContent = { Text(option.title, maxLines = 2) },
                            supportingContent = { Text(durationText(option.minutes) + " · " + categoryLabel(option.category)) },
                            trailingContent = {
                                Button(onClick = { actions.onApplyQuick(option) }) { Text(stringResource(R.string.quick_window_start)) }
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickPresets(selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(vertical = 12.dp),
    ) {
        TodayViewModel.QUICK_PRESETS.forEach { minutes ->
            FilterChip(
                selected = minutes == selected,
                onClick = { onSelect(minutes) },
                label = { Text(durationText(minutes)) },
            )
        }
    }
}
