package com.abdelrahmanashraf.horizonplan.domain.voice

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyPreset
import com.abdelrahmanashraf.horizonplan.domain.model.PlanMode
import com.abdelrahmanashraf.horizonplan.domain.model.PlanningStyle
import com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Anchors, lessons and settings by voice (today = Sunday 6 Dec 2026, 3 PM). */
class VoiceCommandParserTest {
    private val today = LocalDate.of(2026, 12, 6)
    private val parser = VoiceCommandParser(VoiceTaskParser(today, 15 * 60, DayOfWeek.SATURDAY), today, DayOfWeek.SATURDAY)
    private fun items(text: String) = parser.parse(text)
    private fun anchor(text: String) = items(text).single() as VoiceItem.AnchorItem
    private fun setting(text: String) = (items(text).single() as VoiceItem.SettingItem).change
    private val sunToThu = Anchor.maskOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY)

    // ------------------------------------------------------------------ anchors
    @Test fun sleepArabic() {
        val a = anchor("بنام من 12 ل 8 كل يوم")
        assertEquals(AnchorKind.SLEEP, a.kind)
        assertEquals(0, a.start)
        assertEquals(8 * 60, a.end)
        assertEquals(Anchor.ALL_DAYS, a.dayMask)
        assertNull(a.date)
        assertEquals("نوم", a.title)
        assertTrue(a.unsure.isEmpty())
    }

    @Test fun sleepEnglishExplicit() {
        val a = anchor("I sleep from 11 pm to 7 am")
        assertEquals(23 * 60, a.start)
        assertEquals(7 * 60, a.end)
        assertEquals("Sleep", a.title)
    }

    @Test fun workSundayToThursday() {
        val a = anchor("بشتغل من 9 ل 5 من الأحد للخميس")
        assertEquals(AnchorKind.WORK, a.kind)
        assertEquals(9 * 60, a.start)
        assertEquals(17 * 60, a.end)
        assertEquals(sunToThu, a.dayMask)
    }

    @Test fun standardArabicTomorrowIsNotEveryDay() {
        val a = anchor("اجتماع مع العميل غدًا من 3 إلى 4")
        assertEquals(today.plusDays(1), a.date)
        assertEquals("اجتماع مع العميل", a.title)
        assertEquals(today.plusDays(2), anchor("اجتماع مع العميل بعد غد من 3 إلى 4").date)
        assertEquals(today, anchor("اجتماع مع العميل اليوم من 3 إلى 4").date)
        assertEquals(today.plusDays(2), anchor("Client meeting day after tomorrow from 3 to 4").date)
    }

    @Test fun lunchIsStillLunch() {
        val a = anchor("غدا من 2 ل 3 كل يوم")
        assertEquals(null, a.date)
        assertEquals(Anchor.ALL_DAYS, a.dayMask)
    }

    @Test fun dayRangeWithoutFrom() {
        assertEquals(sunToThu, anchor("I work from 9 to 5 Sunday to Thursday").dayMask)
        assertEquals(sunToThu, anchor("I work from 9 to 5 Sunday through Thursday").dayMask)
    }

    @Test fun workWeekdays() = assertEquals(sunToThu, anchor("Work from 9 to 5 weekdays").dayMask)

    @Test fun gymTwoDaysInferredTimeIsFlagged() {
        val a = anchor("Gym from 6 to 7 every Saturday and Monday")
        assertEquals("Gym", a.title)
        assertEquals(18 * 60, a.start)
        assertEquals(19 * 60, a.end)
        assertEquals(Anchor.maskOf(DayOfWeek.SATURDAY, DayOfWeek.MONDAY), a.dayMask)
        assertTrue(VoiceField.TIME in a.unsure)
    }

    @Test fun datedMeeting() {
        val a = anchor("Meeting with the client tomorrow from 2 to 3")
        assertEquals(AnchorKind.MEETING, a.kind)
        assertEquals(today.plusDays(1), a.date)
        assertEquals(14 * 60, a.start)
        assertEquals(15 * 60, a.end)
        assertEquals("Meeting with client", a.title)
    }

    @Test fun twoAnchorsInOneSentence() {
        val list = items("بنام من 12 ل 8 وبشتغل من 9 ل 5")
        assertEquals(listOf(AnchorKind.SLEEP, AnchorKind.WORK), list.map { (it as VoiceItem.AnchorItem).kind })
    }

    @Test fun halfHourTimes() {
        val a = anchor("الغدا من 2 ونص ل 3")
        assertEquals(AnchorKind.MEAL, a.kind)
        assertEquals(14 * 60 + 30, a.start)
        assertEquals(15 * 60, a.end)
    }

    // ------------------------------------------------------------------ lessons
    @Test fun lessonEnglish() {
        val l = items("Kotlin course lesson 3, 45 minutes").single() as VoiceItem.LessonItem
        assertEquals("Kotlin", l.course)
        assertEquals("lesson 3", l.lesson)
        assertEquals(45, l.minutes)
        assertTrue(l.unsure.isEmpty())
    }

    @Test fun lessonArabic() {
        val l = items("ضيف الدرس التالت في كورس الكوتلن ساعة").single() as VoiceItem.LessonItem
        assertEquals("الكوتلن", l.course)
        assertEquals("الدرس التالت", l.lesson)
        assertEquals(60, l.minutes)
    }

    @Test fun weeklyCourseTarget() {
        val l = items("Odoo course chapter 2, 3 hours a week").single() as VoiceItem.LessonItem
        assertEquals("Odoo", l.course)
        assertEquals(180, l.weeklyMinutes)
    }

    // ------------------------------------------------------------------ settings
    @Test fun settings() {
        assertEquals(SettingChange.Theme(ThemeMode.DARK), setting("dark mode"))
        assertEquals(SettingChange.Language(AppLanguage.ARABIC), setting("خلي التطبيق عربي"))
        assertEquals(SettingChange.Prayer(true, "cairo"), setting("prayer times on, Cairo"))
        assertEquals(SettingChange.Prayer(true, "cairo"), setting("شغل مواعيد الصلاة في القاهرة"))
        assertEquals(SettingChange.Ramadan(false), setting("Ramadan mode off"))
        assertEquals(SettingChange.PhoneGoal(120), setting("phone goal 2 hours"))
        assertEquals(SettingChange.WeekStart(DayOfWeek.SUNDAY), setting("week starts Sunday"))
        assertEquals(SettingChange.BreakRule(90, null), setting("break every 90 minutes"))
        assertEquals(SettingChange.BreakRule(120, 15), setting("15 minute break every 2 hours"))
        assertEquals(SettingChange.Mode(PlanMode.BEST), setting("use the best plan"))
        assertEquals(SettingChange.Energy(EnergyPreset.NIGHT_OWL), setting("I focus best at night"))
        assertEquals(SettingChange.Energy(EnergyPreset.MORNING_LARK), setting("بركز احسن الصبح"))
        assertEquals(SettingChange.Style(PlanningStyle.DEADLINES), setting("deadlines first style"))
    }

    // ------------------------------------------------------------------ tasks still work, mixed requests
    @Test fun tasksAreUnchanged() {
        val t = (items("عايز اخلص البيرول موديول ساعتين لحد يوم الأحد ومهم").single() as VoiceItem.TaskItem).task
        assertEquals("عايز اخلص البيرول موديول ساعتين لحد يوم الأحد ومهم", t.title)
        assertEquals("عايز اخلص البيرول موديول", t.core)
        assertTrue(items("اذاكر الكورس ساعة ونص بكرة").single() is VoiceItem.TaskItem)
        assertTrue(items("Payroll module 2 hours").single() is VoiceItem.TaskItem)
        assertTrue("'Arabic' in a title is not a language change", items("Prepare Arabic invoice template 3 hours tomorrow").single() is VoiceItem.TaskItem)
        assertTrue("'deep focus' on a task is effort, not a style", items("Prepare the demo, three hours, tomorrow, deep focus").single() is VoiceItem.TaskItem)
    }

    @Test fun taskWithRangeKeepsSentenceAndUsesRange() {
        val s = "مهمه من الساعه 5:00 مساء للساعه 9:00 مساء"
        val t = (items(s).single() as VoiceItem.TaskItem).task
        assertEquals(s, t.title)
        assertEquals(17 * 60, t.fixedStartMinute)
        assertEquals(240, t.durationMinutes)
        assertEquals(today, t.deadline)                      // 5 PM is still ahead at 3 PM
        assertTrue(t.isConfident)
        val en = (items("task from 6 pm to 7:30 pm review PRs").single() as VoiceItem.TaskItem).task
        assertEquals(18 * 60, en.fixedStartMinute); assertEquals(90, en.durationMinutes)
        val early = (items("مهمه من 9 الصبح ل 11 الصبح").single() as VoiceItem.TaskItem).task
        assertEquals(today.plusDays(1), early.deadline)      // 9 AM already passed: tomorrow
        // Without a task word, a range is still a fixed time.
        assertTrue(items("جيم من الساعه 5 مساء للساعه 7 مساء").single() is VoiceItem.AnchorItem)
    }

    @Test fun anchorAndTaskTogether() {
        val list = items("بنام من 12 ل 8 وكمان البيرول موديول ساعتين لحد الأحد")
        assertTrue(list[0] is VoiceItem.AnchorItem)
        assertEquals("البيرول موديول", (list[1] as VoiceItem.TaskItem).task.core)
    }

    @Test fun exactMinutesAreKept() =
        assertEquals(50, (items("Call the bank 50 minutes tomorrow").single() as VoiceItem.TaskItem).task.durationMinutes)

    // ------------------------------------------------------------------ every example shown in the setup guide
    @Test fun guideExamples() {
        anchor("بنام من 12 بالليل ل 8 الصبح كل يوم").let { assertEquals(0 to 480, it.start to it.end) }
        anchor("Gym from 7 to 8 pm every Saturday and Monday").let {
            assertEquals(19 * 60 to 20 * 60, it.start to it.end)
            assertTrue("am/pm was said", it.unsure.isEmpty())
        }
        assertEquals(SettingChange.Prayer(true, "jeddah"), setting("Prayer times on, Jeddah"))
        assertEquals(SettingChange.Energy(EnergyPreset.MORNING_LARK), setting("بركز أحسن الصبح"))
        assertEquals(SettingChange.PhoneGoal(120), setting("هدف الموبايل ساعتين"))
        assertEquals(SettingChange.Ramadan(true), setting("وضع رمضان شغال"))
        assertEquals(SettingChange.BreakRule(90, null), setting("break every 90 minutes"))
        val call = (items("Call the client tomorrow at 11, 15 minutes").single() as VoiceItem.TaskItem).task
        assertEquals(11 * 60, call.fixedStartMinute)
        assertEquals(15, call.durationMinutes)
        assertTrue(items("Kotlin course lesson 1, 45 minutes").single() is VoiceItem.LessonItem)
    }

    // ------------------------------------------------------------------ edge cases
    @Test fun arabicIndicDigitsAndHalves() {
        anchor("بنام من ١٢ ل ٨").let { assertEquals(0 to 480, it.start to it.end) }
        anchor("بشتغل من 9 ونص ل 5").let { assertEquals(570 to 1020, it.start to it.end) }
    }

    @Test fun betweenAndOvernight() {
        anchor("Lunch between 1 and 2 pm").let { assertEquals(13 * 60 to 14 * 60, it.start to it.end) }
        anchor("Night shift from 10 pm to 2 am").let { assertEquals(22 * 60 to 2 * 60, it.start to it.end) }
    }

    @Test fun workWithSettingWordsStaysATask() {
        assertTrue(items("Implement dark mode 3 hours by Thursday").single() is VoiceItem.TaskItem)
        assertTrue(items("Translate the app to Arabic 2 hours tomorrow").single() is VoiceItem.TaskItem)
        assertTrue(items("Prayer room cleaning 30 minutes tomorrow").single() is VoiceItem.TaskItem)
        assertTrue(items("Ramadan campaign post 1 hour by Sunday").single() is VoiceItem.TaskItem)
    }

    @Test fun lessonWithoutMinutesIsUnsure() {
        val l = items("Kotlin course lesson 4").single() as VoiceItem.LessonItem
        assertTrue(VoiceField.DURATION in l.unsure)
    }

    @Test fun noiseGivesNothing() {
        assertTrue(items("").isEmpty())
        assertTrue(items("  ،  . ").isEmpty())
        assertTrue(items("و و and").isEmpty())
    }

    @Test fun manyThingsInOneHold() {
        val list = items("بنام من 12 ل 8 كل يوم وبعدين dark mode وكمان البيرول موديول ساعتين لحد الأحد وكمان Kotlin course lesson 2, 30 minutes")
        assertEquals(
            listOf(VoiceItem.AnchorItem::class, VoiceItem.SettingItem::class, VoiceItem.TaskItem::class, VoiceItem.LessonItem::class),
            list.map { it::class },
        )
    }

    @Test fun datedAnchorTodayAndSingleWeekday() {
        assertEquals(today, anchor("Doctor today from 5 to 6 pm").date)
        assertEquals(LocalDate.of(2026, 12, 8), anchor("Workshop Tuesday from 10 am to 1 pm").date)
    }
}
