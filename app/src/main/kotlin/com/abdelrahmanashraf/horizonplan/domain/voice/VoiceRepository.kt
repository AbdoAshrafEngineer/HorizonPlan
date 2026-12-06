package com.abdelrahmanashraf.horizonplan.domain.voice

import kotlinx.coroutines.flow.Flow

interface VoiceRepository {
    val settings: Flow<VoiceSettings>
    suspend fun memory(): VoiceMemory
    suspend fun saveMemory(memory: VoiceMemory)
    suspend fun setLanguage(tag: String)
    suspend fun setOnlineAllowed(allowed: Boolean?)
}
