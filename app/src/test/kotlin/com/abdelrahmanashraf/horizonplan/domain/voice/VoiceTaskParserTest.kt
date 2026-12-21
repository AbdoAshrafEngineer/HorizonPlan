package com.abdelrahmanashraf.horizonplan.domain.voice

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Accuracy test set: sentences as speech recognizers write them (Egyptian Arabic, English, mixed,
 * English spelled in Arabic letters). "Today" is Sunday 6 Dec 2026, 3:00 PM, week starts Saturday.
 */
class VoiceTaskParserTest {

    private val today = LocalDate.of(2026, 12, 6)
    private val prayers = mapOf(
        PrayerWord.FAJR to 5 * 60 + 12, PrayerWord.DHUHR to 11 * 60 + 53, PrayerWord.ASR to 14 * 60 + 42,
        PrayerWord.MAGHRIB to 16 * 60 + 59, PrayerWord.ISHA to 18 * 60 + 20,
    )
    private fun parser(memory: VoiceMemory = VoiceMemory()) =
        VoiceTaskParser(today, 15 * 60, DayOfWeek.SATURDAY, { _, p -> prayers[p] }, memory)

    private fun day(d: Int) = LocalDate.of(2026, 12, d)

    private fun one(text: String, memory: VoiceMemory = VoiceMemory()): ParsedVoiceTask {
        val tasks = parser(memory).parse(text)
        assertEquals("tasks in: $text -> $tasks", 1, tasks.size)
        return tasks.single()
    }

    private fun check(
        text: String,
        title: String,
        minutes: Int,
        deadline: LocalDate,
        category: VoiceCategory,
        confident: Boolean = true,
        priority: Int = 3,
        start: Int? = null,
    ) {
        val t = one(text)
        assertEquals("title: $text", title, t.core)
        assertEquals("minutes: $text", minutes, t.durationMinutes)
        assertEquals("deadline: $text", deadline, t.deadline)
        assertEquals("category: $text", category, t.category)
        assertEquals("priority: $text", priority, t.priority)
        assertEquals("start: $text", start, t.fixedStartMinute)
        assertEquals("confident: $text -> ${t.unsure}", confident, t.isConfident)
    }

    // ------------------------------------------------------------------ 1-10
    @Test fun s01_userSentence() = check("عايز اخلص البيرول موديول ساعتين لحد يوم الأحد ومهم", "عايز اخلص البيرول موديول", 120, day(13), VoiceCategory.CODE, priority = 4)
    @Test fun s02_callAtElevenTomorrow() = check("Call the client بكرة الساعة 11 ربع ساعة", "Call the client", 15, day(7), VoiceCategory.ADMIN, start = 11 * 60)
    @Test fun s03_zatcaThursday() = check("خلص ZATCA report ساعتين لحد الخميس", "خلص ZATCA report", 120, day(10), VoiceCategory.CODE)
    @Test fun s04_urgentBug() = check("Fix the invoice bug 45 minutes tomorrow, urgent", "Fix the invoice bug", 45, day(7), VoiceCategory.CODE, priority = 5)
    @Test fun s05_studyTonight() = check("Study chapter 3 for one hour tonight", "Study chapter 3", 60, day(6), VoiceCategory.STUDY)
    @Test fun s06_hourAndHalf() = check("اذاكر الكورس ساعة ونص بكرة", "اذاكر الكورس", 90, day(7), VoiceCategory.STUDY)
    @Test fun s07_gymAt7pm() = check("Gym 45 min at 7 pm", "Gym", 45, day(6), VoiceCategory.ERRAND, start = 19 * 60)
    @Test fun s08_bankMorning() = check("اروح البنك بكرة الساعة 10 الصبح نص ساعة", "اروح البنك", 30, day(7), VoiceCategory.ERRAND, start = 10 * 60)
    @Test fun s09_linkedinPost() = check("Write LinkedIn post about Odoo payroll 30 minutes by Thursday", "Write LinkedIn post about Odoo payroll", 30, day(10), VoiceCategory.WRITING)
    @Test fun s10_meetingTuesdayAt2() = check("Meeting with the client Tuesday at 2 for an hour", "Meeting with the client", 60, day(8), VoiceCategory.ADMIN, start = 14 * 60)

    // ------------------------------------------------------------------ 11-20
    @Test fun s11_reviewMonday() = check("Review the QWeb templates two hours on Monday, important", "Review the QWeb templates", 120, day(7), VoiceCategory.CODE, priority = 4)
    @Test fun s12_repliesToday() = check("رد على ايميلات العملاء ربع ساعة النهارده", "رد على ايميلات العملاء", 15, day(6), VoiceCategory.ADMIN)

    @Test fun s13_beforeMaghrib() {
        val t = one("Deploy the HR module to production before Maghrib")
        assertEquals("Deploy the HR module to production", t.core)
        assertEquals(PrayerWord.MAGHRIB, t.beforePrayer)
        assertEquals(day(6), t.deadline)
        assertFalse("no duration said", t.isConfident)
        assertTrue(t.deadlineSaid)
    }

    @Test fun s14_twoTasksEnglish() {
        val tasks = parser().parse("Report 2 hours Thursday, and call the bank 15 minutes tomorrow")
        assertEquals(listOf("Report", "call the bank"), tasks.map { it.core })
        assertEquals(listOf(120, 15), tasks.map { it.durationMinutes })
        assertEquals(listOf(day(10), day(7)), tasks.map { it.deadline })
        assertTrue(tasks.all { it.isConfident })
    }

    @Test fun s15_twoTasksArabic() {
        val tasks = parser().parse("خلّص الـ ZATCA integration ساعتين لحد الأربع وكمان أكلم العميل نص ساعة بكرة")
        assertEquals(listOf("خلّص الـ ZATCA integration", "أكلم العميل"), tasks.map { it.core })
        assertEquals(listOf(120, 30), tasks.map { it.durationMinutes })
        assertEquals(listOf(day(9), day(7)), tasks.map { it.deadline })
        assertEquals(VoiceCategory.ADMIN, tasks[1].category)
    }

    @Test fun s16_onlyTitle() {
        val t = one("Buy groceries")
        assertEquals("Buy groceries", t.core)
        assertEquals(30, t.durationMinutes)
        assertEquals(day(6), t.deadline)   // no deadline said: today (the app moves it to tomorrow if today is full)
        assertFalse(t.durationSaid)
        assertFalse(t.deadlineSaid)
        assertFalse(t.isConfident)
        assertEquals(VoiceCategory.ERRAND, t.category)
    }

    @Test fun s17_callTomorrowAt3() = check("مكالمة مع أحمد 20 دقيقة بكرة الساعة 3", "مكالمة مع أحمد", 20, day(7), VoiceCategory.ADMIN, start = 15 * 60)

    @Test fun s18_deepFocusEndOfWeek() {
        val t = one("Prepare the demo for the client meeting, three hours, end of the week, deep focus")
        assertEquals("Prepare the demo for the client meeting", t.core)
        assertEquals(180, t.durationMinutes)
        assertEquals(day(11), t.deadline)
        assertEquals(3, t.load)
    }

    @Test fun s19_articleEndOfWeek() = check("اكتب مقال عن الـ operations research ساعتين آخر الأسبوع", "اكتب مقال عن الـ operations research", 120, day(11), VoiceCategory.WRITING)
    @Test fun s20_calendarDate() = check("Odoo inventory configuration for the glass client 3 hours by 15 December", "Odoo inventory configuration for the glass client", 180, day(15), VoiceCategory.CODE)

    // ------------------------------------------------------------------ 21-30
    @Test fun s21_readingAtNight() = check("قراية كتاب نص ساعة بالليل", "قراية كتاب", 30, day(6), VoiceCategory.STUDY)
    @Test fun s22_notUrgent() = check("Pay the electricity bill tomorrow, not urgent, 10 minutes", "Pay the electricity bill", 10, day(7), VoiceCategory.ADMIN, priority = 2)
    @Test fun s23_urgentQuotation() = check("ضروري أبعت الكوتيشن للعميل النهارده ربع ساعة", "أبعت الكوتيشن للعميل", 15, day(6), VoiceCategory.ADMIN, priority = 5)

    @Test fun s24_noDeadline() {
        val t = one("Fix bugs in the payroll module 2.5 hours")
        assertEquals("Fix bugs in the payroll module", t.core)
        assertEquals(150, t.durationMinutes)
        assertFalse(t.deadlineSaid)
        assertFalse(t.isConfident)
    }

    @Test fun s25_teamMeetingTuesday() = check("اجتماع الفريق الساعة 11 الصبح يوم التلات ساعة", "اجتماع الفريق", 60, day(8), VoiceCategory.ADMIN, start = 11 * 60)
    @Test fun s26_learnWednesday() = check("Learn about MRP in Odoo for 90 minutes on Wednesday", "Learn about MRP in Odoo", 90, day(9), VoiceCategory.CODE)
    @Test fun s27_dayAfterTomorrow() = check("Finish the slides day after tomorrow 1 hour", "Finish the slides", 60, day(8), VoiceCategory.ADMIN)
    @Test fun s28_inTwoDays() = check("بعد يومين ساعتين أراجع الـ payroll مع أحمد", "أراجع الـ payroll مع أحمد", 120, day(8), VoiceCategory.CODE)

    @Test fun s29_fixedTimeNoDuration() {
        val t = one("Dentist appointment at 5:30 pm Thursday")
        assertEquals("Dentist appointment", t.core)
        assertEquals(17 * 60 + 30, t.fixedStartMinute)
        assertEquals(day(10), t.deadline)
        assertFalse(t.isConfident)
    }

    @Test fun s30_afterAsr() {
        val t = one("صيدلية بعد العصر ربع ساعة")
        assertEquals("صيدلية", t.core)
        assertEquals(15 * 60 + 15, t.fixedStartMinute)  // Asr 14:42 + 30 min, on the 5-min grid
        assertEquals(day(6), t.deadline)
        assertEquals(VoiceCategory.ERRAND, t.category)
    }

    // ------------------------------------------------------------------ 31-40
    @Test fun s31_nextSunday() = check("Odoo upgrade to version 19 for the school client, 4 hours, by next Sunday", "Odoo upgrade to version 19 for the school client", 240, day(13), VoiceCategory.CODE)

    @Test fun s32_beforeFiveIsADeadline() {
        val t = one("خلص الريبورت قبل الساعة 5 ساعتين")
        assertEquals("خلص الريبورت", t.core)
        assertEquals(120, t.durationMinutes)
        assertEquals(day(6), t.deadline)
        assertNull("'before 5' is a deadline, not a pinned start", t.fixedStartMinute)
    }

    @Test fun s33_endOfMonth() = check("Prepare Arabic invoice template QWeb 3 hours by the end of the month", "Prepare Arabic invoice template QWeb", 180, day(31), VoiceCategory.CODE)

    @Test fun s34_easyTask() {
        val t = one("ترتيب الملفات ربع ساعة بكرة سهلة")
        assertEquals("ترتيب الملفات", t.core)
        assertEquals(15, t.durationMinutes)
        assertEquals(1, t.load)
    }

    @Test fun s35_veryImportantAt10() = check("Very important: finish the payroll demo for the client, 2 hours, tomorrow at 10 am", "finish the payroll demo for the client", 120, day(7), VoiceCategory.CODE, priority = 5, start = 10 * 60)
    @Test fun s36_arabicDigits() = check("مراجعة الحسابات ٣ ساعات يوم ١٥ ديسمبر", "مراجعة الحسابات", 180, day(15), VoiceCategory.ADMIN)

    @Test fun s37_andSplitsTwoTasks() {
        val tasks = parser().parse("Fix the login bug and deploy it, two hours tomorrow")
        assertEquals(2, tasks.size)
        assertFalse("first one has no duration of its own", tasks[0].isConfident)
        assertEquals(120, tasks[1].durationMinutes)
    }

    @Test fun s38_nightTime() = check("اخلص الموديول بتاع الـ school ساعتين بكره الساعة 9 بالليل", "اخلص الموديول بتاع الـ school", 120, day(7), VoiceCategory.CODE, start = 21 * 60)
    @Test fun s39_hourQuarter() = check("Client call an hour and a half on Tuesday", "Client call", 90, day(8), VoiceCategory.ADMIN)
    @Test fun s40_pastMorningHourMeansEvening() {
        val t = one("Call Ahmed at 8 today")
        assertEquals(20 * 60, t.fixedStartMinute)
        assertTrue("PM was assumed, so it is flagged", VoiceField.TIME in t.unsure)
    }

    // ------------------------------------------------------------------ exact words
    @Test fun titleIsTheWholeSentenceAsHeard() {
        val s = "عايز اخلص البيرول موديول ساعتين لحد يوم الأحد ومهم"
        val t = one(s)
        assertEquals(s, t.title)
        assertEquals("عايز اخلص البيرول موديول", t.core)
        assertEquals(120, t.durationMinutes)
        assertEquals(4, t.priority)
        assertEquals("Call Ahmed at 8 today", one("Call Ahmed at 8 today").title)
    }

    @Test fun onlyFieldWordsIsNotConfident() {
        val t = one("ساعة بكرة")
        assertEquals("ساعة بكرة", t.title)
        assertFalse(t.isConfident)
    }

    @Test fun titleKeepsGluedPiecesAndSpelling() {
        assertEquals("upgrade Python3 scripts", one("upgrade Python3 scripts 2 hours").core)
        assertEquals("راجع التقرير", one("راجع التقرير ساعة ومهم").core)       // "ومهم" moves to priority, nothing left behind
        assertEquals("ذاكر الإحصاء", one("ذاكر الإحصاء ساعتين بكرة").core)     // hamza and taa marbuta untouched
        assertEquals("call the bank", one("call the bank 15 min").core)          // no capitalising
    }

    @Test fun learnedMultiWordFixDoesNotAddWords() {
        val memory = VoiceMemory(wordFixes = mapOf("اودو" to "odoo erp"))
        assertEquals("حدث اودو", one("حدث اودو ساعة", memory).core)
    }

    // ------------------------------------------------------------------ learning and edges
    @Test fun learnedWordFixAndTitleHint() {
        val memory = VoiceMemory(
            wordFixes = mapOf("زكاه" to "ZATCA"),
            titleHints = mapOf("gym" to VoiceMemory.TitleHint(VoiceCategory.ERRAND, 45)),
        )
        // A learned fix helps understanding only; the title is still exactly what was heard.
        assertEquals("خلص الزكاة report", one("خلص الزكاة report ساعة بكرة", memory).core)
        val gym = one("Gym tomorrow", memory)
        assertEquals(45, gym.durationMinutes)
        assertTrue("learned duration counts as said", gym.isConfident)
    }

    @Test fun lowRecognizerConfidenceNeedsAConfirmTap() {
        val t = parser().parse("Report 2 hours tomorrow", recognizerConfidence = 0.3f).single()
        assertFalse(t.isConfident)
    }

    @Test fun emptyAndNoiseGiveNothing() {
        assertTrue(parser().parse("").isEmpty())
        assertTrue(parser().parse("   ,  و  ").isEmpty())
    }

    @Test fun sameWeekdayMeansNextWeek() = assertEquals(day(13), one("Report 1 hour Sunday").deadline)

    @Test fun standardArabicDays() {
        assertEquals(day(7), one("كتابة التقرير ساعة غدًا").deadline)
        assertEquals(day(8), one("كتابة التقرير ساعة بعد غد").deadline)
        assertEquals(day(6), one("مراجعة الفواتير ساعة اليوم").deadline)
        assertEquals(false, one("تحضير غدا ساعة").deadlineSaid)   // lunch, not tomorrow
    }
}
