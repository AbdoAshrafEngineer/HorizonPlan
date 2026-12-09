package com.abdelrahmanashraf.horizonplan.domain.voice

import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import java.time.LocalDate
import kotlin.math.ceil

/** Pure helpers used when voice tasks are saved: duplicates, clashes with anchors, late work. */
object VoiceCapturePlanner {

    /** An open task whose title means the same thing (word overlap), or null. */
    fun similarTask(title: String, tasks: List<Task>): Task? {
        val words = keyWords(title)
        if (words.isEmpty()) return null
        return tasks.filter { !it.isCompleted }
            .map { it to keyWords(it.title) }
            .filter { (_, other) -> other.isNotEmpty() }
            .map { (task, other) ->
                val overlap = words.intersect(other).size.toDouble()
                task to maxOf(overlap / words.union(other).size, overlap / minOf(words.size, other.size) * 0.9)
            }
            .filter { it.second >= 0.7 }
            .maxByOrNull { it.second }?.first
    }

    private fun keyWords(title: String) = VoiceTaskParser.normalize(title)
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .map { if (it.startsWith("ال") && it.length > 4) it.substring(2) else it }
        .filter { it.length > 1 && it !in STOP }
        .toSet()

    private val STOP = setOf("the", "a", "an", "to", "for", "of", "and", "with", "on", "in", "مع", "في", "على", "من", "عن")

    /**
     * A fixed start that overlaps an anchor or prayer moves to the nearest free time after it.
     * Returns the new start and the range it had to avoid (null when there was no clash).
     */
    fun avoidClash(start: Int, minutes: Int, blocked: List<MinuteRange>): Pair<Int, MinuteRange?> {
        var s = start
        var hit: MinuteRange? = null
        repeat(blocked.size + 1) {
            val clash = blocked.firstOrNull { s < it.end && s + minutes > it.start } ?: return s to hit
            if (hit == null) hit = clash
            s = (clash.end + 4) / 5 * 5
        }
        return s.coerceAtMost(24 * 60 - minutes) to hit
    }

    /** Free minutes from [fromMinute] to midnight that no fixed time, prayer or planned work already uses. */
    fun freeMinutes(busy: List<MinuteRange>, fromMinute: Int): Int {
        var free = 0
        var cursor = fromMinute.coerceIn(0, 24 * 60)
        for (r in busy.filter { it.end > cursor }.sortedBy { it.start }) {
            if (r.start > cursor) free += r.start - cursor
            cursor = maxOf(cursor, r.end)
            if (cursor >= 24 * 60) break
        }
        return free + (24 * 60 - cursor).coerceAtLeast(0)
    }

    /** No deadline said: today when it still fits, otherwise tomorrow. */
    fun defaultDeadline(today: LocalDate, minutes: Int, freeToday: Int): LocalDate =
        if (freeToday >= minutes) today else today.plusDays(1)

    /** A later deadline that leaves room for [lateMinutes] more work (about 2 focused hours per day). */
    fun suggestDeadline(deadline: LocalDate, lateMinutes: Int): LocalDate =
        deadline.plusDays(maxOf(1, ceil(lateMinutes / 120.0).toInt()).toLong())

    /** True when the words are mostly Arabic letters (the card then speaks Arabic). */
    fun isArabic(text: String): Boolean {
        val arabic = text.count { it in '؀'..'ۿ' }
        val latin = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        return arabic > latin
    }
}
