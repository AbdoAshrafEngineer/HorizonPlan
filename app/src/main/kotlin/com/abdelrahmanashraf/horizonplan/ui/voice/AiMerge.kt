package com.abdelrahmanashraf.horizonplan.ui.voice

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.voice.AiReading
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceField
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType
import java.time.LocalDate

/**
 * Pure: turns one card into another type, and folds a (checked) model reading into a card.
 * The model only fills what the rules left missing or unsure, and everything it touches is highlighted.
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

    fun apply(d: VoiceDraft, r: AiReading, today: LocalDate, nowMinute: Int): VoiceDraft {
        if (d.type == VoiceItemType.SETTING) return d
        val converted = r.type != null && r.type != VoiceItemType.SETTING && r.type != d.type
        var x = if (converted) convert(d, r.type!!) else d
        val marks = mutableSetOf<VoiceField>()
        val length = r.minutes ?: if (r.start != null && r.end != null) span(r.start, r.end).takeIf { it > 0 } else null
        when (x.type) {
            VoiceItemType.TASK -> {
                if (r.start != null && (x.start == null || VoiceField.TIME in d.parsed.unsure)) {
                    x = x.copy(start = r.start); marks += VoiceField.TIME
                }
                if (length != null && (!x.parsed.durationSaid || converted) && length != x.minutes) {
                    x = x.copy(minutes = length); marks += VoiceField.DURATION
                }
                if (!x.parsed.deadlineSaid) {
                    val day = r.date ?: x.start?.takeIf { r.start != null }?.let { if (it > nowMinute) today else today.plusDays(1) }
                    if (day != null) { x = x.copy(deadline = day); marks += VoiceField.DEADLINE }
                }
            }
            VoiceItemType.ANCHOR -> {
                if (r.start != null && r.end != null && (converted || VoiceField.TIME in x.extraUnsure)) {
                    x = x.copy(anchorStart = r.start, anchorEnd = r.end); marks += VoiceField.TIME
                }
                // A fixed time gets its short name ("الجيم") rather than the whole sentence.
                if (r.name != null && (converted || x.title.length > r.name.length + 12)) x = x.copy(title = r.name)
                if (r.everyDay && x.anchorDate != null) x = x.copy(anchorDate = null, dayMask = Anchor.ALL_DAYS)
                else if (r.date != null && converted) x = x.copy(anchorDate = r.date)
            }
            VoiceItemType.LESSON -> {
                if (r.course != null && (converted || x.course.isBlank())) x = x.copy(course = r.course)
                if (r.lesson != null && (converted || x.lesson.isBlank())) x = x.copy(lesson = r.lesson)
                if (length != null && (converted || VoiceField.DURATION in x.extraUnsure)) {
                    x = x.copy(minutes = length); marks += VoiceField.DURATION
                }
            }
            VoiceItemType.SETTING -> Unit
        }
        return x.copy(extraUnsure = (x.extraUnsure - VoiceField.TITLE) + marks, aiUsed = true)
    }

    private fun span(start: Int, end: Int) = Math.floorMod(end - start, 24 * 60)
}
