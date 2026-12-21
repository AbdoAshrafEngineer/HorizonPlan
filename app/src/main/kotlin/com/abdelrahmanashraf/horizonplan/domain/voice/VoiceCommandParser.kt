package com.abdelrahmanashraf.horizonplan.domain.voice

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyPreset
import com.abdelrahmanashraf.horizonplan.domain.model.PlanMode
import com.abdelrahmanashraf.horizonplan.domain.model.PlanningStyle
import com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode
import com.abdelrahmanashraf.horizonplan.domain.prayer.Cities
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** What one spoken piece creates. */
enum class VoiceItemType { TASK, ANCHOR, LESSON, SETTING }

/** A settings change said by voice ("dark mode", "prayer times on, Cairo", "phone goal 2 hours"). */
sealed interface SettingChange {
    data class Theme(val mode: ThemeMode) : SettingChange
    data class Language(val language: AppLanguage) : SettingChange
    data class Prayer(val enabled: Boolean, val cityId: String? = null) : SettingChange
    data class Ramadan(val enabled: Boolean) : SettingChange
    data class PhoneGoal(val minutes: Int) : SettingChange
    data class WeekStart(val day: DayOfWeek) : SettingChange
    data class BreakRule(val afterMinutes: Int?, val lengthMinutes: Int?) : SettingChange
    data class Style(val style: PlanningStyle) : SettingChange
    data class Mode(val mode: PlanMode) : SettingChange
    data class Energy(val preset: EnergyPreset) : SettingChange
}

sealed interface VoiceItem {
    val spoken: String
    val unsure: Set<VoiceField>

    data class TaskItem(val task: ParsedVoiceTask) : VoiceItem {
        override val spoken get() = task.spoken
        override val unsure get() = task.unsure + buildSet {
            if (!task.durationSaid) add(VoiceField.DURATION)
            if (!task.deadlineSaid) add(VoiceField.DEADLINE)
        }
    }

    /** A fixed block; [date] null = repeats on [dayMask]; [end] <= [start] crosses midnight. */
    data class AnchorItem(
        override val spoken: String,
        val title: String,
        val kind: AnchorKind,
        val start: Int,
        val end: Int,
        val dayMask: Int,
        val date: LocalDate?,
        override val unsure: Set<VoiceField> = emptySet(),
    ) : VoiceItem

    /** A lesson (module) in a course; the course is created when it does not exist yet. */
    data class LessonItem(
        override val spoken: String,
        val course: String,
        val lesson: String,
        val minutes: Int,
        val weeklyMinutes: Int?,
        override val unsure: Set<VoiceField> = emptySet(),
    ) : VoiceItem

    data class SettingItem(override val spoken: String, val change: SettingChange) : VoiceItem {
        override val unsure: Set<VoiceField> get() = emptySet()
    }
}

/**
 * Understands everything the mic can create: tasks (via [VoiceTaskParser]), anchors
 * ("I sleep from 12 to 8", "work from 9 to 5 Sunday to Thursday"), lessons
 * ("Kotlin course lesson 3, 45 minutes") and settings ("dark mode", "prayer times on, Cairo").
 */
class VoiceCommandParser(
    private val tasks: VoiceTaskParser,
    private val today: LocalDate,
    private val weekStart: DayOfWeek = DayOfWeek.SATURDAY,
) {

    fun parse(text: String, recognizerConfidence: Float = 1f): List<VoiceItem> {
        val out = mutableListOf<VoiceItem>()
        for (chunk in text.split(CHUNK_SPLIT).map { it.trim(' ', ',', '،') }.filter { it.isNotBlank() }) {
            val n = prepare(chunk)
            setting(chunk, n)?.let {
                out += it
                continue
            }
            // Said it's a task ("مهمه من 5 لـ 9"): the range is its start and length, not a fixed time.
            if (TASK_WORD.anyIn(n)) {
                ranges(n).firstOrNull()?.let { r ->
                    rangedTask(chunk, r, recognizerConfidence)?.let {
                        out += it
                        continue
                    }
                }
            }
            val anchors = anchors(chunk)
            if (anchors.isNotEmpty()) {
                out += anchors
                continue
            }
            lesson(chunk, n, recognizerConfidence)?.let {
                out += it
                continue
            }
            out += tasks.parse(chunk, recognizerConfidence).map { VoiceItem.TaskItem(it) }
        }
        return out
    }

    /** One task for the whole sentence, word for word, starting at the range start and lasting the range. */
    private fun rangedTask(chunk: String, r: Range, confidence: Float): VoiceItem.TaskItem? {
        val parsed = tasks.parse(chunk, confidence)
        val first = parsed.firstOrNull() ?: return null
        val length = Math.floorMod(r.end - r.start, 24 * 60)
        if (length == 0) return null
        val said = parsed.firstOrNull { it.deadlineSaid }
        val day = said?.deadline ?: if (r.start > tasks.nowMinute) today else today.plusDays(1)
        val heard = chunk.trim(' ', ',', '،', '.')
        return VoiceItem.TaskItem(
            first.copy(
                title = heard,
                spoken = heard,
                core = parsed.joinToString(" ") { it.core }.trim(),
                durationMinutes = length,
                durationSaid = true,
                fixedStartMinute = r.start,
                deadline = day,
                deadlineSaid = true,
                priority = parsed.maxOf { it.priority },
                prioritySaid = parsed.any { it.prioritySaid },
                unsure = if (r.explicit) emptySet() else setOf(VoiceField.TIME),
            ),
        )
    }

    // ------------------------------------------------------------------ text helpers

    /** Normalized, number words turned into digits ("تمانيه" -> "8"), "لـ8" spaced. */
    private fun prepare(s: String): String {
        val n = VoiceTaskParser.normalize(s)
            .replace(Regex("[,،;؛]"), "")
            .replace(Regex("([\\p{L}])(\\d)"), "$1 $2")
            .replace(Regex("(\\d)([\\p{L}&&[^:]])"), "$1 $2")
        return standardArabic(n.split(Regex("\\s+")).map { w -> VoiceTaskParser.NUMBER_WORDS[w]?.toString() ?: w }).joinToString(" ")
            .replace("نص الليل", "12 بالليل").replace("midnight", "12 am").replace("noon", "12 pm")
    }

    /** Standard Arabic day and time words become the everyday ones the rules below know (same word count). */
    private fun standardArabic(w: List<String>): List<String> = w.mapIndexed { i, word ->
        val before = w.getOrNull(i - 1)
        when (word) {
            "اليوم" -> if (before == "كل") word else "النهارده"
            "الظهر", "ظهرا" -> if (before?.toIntOrNull() != null) "الضهر" else word
            "ليلا" -> "بالليل"
            // "غدا" is tomorrow, unless it is the thing itself: lunch.
            "غدا" -> {
                val hasSubject = w.any { it != word && it.toIntOrNull() == null && it !in ANCHOR_GLUE && VoiceTaskParser.DAY_WORDS[it.removePrefix("ال")] == null }
                val lunch = !hasSubject || "كل" in w || before in VoiceTaskParser.LUNCH_VERBS || (i == 0 && w.getOrNull(1) == "مع")
                if (lunch) word else "بكره"
            }
            else -> word
        }
    }

    private fun Regex.anyIn(n: String) = containsMatchIn(" $n ")

    private fun words(vararg w: String) = Regex("(?<=\\s)(" + w.joinToString("|") { Regex.escape(it) } + ")(?=\\s)")

    // ------------------------------------------------------------------ settings

    private fun setting(orig: String, n: String): VoiceItem.SettingItem? {
        fun item(c: SettingChange) = VoiceItem.SettingItem(orig.trim(), c)
        // A request with its own duration or deadline is work ("Implement dark mode 3 hours by Thursday"),
        // not a settings change - except the settings that are about time (phone goal, breaks).
        val looksLikeWork = tasks.parse(orig).any { it.durationSaid || it.deadlineSaid }
        val timeSetting = Regex("phone|screen time|الموبايل|التليفون|الشاشه|break|استراحه|بريك|راحه|week start|start the week|الاسبوع يبدا|بدايه الاسبوع|اول الاسبوع|الاسبوع بيبدا|focus best|بركز|تركيزي").containsMatchIn(n)
        if (looksLikeWork && !timeSetting) return null
        val on = words("on", "enable", "turn on", "شغل", "شغال", "شغاله", "فعل", "افتح", "تشغيل", "اتشغل", "يشتغل", "تشتغل").anyIn(n)
        val off = words("off", "disable", "turn off", "اقفل", "وقف", "الغي", "اطفي", "قفل").anyIn(n)
        // Theme
        if (Regex("dark mode|dark theme|الوضع الداكن|الوضع الليلي|الثيم الداكن|خلي.*داكن").containsMatchIn(n)) return item(SettingChange.Theme(ThemeMode.DARK))
        if (Regex("light mode|light theme|الوضع الفاتح|الثيم الفاتح|خلي.*فاتح").containsMatchIn(n)) return item(SettingChange.Theme(ThemeMode.LIGHT))
        if (Regex("(theme|الوضع|المظهر).*(system|الجهاز)").containsMatchIn(n)) return item(SettingChange.Theme(ThemeMode.SYSTEM))
        // App language
        val langWord = Regex("language|اللغه|التطبيق|the app|app in|بالعربي|بالانجليزي|switch to").containsMatchIn(n)
        if (langWord && Regex("arabic|عربي").containsMatchIn(n)) return item(SettingChange.Language(AppLanguage.ARABIC))
        if (langWord && Regex("english|انجليزي|انجلش").containsMatchIn(n)) return item(SettingChange.Language(AppLanguage.ENGLISH))
        // Ramadan
        if (Regex("ramadan|رمضان").containsMatchIn(n) && (on || off || Regex("mode|وضع").containsMatchIn(n))) {
            return item(SettingChange.Ramadan(!off))
        }
        // Prayer times (+ city)
        if (Regex("prayer|الصلاه|الصلوات|مواعيد الصلا").containsMatchIn(n)) {
            val city = Cities.all.firstOrNull { c ->
                Regex("(^|\\s)(" + Regex.escape(c.nameEn.lowercase()) + "|" + Regex.escape(VoiceTaskParser.normalize(c.nameAr)) + "|" +
                    Regex.escape(VoiceTaskParser.normalize(c.nameAr).removePrefix("ال")) + ")(\\s|$)").containsMatchIn(n)
            }
            if (on || off || city != null) return item(SettingChange.Prayer(enabled = !off, cityId = city?.id))
        }
        // Phone goal
        if (Regex("phone|screen time|الموبايل|التليفون|الشاشه").containsMatchIn(n) && Regex("goal|limit|هدف|حد|ليميت").containsMatchIn(n)) {
            minutesIn(orig)?.let { return item(SettingChange.PhoneGoal(it)) }
        }
        // Week start
        if (Regex("week starts|week start|start the week|الاسبوع يبدا|بدايه الاسبوع|اول الاسبوع|الاسبوع بيبدا").containsMatchIn(n)) {
            dayIn(n)?.let { return item(SettingChange.WeekStart(it)) }
        }
        // Breaks: "break every 90 minutes", "استراحه كل ساعه ونص", "15 minute breaks"
        if (Regex("break|استراحه|بريك|راحه").containsMatchIn(n) && Regex("every|كل|after|بعد|minute|دقيقه|دقايق|ساعه").containsMatchIn(n)) {
            val every = Regex("(every|كل|after|بعد)\\s+(.+)").find(orig.lowercase())?.groupValues?.get(2)?.let { minutesIn(it) }
            val all = minutesIn(orig)
            val length = if (every != null) minutesIn(orig.lowercase().substringBefore("every").substringBefore("كل").substringBefore("after").substringBefore("بعد")) else all
            if (every != null || length != null) return item(SettingChange.BreakRule(every, length?.takeIf { it <= 60 && it != every }))
        }
        // Plan quality
        if (Regex("best plan|افضل خطه|الخطه الافضل|اعلي جوده").containsMatchIn(n)) return item(SettingChange.Mode(PlanMode.BEST))
        if (Regex("fast plan|خطه سريعه|الخطه السريعه").containsMatchIn(n)) return item(SettingChange.Mode(PlanMode.FAST))
        // Planning style
        if (Regex("style|mode|اسلوب|ستايل|طريقه التخطيط|خطط").containsMatchIn(n)) {
            val style = when {
                Regex("deadline|المواعيد").containsMatchIn(n) -> PlanningStyle.DEADLINES
                Regex("learning|التعلم|المذاكره").containsMatchIn(n) -> PlanningStyle.LEARNING
                Regex("calm|even|هادي|متساوي").containsMatchIn(n) -> PlanningStyle.CALM
                Regex("deep focus|focus|تركيز").containsMatchIn(n) -> PlanningStyle.DEEP_FOCUS
                Regex("balanced|متوازن").containsMatchIn(n) -> PlanningStyle.BALANCED
                else -> null
            }
            style?.let { return item(SettingChange.Style(it)) }
        }
        // Energy: "I focus best in the morning", "بركز احسن بالليل"
        if (Regex("focus best|sharpest|best hours|most energy|morning person|night owl|night person|بركز|تركيزي|نشاطي|طاقتي|احسن وقت").containsMatchIn(n)) {
            if (Regex("night|evening|بالليل|بليل|متاخر|المسا").containsMatchIn(n)) return item(SettingChange.Energy(EnergyPreset.NIGHT_OWL))
            if (Regex("morning|early|الصبح|بدري|الصباح").containsMatchIn(n)) return item(SettingChange.Energy(EnergyPreset.MORNING_LARK))
        }
        return null
    }

    private fun minutesIn(text: String): Int? =
        tasks.parse(text).firstOrNull()?.takeIf { it.durationSaid }?.durationMinutes

    private fun dayIn(n: String): DayOfWeek? = n.split(" ").firstNotNullOfOrNull { w ->
        VoiceTaskParser.DAY_WORDS[w] ?: VoiceTaskParser.DAY_WORDS[w.removePrefix("ال")]?.takeIf { w.startsWith("ال") }
    }

    // ------------------------------------------------------------------ anchors

    private data class Range(val match: IntRange, val start: Int, val end: Int, val explicit: Boolean)

    private fun ranges(n: String): List<Range> {
        val t = "(\\d{1,2})(?::(\\d{2}))?(?:\\s*و?\\s*(نص|ربع)|\\s+and a half)?(?:\\s+(am|pm|الصبح|صباحا|بالليل|بليل|مساء|مساءا|العصر|الضهر|المغرب|ص|م))?"
        // "الساعه" or "ساعه" (as in "للساعه" = "لل" + "ساعه") may come before each time.
        val re = Regex("(?:from|من|between|بين)\\s+(?:the\\s+)?(?:(?:ال)?ساعه\\s+)?$t\\s*(?:to|till|until|and|-|–|ل|لل|الي|لحد|لغايه|و)\\s*(?:(?:ال)?ساعه\\s+)?$t")
        return re.findAll(n).mapNotNull { m ->
            val g = m.groupValues
            fun part(h: String, mm: String, frac: String) =
                h.toInt() * 60 + (mm.toIntOrNull() ?: when (frac) { "نص" -> 30; "ربع" -> 15; else -> 0 })
            val s = part(g[1], g[2], g[3])
            val e = part(g[5], g[6], g[7])
            if (s / 60 > 24 || e / 60 > 24) return@mapNotNull null
            val r = Range(m.range, withPeriod(s, g[4]), withPeriod(e, g[8]), explicit = g[4].isNotEmpty() || g[8].isNotEmpty())
            resolveRange(r, g[4], g[8])
        }.toList()
    }

    /** Apply an explicit period word to h:mm (returns minute of day, or the raw value when none). */
    private fun withPeriod(raw: Int, period: String): Int {
        val h = raw / 60
        val m = raw % 60
        return when (period) {
            "am", "الصبح", "صباحا", "ص" -> (h % 12) * 60 + m
            "pm", "مساء", "مساءا", "العصر", "المغرب", "م" -> (h % 12 + 12) * 60 + m
            "الضهر" -> (if (h == 12) 12 else if (h in 1..4) h + 12 else h) * 60 + m
            "بالليل", "بليل" -> (if (h == 12) 0 else if (h in 1..4) h else h % 12 + 12) * 60 + m
            else -> raw
        }
    }

    private var lastKind: AnchorKind = AnchorKind.OTHER

    private fun resolveRange(r: Range, ps: String, pe: String): Range {
        var s = r.start
        var e = r.end
        val sleep = lastKind == AnchorKind.SLEEP
        // Only one side has am/pm ("from 7 to 8 pm"): put the other side in the same half of the day.
        if (ps.isEmpty() && pe.isNotEmpty() && !sleep) {
            val half = (e / 720) * 720
            val candidate = half + s % 720
            return r.copy(start = (if (candidate < e) candidate else candidate - 720).mod(1440), end = e % 1440)
        }
        if (pe.isEmpty() && ps.isNotEmpty() && !sleep) {
            var candidate = (s / 720) * 720 + e % 720
            if (candidate <= s) candidate += 720
            return r.copy(start = s % 1440, end = candidate % 1440)
        }
        if (ps.isEmpty()) {
            val h = s / 60
            s = when {
                sleep && h in 7..11 -> s + 12 * 60
                sleep && h == 12 -> s - 12 * 60
                sleep -> s
                h in 1..6 -> s + 12 * 60
                else -> s
            }
        }
        if (pe.isEmpty()) {
            val h = e / 60
            e = when {
                sleep && h == 12 -> e - 12 * 60
                sleep -> if (h in 1..11) e else e
                e <= s && e + 12 * 60 > s && h in 1..11 -> e + 12 * 60
                else -> e
            }
        }
        return r.copy(start = s % (24 * 60), end = e % (24 * 60))
    }

    private fun kindOf(n: String): AnchorKind = when {
        words("sleep", "sleeping", "نوم", "النوم", "بنام", "انام", "هنام").anyIn(n) -> AnchorKind.SLEEP
        words("work", "office", "job", "شغل", "الشغل", "شغلي", "دوام", "الدوام", "بشتغل", "المكتب").anyIn(n) -> AnchorKind.WORK
        words("meeting", "اجتماع", "ميتنج", "standup").anyIn(n) -> AnchorKind.MEETING
        words("lunch", "dinner", "breakfast", "غدا", "الغدا", "فطار", "الفطار", "اكل", "الاكل").anyIn(n) -> AnchorKind.MEAL
        words("commute", "drive", "مواصلات", "المواصلات", "الطريق", "سواقه").anyIn(n) -> AnchorKind.COMMUTE
        else -> AnchorKind.OTHER
    }

    private fun anchors(orig: String): List<VoiceItem.AnchorItem> {
        val n = prepare(orig)
        lastKind = kindOf(n)
        if (ranges(n).isEmpty()) return emptyList()
        // Several anchors in one breath: split where each piece has its own range.
        val pieces = orig.split(Regex("\\s*[,،]\\s*|\\s+and\\s+(?=\\D)|\\s+و(?=\\S)(?=(?:\\S+\\s+){0,3}\\S*(?:من|from))"))
        val groups = mutableListOf<String>()
        for (p in pieces) {
            val pn = prepare(p)
            lastKind = kindOf(pn)
            if (groups.isEmpty() || ranges(pn).isNotEmpty()) groups += p else groups[groups.lastIndex] = groups.last() + " " + p
        }
        return groups.mapNotNull { g -> anchor(g) }
    }

    private fun anchor(orig: String): VoiceItem.AnchorItem? {
        val n = prepare(orig)
        lastKind = kindOf(n)
        val r = ranges(n).firstOrNull() ?: return null
        val (mask, date) = days(n)
        val arabic = VoiceCapturePlanner.isArabic(orig)
        val kind = lastKind
        // Title: what is left after times, days and glue words; the kind's name for sleep/work/commute.
        val rest = (n.removeRange(r.match).split(" ") - ANCHOR_GLUE).filter { w ->
            w.isNotBlank() && w.toIntOrNull() == null && VoiceTaskParser.DAY_WORDS[w.removePrefix("ال")] == null
        }
        val title = when {
            kind in setOf(AnchorKind.SLEEP, AnchorKind.WORK, AnchorKind.COMMUTE) || rest.isEmpty() -> kindName(kind, arabic)
            else -> originalWords(orig, rest).ifBlank { kindName(kind, arabic) }
        }
        val unsure = if (!r.explicit && kind !in setOf(AnchorKind.SLEEP, AnchorKind.WORK)) setOf(VoiceField.TIME) else emptySet()
        return VoiceItem.AnchorItem(orig.trim(), title, kind, r.start, r.end, mask, date, unsure)
    }

    /** Keeps the user's own spelling for the kept words. */
    private fun originalWords(orig: String, keep: List<String>): String {
        val wanted = keep.toMutableList()
        return orig.split(Regex("\\s+")).filter { w ->
            val k = VoiceTaskParser.normalize(w)
            if (k in wanted) {
                wanted.remove(k); true
            } else false
        }.joinToString(" ")
    }

    private fun kindName(kind: AnchorKind, arabic: Boolean) = if (arabic) {
        when (kind) {
            AnchorKind.SLEEP -> "نوم"
            AnchorKind.WORK -> "شغل"
            AnchorKind.MEAL -> "أكل"
            AnchorKind.MEETING -> "اجتماع"
            AnchorKind.COMMUTE -> "مواصلات"
            else -> "وقت ثابت"
        }
    } else {
        when (kind) {
            AnchorKind.SLEEP -> "Sleep"
            AnchorKind.WORK -> "Work"
            AnchorKind.MEAL -> "Meal"
            AnchorKind.MEETING -> "Meeting"
            AnchorKind.COMMUTE -> "Commute"
            else -> "Fixed time"
        }
    }

    /** Repeating days (mask) or a single date. */
    private fun days(n: String): Pair<Int, LocalDate?> {
        if (words("every day", "everyday", "daily", "كل يوم", "يوميا", "كل الايام").anyIn(n)) return Anchor.ALL_DAYS to null
        if (Regex("weekdays|work ?days|ايام الشغل|ايام العمل|ايام الدوام|ايام الاسبوع").containsMatchIn(n)) return workDays() to null
        if (words("today", "tonight", "النهارده", "النهارده").anyIn(n)) return Anchor.ALL_DAYS to today
        if (Regex("day after tomorrow|بعد (بكره|بكرا|غد|الغد)(?=\\s|$)").containsMatchIn(n)) return Anchor.ALL_DAYS to today.plusDays(2)
        if (words("tomorrow", "بكره", "بكرا").anyIn(n)) return Anchor.ALL_DAYS to today.plusDays(1)
        // "(from) Sunday to Thursday" / "من الاحد للخميس"
        val dayRe = Regex("(?:(?:from|من)\\s+)?(?:يوم\\s+)?(\\S+)\\s+(?:to|through|till|until|لحد|الي|لل|ل)\\s*(?:يوم\\s+)?(\\S+)")
        dayRe.findAll(n).forEach { m ->
            val a = dayOf(m.groupValues[1], explicit = true)
            val b = dayOf(m.groupValues[2], explicit = true)
            if (a != null && b != null) {
                var mask = 0
                var d: DayOfWeek = a
                repeat(7) {
                    mask = mask or Anchor.maskOf(d)
                    if (d == b) return mask to null
                    d = d.plus(1)
                }
            }
        }
        val named = n.split(" ").mapNotNull { dayOf(it) }.distinct()
        val repeating = words("every", "كل", "each").anyIn(n) || Regex("(sundays|mondays|tuesdays|wednesdays|thursdays|fridays|saturdays)").containsMatchIn(n)
        return when {
            named.isEmpty() -> Anchor.ALL_DAYS to null
            repeating || named.size > 1 -> named.fold(0) { acc, d -> acc or Anchor.maskOf(d) } to null
            else -> Anchor.ALL_DAYS to today.with(TemporalAdjusters.next(named.single()))
        }
    }

    /** A weekday word; Arabic needs "ال" unless [explicit] (inside "from X to Y"). */
    private fun dayOf(w: String, explicit: Boolean = false): DayOfWeek? {
        if (w.isEmpty()) return null
        val plain = w.removeSuffix("s")
        VoiceTaskParser.DAY_WORDS[plain]?.takeIf { plain.first() in 'a'..'z' }?.let { return it }
        val bare = w.removePrefix("لل").removePrefix("ال").removePrefix("ل")
        if (w.startsWith("ال") || w.startsWith("لل") || explicit) return VoiceTaskParser.DAY_WORDS[bare]
        return null
    }

    private fun workDays(): Int = if (weekStart == DayOfWeek.MONDAY) {
        Anchor.maskOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    } else {
        Anchor.maskOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY)
    }

    // ------------------------------------------------------------------ lessons

    private fun lesson(orig: String, n: String, confidence: Float): VoiceItem.LessonItem? {
        val tokensN = n.split(" ")
        val tokensO = orig.replace(Regex("[,،;؛]"), "").trim().split(Regex("\\s+"))
        if (tokensN.size != tokensO.size) return lessonLoose(orig, n, confidence)
        val c = tokensN.indexOfFirst { it in COURSE_WORDS }
        val l = tokensN.indexOfFirst { it in LESSON_WORDS }
        if (c < 0 || l < 0) return null
        return buildLesson(orig, tokensN, tokensO, c, l, confidence)
    }

    private fun lessonLoose(orig: String, n: String, confidence: Float): VoiceItem.LessonItem? {
        // Token counts differ (number words merged etc.): use normalized words for both.
        val tokens = n.split(" ")
        val c = tokens.indexOfFirst { it in COURSE_WORDS }
        val l = tokens.indexOfFirst { it in LESSON_WORDS }
        if (c < 0 || l < 0) return null
        return buildLesson(orig, tokens, tokens, c, l, confidence)
    }

    private fun buildLesson(orig: String, n: List<String>, o: List<String>, c: Int, l: Int, confidence: Float): VoiceItem.LessonItem? {
        fun stop(i: Int) = n[i] in COURSE_WORDS || n[i] in LESSON_WORDS || n[i] in LESSON_STOP || n[i].toIntOrNull() != null && i != l + 1
        // Course name: words after "كورس/course" up to the lesson word, else the words just before "course".
        val after = (c + 1 until n.size).takeWhile { !stop(it) }.map { o[it] }
        val before = (c - 1 downTo 0).takeWhile { !stop(it) && n[it] !in LESSON_FILLER }.reversed().map { o[it] }
        // Loose mode only has normalized words: bring back the user's own spelling.
        val loose = o === n
        val picked = after.ifEmpty { before }
        val course = (if (loose) originalWords(orig, picked).ifBlank { null } else null) ?: picked.joinToString(" ").trim()
        if (course.isBlank()) return null
        // Lesson name: the lesson word and its number/ordinal ("Lesson 3", "الدرس التالت").
        val lessonWords = mutableListOf(o[l])
        if (l + 1 < n.size && (n[l + 1].toIntOrNull() != null || n[l + 1] in ORDINALS || n[l + 1].startsWith("ال") && n[l + 1].removePrefix("ال") in ORDINALS)) lessonWords += o[l + 1]
        val lesson = (if (loose) originalWords(orig, lessonWords).ifBlank { null } else null) ?: lessonWords.joinToString(" ")
        val parsed = tasks.parse(orig, confidence).firstOrNull { it.durationSaid }
        val weekly = Regex("per week|a week|weekly|every week|في الاسبوع|اسبوعيا|كل اسبوع").containsMatchIn(n.joinToString(" "))
        val minutes = parsed?.durationMinutes
        val unsure = buildSet {
            if (minutes == null || weekly) add(VoiceField.DURATION)
            if (confidence < 0.5f) add(VoiceField.TITLE)
        }
        return VoiceItem.LessonItem(
            spoken = orig.trim(),
            course = course,
            lesson = lesson,
            minutes = if (weekly) 60 else minutes ?: 60,
            weeklyMinutes = if (weekly) minutes else null,
            unsure = unsure,
        )
    }

    companion object {
        /** Strong breaks between separate requests ("... وكمان ...", "... and then ..."). */
        private val TASK_WORD = Regex("(?<=\\s)(مهمه|المهمه|تاسك|التاسك|task|todo)(?=\\s)")
        private val CHUNK_SPLIT = Regex("\\s+(?:و\\s*)?بعدين\\s+|\\s+(?:و\\s*)?كمان\\s+|\\s+and then\\s+|\\s+and also\\s+|\\s+then\\s+|[.!?؟]\\s+|\\n", RegexOption.IGNORE_CASE)

        private val COURSE_WORDS = setOf("course", "كورس", "الكورس", "دوره", "الدوره", "class", "كلاس")
        private val LESSON_WORDS = setOf(
            "lesson", "درس", "الدرس", "lecture", "محاضره", "المحاضره", "chapter", "فصل", "الفصل", "module", "موديول",
            "الموديول", "section", "سكشن", "episode", "video", "فيديو", "حلقه", "الحلقه", "unit", "وحده", "الوحده",
        )
        private val LESSON_STOP = setOf(
            "for", "لمده", "مده", "بكره", "tomorrow", "today", "النهارده", "minutes", "minute", "min", "دقيقه", "دقايق",
            "ساعه", "ساعتين", "ساعات", "hour", "hours", "نص", "ربع", "per", "a", "في", "every", "كل",
        )
        private val LESSON_FILLER = setOf("add", "new", "اضيف", "ضيف", "اضف", "عايز", "the", "my", "to", "in", "of", "من", "في", "watch", "اشوف", "اتفرج", "study", "اذاكر")
        private val ORDINALS = setOf(
            "first", "second", "third", "fourth", "fifth", "next", "اول", "اولي", "تاني", "تانيه", "ثاني", "تالت", "ثالث",
            "رابع", "خامس", "سادس", "سابع", "تامن", "تاسع", "عاشر", "جاي", "الجاي",
        )
        private val ANCHOR_GLUE = setOf(
            "i", "i'm", "im", "my", "from", "to", "at", "on", "every", "each", "day", "days", "daily", "the", "and", "is", "usually",
            "انا", "عندي", "بكون", "من", "ل", "لل", "الي", "لحد", "كل", "يوم", "يوميا", "الساعه", "و", "في", "عاده", "دايما",
            "بنام", "انام", "هنام", "بشتغل", "sleep", "work", "نوم", "شغل", "الشغل", "النوم", "weekdays", "ايام",
            "am", "pm", "الصبح", "بالليل", "بليل", "مساء", "العصر", "الضهر", "today", "tomorrow", "after", "بكره", "بكرا", "بعد", "غد", "الغد", "النهارده",
        )
    }
}
