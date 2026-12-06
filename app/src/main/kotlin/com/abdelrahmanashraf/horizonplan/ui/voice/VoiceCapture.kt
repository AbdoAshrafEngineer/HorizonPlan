package com.abdelrahmanashraf.horizonplan.ui.voice

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.voice.ParsedVoiceTask
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCategory
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceField
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.categoryLabel
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.ui.common.formatDate
import com.abdelrahmanashraf.horizonplan.ui.common.priorityName
import com.abdelrahmanashraf.horizonplan.ui.theme.BrandGradient
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Hold-to-talk mic for adding tasks by voice, plus the sheet that shows what was heard,
 * the confirm card when something is unsure, and where the tasks landed (with Undo).
 */
@Composable
fun VoiceMicButton(viewModel: VoiceViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val settings by viewModel.voiceSettings.collectAsStateWithLifecycle()
    var askOnline by rememberSaveable { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    val currentSettings by rememberUpdatedState(settings)

    val capture = remember {
        SpeechCapture(context) { event ->
            when (event) {
                is SpeechEvent.Partial -> viewModel.onPartial(event.text)
                is SpeechEvent.Final -> viewModel.onFinal(event.text, event.confidence)
                SpeechEvent.NoMatch -> viewModel.onProblem(VoiceUi.Problem.Kind.NO_MATCH)
                SpeechEvent.OfflineUnavailable -> {
                    if (currentSettings.onlineAllowed == null) {
                        viewModel.dismiss()
                        askOnline = true
                    } else {
                        viewModel.onProblem(VoiceUi.Problem.Kind.OFFLINE_UNAVAILABLE)
                    }
                }
                is SpeechEvent.Failed -> viewModel.onProblem(
                    if (event.code == android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) VoiceUi.Problem.Kind.MIC_DENIED
                    else VoiceUi.Problem.Kind.FAILED,
                )
            }
        }
    }
    DisposableEffect(Unit) { onDispose { capture.cancel() } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) viewModel.onProblem(VoiceUi.Problem.Kind.MIC_DENIED)
    }

    // Safety cap: a recording ends after 60 seconds even if the finger stays down.
    LaunchedEffect(holding) {
        if (holding) {
            delay(SpeechCapture.MAX_MILLIS)
            capture.stop()
        }
    }

    val pulse = rememberInfiniteTransition(label = "mic").animateFloat(
        initialValue = 1f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
        label = "micScale",
    )
    val micCd = stringResource(R.string.voice_mic_cd)
    Box(
        Modifier
            .size(48.dp)
            .scale(if (holding) pulse.value else 1f)
            .background(Brush.linearGradient(BrandGradient), CircleShape)
            .semantics { contentDescription = micCd }
            .testTag("voice_mic")
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            permission.launch(Manifest.permission.RECORD_AUDIO)
                            return@detectTapGestures
                        }
                        if (!capture.isAvailable) {
                            viewModel.onProblem(VoiceUi.Problem.Kind.NOT_AVAILABLE)
                            return@detectTapGestures
                        }
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        holding = true
                        viewModel.onListening()
                        capture.start(currentSettings.language, currentSettings.onlineAllowed == true)
                        tryAwaitRelease()
                        holding = false
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        capture.stop()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.Mic, contentDescription = null, tint = Color.White)
    }

    if (askOnline) {
        AlertDialog(
            onDismissRequest = { askOnline = false },
            title = { Text(stringResource(R.string.voice_online_title)) },
            text = { Text(stringResource(R.string.voice_online_text)) },
            confirmButton = {
                TextButton(onClick = { viewModel.setOnlineAllowed(true); askOnline = false }) { FitText(stringResource(R.string.voice_online_allow)) }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.setOnlineAllowed(false); askOnline = false }) { FitText(stringResource(R.string.voice_online_deny)) }
            },
        )
    }

    if (ui != VoiceUi.Idle) {
        val arabic by viewModel.arabic.collectAsStateWithLifecycle()
        SpokenLanguage(arabic) { VoiceSheet(ui, viewModel) }
    }
}

/** Shows the sheet in the language you spoke (Arabic speech -> Arabic texts, right-to-left). */
@Composable
private fun SpokenLanguage(arabic: Boolean, content: @Composable () -> Unit) {
    val base = LocalContext.current
    val current = LocalConfiguration.current  // configuration-aware (dark mode, rotation, font size)
    val locale = if (arabic) Locale.forLanguageTag("ar") else Locale.ENGLISH
    val config = remember(arabic, current) { Configuration(current).apply { setLocale(locale) } }
    val localized = remember(config) { base.createConfigurationContext(config) }
    CompositionLocalProvider(
        LocalContext provides localized,
        LocalResources provides localized.resources,
        LocalConfiguration provides config,
        LocalLayoutDirection provides if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr,
    ) { content() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoiceSheet(ui: VoiceUi, viewModel: VoiceViewModel) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { if (ui !is VoiceUi.Listening && ui !is VoiceUi.Saving) viewModel.dismiss() },
        sheetState = sheet,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (ui) {
                is VoiceUi.Listening -> ListeningContent(ui)
                is VoiceUi.Review -> ReviewContent(ui, viewModel)
                VoiceUi.Saving -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.voice_saving))
                }
                is VoiceUi.Done -> DoneContent(ui, viewModel)
                is VoiceUi.Problem -> ProblemContent(ui, viewModel)
                VoiceUi.Idle -> Unit
            }
        }
    }
}

// ---------------------------------------------------------------------------- listening
@Composable
private fun ListeningContent(ui: VoiceUi.Listening) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.voice_listening), style = MaterialTheme.typography.titleMedium)
    }
    Text(
        ui.text.ifBlank { stringResource(R.string.voice_listening_hint) },
        style = MaterialTheme.typography.bodyLarge,
        color = if (ui.text.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
    ui.preview.forEach { ParsedChips(it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParsedChips(p: ParsedVoiceTask) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (p.title.isNotBlank()) Text(p.title, style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (p.durationSaid) LiveChip(durationText(p.durationMinutes))
            if (p.deadlineSaid) LiveChip(formatDate(p.deadline, currentLocale()))
            p.fixedStartMinute?.let { LiveChip(clock(it)) }
            if (p.prioritySaid) LiveChip(priorityName(p.priority))
            LiveChip(categoryLabel(Category.valueOf(p.category.name)))
        }
    }
}

@Composable
private fun LiveChip(text: String) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

// ---------------------------------------------------------------------------- confirm card
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ReviewContent(ui: VoiceUi.Review, viewModel: VoiceViewModel) {
    Text(stringResource(R.string.voice_review_title), style = MaterialTheme.typography.titleMedium)
    Text("“${ui.transcript}”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    var pickDateFor by remember { mutableStateOf<Int?>(null) }
    ui.drafts.forEach { d ->
        val unsure = viewModel.unsure(d)
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.fillMaxWidth().testTag("voice_draft_${d.key}"),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = d.title,
                        onValueChange = { v -> viewModel.updateDraft(d.key) { it.copy(title = v) } },
                        label = { Text(stringResource(R.string.voice_title_label)) },
                        isError = VoiceField.TITLE in unsure || d.title.isBlank(),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { viewModel.removeDraft(d.key) }) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.voice_remove))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Duration: tap cycles common lengths; unsure parts are highlighted.
                    FieldChip(durationText(d.minutes), VoiceField.DURATION in unsure) {
                        viewModel.updateDraft(d.key) { it.copy(minutes = nextDuration(it.minutes)) }
                    }
                    FieldChip(formatDate(d.deadline, currentLocale()), VoiceField.DEADLINE in unsure) { pickDateFor = d.key }
                    d.start?.let { s -> FieldChip(clock(s), VoiceField.TIME in unsure) { viewModel.updateDraft(d.key) { it.copy(start = null) } } }
                    FieldChip(priorityName(d.priority), false) {
                        viewModel.updateDraft(d.key) { it.copy(priority = if (it.priority >= 5) 1 else it.priority + 1) }
                    }
                    FieldChip(categoryLabel(Category.valueOf(d.category.name)), false) {
                        viewModel.updateDraft(d.key) { it.copy(category = VoiceCategory.entries[(it.category.ordinal + 1) % VoiceCategory.entries.size]) }
                    }
                }
                d.avoided?.let { avoided ->
                    Notice(stringResource(R.string.voice_moved, clock(d.movedFrom ?: avoided.start), clock(d.start ?: avoided.end)))
                }
                d.similar?.let { similar ->
                    Text(stringResource(R.string.voice_similar, similar.title), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = !d.updateExisting, onClick = { viewModel.updateDraft(d.key) { it.copy(updateExisting = false) } }, label = { Text(stringResource(R.string.voice_add_new)) })
                        FilterChip(selected = d.updateExisting, onClick = { viewModel.updateDraft(d.key) { it.copy(updateExisting = true) } }, label = { Text(stringResource(R.string.voice_update_existing)) })
                    }
                }
            }
        }
    }
    Text(stringResource(R.string.voice_review_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = viewModel::dismiss, modifier = Modifier.weight(1f)) { FitText(stringResource(R.string.cancel)) }
        Button(onClick = viewModel::saveReviewed, modifier = Modifier.weight(1f).testTag("voice_save")) {
            FitText(stringResource(if (ui.drafts.size > 1) R.string.voice_add_all else R.string.voice_add))
        }
    }

    pickDateFor?.let { key ->
        val draft = ui.drafts.firstOrNull { it.key == key }
        if (draft == null) {
            pickDateFor = null
            return@let
        }
        val state = rememberDatePickerState(initialSelectedDateMillis = draft.deadline.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDateFor = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        viewModel.updateDraft(key) { it.copy(deadline = date) }
                    }
                    pickDateFor = null
                }) { FitText(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickDateFor = null }) { FitText(stringResource(R.string.cancel)) } },
        ) { DatePicker(state = state) }
    }
}

private fun nextDuration(m: Int): Int = listOf(15, 30, 45, 60, 90, 120, 180, 240).firstOrNull { it > m } ?: 15

@Composable
private fun FieldChip(text: String, highlight: Boolean, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(text, maxLines = 1) },
        colors = if (highlight) {
            AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer, labelColor = MaterialTheme.colorScheme.onTertiaryContainer)
        } else {
            AssistChipDefaults.assistChipColors()
        },
        border = null,
    )
}

@Composable
private fun Notice(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

// ---------------------------------------------------------------------------- result
@Composable
private fun DoneContent(ui: VoiceUi.Done, viewModel: VoiceViewModel) {
    val locale = currentLocale()
    val needsAttention = ui.placements.any { it.lateMinutes > 0 }
    // Clean result: close by itself after a few seconds (Undo is available until then).
    LaunchedEffect(ui) {
        if (!needsAttention) {
            delay(5_000)
            viewModel.dismiss()
        }
    }
    Text(
        stringResource(if (ui.placements.size > 1) R.string.voice_added_many else R.string.voice_added_one, ui.placements.size),
        style = MaterialTheme.typography.titleMedium,
    )
    ui.placements.forEach { p ->
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.testTag("voice_placement")) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(p.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val where = if (p.epochDay != null && p.start != null && p.end != null) {
                    stringResource(R.string.voice_landed, formatDate(LocalDate.ofEpochDay(p.epochDay), locale), clock(p.start), clock(p.end))
                } else {
                    stringResource(R.string.voice_not_planned)
                }
                Text(
                    (if (p.updated) stringResource(R.string.voice_updated) + " · " else "") + where,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                p.movedFrom?.let { Text(stringResource(R.string.voice_moved_short, clock(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
                if (p.lateMinutes > 0) {
                    Notice(stringResource(R.string.voice_late, durationText(p.lateMinutes), formatDate(p.deadline, locale)))
                    p.suggestedDeadline?.let { s ->
                        TextButton(onClick = { viewModel.moveDeadline(p.taskId, s) }) {
                            FitText(stringResource(R.string.voice_move_deadline, formatDate(s, locale)))
                        }
                    }
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = viewModel::undoAll, enabled = ui.canUndo, modifier = Modifier.weight(1f).testTag("voice_undo")) { FitText(stringResource(R.string.voice_undo)) }
        Button(onClick = viewModel::dismiss, modifier = Modifier.weight(1f)) { FitText(stringResource(R.string.voice_done)) }
    }
}

// ---------------------------------------------------------------------------- problems
@Composable
private fun ProblemContent(ui: VoiceUi.Problem, viewModel: VoiceViewModel) {
    val context = LocalContext.current
    var text by rememberSaveable(ui) { mutableStateOf(ui.transcript) }
    Text(
        stringResource(
            when (ui.kind) {
                VoiceUi.Problem.Kind.NO_MATCH -> R.string.voice_no_match
                VoiceUi.Problem.Kind.NO_TASKS -> R.string.voice_no_tasks
                VoiceUi.Problem.Kind.OFFLINE_UNAVAILABLE -> R.string.voice_offline_missing
                VoiceUi.Problem.Kind.MIC_DENIED -> R.string.voice_mic_denied
                VoiceUi.Problem.Kind.NOT_AVAILABLE -> R.string.voice_not_available
                VoiceUi.Problem.Kind.FAILED -> R.string.voice_failed
            },
        ),
        style = MaterialTheme.typography.titleMedium,
    )
    if (ui.kind == VoiceUi.Problem.Kind.MIC_DENIED) {
        Button(onClick = {
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }) { FitText(stringResource(R.string.voice_open_settings)) }
    }
    // Fix the text or type it instead; it is understood the same way as speech.
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(stringResource(R.string.voice_type_instead)) },
        placeholder = { Text(stringResource(R.string.voice_type_example)) },
        modifier = Modifier.fillMaxWidth().testTag("voice_text"),
        minLines = 2,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = viewModel::dismiss, modifier = Modifier.weight(1f)) { FitText(stringResource(R.string.voice_try_again)) }
        Button(onClick = { viewModel.retryWithText(text) }, enabled = text.isNotBlank(), modifier = Modifier.weight(1f)) {
            FitText(stringResource(R.string.voice_use_text))
        }
    }
    Spacer(Modifier.height(4.dp))
}
