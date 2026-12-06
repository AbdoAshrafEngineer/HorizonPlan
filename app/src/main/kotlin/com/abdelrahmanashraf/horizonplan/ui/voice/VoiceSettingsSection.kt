package com.abdelrahmanashraf.horizonplan.ui.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdelrahmanashraf.horizonplan.R
import com.abdelrahmanashraf.horizonplan.ui.common.FitText
import com.abdelrahmanashraf.horizonplan.ui.common.SegmentedChoice

enum class OfflineStatus { INSTALLED, DOWNLOADABLE, MISSING, UNKNOWN }

/** Asks the phone whether offline recognition exists for [language] (Android 13+). */
fun checkOfflineVoice(context: Context, language: String, result: (OfflineStatus) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !SpeechRecognizer.isRecognitionAvailable(context)) {
        result(OfflineStatus.UNKNOWN)
        return
    }
    OfflineVoice.check(context, language, result)
}

/** Starts the system download of the offline model for [language] (Android 13+). */
fun downloadOfflineVoice(context: Context, language: String) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) OfflineVoice.download(context, language)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object OfflineVoice {
    private fun recognizer(context: Context) =
        if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)

    private fun intent(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)

    fun check(context: Context, language: String, result: (OfflineStatus) -> Unit) {
        val r = recognizer(context)
        val code = language.substringBefore('-')
        fun has(list: List<String>) = list.any { it.equals(language, true) || it.substringBefore('-').equals(code, true) }
        r.checkRecognitionSupport(
            intent(language),
            ContextCompat.getMainExecutor(context),
            object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    result(
                        when {
                            has(support.installedOnDeviceLanguages) -> OfflineStatus.INSTALLED
                            has(support.supportedOnDeviceLanguages) || has(support.pendingOnDeviceLanguages) -> OfflineStatus.DOWNLOADABLE
                            else -> OfflineStatus.MISSING
                        },
                    )
                    r.destroy()
                }

                override fun onError(error: Int) {
                    result(OfflineStatus.UNKNOWN)
                    r.destroy()
                }
            },
        )
    }

    fun download(context: Context, language: String) {
        val r = recognizer(context)
        runCatching { r.triggerModelDownload(intent(language)) }
        r.destroy()
    }
}

@Composable
fun VoiceSettingsSection(viewModel: VoiceViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val settings by viewModel.voiceSettings.collectAsStateWithLifecycle()
    val status = remember { mutableStateMapOf<String, OfflineStatus>() }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.voice_language), style = MaterialTheme.typography.bodyLarge)
            SegmentedChoice(
                options = listOf("ar-EG", "en-US"),
                selected = settings.language,
                label = { stringResource(if (it == "ar-EG") R.string.voice_lang_ar else R.string.voice_lang_en) },
                onSelect = { viewModel.setLanguage(it) },
            )
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().clickable { viewModel.setOnlineAllowed(settings.onlineAllowed != true) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stringResource(R.string.voice_online_setting), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.voice_online_setting_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.onlineAllowed == true, onCheckedChange = { viewModel.setOnlineAllowed(it) })
            }
            HorizontalDivider()
            OutlinedButton(onClick = {
                listOf("ar-EG", "en-US").forEach { lang -> checkOfflineVoice(context, lang) { status[lang] = it } }
            }) { FitText(stringResource(R.string.voice_check)) }
            status.forEach { (lang, s) ->
                val name = stringResource(if (lang == "ar-EG") R.string.voice_lang_ar else R.string.voice_lang_en)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when (s) {
                            OfflineStatus.INSTALLED -> stringResource(R.string.voice_check_installed, name)
                            OfflineStatus.DOWNLOADABLE -> stringResource(R.string.voice_check_downloadable, name)
                            OfflineStatus.MISSING -> stringResource(R.string.voice_check_missing, name)
                            OfflineStatus.UNKNOWN -> stringResource(R.string.voice_check_unknown)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (s == OfflineStatus.DOWNLOADABLE) {
                        TextButton(onClick = { downloadOfflineVoice(context, lang) }) { FitText(stringResource(R.string.voice_download)) }
                    }
                }
            }
        }
    }
}
