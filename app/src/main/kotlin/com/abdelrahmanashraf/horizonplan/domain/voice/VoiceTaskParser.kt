package com.abdelrahmanashraf.horizonplan.domain.voice

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** Which parts of a voice task the parser is not sure about (shown highlighted on the confirm card). */
enum class VoiceField { TITLE, DURATION, DEADLINE, TIME, PRIORITY, CATEGORY }

/** Prayer names that can be used as times ("before Maghrib"). */
enum class PrayerWord { FAJR, DHUHR, ASR, MAGHRIB, ISHA }

/** Category ids match [com.abdelrahmanashraf.horizonplan.domain.model.Category] task categories. */
enum class VoiceCategory { CODE, STUDY, WRITING, ADMIN, ERRAND }

data class ParsedVoiceTask(
    /** Exactly what was said for this task, word for word (the user's wish: no rewriting). */
    val title: String,
    /** The words this task came from (kept on the task as "You said"). */
    val spoken: String,
    val durationMinutes: Int,
    val durationSaid: Boolean,
    val deadline: LocalDate,
    val deadlineSaid: Boolean,
    /** Fixed start (pins the block), minute of day, on [deadline]'s day when set. */
    val fixedStartMinute: Int? = null,
    /** "before Maghrib": the deadline is that prayer on [deadline]'s day. */
    val beforePrayer: PrayerWord? = null,
    val priority: Int = 3,
    val prioritySaid: Boolean = false,
    val category: VoiceCategory,
    val categoryGuessed: Boolean = true,
    /** 1 low, 2 medium, 3 high (CognitiveLoad). */
    val load: Int = 2,
    val unsure: Set<VoiceField> = emptySet(),
    /** The words left after time/date/priority words: only for understanding (category, similar tasks, hints). */
    val core: String = title,
) {
    /** Safe to save without a confirmation tap. */
    val isConfident: Boolean
        get() = unsure.isEmpty() && durationSaid && deadlineSaid && core.isNotBlank()
}

/** What the app has learned from your corrections (all on this phone). */
data class VoiceMemory(
    /** Normalized heard word -> what you meant ("زكاه" -> "ZATCA"). */
    val wordFixes: Map<String, String> = emptyMap(),
    /** Normalized title -> your usual category / minutes ("gym" -> ERRAND, 45). */
    val titleHints: Map<String, TitleHint> = emptyMap(),
    /** Your most used category, for titles that give no hint. */
    val usualCategory: VoiceCategory = VoiceCategory.ADMIN,
) {
    data class TitleHint(val category: VoiceCategory? = null, val minutes: Int? = null)
}

/**
 * Turns one recognized sentence (Egyptian Arabic, English, or both mixed, as speech recognizers
 * write it - including English words spelled in Arabic letters) into tasks.
 *
 * Pure and deterministic: no Android types, the clock and prayer times are passed in.
 */
class VoiceTaskParser(
    private val today: LocalDate,
    internal val nowMinute: Int,
    private val weekStart: DayOfWeek = DayOfWeek.SATURDAY,
    /** Minute of day of a prayer on a date (works even when prayer blocks are off). */
    private val prayerMinute: (LocalDate, PrayerWord) -> Int? = { _, _ -> null },
    private val memory: VoiceMemory = VoiceMemory(),
) {

    fun parse(text: String, recognizerConfidence: Float = 1f): List<ParsedVoiceTask> {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return emptyList()
        val tags = arrayOfNulls<Tag>(tokens.size)
        tagAll(tokens, tags)
        return segment(tokens, tags).mapNotNull { build(tokens, tags, it, recognizerConfidence) }
    }

    // ------------------------------------------------------------------ tokens

    /**
     * [orig] is exactly what was heard (shown in titles); [n] is only for understanding.
     * [gluedTo] is set when this piece was cut from the same spoken word as that token,
     * so titles put them back together without a space ("ومهم", "Python3").
     */
    private class Tok(val orig: String, val n: String, val gluedTo: Tok? = null)

    private fun tokenize(text: String): List<Tok> {
        val out = mutableListOf<Tok>()
        for (word in text.split(Regex("\\s+"))) {
            if (word.isBlank()) continue
            val pieces = word
                .replace(Regex("[،,;؛]|(?<!\\d):|:(?!\\d)"), " , ")
                .replace(Regex("[.!?؟]+$"), " , ")
                .replace(Regex("(\\d)([a-zA-Z؀-ۿ])"), "$1 $2")   // "2h", "45min", "٣ساعات"
                .replace(Regex("([a-zA-Z؀-ۿ])(\\d)"), "$1 $2")
                .split(Regex("\\s+"))
            var prev: Tok? = null
            for (raw in pieces) {
                if (raw.isBlank()) continue
                val core = raw.trim('"', '\'', '(', ')', '«', '»', '-', '_')
                if (core.isEmpty()) continue
                fun add(t: Tok) { out += t; prev = t }
                val n = normalize(core)
                // A learned fix only changes how the word is understood, never how it is written.
                val fixed = memory.wordFixes[n] ?: if (n.startsWith("ال")) memory.wordFixes[n.substring(2)] else null
                if (fixed != null) {
                    fixed.split(" ").filter { it.isNotBlank() }.forEachIndexed { i, f ->
                        add(if (i == 0) Tok(core, normalize(f), prev) else Tok("", normalize(f), prev))
                    }
                    continue
                }
                // Split attached Arabic "و" (and) when the rest is a word we know: "ومهم", "ونص", "وبعدين".
                if (n.length > 2 && n[0] == 'و' && n !in NUMBER_WORDS && known(n.substring(1))) {
                    add(Tok(core.substring(0, 1), "و", prev))
                    add(Tok(core.substring(1), n.substring(1), prev))
                    continue
                }
                add(Tok(core, n, prev))
            }
        }
        return out
    }

    /** Joins heard words exactly: pieces of one spoken word stay together, the rest get one space. */
    private fun joinHeard(words: List<Tok>): String = buildString {
        var last: Tok? = null
        for (t in words) {
            if (t.orig.isEmpty()) { if (t.gluedTo != null && t.gluedTo === last) last = t; continue }
            if (isNotEmpty() && !(t.gluedTo != null && t.gluedTo === last)) append(' ')
            append(t.orig)
            last = t
        }
    }

    private fun known(w: String) = w in NUMBER_WORDS || w in SEPARATORS || w in PRIORITY_WORDS ||
        w in DAY_WORDS || w in FILLER || w in HALF_WORDS || w == "ربع" || w == "تلت" || w == "بعدين" ||
        w == "الساعه" || w == "ساعه" || w == "ساعتين" || w == "كمان" || w == "مهم" || w == "بكره" || w == "غدا" || w == "اليوم" ||
        w.startsWith("ال") && w.substring(2) in DAY_WORDS

    // ------------------------------------------------------------------ tagging

    private sealed class Tag {
        object Sep : Tag()
        object Filler : Tag()
        /** Second and later words of a multi-word phrase. */
        object Cont : Tag()
        class Duration(val minutes: Int) : Tag()
        class Date(val date: LocalDate) : Tag()
        /** [inferred]: PM was assumed because the hour had passed today. [deadline]: "before 5" (not a fixed start). */
        class Time(val minute: Int, val inferred: Boolean, val deadline: Boolean = false) : Tag()
        class Prayer(val prayer: PrayerWord) : Tag()
        class Priority(val value: Int) : Tag()
        class Load(val value: Int) : Tag()
    }

    private fun tagAll(t: List<Tok>, tags: Array<Tag?>) {
        var i = 0
        while (i < t.size) {
            val m = matchAt(t, i)
            if (m == null) {
                i++
                continue
            }
            for (k in i until i + m.first) tags[k] = if (k == i) m.second else Tag.Cont
            i += m.first
        }
        // "قبل الساعه 5" / "by 5 pm" is a deadline, not a fixed start.
        for (k in 1 until t.size) {
            val tag = tags[k]
            if (tag is Tag.Time && t[k - 1].n in DEADLINE_MARKERS && tags[k - 1] == null) {
                tags[k] = Tag.Time(tag.minute, tag.inferred, deadline = true)
                tags[k - 1] = Tag.Filler
            }
        }
        // Only glue words right before a time/date/duration ("لحد يوم الأحد", "by Thursday") and the
        // "and" between tasks leave the title; every other word stays exactly as heard.
        for (k in t.indices) {
            if (tags[k] != null) continue
            val next = tags.getOrNull(k + 1)
            val beforeSpan = next != null && next != Tag.Filler && next != Tag.Sep && next != Tag.Cont
            if (t[k].n in setOf("و", "and") || (t[k].n in FILLER && beforeSpan)) tags[k] = Tag.Filler
        }
        for (k in t.indices) if (tags[k] == null && t[k].n in SEPARATORS) tags[k] = Tag.Sep
    }


    /** Longest known phrase starting at [i]: (length, tag). */
    private fun matchAt(t: List<Tok>, i: Int): Pair<Int, Tag>? =
        listOfNotNull(
            duration(t, i), time(t, i), date(t, i), prayer(t, i), priority(t, i), load(t, i),
        ).maxByOrNull { it.first }

    private fun w(t: List<Tok>, i: Int): String = t.getOrNull(i)?.n ?: ""

    // ---------------- numbers
    /** (tokens used, value) for "3", "1.5", "تلاته", "two", "a"/"an". */
    private fun number(t: List<Tok>, i: Int): Pair<Int, Double>? {
        val s = w(t, i)
        s.toDoubleOrNull()?.let { return 1 to it }
        NUMBER_WORDS[s]?.let { return 1 to it.toDouble() }
        return null
    }

    // ---------------- durations
    private fun duration(t: List<Tok>, i: Int): Pair<Int, Tag>? {
        var j = i
        if (w(t, j) in setOf("for", "لمده", "مدته", "مده", "حوالي", "about", "around")) j++
        val start = j
        var minutes: Double? = null
        // Arabic fixed forms.
        when (w(t, j)) {
            "ساعه", "hour" -> if (w(t, j - 1) != "الساعه") { minutes = 60.0; j++ }
            "ساعتين" -> { minutes = 120.0; j++ }
            "دقيقتين" -> { minutes = 2.0; j++ }
            "نص", "half" -> if (w(t, j + 1) in HOUR_WORDS || (w(t, j + 1) in setOf("an", "a") && w(t, j + 2) in HOUR_WORDS)) {
                minutes = 30.0; j += if (w(t, j + 1) in HOUR_WORDS) 2 else 3
            }
            "ربع" -> if (w(t, j + 1) in HOUR_WORDS) { minutes = 15.0; j += 2 }
            "تلت" -> if (w(t, j + 1) in HOUR_WORDS) { minutes = 20.0; j += 2 }
            "an", "a" -> if (w(t, j + 1) in HOUR_WORDS) { minutes = 60.0; j += 2 }
        }
        if (minutes == null) {
            val num = number(t, j) ?: return null
            val unitAt = j + num.first
            val unit = w(t, unitAt)
            when {
                unit in HOUR_WORDS || unit in setOf("ساعات", "hours", "hrs", "hr", "h") -> {
                    minutes = num.second * 60; j = unitAt + 1
                    if (unit == "h" && w(t, j).toIntOrNull() != null) { minutes += w(t, j).toInt(); j++ }   // "1h 30"
                }
                unit in MINUTE_WORDS -> { minutes = num.second; j = unitAt + 1 }
                unit == "and" && w(t, unitAt + 1) == "a" && w(t, unitAt + 2) == "half" && w(t, unitAt + 3) in HOUR_WORDS + "hours" -> {
                    minutes = (num.second + 0.5) * 60; j = unitAt + 4
                }
                else -> return null
            }
        }
        // "... and a half", "ونص", "وربع", "الا ربع", "و 15 دقيقه"
        var m = minutes
        if (w(t, j) == "و" || w(t, j) == "and") {
            when {
                w(t, j + 1) == "نص" -> { m += 30.0; j += 2 }
                w(t, j + 1) == "ربع" -> { m += 15.0; j += 2 }
                w(t, j + 1) == "تلت" -> { m += 20.0; j += 2 }
                w(t, j + 1) == "a" && w(t, j + 2) == "half" -> { m += 30.0; j += 3 }
                number(t, j + 1) != null && w(t, j + 2) in MINUTE_WORDS -> { m += number(t, j + 1)!!.second; j += 3 }
            }
        } else if (w(t, j) == "الا" && w(t, j + 1) == "ربع") {
            m -= 15.0; j += 2
        }
        if (j == start) return null
        // Exactly as said ("50 minutes" stays 50); only absurd values are capped.
        return (j - i) to Tag.Duration(Math.round(m).toInt().coerceIn(1, 16 * 60))
    }

    // ---------------- clock times
    private fun time(t: List<Tok>, i: Int): Pair<Int, Tag>? {
        var j = i
        val lead = w(t, j)
        // "بعد العصر" / "after Maghrib": start half an hour after the prayer begins.
        if (lead in setOf("بعد", "after") && PRAYER_WORDS[w(t, j + 1)] != null) {
            val at = prayerMinute(today, PRAYER_WORDS.getValue(w(t, j + 1))) ?: return null
            return 2 to Tag.Time(((at + 30 + 4) / 5 * 5).coerceAtMost(23 * 60 + 55), inferred = false)
        }
        val hasLead = lead == "الساعه" || lead == "at" || lead == "@"
        if (hasLead) j++
        // "5:30" / "17:45"
        val clock = Regex("^(\\d{1,2}):(\\d{2})$").find(w(t, j))
        var hour: Int
        var minute = 0
        if (clock != null) {
            hour = clock.groupValues[1].toInt(); minute = clock.groupValues[2].toInt(); j++
        } else {
            val num = number(t, j) ?: return null
            if (num.second % 1.0 != 0.0) return null
            hour = num.second.toInt(); j += num.first
            // A bare number is a time only with "الساعه"/"at" or am/pm after it.
            if (!hasLead && w(t, j) !in AM_WORDS + PM_WORDS) return null
            if (w(t, j) in MINUTE_WORDS || w(t, j) in HOUR_WORDS + "ساعات") return null
        }
        if (hour !in 0..23 || minute !in 0..59) return null
        when {
            w(t, j) == "و" && w(t, j + 1) == "نص" -> { minute = 30; j += 2 }
            w(t, j) == "و" && w(t, j + 1) == "ربع" -> { minute = 15; j += 2 }
            w(t, j) == "و" && w(t, j + 1) == "تلت" -> { minute = 20; j += 2 }
            w(t, j) == "الا" && w(t, j + 1) == "ربع" -> { minute = 45; hour -= 1; j += 2 }
        }
        var inferred = false
        val period = w(t, j)
        when {
            period in AM_WORDS -> { j++; if (hour == 12) hour = 0 }
            period in PM_WORDS -> { j++; if (hour in 1..11) hour += 12 }
            period == "بالليل" || period == "بليل" -> { j++; if (hour in 1..11) hour += 12 }
            period in PRAYER_WORDS.keys -> { j++; if (hour in 1..11 && period != "الفجر") hour += 12 }   // "الساعه 5 المغرب"
            hour in 1..6 -> hour += 12            // Egyptian usage: "الساعه 5" = 5 PM
            hour in 7..11 && hour * 60 + minute <= nowMinute -> { hour += 12; inferred = true }
        }
        if (hour == 24) hour = 0
        return (j - i) to Tag.Time(hour * 60 + minute, inferred)
    }

    // ---------------- dates
    private fun date(t: List<Tok>, i: Int): Pair<Int, Tag>? {
        var j = i
        if (w(t, j) in DEADLINE_MARKERS) j++
        if (w(t, j) in setOf("يوم", "on", "the", "this")) j++
        val s = w(t, j)
        val s2 = w(t, j + 1)
        fun ok(len: Int, d: LocalDate) = (j + len - i) to Tag.Date(d) as Tag
        when {
            s in setOf("النهارده", "النهاردا", "today", "tonight", "انهارده", "الليله", "اليوم") && !(s == "اليوم" && w(t, j - 1) == "كل") -> return ok(1, today)
            s in setOf("بالليل", "بليل") && j == i -> return ok(1, today)
            s == "بعد" && s2 in setOf("بكره", "بكرا", "غد", "الغد") -> return ok(2, today.plusDays(2))
            s in setOf("بكره", "بكرا", "tomorrow") -> return ok(1, today.plusDays(1))
            // "غدا" is tomorrow in standard Arabic, but lunch in "اعمل غدا".
            s == "غدا" && w(t, j - 1) !in LUNCH_VERBS -> return ok(1, today.plusDays(1))
            s == "day" && s2 == "after" && w(t, j + 2) == "tomorrow" -> return ok(3, today.plusDays(2))
            s == "بعد" && s2 == "يومين" -> return ok(2, today.plusDays(2))
            s == "بعد" && s2 == "يوم" -> return ok(2, today.plusDays(1))
            s == "بعد" && s2 in setOf("اسبوع", "اسبوعين") -> return ok(2, today.plusDays(if (s2 == "اسبوع") 7 else 14))
            s == "بعد" && number(t, j + 1) != null && w(t, j + 2) in setOf("ايام", "يوم") ->
                return ok(3, today.plusDays(number(t, j + 1)!!.second.toLong()))
            s == "in" && number(t, j + 1) != null && w(t, j + 2) in setOf("days", "day") ->
                return ok(3, today.plusDays(number(t, j + 1)!!.second.toLong()))
            s == "in" && s2 in setOf("a", "one") && w(t, j + 2) == "week" -> return ok(3, today.plusDays(7))
            s in setOf("next", "الاسبوع") && s2 in setOf("week", "الجاي", "الجاى") -> return ok(2, today.plusDays(7))
            (s == "end" && s2 == "of") -> {
                var k = j + 2
                if (w(t, k) in setOf("the", "this")) k++
                if (w(t, k) == "week") return ok(k + 1 - j, endOfWeek())
                if (w(t, k) == "month") return ok(k + 1 - j, today.with(TemporalAdjusters.lastDayOfMonth()))
            }
            s in setOf("اخر", "نهايه") && s2 in setOf("الاسبوع", "الاسبوع ده") -> return ok(2, endOfWeek())
            s in setOf("اخر", "نهايه") && s2 == "الشهر" -> return ok(2, today.with(TemporalAdjusters.lastDayOfMonth()))
        }
        // Weekdays: "الاحد", "يوم الحد", "sunday", "next sunday", "الاحد الجاي".
        var k = j
        if (w(t, k) == "next") k++
        val day = weekday(w(t, k), t.getOrNull(k)?.let { k > j || w(t, k - 1) == "يوم" || it.n.startsWith("ال") } ?: false)
        if (day != null) {
            var len = k - j + 1
            if (w(t, k + 1) in setOf("الجاي", "الجاى", "اللي", "الي")) len++
            return ok(len, nextWeekday(day))
        }
        // Calendar dates: "15 december", "december 15", "15/12", "١٥ ديسمبر".
        val slash = Regex("^(\\d{1,2})[/\\-](\\d{1,2})$").find(s)
        if (slash != null) {
            val d = slash.groupValues[1].toInt()
            val mo = slash.groupValues[2].toInt()
            calendar(d, mo)?.let { return ok(1, it) }
        }
        val n1 = number(t, j)
        if (n1 != null && n1.second % 1.0 == 0.0 && MONTHS[w(t, j + n1.first)] != null) {
            calendar(n1.second.toInt(), MONTHS.getValue(w(t, j + n1.first)))?.let { return ok(n1.first + 1, it) }
        }
        if (MONTHS[s] != null) {
            val n2 = number(t, j + 1)
            if (n2 != null && n2.second % 1.0 == 0.0) calendar(n2.second.toInt(), MONTHS.getValue(s))?.let { return ok(1 + n2.first, it) }
        }
        return null
    }

    private fun weekday(word: String, explicit: Boolean): DayOfWeek? {
        val plain = if (word.startsWith("ال")) word.substring(2) else word
        val day = DAY_WORDS[plain] ?: DAY_WORDS[word] ?: return null
        // "اتنين"/"خميس" alone are numbers/names; Arabic weekdays need "ال" or "يوم".
        if (word.first() in '؀'..'ۿ' && !explicit && !word.startsWith("ال")) return null
        return day
    }

    /** Next occurrence strictly after today ("Thursday" said on Thursday = next week). */
    private fun nextWeekday(day: DayOfWeek): LocalDate = today.with(TemporalAdjusters.next(day))

    private fun endOfWeek(): LocalDate {
        val last = weekStart.minus(1)
        return if (today.dayOfWeek == last) today else today.with(TemporalAdjusters.next(last))
    }

    private fun calendar(day: Int, month: Int): LocalDate? {
        if (month !in 1..12) return null
        val thisYear = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return null
        return if (thisYear < today) thisYear.plusYears(1) else thisYear
    }

    // ---------------- prayers as times ("before Maghrib", "بعد العصر")
    private fun prayer(t: List<Tok>, i: Int): Pair<Int, Tag>? {
        var j = i
        if (w(t, j) in DEADLINE_MARKERS) j++
        val p = PRAYER_WORDS[w(t, j)] ?: return null
        if (j == i) return null   // a bare prayer name is a title word ("Maghrib prayer"), not a deadline
        return (j + 1 - i) to Tag.Prayer(p)
    }

    // ---------------- priority / effort
    private fun priority(t: List<Tok>, i: Int): Pair<Int, Tag>? {
        val a = w(t, i)
        val b = w(t, i + 1)
        val c = w(t, i + 2)
        return when {
            a in setOf("مش", "not", "مو") && b in setOf("مستعجل", "مستعجله", "urgent", "ضروري", "مهم") -> 2 to Tag.Priority(2)
            a == "low" && b == "priority" -> 2 to Tag.Priority(2)
            a in setOf("high", "top") && b == "priority" -> 2 to Tag.Priority(4)
            a in setOf("مهم", "مهمه", "important") && b in setOf("جدا", "اوي", "خالص") -> 2 to Tag.Priority(5)
            a in setOf("very", "super", "really") && b == "important" -> 2 to Tag.Priority(5)
            a in setOf("في", "فى") && b in setOf("اي", "أي") && c == "وقت" -> 3 to Tag.Priority(2)
            a in PRIORITY_WORDS -> 1 to Tag.Priority(PRIORITY_WORDS.getValue(a))
            else -> null
        }
    }

    private fun load(t: List<Tok>, i: Int): Pair<Int, Tag>? {
        val a = w(t, i)
        val b = w(t, i + 1)
        return when {
            a == "deep" && b in setOf("focus", "work") -> 2 to Tag.Load(3)
            a in setOf("محتاج", "محتاجه") && b == "تركيز" -> 2 to Tag.Load(3)
            a in HIGH_LOAD -> 1 to Tag.Load(3)
            a in LOW_LOAD -> 1 to Tag.Load(1)
            else -> null
        }
    }

    // ------------------------------------------------------------------ segments -> tasks

    private fun isTitleWord(t: List<Tok>, tags: Array<Tag?>, k: Int) = tags[k] == null && t[k].n.length > 1

    /** Splits on separators that sit between two pieces of real content; others are merged. */
    private fun segment(t: List<Tok>, tags: Array<Tag?>): List<IntRange> {
        val raw = mutableListOf<IntRange>()
        var from = 0
        for (k in t.indices) {
            val sep = tags[k] == Tag.Sep || (tags[k] == Tag.Filler && t[k].n in setOf("و", "and"))
            if (sep) {
                raw += from until k
                from = k + 1
            }
        }
        raw += from until t.size
        // A piece without its own title words ("ومهم", "and it's urgent", "بكره") belongs to its neighbour.
        val merged = mutableListOf<IntRange>()
        for (r in raw.filter { !it.isEmpty() }) {
            val hasTitle = r.any { isTitleWord(t, tags, it) }
            val lastHasTitle = merged.lastOrNull()?.any { isTitleWord(t, tags, it) } ?: false
            if (merged.isEmpty() || (hasTitle && lastHasTitle)) merged += r
            else merged[merged.lastIndex] = merged.last().first..r.last
        }
        return merged
    }

    private fun build(t: List<Tok>, tags: Array<Tag?>, r: IntRange, confidence: Float): ParsedVoiceTask? {
        var minutes: Int? = null
        var date: LocalDate? = null
        var time: Tag.Time? = null
        var prayer: PrayerWord? = null
        var priority: Int? = null
        var load: Int? = null
        val words = mutableListOf<Tok>()
        for (k in r) {
            when (val tag = tags[k]) {
                is Tag.Duration -> minutes = (minutes ?: 0) + tag.minutes
                is Tag.Date -> date = tag.date
                is Tag.Time -> time = tag
                is Tag.Prayer -> prayer = tag.prayer
                is Tag.Priority -> priority = maxOf(priority ?: 0, tag.value)
                is Tag.Load -> load = tag.value
                null -> words += t[k]
                else -> Unit   // separators, filler, continuation words
            }
        }
        val title = cleanTitle(words)
        if (title.isBlank() && minutes == null) return null
        val unsure = mutableSetOf<VoiceField>()
        if (title.isBlank()) unsure += VoiceField.TITLE
        if (confidence < 0.5f) unsure += VoiceField.TITLE

        // Date for a time: the said date, else today if still ahead, else tomorrow.
        var day = date
        if (time != null && day == null) day = if (time.minute > nowMinute) today else today.plusDays(1)
        // PM was only assumed because the hour had passed today; on another day keep the morning hour.
        if (time != null && time.inferred && day != today) time = Tag.Time(time.minute - 12 * 60, false, time.deadline)
        if (prayer != null && day == null) {
            val at = prayerMinute(today, prayer)
            day = if (at == null || at > nowMinute) today else today.plusDays(1)
        }
        if (time?.inferred == true) unsure += VoiceField.TIME
        if (prayer != null && prayerMinute(day ?: today, prayer) == null) unsure += VoiceField.DEADLINE

        val heard = joinHeard(r.map { t[it] }).replace(" ,", ",").trim(' ', ',', '،', '.')
        val hint = memory.titleHints[normalize(heard)] ?: memory.titleHints[normalize(title)]
        val guessed = guessCategory(title)
        val category = hint?.category ?: guessed ?: memory.usualCategory
        val finalMinutes = minutes ?: hint?.minutes ?: DEFAULT_MINUTES
        return ParsedVoiceTask(
            title = heard.ifBlank { title },
            core = title,
            spoken = heard,
            durationMinutes = finalMinutes,
            durationSaid = minutes != null || hint?.minutes != null,
            deadline = day ?: today.plusDays(DEFAULT_DEADLINE_DAYS),
            deadlineSaid = day != null,
            fixedStartMinute = time?.takeIf { !it.deadline }?.minute,
            beforePrayer = prayer,
            priority = priority ?: 3,
            prioritySaid = priority != null,
            category = category,
            categoryGuessed = hint?.category == null,
            load = load ?: 2,
            unsure = unsure,
        )
    }

    /** The words exactly as heard (only time/date/priority words were taken out). */
    private fun cleanTitle(words: List<Tok>): String =
        joinHeard(words).replace(Regex("\\s+"), " ").trim(' ', ',', '،', '.', '-')

    private fun guessCategory(title: String): VoiceCategory? {
        val n = normalize(title)
        // English spelled in Arabic letters still counts for the category ("البيرول موديول" -> code).
        val words = n.split(" ")
            .map { if (it.startsWith("ال") && it.length > 4) it.substring(2) else it }
            .flatMap { w -> listOf(w) + (TRANSLIT[w]?.lowercase()?.split(" ") ?: emptyList()) }
        val scores = VoiceCategory.entries.associateWith { c -> words.count { it in CATEGORY_WORDS.getValue(c) } }
        val best = scores.maxBy { it.value }
        return best.key.takeIf { best.value > 0 }
    }

    companion object {
        const val DEFAULT_MINUTES = 30
        /** No deadline said: today (the app moves it to tomorrow when today has no room left). */
        const val DEFAULT_DEADLINE_DAYS = 0L

        /** Matching form: lower case, Western digits, no diacritics, unified alef/yaa/taa marbuta. */
        fun normalize(s: String): String {
            val b = StringBuilder()
            for (ch in s.lowercase()) {
                when (ch) {
                    in '٠'..'٩' -> b.append('0' + (ch - '٠'))
                    in '۰'..'۹' -> b.append('0' + (ch - '۰'))
                    '٫' -> b.append('.')
                    'أ', 'إ', 'آ', 'ٱ' -> b.append('ا')
                    'ى' -> b.append('ي')
                    'ة' -> b.append('ه')
                    'ؤ' -> b.append('و')
                    'ئ' -> b.append('ي')
                    'ـ' -> Unit
                    in 'ً'..'ْ', 'ٰ' -> Unit
                    else -> b.append(ch)
                }
            }
            return b.toString().trim()
        }

        /** Words that make a following "غدا" lunch, not tomorrow. */
        internal val LUNCH_VERBS = setOf("اعمل", "عمل", "حضر", "احضر", "تحضير", "جهز", "تجهيز", "اطبخ", "طبخ", "اكل", "وجبه", "اشتري", "شراء")

        internal val NUMBER_WORDS = mapOf(
            "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
            "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30,
            "forty" to 40, "fifty" to 50, "sixty" to 60, "ninety" to 90,
            "واحد" to 1, "واحده" to 1, "اتنين" to 2, "اثنين" to 2, "تنين" to 2, "تلاته" to 3, "ثلاثه" to 3, "تلات" to 3,
            "اربعه" to 4, "اربع" to 4, "خمسه" to 5, "خمس" to 5, "سته" to 6, "ست" to 6, "سبعه" to 7, "سبع" to 7,
            "تمانيه" to 8, "ثمانيه" to 8, "تمن" to 8, "تسعه" to 9, "تسع" to 9, "عشره" to 10, "عشر" to 10,
            "حداشر" to 11, "اتناشر" to 12, "خمستاشر" to 15, "ربعتاشر" to 14, "عشرين" to 20, "خمسه وعشرين" to 25,
            "تلاتين" to 30, "اربعين" to 40, "خمسين" to 50, "ستين" to 60, "تسعين" to 90,
        )
        private val HOUR_WORDS = setOf("ساعه", "hour", "hours", "ساعات")
        private val MINUTE_WORDS = setOf("دقيقه", "دقايق", "دقائق", "دقيقة", "min", "mins", "minute", "minutes", "m", "د")
        private val HALF_WORDS = setOf("نص", "ربع", "تلت")
        private val AM_WORDS = setOf("am", "a.m", "الصبح", "صباحا", "صباحاً", "ص")
        private val PM_WORDS = setOf("pm", "p.m", "مساء", "مساءا", "بالليل", "بليل", "العصر", "الضهر", "م", "بعد الضهر")
        private val DEADLINE_MARKERS = setOf("لحد", "قبل", "by", "before", "until", "till", "due", "ميعاده", "ميعادها", "deadline", "اخره", "اخرها")
        private val SEPARATORS = setOf(",", "then", "وبعدين", "بعدين", "كمان", "also", "plus")
        private val PRIORITY_WORDS = mapOf(
            "urgent" to 5, "asap" to 5, "ضروري" to 5, "ضرورى" to 5, "مستعجل" to 5, "مستعجله" to 5, "عاجل" to 5, "critical" to 5,
            "important" to 4, "مهم" to 4, "مهمه" to 4,
            "whenever" to 2, "someday" to 1, "optional" to 1,
        )
        private val HIGH_LOAD = setOf("hard", "difficult", "deep", "complex", "صعب", "صعبه", "تقيل", "تقيله", "تركيز")
        private val LOW_LOAD = setOf("easy", "simple", "light", "quick", "سهل", "سهله", "خفيف", "خفيفه", "بسيط", "بسيطه")
        internal val PRAYER_WORDS = mapOf(
            "الفجر" to PrayerWord.FAJR, "fajr" to PrayerWord.FAJR,
            "الضهر" to PrayerWord.DHUHR, "الظهر" to PrayerWord.DHUHR, "dhuhr" to PrayerWord.DHUHR, "zuhr" to PrayerWord.DHUHR,
            "العصر" to PrayerWord.ASR, "asr" to PrayerWord.ASR,
            "المغرب" to PrayerWord.MAGHRIB, "maghrib" to PrayerWord.MAGHRIB, "sunset" to PrayerWord.MAGHRIB,
            "العشا" to PrayerWord.ISHA, "العشاء" to PrayerWord.ISHA, "isha" to PrayerWord.ISHA,
        )
        internal val DAY_WORDS = mapOf(
            "sunday" to DayOfWeek.SUNDAY, "monday" to DayOfWeek.MONDAY, "tuesday" to DayOfWeek.TUESDAY,
            "wednesday" to DayOfWeek.WEDNESDAY, "thursday" to DayOfWeek.THURSDAY, "friday" to DayOfWeek.FRIDAY,
            "saturday" to DayOfWeek.SATURDAY,
            "احد" to DayOfWeek.SUNDAY, "حد" to DayOfWeek.SUNDAY, "اتنين" to DayOfWeek.MONDAY, "اثنين" to DayOfWeek.MONDAY,
            "تلات" to DayOfWeek.TUESDAY, "ثلاثاء" to DayOfWeek.TUESDAY, "تلاتاء" to DayOfWeek.TUESDAY, "اربع" to DayOfWeek.WEDNESDAY,
            "اربعاء" to DayOfWeek.WEDNESDAY, "خميس" to DayOfWeek.THURSDAY, "جمعه" to DayOfWeek.FRIDAY, "سبت" to DayOfWeek.SATURDAY,
        )
        private val MONTHS = mapOf(
            "january" to 1, "jan" to 1, "february" to 2, "feb" to 2, "march" to 3, "mar" to 3, "april" to 4, "apr" to 4,
            "may" to 5, "june" to 6, "jun" to 6, "july" to 7, "jul" to 7, "august" to 8, "aug" to 8, "september" to 9,
            "sep" to 9, "sept" to 9, "october" to 10, "oct" to 10, "november" to 11, "nov" to 11, "december" to 12, "dec" to 12,
            "يناير" to 1, "فبراير" to 2, "مارس" to 3, "ابريل" to 4, "مايو" to 5, "يونيو" to 6, "يوليو" to 7,
            "اغسطس" to 8, "سبتمبر" to 9, "اكتوبر" to 10, "نوفمبر" to 11, "ديسمبر" to 12,
        )

        /** Words that only glue phrases together (tagged as filler anywhere). */
        private val FILLER = setOf(
            "لحد", "قبل", "by", "before", "until", "till", "due", "يوم", "at", "الساعه", "لمده", "مده",
            "حوالي", "ال", "ده", "دي", "and", "و",
        )
        /** Wanting/needing words: never part of a title. */
        private val ANYWHERE_FILLER = FILLER + setOf(
            "عايز", "عاوز", "عايزه", "عاوزه", "لازم", "محتاج", "محتاجه", "ناوي", "ناويه", "ممكن", "يا", "please", "plz",
        )
        /** Generic "do / finish / I need to" words, dropped only at the start of a title. */
        private val LEADING_FILLER = setOf(
            "هعمل", "هخلص", "اخلص", "خلص", "اعمل", "اشتغل", "ابدا", "اكمل", "اكملها", "اخلصها", "اعملها", "مهمه", "تاسك", "انا",
            "i", "need", "to", "have", "want", "must", "should", "gotta", "finish", "complete", "do", "work", "remind",
            "me", "add", "task", "a", "an", "let's", "lets", "go",
        )
        private val EDGE_WORDS = setOf(
            "of", "with", "مع", "من", "to", "for", "on", "عن", "ب", "and", "و", "the", "على", "علي", "this", "في", "فى",
            "it", "it's", "its", "is", "about", "around", "in",
        )

        /** English work/study/life words as Arabic-script speech recognizers spell them. */
        private val TRANSLIT = mapOf(
            "بيرول" to "Payroll", "بايرول" to "Payroll", "موديول" to "module", "موديل" to "module", "مديول" to "module",
            "موديولز" to "modules", "ريبورت" to "report", "ريبورتس" to "reports", "انفويس" to "invoice", "انفويسز" to "invoices",
            "زاتكا" to "ZATCA", "كلاينت" to "client", "كلاينتس" to "clients", "ميتنج" to "meeting", "ميتينج" to "meeting",
            "ميتنغ" to "meeting", "ديبلوي" to "deploy", "باج" to "bug", "بج" to "bug", "باجز" to "bugs", "ريفيو" to "review",
            "اودو" to "Odoo", "كورس" to "course", "ليكتشر" to "lecture", "شابتر" to "chapter", "يوديمي" to "Udemy",
            "يودمي" to "Udemy", "جيم" to "gym", "فيتشر" to "feature", "ابديت" to "update", "بروجكت" to "project",
            "بروجيكت" to "project", "ديمو" to "demo", "دمو" to "demo", "ايميل" to "email", "ايميلات" to "emails",
            "ابلكيشن" to "app", "ابليكيشن" to "app", "سيستم" to "system", "داتا" to "data", "ديزاين" to "design",
            "تيست" to "test", "تيستنج" to "testing", "فيكس" to "fix", "برزنتيشن" to "presentation", "بريزنتيشن" to "presentation",
            "سبرنت" to "sprint", "اكونتنج" to "accounting", "اكاونتنج" to "accounting", "انفنتوري" to "inventory",
            "سيلز" to "sales", "بيرشيس" to "purchase", "كونفيجريشن" to "configuration", "سيت اب" to "setup", "سيتاب" to "setup",
            "كوتيشن" to "quotation", "دوكيومنتيشن" to "documentation", "كيو ويب" to "QWeb", "اكسل" to "Excel",
            "لينكد ان" to "LinkedIn", "لينكدان" to "LinkedIn", "بوست" to "post", "بلوج" to "blog", "ارتيكل" to "article",
        )

        private val CATEGORY_WORDS = mapOf(
            VoiceCategory.CODE to setOf(
                "code", "coding", "bug", "bugs", "fix", "module", "modules", "deploy", "odoo", "api", "app", "feature", "payroll",
                "test", "testing", "qweb", "configuration", "setup", "inventory", "accounting", "sales", "purchase", "zatca",
                "برمجه", "كود", "اكود", "ابرمج", "سيرفر", "server", "database", "system", "update", "sprint", "demo",
            ),
            VoiceCategory.STUDY to setOf(
                "study", "course", "lecture", "exam", "chapter", "lesson", "udemy", "read", "reading", "book",
                "مذاكره", "اذاكر", "محاضره", "امتحان", "درس", "كتاب", "اقرا", "قرايه", "كورس",
            ),
            VoiceCategory.WRITING to setOf(
                "write", "writing", "article", "post", "blog", "draft", "documentation", "doc", "report", "reports",
                "presentation", "linkedin", "proposal", "كتابه", "اكتب", "مقال", "بوست", "تقرير", "عرض",
            ),
            VoiceCategory.ADMIN to setOf(
                "email", "emails", "mail", "invoice", "invoices", "meeting", "call", "client", "clients", "admin", "quotation",
                "اجتماع", "ميتنج", "مكالمه", "اكلم", "كلم", "فاتوره", "عميل", "رد", "ارد",
            ),
            VoiceCategory.ERRAND to setOf(
                "bank", "gym", "doctor", "shopping", "groceries", "pharmacy", "workout", "haircut", "car",
                "بنك", "البنك", "جيم", "دكتور", "مشوار", "سوبرماركت", "صيدليه", "شوبنج", "تمرين", "حلاق", "عربيه",
            ),
        )
    }
}
