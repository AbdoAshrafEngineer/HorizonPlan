package com.abdelrahmanashraf.horizonplan.domain.voice

/** Voice preferences. [onlineAllowed] null = not asked yet. */
data class VoiceSettings(
    /** Recognizer language: "ar-EG" (also understands English words) or "en-US". */
    val language: String = "ar-EG",
    val onlineAllowed: Boolean? = null,
)

/** Learns from what you save, so the next recording needs fewer fixes. Pure, all on the phone. */
object VoiceLearning {
    const val MAX_WORD_FIXES = 200
    const val MAX_TITLE_HINTS = 300

    /**
     * [heardTitle] is what the parser produced, [savedTitle] what you saved. When you corrected
     * single words ("Zakat report" -> "ZATCA report") the heard word is remembered as your word.
     */
    fun learn(
        memory: VoiceMemory,
        heardTitle: String,
        savedTitle: String,
        category: VoiceCategory,
        minutes: Int,
        /** What the hint is remembered by; defaults to the saved title. */
        hintKey: String = savedTitle,
    ): VoiceMemory {
        val fixes = LinkedHashMap(memory.wordFixes)
        val heard = heardTitle.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val saved = savedTitle.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (heard.size == saved.size && heard.isNotEmpty()) {
            heard.zip(saved).forEach { (h, s) ->
                val key = VoiceTaskParser.normalize(h)
                if (key != VoiceTaskParser.normalize(s) && key.length > 1) {
                    fixes.remove(key)
                    fixes[key] = s
                }
            }
        }
        val hints = LinkedHashMap(memory.titleHints)
        val titleKey = VoiceTaskParser.normalize(hintKey)
        if (titleKey.isNotBlank()) {
            hints.remove(titleKey)
            hints[titleKey] = VoiceMemory.TitleHint(category, minutes)
        }
        return memory.copy(wordFixes = fixes.trimOldest(MAX_WORD_FIXES), titleHints = hints.trimOldest(MAX_TITLE_HINTS))
    }

    private fun <K, V> LinkedHashMap<K, V>.trimOldest(max: Int): Map<K, V> {
        while (size > max) remove(keys.first())
        return this
    }
}
