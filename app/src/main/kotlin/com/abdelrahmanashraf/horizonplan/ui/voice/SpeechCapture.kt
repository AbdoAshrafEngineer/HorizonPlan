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
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastPartial = ""
    /** Finger still down: recognizer sessions that end on a pause are restarted and joined. */
    private var holding = false
    private var heard = ""
    private var language = "ar-EG"
    private var online = false
    private var confidence = 1f
    private var usingOnDevice = false
    private var finished = false

    val isAvailable: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun start(language: String, onlineAllowed: Boolean) {
        cancel()
        finished = false
        lastPartial = ""
        heard = ""
        holding = true
        confidence = 1f
        this.language = language
        online = onlineAllowed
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
                    onEvent(SpeechEvent.Partial(join(heard, text)))
                }
            }

            override fun onResults(results: Bundle?) {
                if (finished) return
                val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                val text = texts.firstOrNull()?.takeIf { it.isNotBlank() } ?: lastPartial
                // -1 / missing means the engine gives no score: treat as confident, the parser still checks.
                scores?.firstOrNull()?.takeIf { it >= 0f }?.let { confidence = minOf(confidence, it) }
                heard = join(heard, text)
                lastPartial = ""
                release()
                // The engine ended on a pause but the finger is still down: keep listening.
                if (holding) begin(language, onDevice = usingOnDevice, onlineAllowed = online) else deliver()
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
                    error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || lastPartial.isNotBlank() -> {
                        // A pause or silence: keep what was heard; restart while the finger is down.
                        if (lastPartial.isNotBlank()) {
                            heard = join(heard, lastPartial)
                            lastPartial = ""
                            confidence = minOf(confidence, 0.6f)
                        }
                        release()
                        when {
                            !holding -> deliver()
                            // Give a busy engine a moment instead of asking again in a tight loop.
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> handler.postDelayed({
                                if (holding && recognizer == null) begin(language, onDevice = usingOnDevice, onlineAllowed = online)
                            }, 250)
                            else -> begin(language, onDevice = usingOnDevice, onlineAllowed = online)
                        }
                    }
                    else -> {
                        Log.w(TAG, "Recognition error $error")
                        release()
                        if (heard.isNotBlank() || error == SpeechRecognizer.ERROR_CLIENT) {
                            holding = false
                            deliver()   // keep everything said so far
                        } else {
                            finished = true
                            onEvent(SpeechEvent.Failed(error))
                        }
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
            // Type exactly what was heard: no "***" masking (Android 13+).
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) putExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, false)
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

    /** Finger lifted: finish the current session and deliver everything heard. */
    fun stop() {
        holding = false
        if (recognizer == null) deliver() else recognizer?.stopListening()
    }

    private fun deliver() {
        if (finished) return
        finished = true
        val text = heard.trim()
        onEvent(if (text.isBlank()) SpeechEvent.NoMatch else SpeechEvent.Final(text, confidence, usingOnDevice || !online))
    }

    private fun join(a: String, b: String) = listOf(a.trim(), b.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    fun cancel() {
        holding = false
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
        /** Safety cap for one hold (very long brain-dumps are split by the user anyway). */
        const val MAX_MILLIS = 180_000L
        // SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED / ERROR_LANGUAGE_UNAVAILABLE (API 31) as literals.
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
