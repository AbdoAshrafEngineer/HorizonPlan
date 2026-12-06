package com.abdelrahmanashraf.horizonplan.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyPreset
import com.abdelrahmanashraf.horizonplan.domain.prayer.Cities
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.clock
import com.abdelrahmanashraf.horizonplan.ui.common.currentLocale
import com.abdelrahmanashraf.horizonplan.ui.theme.BrandGradient
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** What is already set up, shown under each guide step. */
data class GuideState(
    val anchors: List<Anchor> = emptyList(),
    val prayerOn: Boolean = false,
    val prayerCityId: String? = null,
    val energy: EnergyPreset = EnergyPreset.MORNING_LARK,
    val tasks: Int = 0,
    val courses: Int = 0,
)

@HiltViewModel
class GuideViewModel @Inject constructor(
    settings: SettingsRepository,
    anchors: AnchorRepository,
    tasks: TaskRepository,
    learning: LearningRepository,
) : ViewModel() {
    val state: StateFlow<GuideState> = combine(settings.settings, anchors.observeAnchors(), tasks.observeTasks(), learning.observeGoals()) { s, a, t, g ->
        GuideState(
            anchors = a.filter { it.isActive },
            prayerOn = s.prayer.enabled,
            prayerCityId = s.prayer.location?.name,
            energy = s.energy.preset,
            tasks = t.count { !it.isCompleted },
            courses = g.size,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GuideState())
}

private data class GuideStep(val title: Int, val body: Int, val examples: List<Int>)

private val STEPS = listOf(
    GuideStep(R.string.guide_0_title, R.string.guide_0_body, emptyList()),
    GuideStep(R.string.guide_1_title, R.string.guide_1_body, listOf(R.string.guide_1_ex1, R.string.guide_1_ex2)),
    GuideStep(R.string.guide_2_title, R.string.guide_2_body, listOf(R.string.guide_2_ex1)),
    GuideStep(R.string.guide_3_title, R.string.guide_3_body, listOf(R.string.guide_3_ex1)),
    GuideStep(R.string.guide_4_title, R.string.guide_4_body, listOf(R.string.guide_4_ex1)),
)

/**
 * First-run setup guide: one step per screen, answered by voice with the same mic as Today
 * (anchors -> prayer times -> energy -> first tasks and courses). Every step can be skipped.
 */
@Composable
fun SetupGuide(onFinish: () -> Unit, viewModel: GuideViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var index by rememberSaveable { mutableIntStateOf(0) }
    val step = STEPS[index]
    val last = index == STEPS.lastIndex
    Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize().testTag("setup_guide"), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 600.dp).fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(progress = { (index + 1f) / STEPS.size }, modifier = Modifier.weight(1f))
                    TextButton(onClick = onFinish) { FitText(stringResource(R.string.guide_skip_all)) }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.guide_step, index + 1, STEPS.size), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(stringResource(step.title), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(step.body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (step.examples.isNotEmpty()) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.guide_say), style = MaterialTheme.typography.titleSmall)
                            step.examples.forEach { ex ->
                                Text("“${stringResource(ex)}”", style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    StepStatus(index, state)
                }
                // Live words appear above the mic while you hold it.
                ListeningPanel()
                // The mic: hold, say it, release. Results appear on the card that opens.
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    VoiceMicButton()
                    Spacer(Modifier.size(12.dp))
                    Text(stringResource(R.string.guide_hold), style = MaterialTheme.typography.bodyMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { if (index > 0) index-- }, enabled = index > 0, modifier = Modifier.weight(1f)) {
                        FitText(stringResource(R.string.guide_back))
                    }
                    Button(onClick = { if (last) onFinish() else index++ }, modifier = Modifier.weight(1f).testTag("guide_next")) {
                        FitText(stringResource(if (last) R.string.guide_finish else R.string.guide_next))
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun StepStatus(index: Int, s: GuideState) {
    val lines: List<String> = when (index) {
        1 -> s.anchors.filter { it.kind != com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind.PRAYER }
            .map { "${it.title} · ${clock(it.startMinute)} – ${clock(it.endMinute)}" }
        2 -> if (s.prayerOn) {
            listOf(stringResource(R.string.guide_prayer_on, s.prayerCityId?.let { id -> Cities.byId(id)?.let { if (currentLocale().language == "ar") it.nameAr else it.nameEn } } ?: ""))
        } else {
            emptyList()
        }
        3 -> listOf(stringResource(if (s.energy == EnergyPreset.NIGHT_OWL) R.string.voice_set_night else R.string.voice_set_morning))
        4 -> listOfNotNull(
            stringResource(R.string.guide_tasks_count, s.tasks).takeIf { s.tasks > 0 },
            stringResource(R.string.guide_courses_count, s.courses).takeIf { s.courses > 0 },
        )
        else -> emptyList()
    }
    if (lines.isEmpty()) return
    Text(stringResource(R.string.guide_done_so_far), style = MaterialTheme.typography.titleSmall)
    lines.forEach { line ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).background(Brush.linearGradient(BrandGradient), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.size(8.dp))
            Text(line, style = MaterialTheme.typography.bodyMedium)
        }
    }
    Spacer(Modifier.height(4.dp))
}
