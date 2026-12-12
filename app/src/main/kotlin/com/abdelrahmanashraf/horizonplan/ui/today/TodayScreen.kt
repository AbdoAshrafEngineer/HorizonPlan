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
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.foundation.clickable
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Surface
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.background
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.planning.QuickOption
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.TimePickerDialog
import com.abdelrahmanashraf.horizonplan.ui.common.categoryIcon
import com.abdelrahmanashraf.horizonplan.ui.common.categoryLabel
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.common.formatDate
import com.abdelrahmanashraf.horizonplan.ui.theme.LocalHorizonPalette

@Composable
fun TodayRoute(onOpenInsights: () -> Unit = {}, viewModel: TodayViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    // Re-read phone usage whenever Today comes back (e.g. after granting usage access).
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        viewModel.refreshPhone()
        onPauseOrDispose { }
    }
    // Late or missed work: ask how long it really took (prefilled) before marking it done.
    var asking by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<ScheduledBlock?>(null) }
    asking?.let { block ->
        HowLongDialog(
            block = block,
            initialMinutes = com.abdelrahmanashraf.horizonplan.domain.planning.ActualTime.prefill(block, state.today.toEpochDay(), state.nowMinute),
            onDismiss = { asking = null },
            onConfirm = { minutes ->
                asking = null
                viewModel.complete(block.id, minutes)
            },
        )
    }
    // Fix done work, or add work done that was never planned.
    var editing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<ScheduledBlock?>(null) }
    editing?.let { block ->
        EditDoneDialog(block, onDismiss = { editing = null }, onSave = { start, minutes ->
            editing = null
            viewModel.editDone(block.id, start, minutes)
        })
    }
    var logging by rememberSaveable { mutableStateOf(false) }
    if (logging) {
        val tasks by viewModel.taskChoices.collectAsStateWithLifecycle()
        LogWorkDialog(
            tasks = tasks,
            initialStart = if (state.isToday) ((state.nowMinute - 60).coerceAtLeast(0) / 5) * 5 else 9 * 60,
            onDismiss = { logging = false },
            onSave = { start, minutes, taskId, title, category ->
                logging = false
                viewModel.logWork(start, minutes, taskId, title, category)
            },
        )
    }
    TodayScreen(
        state = state,
        actions = TodayActions(
            onPickDay = viewModel::showDay,
            onUndoDone = { viewModel.undoDone(it.id) },
            onDeleteBlock = { viewModel.deleteBlock(it.id) },
            onEditDone = { block ->
                viewModel.selectBlock(null)
                editing = block
            },
            onLogWork = { logging = true },
            onOpenDayInsights = { day ->
                com.abdelrahmanashraf.horizonplan.ui.insights.InsightsDayRequest.day = day
                onOpenInsights()
            },
            onReoptimize = viewModel::reoptimize,
            onPlanWeek = viewModel::planWeek,
            onQuickWindow = viewModel::openQuickWindow,
            onBlockClick = { viewModel.selectBlock(it.id) },
            onDismissBlock = { viewModel.selectBlock(null) },
            onComplete = { block ->
                if (com.abdelrahmanashraf.horizonplan.domain.planning.ActualTime.askOnDone(block, state.today.toEpochDay(), state.nowMinute)) {
                    viewModel.selectBlock(null)
                    asking = block
                } else {
                    viewModel.complete(block.id)
                }
            },
            onStartNow = viewModel::startNow,
            onTogglePin = viewModel::togglePin,
            onShift = viewModel::shift,
            onSetStart = viewModel::setStart,
            onQuickMinutes = viewModel::setQuickMinutes,
            onApplyQuick = viewModel::applyQuick,
            onCloseQuick = viewModel::closeQuickWindow,
            onMessageShown = viewModel::messageShown,
            onOpenInsights = onOpenInsights,
            onAllowUsageAccess = { com.abdelrahmanashraf.horizonplan.ui.common.openUsageAccessSettings(context) },
        ),
    )
}

/** "How long did it take?": the real time for late or missed work, prefilled, with the plan shown for comparison. */
@Composable
internal fun HowLongDialog(block: ScheduledBlock, initialMinutes: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var minutes by androidx.compose.runtime.saveable.rememberSaveable(block.id) {
        androidx.compose.runtime.mutableIntStateOf(initialMinutes.coerceIn(5, 16 * 60))
    }
    val planned = block.plannedOrDuration
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.how_long_title)) },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(block.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                com.abdelrahmanashraf.horizonplan.ui.common.DurationStepper(
                    label = stringResource(R.string.how_long_label),
                    minutes = minutes,
                    onChange = { minutes = it },
                    modifier = Modifier.testTag("how_long_minutes"),
                )
                val diff = minutes - planned
                Text(
                    when {
                        diff > 0 -> stringResource(R.string.how_long_over, durationText(planned), durationText(diff))
                        diff < 0 -> stringResource(R.string.how_long_under, durationText(planned), durationText(-diff))
                        else -> stringResource(R.string.how_long_same, durationText(planned))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (diff > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onConfirm(minutes) }, modifier = Modifier.testTag("how_long_done")) {
                Text(stringResource(R.string.block_mark_done))
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

/** All callbacks of the stateless screen (keeps the signature small and testable). */
data class TodayActions(
    val onReoptimize: () -> Unit = {},
    val onPlanWeek: () -> Unit = {},
    val onQuickWindow: () -> Unit = {},
    val onBlockClick: (ScheduledBlock) -> Unit = {},
    val onDismissBlock: () -> Unit = {},
    val onComplete: (ScheduledBlock) -> Unit = {},
    val onStartNow: (ScheduledBlock) -> Unit = {},
    val onTogglePin: (ScheduledBlock) -> Unit = {},
    val onShift: (ScheduledBlock, Int) -> Unit = { _, _ -> },
    val onSetStart: (ScheduledBlock, Int) -> Unit = { _, _ -> },
    val onQuickMinutes: (Int) -> Unit = {},
    val onApplyQuick: (QuickOption) -> Unit = {},
    val onCloseQuick: () -> Unit = {},
    val onMessageShown: () -> Unit = {},
    val onOpenInsights: () -> Unit = {},
    val onAllowUsageAccess: () -> Unit = {},
    val onPickDay: (java.time.LocalDate) -> Unit = {},
    val onUndoDone: (ScheduledBlock) -> Unit = {},
    val onDeleteBlock: (ScheduledBlock) -> Unit = {},
    val onEditDone: (ScheduledBlock) -> Unit = {},
    val onLogWork: () -> Unit = {},
    val onOpenDayInsights: (java.time.LocalDate) -> Unit = {},
)

/** Derived, read-only view of today used by the header card. */
private data class DayFocus(
    val current: ScheduledBlock?,
    val next: ScheduledBlock?,
    val doneMinutes: Int,
    val totalMinutes: Int,
)

private fun focusOf(state: TodayUiState): DayFocus {
    val work = state.blocks.filter { it.type != BlockType.BREAK && it.status != BlockStatus.MISSED }
    val planned = work.filter { it.status == BlockStatus.PLANNED }.sortedBy { it.startMinute }
    return DayFocus(
        current = planned.firstOrNull { it.startMinute <= state.nowMinute && state.nowMinute < it.endMinute },
        next = planned.firstOrNull { it.startMinute >= state.nowMinute },
        doneMinutes = work.filter { it.status == BlockStatus.DONE }.sumOf { it.durationMinutes },
        totalMinutes = work.sumOf { it.durationMinutes },
    )
}

@Composable
fun TodayScreen(
    state: TodayUiState,
    actions: TodayActions,
    /** Hold-to-talk mic (kept as a slot so the screen stays testable without Hilt). */
    voiceButton: @Composable () -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    val resources = androidx.compose.ui.platform.LocalResources.current
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val text = when (message) {
            is TodayMessage.Reoptimized -> if (message.deferredCount > 0) {
                resources.getString(R.string.reopt_result_deferred, message.deferredCount)
            } else {
                resources.getString(R.string.reopt_result, message.millis.toInt())
            }
            is TodayMessage.Failure -> resources.getString(R.string.error_generic, message.detail)
        }
        snackbar.showSnackbar(text)
        actions.onMessageShown()
    }
    val hasWork = state.blocks.any { it.type != BlockType.BREAK }
    val focus = focusOf(state)
    var pickDay by rememberSaveable { mutableStateOf(false) }
    if (pickDay) {
        com.abdelrahmanashraf.horizonplan.ui.common.DatePickerSheet(
            initial = state.date,
            latest = state.today.plusDays(com.abdelrahmanashraf.horizonplan.domain.planning.HORIZON_DAYS - 1L),
            onDismiss = { pickDay = false },
            onConfirm = {
                pickDay = false
                actions.onPickDay(it)
            },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                // Tap the date to open any day: past days to review and fix, the planned days ahead to adjust.
                title = {
                    Column(
                        Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClickLabel = stringResource(R.string.pick_day)) { pickDay = true }
                            .padding(end = 8.dp)
                            .testTag("pick_day"),
                    ) {
                        Text(if (state.isToday) stringResource(R.string.today_title) else formatDate(state.date, currentLocale(), "EEEE"))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                formatDate(state.date, currentLocale(), if (state.isToday) "EEEE d MMMM" else "d MMMM yyyy"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Icon(
                                Icons.Outlined.ArrowDropDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                actions = {
                    if (!state.isToday) {
                        TextButton(onClick = { actions.onPickDay(state.today) }, modifier = Modifier.testTag("back_to_today")) {
                            Text(stringResource(R.string.back_to_today))
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                voiceButton()
                if (hasWork && state.isToday) {
                    SmallFloatingActionButton(onClick = actions.onQuickWindow, modifier = Modifier.testTag("quick_window")) {
                        Icon(Icons.Outlined.Bolt, contentDescription = stringResource(R.string.quick_window_cd))
                    }
                    ExtendedFloatingActionButton(
                        onClick = { if (!state.isBusy) actions.onReoptimize() },
                        icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
                        text = { Text(stringResource(if (state.isBusy) R.string.optimizing else R.string.reoptimize_today)) },
                        modifier = Modifier.testTag("reoptimize"),
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (hasWork || !state.isToday) {
                DaySummaryBar(
                    planned = state.plannedMinutes,
                    did = state.didMinutes,
                    canLog = !state.date.isAfter(state.today),
                    onOpenInsights = { actions.onOpenDayInsights(state.date) },
                    onLogWork = actions.onLogWork,
                )
            }
            if (!hasWork && state.isToday) {
                EmptyToday(isBusy = state.isBusy, onPlanWeek = actions.onPlanWeek)
            } else if (!hasWork) {
                Text(
                    stringResource(if (state.isPast) R.string.day_empty_past else R.string.day_empty_future),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(32.dp).fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            } else {
                if (state.isToday) FocusCard(
                    focus = focus,
                    energyNow = state.energy.getOrElse(state.nowMinute / 60) { 5 },
                    onComplete = actions.onComplete,
                    onStartNow = actions.onStartNow,
                    onOpen = actions.onBlockClick,
                    onQuickWindow = actions.onQuickWindow,
                )
                state.phone?.let { phone -> PhoneTodayCard(phone, actions) }
                androidx.compose.runtime.key(state.date) {
                    DayTimeline(
                        phoneLane = state.phone?.lane.orEmpty(),
                        blocks = state.blocks,
                        anchors = state.anchors,
                        energy = state.energy,
                        nowMinute = state.nowMinute,
                        showNow = state.isToday,
                        onBlockClick = actions.onBlockClick,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    state.selectedBlock?.let { block ->
        BlockActionsSheet(block = block, nowMinute = if (state.isToday) state.nowMinute else if (state.isPast) 24 * 60 else 0, canStartNow = state.isToday, actions = actions)
    }
    state.quick?.let { quick -> QuickWindowSheet(quick = quick, actions = actions) }
}

@Composable
private fun EmptyToday(isBusy: Boolean, onPlanWeek: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Outlined.EventAvailable, contentDescription = null, modifier = Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.today_empty), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onPlanWeek, enabled = !isBusy, modifier = Modifier.testTag("plan_from_today")) {
            Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.plan_my_week))
        }
    }
}

/** "What should I do now?": current or next block with one-tap actions, plus today's progress. */
@Composable
private fun FocusCard(
    focus: DayFocus,
    energyNow: Int,
    onComplete: (ScheduledBlock) -> Unit,
    onStartNow: (ScheduledBlock) -> Unit,
    onOpen: (ScheduledBlock) -> Unit,
    onQuickWindow: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val block = focus.current ?: focus.next
    val palette = LocalHorizonPalette.current
    val colors = block?.let { palette.of(it.category) }
    val heroButton = ButtonDefaults.buttonColors(
        containerColor = androidx.compose.ui.graphics.Color.White,
        contentColor = MaterialTheme.colorScheme.primary,
    )
    val heroTonal = ButtonDefaults.filledTonalButtonColors(
        containerColor = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.2f),
        contentColor = androidx.compose.ui.graphics.Color.White,
    )
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = androidx.compose.ui.graphics.Color.White,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("focus_card"),
    ) {
        Column(
            Modifier
                .background(androidx.compose.ui.graphics.Brush.linearGradient(com.abdelrahmanashraf.horizonplan.ui.theme.BrandGradient))
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (focus.current != null) R.string.today_in_progress else R.string.today_next_up),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                Text(stringResource(R.string.today_energy_now, energyNow), style = MaterialTheme.typography.labelMedium)
            }
            if (block == null) {
                Text(
                    stringResource(R.string.today_nothing_left),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                FilledTonalButton(colors = heroTonal, onClick = onQuickWindow) {
                    Icon(Icons.Outlined.Bolt, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    FitText(stringResource(R.string.today_free_time))
                }
            } else {
                val whenText = if (focus.current != null) {
                    stringResource(R.string.today_until, clock(block.endMinute))
                } else {
                    stringResource(R.string.today_starts_at, clock(block.startMinute))
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = MaterialTheme.shapes.small, color = colors!!.accent.copy(alpha = 0.95f), contentColor = androidx.compose.ui.graphics.Color.White) {
                        Icon(categoryIcon(block.category), contentDescription = null, modifier = Modifier.padding(8.dp).size(24.dp))
                    }
                    Spacer(Modifier.size(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(block.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(durationText(block.durationMinutes) + " · " + whenText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        colors = heroButton,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onComplete(block)
                        },
                        modifier = Modifier.weight(1f).testTag("focus_done"),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null)
                        Spacer(Modifier.size(6.dp))
                        FitText(stringResource(R.string.block_mark_done))
                    }
                    if (focus.current == null) {
                        FilledTonalButton(colors = heroTonal, onClick = { onStartNow(block) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                            Spacer(Modifier.size(6.dp))
                            FitText(stringResource(R.string.quick_window_start))
                        }
                    } else {
                        FilledTonalButton(colors = heroTonal, onClick = { onOpen(block) }, modifier = Modifier.weight(1f)) {
                            FitText(stringResource(R.string.edit))
                        }
                    }
                }
            }
            if (focus.totalMinutes > 0) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { focus.doneMinutes / focus.totalMinutes.toFloat() },
                    color = androidx.compose.ui.graphics.Color.White,
                    trackColor = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.25f),
                    strokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
                    modifier = Modifier.fillMaxWidth().height(8.dp),
                )
                Text(
                    stringResource(R.string.today_progress, durationText(focus.doneMinutes), durationText(focus.totalMinutes)),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun BlockActionsSheet(block: ScheduledBlock, nowMinute: Int, canStartNow: Boolean, actions: TodayActions) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pickTime by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = actions.onDismissBlock, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding()) {
            Text(
                if (block.type == BlockType.BREAK) stringResource(R.string.block_break) else block.title,
                style = MaterialTheme.typography.titleLarge,
            )
            val category = if (block.type != BlockType.BREAK) " · " + categoryLabel(block.category) else ""
            Text(
                stringResource(R.string.time_range, clock(block.startMinute), clock(block.endMinute)) +
                    " · " + durationText(block.durationMinutes) + category,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
            val actionable = block.status == BlockStatus.PLANNED
            // Missed blocks can still be marked done: the app may have marked them missed (time passed, or the
            // phone was in use) while the user actually did the work.
            if (block.status == BlockStatus.MISSED && block.type != BlockType.BREAK) {
                Text(
                    stringResource(R.string.block_missed_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Button(onClick = { actions.onComplete(block) }, modifier = Modifier.fillMaxWidth().testTag("mark_done")) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.block_did_it_anyway))
                }
            }
            if (actionable && block.type != BlockType.BREAK) {
                Button(onClick = { actions.onComplete(block) }, modifier = Modifier.fillMaxWidth().testTag("mark_done")) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.block_mark_done))
                }
                if (canStartNow && block.startMinute > nowMinute) {
                    FilledTonalButton(onClick = { actions.onStartNow(block) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.quick_window_start))
                    }
                }
            }
            // Done work: fix its time, undo it, or remove it.
            if (block.status == BlockStatus.DONE && block.type != BlockType.BREAK) {
                block.actualMinutes?.let { real ->
                    Text(
                        stringResource(R.string.pace_row, durationText(real), durationText(block.plannedOrDuration)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 12.dp),
                    )
                }
                Button(onClick = { actions.onEditDone(block) }, modifier = Modifier.fillMaxWidth().testTag("edit_done")) {
                    Icon(Icons.Outlined.Schedule, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.edit_done_title))
                }
                OutlinedButton(onClick = { actions.onUndoDone(block) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("undo_done")) {
                    Text(stringResource(R.string.undo_done))
                }
            }
            if ((block.status == BlockStatus.DONE || block.status == BlockStatus.MISSED) && block.type != BlockType.BREAK) {
                TextButton(onClick = { actions.onDeleteBlock(block) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("delete_block")) {
                    Text(stringResource(R.string.delete_block), color = MaterialTheme.colorScheme.error)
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
                        FitText(stringResource(R.string.block_earlier))
                    }
                    OutlinedButton(onClick = { actions.onShift(block, 15) }, modifier = Modifier.weight(1f)) {
                        FitText(stringResource(R.string.block_later))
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
                                Button(onClick = { actions.onApplyQuick(option) }) { FitText(stringResource(R.string.quick_window_start)) }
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

// ---------------------------------------------------------------------------- phone time
@Composable
private fun PhoneTodayCard(phone: TodayPhone, actions: TodayActions) {
    val shape = MaterialTheme.shapes.medium
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!phone.hasAccess) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, shape).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(androidx.compose.material.icons.Icons.Outlined.PhoneAndroid, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(R.string.phone_access_needed),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                )
                TextButton(onClick = actions.onAllowUsageAccess) { FitText(stringResource(R.string.phone_allow)) }
            }
            return@Column
        }
        val over = phone.goalMinutes > 0 && phone.minutes > phone.goalMinutes
        val accent = if (over) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .clickable(onClick = actions.onOpenInsights)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("phone_today"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(androidx.compose.material.icons.Icons.Outlined.PhoneAndroid, contentDescription = null, tint = accent)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    if (phone.goalMinutes > 0) {
                        stringResource(R.string.phone_today_goal, durationText(phone.minutes), durationText(phone.goalMinutes))
                    } else {
                        stringResource(R.string.phone_today, durationText(phone.minutes))
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (phone.goalMinutes > 0) {
                    LinearProgressIndicator(
                        progress = { (phone.minutes.toFloat() / phone.goalMinutes).coerceIn(0f, 1f) },
                        color = accent,
                        trackColor = accent.copy(alpha = 0.18f),
                        strokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
                        drawStopIndicator = {},
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(5.dp),
                    )
                }
            }
            if (over) {
                Text(
                    stringResource(R.string.phone_over_goal, durationText(phone.minutes - phone.goalMinutes)),
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        phone.reclaimMinutes?.let { usual ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.secondaryContainer, shape)
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                    .testTag("phone_reclaim"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.phone_reclaim, durationText(usual)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = actions.onQuickWindow) { FitText(stringResource(R.string.phone_reclaim_action)) }
            }
        }
    }
}
