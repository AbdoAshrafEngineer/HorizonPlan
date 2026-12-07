package com.abdelrahmanashraf.horizonplan.ui.voice

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.data.ai.LocalModelStore
import com.abdelrahmanashraf.horizonplan.data.ai.ModelState
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class AiSettingsViewModel @Inject constructor(
    private val store: LocalModelStore,
    private val corrections: com.abdelrahmanashraf.horizonplan.domain.voice.CorrectionLog,
) : ViewModel() {
    val state = store.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelState.Missing)
    val correctionCount = kotlinx.coroutines.flow.MutableStateFlow(0)
    fun refreshCorrections() = viewModelScope.launch { correctionCount.value = corrections.count() }
    suspend fun exportCorrections(): String = corrections.export()
    fun download() = store.download()
    fun cancel() = store.cancel()
    fun delete() = store.delete()
    fun setEnabled(on: Boolean) = store.setEnabled(on)
    fun import(uri: Uri) = viewModelScope.launch { store.import(uri) }
}

/** Settings → optional on-device model: download / import / delete, and an on/off switch. */
@Composable
fun AiSettingsSection(viewModel: AiSettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::import) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("ai_section")) {
        Text(stringResource(R.string.ai_hint), style = MaterialTheme.typography.bodyMedium)
        when (val s = state) {
            ModelState.Missing, ModelState.Failed -> {
                Text(
                    stringResource(if (s == ModelState.Failed) R.string.ai_state_failed else R.string.ai_state_missing),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (s == ModelState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = viewModel::download, modifier = Modifier.weight(1f).testTag("ai_download")) { FitText(stringResource(R.string.ai_download)) }
                    OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) { FitText(stringResource(R.string.ai_import)) }
                }
                Text(stringResource(R.string.ai_wifi), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is ModelState.Downloading -> {
                Text(
                    stringResource(if (s.unpacking) R.string.ai_state_unpacking else R.string.ai_state_downloading, s.percent),
                    style = MaterialTheme.typography.labelLarge,
                )
                LinearProgressIndicator(progress = { s.percent / 100f }, modifier = Modifier.fillMaxWidth())
                if (!s.unpacking) TextButton(onClick = viewModel::cancel) { FitText(stringResource(R.string.ai_cancel)) }
            }
            is ModelState.Ready -> {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.ai_use)) },
                    supportingContent = { Text(stringResource(if (s.builtIn) R.string.ai_state_built_in else R.string.ai_state_ready)) },
                    trailingContent = { Switch(checked = s.enabled, onCheckedChange = viewModel::setEnabled, modifier = Modifier.testTag("ai_switch")) },
                )
                if (!s.builtIn) TextButton(onClick = viewModel::delete) { Text(stringResource(R.string.ai_delete), color = MaterialTheme.colorScheme.error) }
            }
        }
        // Feedback loop: sentences where you corrected the type, to improve the next model (stays on the phone unless shared).
        val count by viewModel.correctionCount.collectAsStateWithLifecycle()
        val context = androidx.compose.ui.platform.LocalContext.current
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.compose.runtime.LaunchedEffect(Unit) { viewModel.refreshCorrections() }
        if (count > 0) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.ai_corrections, count), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch {
                        val text = viewModel.exportCorrections()
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(android.content.Intent.EXTRA_SUBJECT, "HorizonPlan voice corrections")
                            .putExtra(android.content.Intent.EXTRA_TEXT, text)
                        context.startActivity(android.content.Intent.createChooser(send, null))
                    }
                }) { FitText(stringResource(R.string.ai_corrections_share)) }
            }
        }
        Text(stringResource(R.string.ai_license), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
    }
}
