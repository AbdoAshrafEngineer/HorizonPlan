package com.abdelrahmanashraf.horizonplan.domain.voice

/**
 * Sentences where the user changed what the app understood (e.g. task -> fixed time) before saving.
 * Kept only on the phone; the user can export it to improve the next model. This is the real-world test set.
 */
interface CorrectionLog {
    suspend fun record(sentence: String, understood: VoiceItemType, corrected: VoiceItemType)
    suspend fun count(): Int
    /** JSON lines in the training-data format of ml/data (text, type). */
    suspend fun export(): String
}
