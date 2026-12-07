package com.abdelrahmanashraf.horizonplan.ui.voice

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceMemory
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceRepository
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceSettings
import com.abdelrahmanashraf.horizonplan.testing.FakeAnchorRepository
import com.abdelrahmanashraf.horizonplan.testing.FakeScheduleRepository
import com.abdelrahmanashraf.horizonplan.testing.FakeSettingsRepository
import com.abdelrahmanashraf.horizonplan.testing.FakeTaskRepository
import com.abdelrahmanashraf.horizonplan.testing.FakeTimeProvider
import com.abdelrahmanashraf.horizonplan.testing.MainDispatcherRule
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VoiceViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private class FakeVoice : VoiceRepository {
        override val settings = MutableStateFlow(VoiceSettings())
        var stored = VoiceMemory()
        override suspend fun memory() = stored
        override suspend fun saveMemory(memory: VoiceMemory) {
            stored = memory
        }
        override suspend fun setLanguage(tag: String) = settings.update { it.copy(language = tag) }
        override suspend fun setOnlineAllowed(allowed: Boolean?) = settings.update { it.copy(onlineAllowed = allowed) }
        private fun MutableStateFlow<VoiceSettings>.update(f: (VoiceSettings) -> VoiceSettings) {
            value = f(value)
        }
    }

    private val today = LocalDate.of(2026, 12, 6)  // Sunday, 8:00
    private val tasks = FakeTaskRepository()
    private val schedule = FakeScheduleRepository()
    private val anchors = FakeAnchorRepository()
    private val voice = FakeVoice()
    private val learning = com.abdelrahmanashraf.horizonplan.testing.FakeLearningRepository()
    private val settings = FakeSettingsRepository()

    /** Planning puts each task on its deadline day at 10:00, at most [fit] minutes. */
    private fun planEverything(fit: Int = 24 * 60) {
        schedule.onPlanWeek = {
            schedule.blocks.value = tasks.tasks.value.map { t ->
                ScheduledBlock(
                    id = t.id, epochDay = t.deadlineEpochDay, startMinute = t.pinnedStartMinute ?: 600,
                    durationMinutes = minOf(t.durationMinutes, fit), type = BlockType.TASK, title = t.title,
                    category = t.category, cognitiveLoad = t.cognitiveLoad, priority = t.priority, itemKey = "T${t.id}#0", taskId = t.id,
                )
            }
        }
    }

    private val ai = com.abdelrahmanashraf.horizonplan.testing.FakeVoiceAi()
    private var guess: com.abdelrahmanashraf.horizonplan.domain.voice.TypeClassifier.Guess? = null
    private fun vm() = VoiceViewModel(
        tasks, schedule, anchors, learning, settings, voice, FakeTimeProvider(today, 8 * 60), ai,
        com.abdelrahmanashraf.horizonplan.domain.voice.TypeGuesser { guess },
        corrections,
    )
    private val corrections = com.abdelrahmanashraf.horizonplan.testing.FakeCorrectionLog()

    @Test
    fun `changing the understood type before saving is kept as a correction`() = runTest(main.dispatcher) {
        planEverything()
        guess = com.abdelrahmanashraf.horizonplan.domain.voice.TypeClassifier.Guess(
            com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.TASK, 0.95f,
        )
        val vm = vm()
        vm.onFinal("Gym 6 to 7 pm daily", 1f)
        advanceUntilIdle()
        val d = (vm.ui.value as VoiceUi.Review).drafts.single()
        vm.changeType(d.key, com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR)
        vm.saveReviewed()
        advanceUntilIdle()
        assertEquals(1, corrections.records.size)
        assertEquals(com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.TASK, corrections.records.single().second)
        assertEquals(com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR, corrections.records.single().third)
    }

    @Test
    fun `accepting what was understood records nothing`() = runTest(main.dispatcher) {
        planEverything()
        guess = com.abdelrahmanashraf.horizonplan.domain.voice.TypeClassifier.Guess(
            com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.TASK, 0.95f,
        )
        val vm = vm()
        vm.onFinal("call mom", 1f)
        advanceUntilIdle()
        vm.saveReviewed()
        advanceUntilIdle()
        assertTrue(corrections.records.isEmpty())
    }

    @Test
    fun `a sure classifier decides the type at once, without the model`() = runTest(main.dispatcher) {
        ai.ready = true
        guess = com.abdelrahmanashraf.horizonplan.domain.voice.TypeClassifier.Guess(
            com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.LESSON, 0.97f,
        )
        val vm = vm()
        vm.onFinal("call mom", 1f)
        advanceUntilIdle()
        assertTrue(ai.asked.isEmpty())
        assertEquals(com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.LESSON, (vm.ui.value as VoiceUi.Review).drafts.single().type)
    }

    @Test
    fun `an unsure classifier hands the sentence to the model`() = runTest(main.dispatcher) {
        ai.ready = true
        guess = com.abdelrahmanashraf.horizonplan.domain.voice.TypeClassifier.Guess(
            com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.TASK, 0.55f,
        )
        ai.reading = com.abdelrahmanashraf.horizonplan.domain.voice.AiReading(type = com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR, name = "Gym")
        val vm = vm()
        vm.onFinal("Gym 6 to 7 pm daily", 1f)
        advanceUntilIdle()
        assertEquals(listOf("Gym 6 to 7 pm daily"), ai.asked)
        val d = (vm.ui.value as VoiceUi.Review).drafts.single()
        assertEquals(com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR, d.type)
        assertEquals("Gym", d.title)
    }

    @Test
    fun `without the model, the classifier still decides and the card opens`() = runTest(main.dispatcher) {
        guess = com.abdelrahmanashraf.horizonplan.domain.voice.TypeClassifier.Guess(
            com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR, 0.6f,
        )
        val vm = vm()
        vm.onFinal("Gym 6 to 7 pm daily", 1f)
        advanceUntilIdle()
        assertTrue(ai.asked.isEmpty())
        assertEquals(com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR, (vm.ui.value as VoiceUi.Review).drafts.single().type)
    }

    // ------------------------------------------------------------------ on-device AI
    @Test
    fun `with the AI on, every sentence is read by it and the card always opens`() = runTest(main.dispatcher) {
        planEverything()
        ai.ready = true
        val vm = vm()
        val s = "عايز اخلص البيرول موديول ساعتين لحد يوم الأحد ومهم"
        vm.onFinal(s, 0.9f)
        advanceUntilIdle()
        assertEquals(listOf(s), ai.asked)
        val d = (vm.ui.value as VoiceUi.Review).drafts.single()
        assertEquals(s, d.title)
        assertEquals(120, d.minutes)
        assertTrue(tasks.tasks.value.isEmpty())   // nothing saved before the user taps Add
    }

    @Test
    fun `typed text goes through the same understanding`() = runTest(main.dispatcher) {
        planEverything()
        val vm = vm()
        vm.onTyped("   ")
        advanceUntilIdle()
        assertTrue(vm.ui.value !is VoiceUi.Review)
        vm.onTyped("عايز اخلص البيرول موديول ساعتين لحد يوم الأحد ومهم")
        advanceUntilIdle()
        assertTrue(vm.ui.value is VoiceUi.Done)   // AI off: a clear sentence is saved with Undo, as with voice
    }

    @Test
    fun `AI gives a fixed time its short name`() = runTest(main.dispatcher) {
        ai.ready = true
        ai.reading = com.abdelrahmanashraf.horizonplan.domain.voice.AiReading(
            type = com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR, start = 18 * 60, end = 19 * 60, name = "Gym",
        )
        val vm = vm()
        vm.onFinal("Gym 6 to 7 pm daily", 1f)
        advanceUntilIdle()
        assertEquals("Gym", (vm.ui.value as VoiceUi.Review).drafts.single().title)
    }

    @Test
    fun `AI can turn an unsure task into a fixed time, and it always asks first`() = runTest(main.dispatcher) {
        ai.ready = true
        ai.reading = com.abdelrahmanashraf.horizonplan.domain.voice.AiReading(
            type = com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR, start = 18 * 60, end = 19 * 60, everyDay = true,
        )
        val vm = vm()
        vm.onFinal("Gym 6 to 7 pm daily", 1f)
        advanceUntilIdle()
        val d = (vm.ui.value as VoiceUi.Review).drafts.single()
        assertEquals(com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR, d.type)
        assertEquals(18 * 60, d.anchorStart)
        assertEquals(19 * 60, d.anchorEnd)
        assertTrue(d.aiUsed)
        assertEquals(listOf("Gym 6 to 7 pm daily"), ai.asked)
    }

    @Test
    fun `numbers the AI invents are ignored`() = runTest(main.dispatcher) {
        ai.ready = true
        ai.reading = com.abdelrahmanashraf.horizonplan.domain.voice.AiReading(
            type = com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.TASK, minutes = 45, start = 9 * 60,
        )
        val vm = vm()
        vm.onFinal("call mom", 1f)
        advanceUntilIdle()
        val d = (vm.ui.value as VoiceUi.Review).drafts.single()
        assertEquals("call mom", d.title)
        assertTrue("45 was never said", d.minutes != 45)
        assertEquals(null, d.start)
    }

    @Test
    fun `AI off or missing changes nothing`() = runTest(main.dispatcher) {
        val vm = vm()
        vm.onFinal("call mom", 1f)
        advanceUntilIdle()
        assertTrue(ai.asked.isEmpty())
        assertTrue(!(vm.ui.value as VoiceUi.Review).drafts.single().aiUsed)
    }

    @Test
    fun `clear sentence is saved at once, planned, explained and can be undone`() = runTest(main.dispatcher) {
        planEverything()
        val vm = vm()
        vm.onFinal("عايز اخلص البيرول موديول ساعتين لحد يوم الأحد ومهم", 0.9f)
        advanceUntilIdle()
        val done = vm.ui.value as VoiceUi.Done
        val task = tasks.tasks.value.single()
        assertEquals("عايز اخلص البيرول موديول ساعتين لحد يوم الأحد ومهم", task.title)   // word for word
        assertEquals(120, task.durationMinutes)
        assertEquals(today.plusDays(7).toEpochDay(), task.deadlineEpochDay)
        assertEquals(4, task.priority)
        assertEquals(Category.CODE, task.category)
        assertTrue("transcript kept as 'You said'", task.voiceNote!!.contains("البيرول"))
        assertEquals(600, done.placements.single().start)
        assertEquals(0, done.placements.single().lateMinutes)
        assertTrue("عايز اخلص البيرول موديول" in voice.stored.titleHints)
        assertTrue("planWeek" in schedule.calls)

        vm.undoAll()
        advanceUntilIdle()
        assertTrue(tasks.tasks.value.isEmpty())
        assertEquals(VoiceUi.Idle, vm.ui.value)
    }

    @Test
    fun `unsure parts go to the confirm card and corrections are learned`() = runTest(main.dispatcher) {
        planEverything()
        val vm = vm()
        vm.onFinal("Zakat report", 0.9f)  // no duration, no deadline
        advanceUntilIdle()
        val review = vm.ui.value as VoiceUi.Review
        assertTrue(tasks.tasks.value.isEmpty())
        val d = review.drafts.single()
        assertTrue(com.abdelrahmanashraf.horizonplan.domain.voice.VoiceField.DURATION in vm.unsure(d))
        vm.updateDraft(d.key) { it.copy(title = "ZATCA report", minutes = 90) }
        vm.saveReviewed()
        advanceUntilIdle()
        assertEquals("ZATCA report", tasks.tasks.value.single().title)
        assertEquals(90, tasks.tasks.value.single().durationMinutes)
        assertEquals("ZATCA", voice.stored.wordFixes["zakat"])
    }

    @Test
    fun `low recognizer confidence always asks first`() = runTest(main.dispatcher) {
        val vm = vm()
        vm.onFinal("Report 2 hours tomorrow", 0.2f)
        advanceUntilIdle()
        assertTrue(vm.ui.value is VoiceUi.Review)
    }

    @Test
    fun `similar open task can be updated instead of duplicated, and undo restores it`() = runTest(main.dispatcher) {
        planEverything()
        val existing = Task(title = "ZATCA report", durationMinutes = 60, deadlineEpochDay = today.plusDays(5).toEpochDay(), priority = 3, cognitiveLoad = 2, category = Category.CODE)
        tasks.save(existing)
        val vm = vm()
        vm.onFinal("ZATCA report 3 hours tomorrow", 1f)
        advanceUntilIdle()
        val d = (vm.ui.value as VoiceUi.Review).drafts.single()
        assertNotNull(d.similar)
        vm.updateDraft(d.key) { it.copy(updateExisting = true) }
        vm.saveReviewed()
        advanceUntilIdle()
        assertEquals(1, tasks.tasks.value.size)
        assertEquals(180, tasks.tasks.value.single().durationMinutes)
        vm.undoAll()
        advanceUntilIdle()
        assertEquals(60, tasks.tasks.value.single().durationMinutes)
    }

    @Test
    fun `fixed time on a prayer or anchor moves to the next free time`() = runTest(main.dispatcher) {
        planEverything()
        anchors.save(Anchor(1, "Family", AnchorKind.OTHER, 17 * 60, 18 * 60))
        val vm = vm()
        vm.onFinal("Gym 30 min today at 5 pm", 1f)
        advanceUntilIdle()
        val task = tasks.tasks.value.single()
        assertEquals(18 * 60, task.pinnedStartMinute)
        assertEquals(17 * 60, (vm.ui.value as VoiceUi.Done).placements.single().movedFrom)
    }

    @Test
    fun `work that cannot fit gets a warning and a one-tap later deadline`() = runTest(main.dispatcher) {
        planEverything(fit = 60)
        val vm = vm()
        vm.onFinal("Report 3 hours today", 1f)
        advanceUntilIdle()
        val p = (vm.ui.value as VoiceUi.Done).placements.single()
        assertEquals(120, p.lateMinutes)
        assertEquals(today.plusDays(1), p.suggestedDeadline)
        vm.moveDeadline(p.taskId, p.suggestedDeadline!!)
        advanceUntilIdle()
        assertEquals(today.plusDays(1).toEpochDay(), tasks.tasks.value.single().deadlineEpochDay)
    }

    @Test
    fun `several tasks in one recording are all saved`() = runTest(main.dispatcher) {
        planEverything()
        val vm = vm()
        vm.onFinal("Report 2 hours Thursday, and call the bank 15 minutes tomorrow", 1f)
        advanceUntilIdle()
        assertEquals(2, (vm.ui.value as VoiceUi.Done).placements.size)
        assertEquals(setOf("Report 2 hours Thursday", "call the bank 15 minutes tomorrow"), tasks.tasks.value.map { it.title }.toSet())
    }

    @Test
    fun `nothing usable shows the fix-or-type screen and typed text works`() = runTest(main.dispatcher) {
        planEverything()
        val vm = vm()
        vm.onFinal(" و ", 1f)
        advanceUntilIdle()
        assertEquals(VoiceUi.Problem.Kind.NO_TASKS, (vm.ui.value as VoiceUi.Problem).kind)
        vm.retryWithText("Gym 45 minutes tomorrow")
        advanceUntilIdle()
        assertTrue(vm.ui.value is VoiceUi.Done)
    }

    @Test
    fun `planning failure still saves the task`() = runTest(main.dispatcher) {
        schedule.failWith = IllegalStateException("solver down")
        val vm = vm()
        vm.onFinal("Report 2 hours tomorrow", 1f)
        advanceUntilIdle()
        assertEquals(1, tasks.tasks.value.size)
        assertEquals(null, (vm.ui.value as VoiceUi.Done).placements.single().start)
    }

    // ------------------------------------------------------------------ anchors, lessons, settings

    @Test
    fun `anchors are created by voice and undone`() = runTest(main.dispatcher) {
        val vm = vm()
        vm.onFinal("بنام من 12 ل 8 وبشتغل من 9 ل 5 من الأحد للخميس", 1f)
        advanceUntilIdle()
        val saved = anchors.observeAnchors().first()
        assertEquals(listOf(AnchorKind.SLEEP, AnchorKind.WORK), saved.map { it.kind })
        assertEquals(listOf(0 to 480, 540 to 1020), saved.map { it.startMinute to it.endMinute })
        assertEquals(2, (vm.ui.value as VoiceUi.Done).placements.count { it.type == com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.ANCHOR })
        vm.undoAll()
        advanceUntilIdle()
        assertTrue(anchors.observeAnchors().first().isEmpty())
    }

    @Test
    fun `a lesson creates its course, a second lesson joins it`() = runTest(main.dispatcher) {
        val vm = vm()
        vm.onFinal("Kotlin course lesson 1, 45 minutes", 1f)
        advanceUntilIdle()
        vm.onFinal("Kotlin course lesson 2, 30 minutes", 1f)
        advanceUntilIdle()
        val goals = learning.observeGoals().first()
        assertEquals(1, goals.size)
        assertEquals("Kotlin", goals.single().skillName)
        assertEquals(listOf("lesson 1" to 45, "lesson 2" to 30), goals.single().modules.map { it.title to it.totalMinutes })
        vm.undoAll()
        advanceUntilIdle()
        assertEquals(1, learning.observeGoals().first().single().modules.size)
    }

    @Test
    fun `settings by voice apply at once and undo restores them`() = runTest(main.dispatcher) {
        val vm = vm()
        vm.onFinal("dark mode", 1f)
        advanceUntilIdle()
        assertEquals(com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.DARK, settings.current().themeMode)
        vm.onFinal("prayer times on, Cairo", 1f)
        advanceUntilIdle()
        assertTrue(settings.current().prayer.enabled)
        assertEquals("cairo", settings.current().prayer.location?.name)
        vm.undoAll()
        advanceUntilIdle()
        assertTrue(!settings.current().prayer.enabled)
    }

    @Test
    fun `an unsure anchor waits for confirmation and the type can be changed`() = runTest(main.dispatcher) {
        planEverything()
        val vm = vm()
        vm.onFinal("Gym from 6 to 7 every Saturday", 1f)  // AM/PM guessed
        advanceUntilIdle()
        val d = (vm.ui.value as VoiceUi.Review).drafts.single()
        vm.changeType(d.key, com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType.TASK)
        vm.saveReviewed()
        advanceUntilIdle()
        assertEquals(60, tasks.tasks.value.single().durationMinutes)
        assertEquals(18 * 60, tasks.tasks.value.single().pinnedStartMinute)
    }
}
