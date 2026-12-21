@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.abdelrahmanashraf.horizonplan.ui.settings

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyPreset
import com.abdelrahmanashraf.horizonplan.domain.model.SolverWeights
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.SectionTitle
import com.abdelrahmanashraf.horizonplan.ui.common.SegmentedChoice
import com.abdelrahmanashraf.horizonplan.ui.common.TimePickerDialog
import com.abdelrahmanashraf.horizonplan.ui.common.anchorIcon
import com.abdelrahmanashraf.horizonplan.ui.common.anchorKindLabel
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.common.dayShortName
import com.abdelrahmanashraf.horizonplan.ui.common.durationText
import java.time.DayOfWeek
import kotlin.math.roundToInt

@Composable
fun SettingsRoute(viewModel: SettingsViewModel = hiltViewModel()) {
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        viewModel.refreshPhoneAccess()
        onPauseOrDispose { }
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = state.settings
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }
    val resources = androidx.compose.ui.platform.LocalResources.current
    androidx.compose.runtime.LaunchedEffect(state.anchorRoom) {
        val room = state.anchorRoom ?: return@LaunchedEffect
        viewModel.anchorRoomShown()
        snackbar.showSnackbar(anchorRoomText(resources, room), duration = androidx.compose.material3.SnackbarDuration.Long)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { TopAppBar(title = { Text(stringResource(R.string.settings_title)) }) },
        snackbarHost = { androidx.compose.material3.SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            if (state.isBusy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

            // ---------------------------------------------------------- energy
            item { SectionTitle(stringResource(R.string.energy_profile)) }
            item {
                SegmentedChoice(
                    options = EnergyPreset.entries.toList(),
                    selected = settings.energy.preset,
                    label = {
                        stringResource(
                            when (it) {
                                EnergyPreset.MORNING_LARK -> R.string.preset_lark
                                EnergyPreset.NIGHT_OWL -> R.string.preset_owl
                                EnergyPreset.CUSTOM -> R.string.preset_custom
                            },
                        )
                    },
                    onSelect = viewModel::setPreset,
                )
            }
            item {
                Column {
                    Text(
                        stringResource(R.string.energy_editor_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    EnergyCurveEditor(values = settings.energy.hourly, onCommit = viewModel::setCurve)
                }
            }

            // ---------------------------------------------------------- anti burnout
            item { SectionTitle(stringResource(R.string.burnout_title)) }
            item {
                Column {
                SteppedSlider(
                    label = { stringResource(R.string.high_load_cap, durationText(it)) },
                    value = settings.highLoadCapMinutes,
                    range = 60..480,
                    step = 30,
                    onCommit = viewModel::setHighLoadCap,
                )
                SteppedSlider(
                    label = { stringResource(R.string.break_after, durationText(it)) },
                    value = settings.breakAfterMinutes,
                    range = 45..150,
                    step = 15,
                    onCommit = { viewModel.setBreakRule(it, settings.breakLengthMinutes) },
                )
                SteppedSlider(
                    label = { stringResource(R.string.break_length, durationText(it)) },
                    value = settings.breakLengthMinutes,
                    range = 5..30,
                    step = 5,
                    onCommit = { viewModel.setBreakRule(settings.breakAfterMinutes, it) },
                )
                }
            }

            // ---------------------------------------------------------- anchors
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(stringResource(R.string.anchors_title), Modifier.weight(1f))
                    TextButton(onClick = viewModel::newAnchor) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.padding(2.dp))
                        Text(stringResource(R.string.anchor_add))
                    }
                }
            }
            // One-time anchors that are over stay in their day's history but not in this list.
            val current = state.anchors.filter { a -> a.specificEpochDay?.let { it >= java.time.LocalDate.now().toEpochDay() } ?: true }
            items(current, key = { it.id }) { anchor -> AnchorRow(anchor, onClick = { viewModel.editAnchor(anchor) }) }

            // ---------------------------------------------------------- prayer times
            item { SectionTitle(stringResource(R.string.prayer_title)) }
            item {
                PrayerSettingsSection(
                    settings = settings.prayer,
                    onUpdate = viewModel::updatePrayer,
                    onChooseCity = viewModel::chooseCity,
                    onDeviceLocation = viewModel::useDeviceLocation,
                )
            }

            // ---------------------------------------------------------- plan quality
            item { SectionTitle(stringResource(R.string.plan_mode_title)) }
            item {
                SegmentedChoice(
                    options = com.abdelrahmanashraf.horizonplan.domain.model.PlanMode.entries.toList(),
                    selected = settings.planMode,
                    label = {
                        stringResource(
                            if (it == com.abdelrahmanashraf.horizonplan.domain.model.PlanMode.FAST) R.string.plan_mode_fast else R.string.plan_mode_best,
                        )
                    },
                    onSelect = viewModel::setPlanMode,
                )
            }
            item {
                Text(
                    stringResource(R.string.plan_mode_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ---------------------------------------------------------- week start / language
            item { SectionTitle(stringResource(R.string.week_start_title)) }
            item {
                SegmentedChoice(
                    options = listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY, DayOfWeek.MONDAY),
                    selected = settings.weekStartDay,
                    label = { dayShortName(it, currentLocale()) },
                    onSelect = viewModel::setWeekStart,
                )
            }
            item { SectionTitle(stringResource(R.string.split_title)) }
            item {
                SegmentedChoice(
                    options = listOf(0, 15, 20, 30),
                    selected = listOf(0, 15, 20, 30).minBy { kotlin.math.abs(it - settings.splitMinPiece) },
                    label = { if (it == 0) stringResource(R.string.split_off) else stringResource(R.string.split_min, it) },
                    onSelect = viewModel::setSplitMinPiece,
                )
            }
            item {
                Text(
                    stringResource(R.string.split_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item { SectionTitle(stringResource(R.string.voice_section)) }
            item {
                androidx.compose.material3.OutlinedButton(onClick = viewModel::openSetupGuide, modifier = Modifier.fillMaxWidth()) {
                    com.abdelrahmanashraf.horizonplan.ui.common.FitText(stringResource(R.string.guide_open))
                }
            }
            item { com.abdelrahmanashraf.horizonplan.ui.voice.VoiceSettingsSection() }
            item { SectionTitle(stringResource(R.string.ai_section)) }
            item { com.abdelrahmanashraf.horizonplan.ui.voice.AiSettingsSection() }
            item { SectionTitle(stringResource(R.string.calendar_section)) }
            item { CalendarAlertsSection(settings.useCalendar, viewModel::setUseCalendar) }
            item { SectionTitle(stringResource(R.string.phone_section_title)) }
            item {
                val access by viewModel.phoneAccess.collectAsStateWithLifecycle()
                PhoneSettingsSection(settings.phone, access, viewModel::setPhone)
            }
            item { SectionTitle(stringResource(R.string.theme_title)) }
            item {
                SegmentedChoice(
                    options = com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.entries.toList(),
                    selected = settings.themeMode,
                    label = {
                        stringResource(
                            when (it) {
                                com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.SYSTEM -> R.string.theme_system
                                com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.LIGHT -> R.string.theme_light
                                com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.DARK -> R.string.theme_dark
                            },
                        )
                    },
                    onSelect = viewModel::setThemeMode,
                )
            }
            item { SectionTitle(stringResource(R.string.language_title)) }
            item {
                SegmentedChoice(
                    options = AppLanguage.entries.toList(),
                    selected = settings.language,
                    label = {
                        stringResource(
                            when (it) {
                                AppLanguage.SYSTEM -> R.string.language_system
                                AppLanguage.ENGLISH -> R.string.language_english
                                AppLanguage.ARABIC -> R.string.language_arabic
                            },
                        )
                    },
                    onSelect = { language ->
                        viewModel.setLanguage(language)
                        AppCompatDelegate.setApplicationLocales(
                            if (language.tag.isEmpty()) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(language.tag),
                        )
                    },
                )
            }

            // ---------------------------------------------------------- planning style
            item { SectionTitle(stringResource(R.string.advanced_title)) }
            item {
                WeightsEditor(
                    weights = settings.weights,
                    onChange = viewModel::setWeights,
                    onReset = viewModel::resetWeights,
                    showDetails = advancedOpen,
                )
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clickable { advancedOpen = !advancedOpen }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(if (advancedOpen) R.string.fine_tune_hide else R.string.fine_tune_show),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(if (advancedOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                }
            }
        }
    }

    state.anchorDraft?.let { draft ->
        AnchorEditorDialog(
            draft = draft,
            onChange = viewModel::updateAnchorDraft,
            onSave = viewModel::saveAnchor,
            onDelete = { viewModel.deleteAnchor(draft.id) },
            onDismiss = viewModel::closeAnchorEditor,
        )
    }
}

@Composable
private fun SteppedSlider(
    label: @Composable (Int) -> String,
    value: Int,
    range: IntRange,
    step: Int,
    onCommit: (Int) -> Unit,
) {
    var current by remember(value) { mutableFloatStateOf(value.toFloat()) }
    val snapped = ((current / step).roundToInt() * step).coerceIn(range.first, range.last)
    Column(Modifier.fillMaxWidth()) {
        Text(label(snapped), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        Slider(
            value = current,
            onValueChange = { current = it },
            onValueChangeFinished = { onCommit(snapped) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = ((range.last - range.first) / step - 1).coerceAtLeast(0),
        )
    }
}

@Composable
private fun AnchorRow(anchor: Anchor, onClick: () -> Unit) {
    val locale = currentLocale()
    val days = DayOfWeek.entries.filter { anchor.dayMask and Anchor.maskOf(it) != 0 }
    val dayText = anchor.specificEpochDay?.let { " · " + com.abdelrahmanashraf.horizonplan.ui.common.formatDate(java.time.LocalDate.ofEpochDay(it), locale) }
        ?: if (anchor.dayMask == Anchor.ALL_DAYS) "" else " · " + days.joinToString(" ") { dayShortName(it, locale) }
    val overnight = if (anchor.crossesMidnight) " (" + stringResource(R.string.anchor_overnight) + ")" else ""
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(anchorIcon(anchor.kind), contentDescription = anchorKindLabel(anchor.kind)) },
        headlineContent = { Text(anchor.title) },
        supportingContent = {
            Text(stringResource(R.string.time_range, clock(anchor.startMinute), clock(anchor.endMinute)) + overnight + dayText)
        },
        trailingContent = { if (!anchor.isActive) Text("—") },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnchorEditorDialog(
    draft: AnchorDraft,
    onChange: ((AnchorDraft) -> AnchorDraft) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var pickStart by rememberSaveable { mutableStateOf(false) }
    var pickEnd by rememberSaveable { mutableStateOf(false) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    val locale = currentLocale()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.anchor_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { v -> onChange { it.copy(title = v) } },
                    label = { Text(stringResource(R.string.anchor_title_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AnchorKind.entries.filter { it != AnchorKind.PRAYER }.forEach { kind ->
                        FilterChip(
                            selected = draft.kind == kind,
                            onClick = { onChange { it.copy(kind = kind) } },
                            label = { Text(anchorKindLabel(kind)) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { pickStart = true }, label = { Text(stringResource(R.string.anchor_start) + " " + clock(draft.startMinute)) })
                    AssistChip(onClick = { pickEnd = true }, label = { Text(stringResource(R.string.anchor_end) + " " + clock(draft.endMinute)) })
                }
                // Change the length directly; the end time follows.
                val span = com.abdelrahmanashraf.horizonplan.domain.planning.DurationSteps.span(draft.startMinute, draft.endMinute)
                com.abdelrahmanashraf.horizonplan.ui.common.DurationStepper(
                    label = stringResource(R.string.duration_label),
                    minutes = span,
                    onChange = { m -> onChange { it.copy(endMinute = com.abdelrahmanashraf.horizonplan.domain.planning.DurationSteps.endFor(it.startMinute, m)) } },
                    max = 23 * 60 + 45,
                )
                if (draft.endMinute <= draft.startMinute) {
                    Text(stringResource(R.string.anchor_overnight), style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.anchor_days), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = draft.date == null, onClick = { onChange { it.copy(date = null) } }, label = { Text(stringResource(R.string.anchor_repeats)) })
                    FilterChip(
                        selected = draft.date != null,
                        onClick = { pickDate = true },
                        label = { Text(draft.date?.let { com.abdelrahmanashraf.horizonplan.ui.common.formatDate(it, locale) } ?: stringResource(R.string.anchor_once)) },
                    )
                }
                if (draft.date == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DayOfWeek.entries.forEach { day ->
                        val bit = Anchor.maskOf(day)
                        FilterChip(
                            selected = draft.dayMask and bit != 0,
                            onClick = { onChange { it.copy(dayMask = it.dayMask xor bit) } },
                            label = { Text(dayShortName(day, locale)) },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.anchor_active), modifier = Modifier.weight(1f))
                    Switch(checked = draft.isActive, onCheckedChange = { v -> onChange { it.copy(isActive = v) } })
                }
            }
        },
        confirmButton = { TextButton(onClick = onSave, enabled = draft.isValid) { FitText(stringResource(R.string.save)) } },
        dismissButton = {
            Row {
                if (draft.id != 0L) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { FitText(stringResource(R.string.cancel)) }
            }
        },
    )
    if (pickDate) {
        com.abdelrahmanashraf.horizonplan.ui.common.DatePickerSheet(
            initial = draft.date ?: java.time.LocalDate.now(),
            onDismiss = { pickDate = false },
            earliest = java.time.LocalDate.now(),
        ) { d ->
            pickDate = false
            onChange { it.copy(date = d) }
        }
    }
    if (pickStart) {
        TimePickerDialog(draft.startMinute, onDismiss = { pickStart = false }) { m ->
            pickStart = false
            onChange { it.copy(startMinute = m) }
        }
    }
    if (pickEnd) {
        TimePickerDialog(draft.endMinute, onDismiss = { pickEnd = false }) { m ->
            pickEnd = false
            onChange { it.copy(endMinute = m) }
        }
    }
}


/** "Moved 2 items after Meeting." plus a warning for pinned work the anchor covers. */
internal fun anchorRoomText(res: android.content.res.Resources, room: com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRoom): String {
    val parts = mutableListOf<String>()
    if (room.moved > 0) parts += res.getQuantityString(R.plurals.anchor_moved, room.moved, room.moved, com.abdelrahmanashraf.horizonplan.ui.common.bidi(room.anchorTitle))
    if (room.pinnedClashes.isNotEmpty()) parts += res.getString(R.string.anchor_pinned_clash, room.pinnedClashes.joinToString(", "), room.anchorTitle)
    return parts.joinToString(" ")
}
