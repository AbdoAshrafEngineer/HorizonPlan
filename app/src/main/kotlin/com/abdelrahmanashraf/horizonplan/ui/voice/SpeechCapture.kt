package com.abdelrahmanashraf.horizonplan.ui.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/** What the recognizer is doing, for the live sheet. */
sealed interface SpeechEvent {
    data class Partial(val text: String) : SpeechEvent
    data class Final(val text: String, val confidence: Float, val offline: Boolean) : SpeechEvent
    /** Nothing usable was heard. */
    data object NoMatch : SpeechEvent
    /** Offline recognition is not available for this language and online use was not allowed (yet). */
    data object OfflineUnavailable : SpeechEvent
    data class Failed(val code: Int) : SpeechEvent
}

/**
 * Hold-to-talk wrapper around Android's [SpeechRecognizer].
 *
 * Offline first: the on-device recognizer (Android 13+) or the regular one with
 * EXTRA_PREFER_OFFLINE. If offline recognition is missing for the language, it falls back to the
 * phone's online recognizer only when [onlineAllowed] is true. Audio is never stored.
 */
class SpeechCapture(private val context: Context, private val onEvent: (SpeechEvent) -> Unit) {

    private var recognizer: SpeechRecognizer? = null
    private var lastPartial = ""
    private var usingOnDevice = false
    private var finished = false

    val isAvailable: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(language: String, onlineAllowed: Boolean) {
        cancel()
        finished = false
        lastPartial = ""
        val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        begin(language, onDevice = onDevice, onlineAllowed = onlineAllowed)
    }

    private fun begin(language: String, onDevice: Boolean, onlineAllowed: Boolean) {
        usingOnDevice = onDevice
        val r = if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    lastPartial = text
                    onEvent(SpeechEvent.Partial(text))
                }
            }

            override fun onResults(results: Bundle?) {
                if (finished) return
                finished = true
                val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                val text = texts.firstOrNull()?.takeIf { it.isNotBlank() } ?: lastPartial
                // -1 / missing means the engine gives no score: treat as confident, the parser still checks.
                val confidence = scores?.firstOrNull()?.takeIf { it >= 0f } ?: 1f
                onEvent(if (text.isBlank()) SpeechEvent.NoMatch else SpeechEvent.Final(text, confidence, usingOnDevice || !onlineAllowed))
                release()
            }

            override fun onError(error: Int) {
                if (finished) return
                val languageMissing = error == ERROR_LANGUAGE_NOT_SUPPORTED || error == ERROR_LANGUAGE_UNAVAILABLE
                when {
                    languageMissing && usingOnDevice && onlineAllowed -> {
                        // No offline model for this language: retry with the phone's (online) recognizer.
                        release()
                        begin(language, onDevice = false, onlineAllowed = true)
                    }
                    languageMissing || (error == SpeechRecognizer.ERROR_NETWORK && !onlineAllowed) -> {
                        finished = true
                        onEvent(SpeechEvent.OfflineUnavailable)
                        release()
                    }
                    lastPartial.isNotBlank() -> {
                        finished = true
                        onEvent(SpeechEvent.Final(lastPartial, 0.6f, usingOnDevice))
                        release()
                    }
                    error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        finished = true
                        onEvent(SpeechEvent.NoMatch)
                        release()
                    }
                    else -> {
                        finished = true
                        Log.w(TAG, "Recognition error $error")
                        onEvent(SpeechEvent.Failed(error))
                        release()
                    }
                }
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !onlineAllowed || onDevice)
            // Hold-to-talk: do not cut the user off during short pauses.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 60_000L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        try {
            r.startListening(intent)
        } catch (e: SecurityException) {
            Log.w(TAG, "Microphone not allowed", e)
            finished = true
            onEvent(SpeechEvent.Failed(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
            release()
        }
    }

    /** Finger lifted: finish and deliver the result. */
    fun stop() {
        recognizer?.stopListening()
    }

    fun cancel() {
        finished = true
        recognizer?.cancel()
        release()
    }

    private fun release() {
        recognizer?.destroy()
        recognizer = null
    }

    companion object {
        private const val TAG = "SpeechCapture"
        const val MAX_MILLIS = 60_000L
        // SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED / ERROR_LANGUAGE_UNAVAILABLE (API 31) as literals.
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
