package com.abdelrahmanashraf.horizonplan.domain.voice

import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import org.json.JSONObject

/** What the on-device model read from one sentence. Every field may be missing. */
data class AiReading(
    val type: VoiceItemType? = null,
    val start: Int? = null,
    val end: Int? = null,
    val minutes: Int? = null,
    val date: LocalDate? = null,
    val everyDay: Boolean = false,
    val course: String? = null,
    val lesson: String? = null,
    /** Short name for a fixed time ("الجيم", "Work"), copied from the sentence. */
    val name: String? = null,
)

/** On-device model (LFM2.5 350M fine-tuned for HorizonPlan, built into the app). The rule parser always runs first; this only helps when it is unsure. */
interface VoiceAi {
    /** Model file present and the switch is on. */
    suspend fun isReady(): Boolean

    /** Load the model ahead of time (called when the mic is pressed or typing starts). */
    suspend fun warmUp() {}

    /** One sentence in, a reading out; null when the model is missing, slow or unreadable. */
    suspend fun read(sentence: String, today: LocalDate, nowMinute: Int): AiReading?
}

/** Prompt, output reading and the "no invented numbers" check. Pure, so it is unit-tested. */
object AiPrompt {

    /** Exactly the instruction the on-device model was fine-tuned with (ml/system_prompt.txt; a test keeps them equal). */
    const val SYSTEM = "Planner sentence in Arabic or English. Reply with JSON only: {\"type\":\"task\"|\"fixed\"|\"lesson\"} plus \"name\" for fixed, \"course\" and \"lesson\" for lesson, copied from the sentence."

    /** The fine-tuned model needs no date or examples: it only names the type and the words to keep. */
    @Suppress("UNUSED_PARAMETER")
    fun system(today: LocalDate, nowMinute: Int): String = SYSTEM

    fun user(sentence: String): String = sentence.trim()

    /** Reads the first {...} in the reply; tolerant of extra words or code fences around it. */
    fun parse(raw: String): AiReading? {
        // Some models write a <think>…</think> section first; only the answer after it counts.
        val reply = raw.replace(Regex("(?s)<think>.*?</think>"), "").substringAfter("</think>")
        val from = reply.indexOf('{')
        val to = reply.lastIndexOf('}')
        if (from < 0 || to <= from) return null
        val o = runCatching { JSONObject(reply.substring(from, to + 1)) }.getOrNull() ?: return null
        fun str(k: String) = o.optString(k, "").takeIf { it.isNotBlank() && it != "null" }
        val type = when (str("type")?.lowercase()) {
            "task" -> VoiceItemType.TASK
            "fixed", "anchor", "fixed_time" -> VoiceItemType.ANCHOR
            "lesson", "course" -> VoiceItemType.LESSON
            else -> null
        }
        return AiReading(
            type = type,
            start = str("start")?.let(::minuteOf),
            end = str("end")?.let(::minuteOf),
            minutes = if (o.has("minutes") && !o.isNull("minutes")) o.optInt("minutes", -1).takeIf { it in 1..24 * 60 } else null,
            date = str("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            everyDay = o.optBoolean("every_day", false),
            course = str("course"),
            lesson = str("lesson"),
            name = str("name"),
        )
    }

    /** Keeps only what the sentence supports, so the model can never invent a time, length, date or name. */
    fun trusted(r: AiReading, sentence: String): AiReading {
        val n = VoiceTaskParser.normalize(sentence)
        val words = n.split(Regex("[\\s,،.:]+")).filter { it.isNotBlank() }
        val nums = mutableSetOf<Int>()
        Regex("\\d+").findAll(n).forEach { m -> m.value.toIntOrNull()?.let(nums::add) }
        words.forEach { w -> (VoiceTaskParser.NUMBER_WORDS[w] ?: VoiceTaskParser.NUMBER_WORDS[w.removePrefix("و")])?.let(nums::add) }
        val half = words.any { it == "نص" || it == "ونص" || it == "half" }
        val quarter = words.any { it == "ربع" || it == "الا" || it == "quarter" }
        val hourWords = mapOf("ساعه" to 1, "الساعه" to 1, "ساعتين" to 2, "hour" to 1)
        val hoursSaid = words.mapNotNull { hourWords[it] }.toSet()

        fun clockOk(m: Int?): Boolean {
            if (m == null) return false
            val h = m / 60
            val mm = m % 60
            val hourOk = h in nums || (h % 12) in nums || (h % 12 == 0 && 12 in nums)
            val minOk = mm == 0 || mm in nums || (mm == 30 && half) || ((mm == 15 || mm == 45) && quarter)
            return hourOk && minOk
        }
        val start = r.start.takeIf { clockOk(it) }
        val end = r.end.takeIf { clockOk(it) }
        val minutes = r.minutes?.takeIf { m ->
            m in nums || (m % 60 == 0 && (m / 60 in nums || m / 60 in hoursSaid)) ||
                (m % 60 == 30 && half && (m / 60 in nums || m / 60 in hoursSaid || m == 30)) ||
                (start != null && end != null && Math.floorMod(end - start, 24 * 60) == m)
        }
        val dateSaid = words.any { w ->
            VoiceTaskParser.DAY_WORDS.containsKey(w.removePrefix("ال").removePrefix("يوم")) || w in DATE_WORDS
        } || nums.any { it in 1..31 } && words.any { it in MONTH_HINTS }
        fun inSentence(s: String?) = s?.takeIf { v -> VoiceTaskParser.normalize(v).split(" ").all { it.isBlank() || it in words } }
        return r.copy(
            start = start,
            end = end,
            minutes = minutes,
            date = r.date.takeIf { dateSaid },
            everyDay = r.everyDay && words.any { it in EVERY_WORDS },
            course = inSentence(r.course),
            lesson = inSentence(r.lesson),
            name = inSentence(r.name),
        )
    }

    private fun minuteOf(s: String): Int? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(s.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val mm = m.groupValues[2].toInt()
        return if (h in 0..24 && mm in 0..59) (h * 60 + mm) % (24 * 60) else null
    }

    private fun hhmm(m: Int) = "%02d:%02d".format(Locale.ROOT, m / 60, m % 60)

    private val DATE_WORDS = setOf("النهارده", "انهارده", "بكره", "بكرا", "بعد", "today", "tomorrow", "tonight", "الليله")
    private val MONTH_HINTS = setOf("يناير", "فبراير", "مارس", "ابريل", "مايو", "يونيو", "يوليو", "اغسطس", "سبتمبر", "اكتوبر", "نوفمبر", "ديسمبر",
        "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
    private val EVERY_WORDS = setOf("كل", "يوميا", "every", "daily", "weekdays")
}
