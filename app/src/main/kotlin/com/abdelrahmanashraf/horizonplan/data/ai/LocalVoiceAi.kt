package com.abdelrahmanashraf.horizonplan.data.ai

import android.content.Context
import com.abdelrahmanashraf.horizonplan.di.DefaultDispatcher
import com.abdelrahmanashraf.horizonplan.domain.voice.AiPrompt
import com.abdelrahmanashraf.horizonplan.domain.voice.AiReading
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceAi
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * LFM2.5 1.2B (or any imported .litertlm) through LiteRT-LM, fully on the phone. CPU backend on purpose: the GPU delegate in
 * LiteRT-LM <= 0.17 can use many GB of memory and get the app killed. The model stays loaded for
 * two minutes after the last use (so a second sentence is fast), then memory is released.
 */
@Singleton
class LocalVoiceAi @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: LocalModelStore,
    @param:DefaultDispatcher private val default: CoroutineDispatcher,
) : VoiceAi {

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + default)
    private var engine: Engine? = null
    private var release: Job? = null

    override suspend fun isReady(): Boolean = store.installed() && store.isEnabled()

    override suspend fun warmUp() {
        withContext(default) { mutex.withLock { loaded(); keepWarm() } }
    }

    override suspend fun read(sentence: String, today: LocalDate, nowMinute: Int): AiReading? = withContext(default) {
        mutex.withLock {
            val e = loaded() ?: return@withLock null
            val reply = runCatching {
                e.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(AiPrompt.system(today, nowMinute)),
                        // Greedy: the same sentence always gives the same answer.
                        samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.1),
                    ),
                ).use { c -> c.sendMessage(AiPrompt.user(sentence)).toString() }
            }.getOrNull()
            keepWarm()
            reply?.let(AiPrompt::parse)
        }
    }

    /** Caller holds [mutex]. Loading takes a few seconds the first time; then it is reused. */
    private fun loaded(): Engine? {
        release?.cancel()
        engine?.let { return it }
        if (!store.installed()) return null
        return runCatching {
            Engine(EngineConfig(modelPath = store.file.absolutePath, backend = Backend.CPU(), cacheDir = context.cacheDir.absolutePath))
                .also { it.initialize() }
        }.getOrNull()?.also { engine = it }
    }

    /** Caller holds [mutex]. Frees the ~1 GB of memory after a quiet spell. */
    private fun keepWarm() {
        release?.cancel()
        release = scope.launch {
            delay(KEEP_LOADED_MS)
            mutex.withLock {
                runCatching { engine?.close() }
                engine = null
            }
        }
    }

    private companion object {
        const val KEEP_LOADED_MS = 120_000L
    }
}
