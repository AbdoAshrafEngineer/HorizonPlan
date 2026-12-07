package com.abdelrahmanashraf.horizonplan.data.ai

import android.content.Context
import com.abdelrahmanashraf.horizonplan.domain.voice.CorrectionLog
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** voice_corrections.jsonl in app storage, newest last, capped so it never grows without bound. */
@Singleton
class FileCorrectionLog @Inject constructor(@ApplicationContext private val context: Context) : CorrectionLog {
    private val file get() = File(context.filesDir, "voice_corrections.jsonl")
    private val lock = Mutex()

    override suspend fun record(sentence: String, understood: VoiceItemType, corrected: VoiceItemType) = withContext(Dispatchers.IO) {
        lock.withLock {
            val line = JSONObject()
                .put("text", sentence)
                .put("type", label(corrected))
                .put("understood", label(understood))
                .put("at", System.currentTimeMillis())
                .toString()
            val lines = (if (file.exists()) file.readLines() else emptyList()) + line
            file.writeText(lines.takeLast(MAX).joinToString("\n", postfix = "\n"))
        }
    }

    override suspend fun count(): Int = withContext(Dispatchers.IO) { if (file.exists()) file.readLines().count { it.isNotBlank() } else 0 }

    override suspend fun export(): String = withContext(Dispatchers.IO) { if (file.exists()) file.readText() else "" }

    private fun label(t: VoiceItemType) = when (t) {
        VoiceItemType.TASK -> "task"
        VoiceItemType.ANCHOR -> "fixed"
        VoiceItemType.LESSON -> "lesson"
        VoiceItemType.SETTING -> "setting"
    }

    private companion object {
        const val MAX = 1000
    }
}
