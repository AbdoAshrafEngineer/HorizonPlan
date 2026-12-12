package com.abdelrahmanashraf.horizonplan.ui.voice

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material.icons.rounded.Keyboard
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
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.voice.ParsedVoiceTask
import com.abdelrahmanashraf.horizonplan.domain.voice.SettingChange
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItem
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCategory
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceField
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.categoryLabel
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import com.abdelrahmanashraf.horizonplan.domain.planning.DurationSteps
import com.abdelrahmanashraf.horizonplan.ui.common.TimePickerDialog
import com.abdelrahmanashraf.horizonplan.ui.common.DurationStepper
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
    val settings by viewModel.voiceSettings.collectAsStateWithLifecycle()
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
                        viewModel.askOnline.value = true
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
                        val pressedAt = System.currentTimeMillis()
                        tryAwaitRelease()
                        holding = false
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (System.currentTimeMillis() - pressedAt < TAP_MILLIS) {
                            // A quick tap, not a hold: explain instead of "didn't catch that".
                            capture.cancel()
                            viewModel.onProblem(VoiceUi.Problem.Kind.HOLD_HINT)
                        } else {
                            capture.stop()
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.Mic, contentDescription = null, tint = Color.White)
    }

}

/** The one place that shows the voice sheet and the online question, whichever mic was used. */
@Composable
fun VoiceSheetHost(viewModel: VoiceViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val askOnline by viewModel.askOnline.collectAsStateWithLifecycle()
    if (askOnline) {
        AlertDialog(
            onDismissRequest = { viewModel.askOnline.value = false },
            title = { Text(stringResource(R.string.voice_online_title)) },
            text = { Text(stringResource(R.string.voice_online_text)) },
            confirmButton = {
                TextButton(onClick = { viewModel.setOnlineAllowed(true); viewModel.askOnline.value = false }) { FitText(stringResource(R.string.voice_online_allow)) }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.setOnlineAllowed(false); viewModel.askOnline.value = false }) { FitText(stringResource(R.string.voice_online_deny)) }
            },
        )
    }
    // While listening, the words show in a panel above the mic (never a sheet over your finger).
    if (ui != VoiceUi.Idle && ui !is VoiceUi.Listening) {
        val arabic by viewModel.arabic.collectAsStateWithLifecycle()
        SpokenLanguage(arabic) { VoiceSheet(ui, viewModel) }
    }
}

/**
 * Live words while the mic is held, shown just above the mic. Long speech scrolls inside the
 * panel (newest words stay in view) instead of growing over the button.
 */
@Composable
fun ListeningPanel(viewModel: VoiceViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val listening = ui as? VoiceUi.Listening ?: return
    val arabic by viewModel.arabic.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    LaunchedEffect(listening.text, listening.preview.size) { scroll.animateScrollTo(scroll.maxValue) }
    SpokenLanguage(arabic) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.large,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag("listening_panel"),
        ) {
            Column(
                Modifier.heightIn(max = minOf(220, androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 3 / 10).dp)
                    .verticalScroll(scroll).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { ListeningContent(listening) }
        }
    }
}

/** Shorter than this is a tap, not a hold. */
private const val TAP_MILLIS = 450L

/** Always-visible bar with the hold-to-talk mic, shown above the bottom navigation on every tab. */
@Composable
fun VoiceBar() {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().testTag("voice_bar")) {
        Column {
        ListeningPanel()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            VoiceMicButton()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(stringResource(R.string.voice_bar_title), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.voice_bar_hint), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            TypeButton()
        }
        }
    }
}

/** Keyboard instead of voice: the typed sentence goes through the same understanding and review card. */
@Composable
fun TypeButton(viewModel: VoiceViewModel = hiltViewModel()) {
    var open by rememberSaveable { mutableStateOf(false) }
    FilledTonalIconButton(
        onClick = { open = true },
        modifier = Modifier.size(48.dp).testTag("voice_type"),
    ) {
        Icon(Icons.Rounded.Keyboard, contentDescription = stringResource(R.string.type_instead))
    }
    if (!open) return
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    fun send() {
        if (text.isNotBlank()) {
            viewModel.onTyped(text)
            text = ""
            open = false
        }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.type_title)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.type_placeholder)) },
                minLines = 2,
                maxLines = 5,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { send() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("voice_type_field"),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = {
            Button(onClick = { send() }, enabled = text.isNotBlank(), modifier = Modifier.testTag("voice_type_send")) {
                FitText(stringResource(R.string.type_send))
            }
        },
        dismissButton = { TextButton(onClick = { open = false }) { FitText(stringResource(R.string.cancel)) } },
    )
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
private fun ParsedChips(item: VoiceItem) {
    when (item) {
        is VoiceItem.TaskItem -> TaskChips(item.task)
        is VoiceItem.AnchorItem -> Column {
            Text(item.title, style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LiveChip(stringResource(R.string.voice_type_anchor))
                LiveChip("${clock(item.start)} – ${clock(item.end)}")
                LiveChip(daysText(item.dayMask, item.date))
            }
        }
        is VoiceItem.LessonItem -> Column {
            Text("${item.course} · ${item.lesson}", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LiveChip(stringResource(R.string.voice_type_lesson))
                LiveChip(durationText(item.minutes))
            }
        }
        is VoiceItem.SettingItem -> LiveChip(settingText(item.change))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskChips(p: ParsedVoiceTask) {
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
                if (d.type != VoiceItemType.SETTING) TypeChips(d.type) { viewModel.changeType(d.key, it) }
                if (d.aiUsed) {
                    Text(
                        stringResource(R.string.voice_ai_note),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                when (d.type) {
                    VoiceItemType.TASK -> TaskDraftBody(d, unsure, viewModel) { pickDateFor = d.key }
                    VoiceItemType.ANCHOR -> AnchorDraftBody(d, unsure, viewModel)
                    VoiceItemType.LESSON -> LessonDraftBody(d, unsure, viewModel)
                    VoiceItemType.SETTING -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(settingText(d.setting!!), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        IconButton(onClick = { viewModel.removeDraft(d.key) }) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.voice_remove))
                        }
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

@Composable
private fun TypeChips(type: VoiceItemType, onChange: (VoiceItemType) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(VoiceItemType.TASK to R.string.voice_type_task, VoiceItemType.ANCHOR to R.string.voice_type_anchor, VoiceItemType.LESSON to R.string.voice_type_lesson)
            .forEach { (t, label) -> FilterChip(selected = type == t, onClick = { onChange(t) }, label = { Text(stringResource(label)) }) }
    }
}

@Composable
private fun TitleRow(value: String, label: Int, error: Boolean, onChange: (String) -> Unit, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(stringResource(label)) },
            isError = error || value.isBlank(),
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onRemove) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.voice_remove)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskDraftBody(d: VoiceDraft, unsure: Set<VoiceField>, viewModel: VoiceViewModel, pickDate: () -> Unit) {
    TitleRow(d.title, R.string.voice_title_label, VoiceField.TITLE in unsure, { v -> viewModel.updateDraft(d.key) { it.copy(title = v) } }) { viewModel.removeDraft(d.key) }
    DurationStepper(
        label = stringResource(R.string.duration_label), minutes = d.minutes,
        onChange = { m -> viewModel.updateDraft(d.key) { it.copy(minutes = m, extraUnsure = it.extraUnsure - VoiceField.DURATION) } },
        modifier = Modifier.testTag("voice_duration"),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FieldChip(formatDate(d.deadline, currentLocale()), VoiceField.DEADLINE in unsure, pickDate)
        d.start?.let { s -> FieldChip(clock(s), VoiceField.TIME in unsure) { viewModel.updateDraft(d.key) { it.copy(start = null) } } }
        FieldChip(priorityName(d.priority), false) { viewModel.updateDraft(d.key) { it.copy(priority = if (it.priority >= 5) 1 else it.priority + 1) } }
        FieldChip(categoryLabel(Category.valueOf(d.category.name)), false) {
            viewModel.updateDraft(d.key) { it.copy(category = VoiceCategory.entries[(it.category.ordinal + 1) % VoiceCategory.entries.size]) }
        }
    }
    d.paceMinutes?.let { longer ->
        if (d.paceUsed || d.minutes == longer) {
            Notice(stringResource(R.string.voice_pace_used, longer))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.voice_pace_tip), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { viewModel.updateDraft(d.key) { it.copy(minutes = longer, paceUsed = true) } }) {
                    Text(stringResource(R.string.voice_pace_use, longer))
                }
            }
        }
    }
    d.avoided?.let { avoided -> Notice(stringResource(R.string.voice_moved, clock(d.movedFrom ?: avoided.start), clock(d.start ?: avoided.end))) }
    d.similar?.let { similar ->
        Text(stringResource(R.string.voice_similar, similar.title), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = !d.updateExisting, onClick = { viewModel.updateDraft(d.key) { it.copy(updateExisting = false) } }, label = { Text(stringResource(R.string.voice_add_new)) })
            FilterChip(selected = d.updateExisting, onClick = { viewModel.updateDraft(d.key) { it.copy(updateExisting = true) } }, label = { Text(stringResource(R.string.voice_update_existing)) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnchorDraftBody(d: VoiceDraft, unsure: Set<VoiceField>, viewModel: VoiceViewModel) {
    TitleRow(d.title, R.string.voice_anchor_label, false, { v -> viewModel.updateDraft(d.key) { it.copy(title = v) } }) { viewModel.removeDraft(d.key) }
    var pickStart by rememberSaveable { mutableStateOf(false) }
    var pickEnd by rememberSaveable { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FieldChip(stringResource(R.string.anchor_start) + " " + clock(d.anchorStart), VoiceField.TIME in unsure) { pickStart = true }
        FieldChip(stringResource(R.string.anchor_end) + " " + clock(d.anchorEnd), VoiceField.TIME in unsure) { pickEnd = true }
        // AM/PM was guessed: one tap flips both times.
        if (VoiceField.TIME in unsure) FieldChip(stringResource(R.string.voice_flip_ampm_short), true) {
            viewModel.updateDraft(d.key) { it.copy(anchorStart = (it.anchorStart + 720) % 1440, anchorEnd = (it.anchorEnd + 720) % 1440, extraUnsure = emptySet()) }
        }
        FieldChip(daysText(d.dayMask, d.anchorDate), false) {}
    }
    DurationStepper(
        label = stringResource(R.string.duration_label),
        minutes = DurationSteps.span(d.anchorStart, d.anchorEnd),
        onChange = { m -> viewModel.updateDraft(d.key) { it.copy(anchorEnd = DurationSteps.endFor(it.anchorStart, m), extraUnsure = emptySet()) } },
        max = 23 * 60 + 45,
        modifier = Modifier.testTag("voice_anchor_duration"),
    )
    if (pickStart) {
        TimePickerDialog(d.anchorStart, onDismiss = { pickStart = false }) { m ->
            pickStart = false
            // Moving the start keeps the length the same.
            viewModel.updateDraft(d.key) { it.copy(anchorStart = m, anchorEnd = DurationSteps.endFor(m, DurationSteps.span(it.anchorStart, it.anchorEnd)), extraUnsure = emptySet()) }
        }
    }
    if (pickEnd) {
        TimePickerDialog(d.anchorEnd, onDismiss = { pickEnd = false }) { m ->
            pickEnd = false
            viewModel.updateDraft(d.key) { it.copy(anchorEnd = m, extraUnsure = emptySet()) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LessonDraftBody(d: VoiceDraft, unsure: Set<VoiceField>, viewModel: VoiceViewModel) {
    TitleRow(d.course, R.string.voice_course_label, false, { v -> viewModel.updateDraft(d.key) { it.copy(course = v) } }) { viewModel.removeDraft(d.key) }
    OutlinedTextField(
        value = d.lesson,
        onValueChange = { v -> viewModel.updateDraft(d.key) { it.copy(lesson = v) } },
        label = { Text(stringResource(R.string.voice_lesson_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    DurationStepper(
        label = stringResource(R.string.voice_lesson_duration),
        minutes = d.minutes,
        onChange = { m -> viewModel.updateDraft(d.key) { it.copy(minutes = m, extraUnsure = it.extraUnsure - VoiceField.DURATION) } },
        modifier = Modifier.testTag("voice_lesson_duration"),
    )
    d.weeklyMinutes?.let { weekly ->
        DurationStepper(
            label = stringResource(R.string.voice_weekly_goal),
            minutes = weekly,
            onChange = { m -> viewModel.updateDraft(d.key) { it.copy(weeklyMinutes = m) } },
            min = 15,
            max = 40 * 60,
        )
    }
}

/** "Every day", "Sun, Mon, Tue", or a date. */
@Composable
fun daysText(mask: Int, date: LocalDate?): String {
    val locale = currentLocale()
    if (date != null) return formatDate(date, locale)
    if (mask == Anchor.ALL_DAYS) return stringResource(R.string.voice_every_day)
    return java.time.DayOfWeek.entries.filter { mask and Anchor.maskOf(it) != 0 }
        .joinToString(", ") { it.getDisplayName(java.time.format.TextStyle.SHORT, locale) }
}

@Composable
fun settingText(c: SettingChange): String = when (c) {
    is SettingChange.Theme -> stringResource(
        when (c.mode) {
            com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.DARK -> R.string.voice_set_dark
            com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.LIGHT -> R.string.voice_set_light
            else -> R.string.voice_set_system_theme
        },
    )
    is SettingChange.Language -> stringResource(if (c.language == com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage.ARABIC) R.string.voice_set_arabic else R.string.voice_set_english)
    is SettingChange.Prayer -> if (c.enabled) {
        stringResource(R.string.voice_set_prayer_on, c.cityId?.let { id -> com.abdelrahmanashraf.horizonplan.domain.prayer.Cities.byId(id)?.let { if (currentLocale().language == "ar") it.nameAr else it.nameEn } } ?: "")
    } else {
        stringResource(R.string.voice_set_prayer_off)
    }
    is SettingChange.Ramadan -> stringResource(if (c.enabled) R.string.voice_set_ramadan_on else R.string.voice_set_ramadan_off)
    is SettingChange.PhoneGoal -> stringResource(R.string.voice_set_phone_goal, durationText(c.minutes))
    is SettingChange.WeekStart -> stringResource(R.string.voice_set_week_start, c.day.getDisplayName(java.time.format.TextStyle.FULL, currentLocale()))
    is SettingChange.BreakRule -> stringResource(
        R.string.voice_set_breaks,
        c.afterMinutes?.let { durationText(it) } ?: "—",
        c.lengthMinutes?.let { durationText(it) } ?: "—",
    )
    is SettingChange.Style -> stringResource(R.string.voice_set_style, c.style.name.lowercase().replace('_', ' '))
    is SettingChange.Mode -> stringResource(if (c.mode == com.abdelrahmanashraf.horizonplan.domain.model.PlanMode.BEST) R.string.voice_set_best else R.string.voice_set_fast)
    is SettingChange.Energy -> stringResource(if (c.preset == com.abdelrahmanashraf.horizonplan.domain.model.EnergyPreset.NIGHT_OWL) R.string.voice_set_night else R.string.voice_set_morning)
}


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
    val needsAttention = ui.placements.any { it.lateMinutes > 0 } || ui.anchorRooms.any { it.pinnedClashes.isNotEmpty() }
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
    val res = androidx.compose.ui.platform.LocalResources.current
    ui.anchorRooms.forEach { room ->
        Text(
            com.abdelrahmanashraf.horizonplan.ui.settings.anchorRoomText(res, room),
            style = MaterialTheme.typography.bodySmall,
            color = if (room.pinnedClashes.isNotEmpty()) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    ui.placements.filter { it.type != VoiceItemType.TASK }.forEach { p ->
        val d = p.draft ?: return@forEach
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when (p.type) {
                    VoiceItemType.ANCHOR -> stringResource(R.string.voice_done_anchor, d.title, clock(d.anchorStart), clock(d.anchorEnd), daysText(d.dayMask, d.anchorDate))
                    VoiceItemType.LESSON -> stringResource(R.string.voice_done_lesson, d.course, d.lesson, durationText(d.minutes))
                    else -> settingText(d.setting!!)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    ui.placements.filter { it.type == VoiceItemType.TASK }.forEach { p ->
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
                VoiceUi.Problem.Kind.HOLD_HINT -> R.string.voice_hold_hint
            },
        ),
        style = MaterialTheme.typography.titleMedium,
    )
    if (ui.kind == VoiceUi.Problem.Kind.OFFLINE_UNAVAILABLE) {
        // Offline Arabic is the goal: one tap fetches the phone's offline model (Android 13+).
        Text(stringResource(R.string.voice_offline_how), style = MaterialTheme.typography.bodyMedium)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            val language = viewModel.voiceSettings.collectAsStateWithLifecycle().value.language
            Button(onClick = { OfflineVoice.download(context, language) }, modifier = Modifier.testTag("voice_offline_download")) {
                FitText(stringResource(R.string.voice_offline_download))
            }
        }
    }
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
