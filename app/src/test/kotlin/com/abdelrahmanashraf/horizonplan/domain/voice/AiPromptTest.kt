package com.abdelrahmanashraf.horizonplan.domain.voice

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPromptTest {
    private val today = LocalDate.of(2026, 12, 7)

    @Test fun readsJsonEvenWithWordsAround() {
        val r = AiPrompt.parse("Sure! ```json\n{\"type\":\"fixed\",\"start\":\"17:00\",\"end\":\"21:00\",\"minutes\":240,\"date\":null,\"every_day\":true}\n```")!!
        assertEquals(VoiceItemType.ANCHOR, r.type)
        assertEquals(17 * 60, r.start); assertEquals(21 * 60, r.end); assertEquals(240, r.minutes)
        assertTrue(r.everyDay); assertNull(r.date)
    }

    @Test fun skipsAThinkSectionBeforeTheAnswer() {
        val r = AiPrompt.parse("<think>the user says {maybe} a task</think>\n{\"type\":\"lesson\",\"minutes\":45}")!!
        assertEquals(VoiceItemType.LESSON, r.type)
        assertEquals(45, r.minutes)
    }

    @Test fun badRepliesGiveNullOrEmptyFields() {
        assertNull(AiPrompt.parse("I don't know"))
        assertNull(AiPrompt.parse("{not json"))
        val r = AiPrompt.parse("{\"type\":\"meeting\",\"start\":\"25:99\",\"minutes\":0,\"date\":\"tomorrow\"}")!!
        assertNull(r.type); assertNull(r.start); assertNull(r.minutes); assertNull(r.date)
    }

    @Test fun keepsOnlyNumbersTheSentenceHas() {
        val s = "مهمه من الساعه 5:00 مساء للساعه 9:00 مساء"
        val ok = AiPrompt.trusted(AiReading(VoiceItemType.TASK, start = 17 * 60, end = 21 * 60, minutes = 240), s)
        assertEquals(17 * 60, ok.start); assertEquals(21 * 60, ok.end); assertEquals(240, ok.minutes)
        val made = AiPrompt.trusted(AiReading(VoiceItemType.TASK, start = 18 * 60, minutes = 45, date = today.plusDays(1)), s)
        assertNull("6 PM was never said", made.start)
        assertNull("45 was never said", made.minutes)
        assertNull("no day was said", made.date)
    }

    @Test fun hourWordsAndHalvesCount() {
        assertEquals(120, AiPrompt.trusted(AiReading(minutes = 120), "اذاكر ساعتين").minutes)
        assertEquals(90, AiPrompt.trusted(AiReading(minutes = 90), "اذاكر ساعه ونص").minutes)
        assertEquals(60, AiPrompt.trusted(AiReading(minutes = 60), "read one hour").minutes)
        assertNull(AiPrompt.trusted(AiReading(minutes = 180), "اذاكر ساعتين").minutes)
    }

    @Test fun namesMustBeInTheSentenceAndEveryDayMustBeSaid() {
        val s = "كورس الكوتلن الدرس التالت"
        val r = AiPrompt.trusted(AiReading(VoiceItemType.LESSON, course = "الكوتلن", lesson = "Lesson 3", everyDay = true), s)
        assertEquals("الكوتلن", r.course)
        assertNull(r.lesson)
        assertFalse(r.everyDay)
        assertEquals(today.plusDays(1), AiPrompt.trusted(AiReading(date = today.plusDays(1)), "call mom tomorrow").date)
    }

    @Test fun fixedTimeNameMustBeSaid() {
        assertEquals("Gym", AiPrompt.trusted(AiReading(name = "Gym"), "Gym 6 to 7 pm daily").name)
        assertNull(AiPrompt.trusted(AiReading(name = "Football"), "Gym 6 to 7 pm daily").name)
        assertEquals("Gym", AiPrompt.parse("{\"type\":\"fixed\",\"name\":\"Gym\"}")!!.name)
    }

    /** The app must ask the model exactly what it was trained with. */
    @Test fun instructionMatchesTraining() {
        assertEquals(java.io.File("../ml/system_prompt.txt").readText(), AiPrompt.SYSTEM)
        assertEquals(AiPrompt.SYSTEM, AiPrompt.system(today, 15 * 60 + 5))
    }
}
