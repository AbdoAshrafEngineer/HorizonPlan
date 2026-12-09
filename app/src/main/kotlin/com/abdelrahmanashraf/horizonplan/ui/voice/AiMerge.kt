package com.abdelrahmanashraf.horizonplan.ui.voice

import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceField
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType

/**
 * Pure: turns one card into another type (task <-> fixed time <-> lesson), keeping what was said.
 */
object AiMerge {

    /** Change what an item is (task <-> fixed time <-> lesson), keeping what was said. */
    fun convert(d: VoiceDraft, type: VoiceItemType): VoiceDraft {
        if (type == d.type) return d
        val heard = d.parsed.spoken.trim()
        return when (type) {
            VoiceItemType.ANCHOR -> d.copy(
                type = type,
                anchorStart = d.start ?: d.anchorStart,
                anchorEnd = ((d.start ?: d.anchorStart) + d.minutes) % (24 * 60),
                anchorDate = if (d.type == VoiceItemType.TASK && d.parsed.deadlineSaid) d.deadline else d.anchorDate,
                extraUnsure = emptySet(),
            )
            VoiceItemType.LESSON -> d.copy(type = type, course = d.course.ifBlank { d.title }, lesson = d.lesson.ifBlank { d.title }, extraUnsure = emptySet())
            VoiceItemType.TASK -> d.copy(
                type = type,
                // A task's title is the sentence as said.
                title = heard.ifBlank { if (d.type == VoiceItemType.LESSON) "${d.course} – ${d.lesson}" else d.title },
                minutes = if (d.type == VoiceItemType.ANCHOR) span(d.anchorStart, d.anchorEnd) else d.minutes,
                start = if (d.type == VoiceItemType.ANCHOR) d.anchorStart else d.start,
            )
            VoiceItemType.SETTING -> d
        }
    }

    private fun span(start: Int, end: Int) = Math.floorMod(end - start, 24 * 60)
}
