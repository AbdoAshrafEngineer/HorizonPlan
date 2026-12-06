package com.abdelrahmanashraf.horizonplan.data.voice

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCategory
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceMemory
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceRepository
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceSettings
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

@Singleton
class DataStoreVoiceRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : VoiceRepository {

    override val settings: Flow<VoiceSettings> = dataStore.data.map { p ->
        VoiceSettings(
            language = p[LANGUAGE] ?: "ar-EG",
            onlineAllowed = if (p[ONLINE_ASKED] == true) p[ONLINE] ?: false else null,
        )
    }

    override suspend fun memory(): VoiceMemory = VoiceMemoryCodec.decode(dataStore.data.first()[MEMORY])

    override suspend fun saveMemory(memory: VoiceMemory) {
        dataStore.edit { it[MEMORY] = VoiceMemoryCodec.encode(memory) }
    }

    override suspend fun setLanguage(tag: String) {
        dataStore.edit { it[LANGUAGE] = tag }
    }

    override suspend fun setOnlineAllowed(allowed: Boolean?) {
        dataStore.edit {
            it[ONLINE_ASKED] = allowed != null
            it[ONLINE] = allowed == true
        }
    }

    private companion object {
        val LANGUAGE = stringPreferencesKey("voice_language")
        val ONLINE = booleanPreferencesKey("voice_online")
        val ONLINE_ASKED = booleanPreferencesKey("voice_online_asked")
        val MEMORY = stringPreferencesKey("voice_memory")
    }
}

/** JSON form of [VoiceMemory]; anything unreadable falls back to an empty memory. */
object VoiceMemoryCodec {
    fun encode(m: VoiceMemory): String = JSONObject()
        .put("fixes", JSONObject(m.wordFixes))
        .put("hints", JSONObject().apply {
            m.titleHints.forEach { (k, h) ->
                put(k, JSONObject().put("c", h.category?.name ?: "").put("m", h.minutes ?: 0))
            }
        })
        .toString()

    fun decode(raw: String?): VoiceMemory = runCatching {
        if (raw.isNullOrBlank()) return VoiceMemory()
        val o = JSONObject(raw)
        val fixes = linkedMapOf<String, String>()
        o.optJSONObject("fixes")?.let { f -> f.keys().forEach { k -> fixes[k] = f.getString(k) } }
        val hints = linkedMapOf<String, VoiceMemory.TitleHint>()
        o.optJSONObject("hints")?.let { h ->
            h.keys().forEach { k ->
                val v = h.getJSONObject(k)
                hints[k] = VoiceMemory.TitleHint(
                    category = VoiceCategory.entries.firstOrNull { it.name == v.optString("c") },
                    minutes = v.optInt("m", 0).takeIf { it > 0 },
                )
            }
        }
        VoiceMemory(wordFixes = fixes, titleHints = hints)
    }.getOrDefault(VoiceMemory())
}
