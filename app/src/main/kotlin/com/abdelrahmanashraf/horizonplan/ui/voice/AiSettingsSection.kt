package com.abdelrahmanashraf.horizonplan.ui.voice

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.domain.voice.CorrectionLog
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class AiSettingsViewModel @Inject constructor(private val corrections: CorrectionLog) : ViewModel() {
    val correctionCount = MutableStateFlow(0)
    fun refresh() = viewModelScope.launch { correctionCount.value = corrections.count() }
    suspend fun export(): String = corrections.export()
}

/** Settings → understanding: what the built-in classifier does, and sharing your corrections to improve it. */
@Composable
fun AiSettingsSection(viewModel: AiSettingsViewModel = hiltViewModel()) {
    val count by viewModel.correctionCount.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { viewModel.refresh() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("ai_section")) {
        Text(stringResource(R.string.ai_hint), style = MaterialTheme.typography.bodyMedium)
        if (count > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ai_corrections, count), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "HorizonPlan corrections")
                            .putExtra(Intent.EXTRA_TEXT, viewModel.export())
                        context.startActivity(Intent.createChooser(send, null))
                    }
                }) { FitText(stringResource(R.string.ai_corrections_share)) }
            }
        }
    }
}
