package com.abdelrahmanashraf.horizonplan.ui.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.LearningModule
import com.abdelrahmanashraf.horizonplan.domain.prayer.Cities
import com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
import com.abdelrahmanashraf.horizonplan.domain.voice.SettingChange
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCommandParser
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItem
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.model.UserSettings
import com.abdelrahmanashraf.horizonplan.domain.planning.AnchorExpander
import com.abdelrahmanashraf.horizonplan.domain.prayer.CalcMethod
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerAnchors
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerLocation
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerTimesCalculator
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import com.abdelrahmanashraf.horizonplan.domain.voice.ParsedVoiceTask
import com.abdelrahmanashraf.horizonplan.domain.voice.PrayerWord
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCapturePlanner
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceCategory
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceField
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceLearning
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceMemory
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceRepository
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceSettings
import com.abdelrahmanashraf.horizonplan.domain.voice.VoiceTaskParser
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One item on the confirm card (task, anchor, lesson or setting), editable. */
data class VoiceDraft(
    val key: Int,
    val parsed: ParsedVoiceTask,
    val type: VoiceItemType = VoiceItemType.TASK,
    val title: String = parsed.title,
    val minutes: Int = parsed.durationMinutes,
    val deadline: LocalDate = parsed.deadline,
    val start: Int? = parsed.fixedStartMinute,
    val priority: Int = parsed.priority,
    val category: VoiceCategory = parsed.category,
    val load: Int = parsed.load,
    // Anchor
    val anchorKind: AnchorKind = AnchorKind.OTHER,
    val anchorStart: Int = start ?: 9 * 60,
    val anchorEnd: Int = anchorStart + minutes,
    val dayMask: Int = Anchor.ALL_DAYS,
    val anchorDate: LocalDate? = null,
    // Lesson
    val course: String = "",
    val lesson: String = "",
    val weeklyMinutes: Int? = null,
    // Setting
    val setting: SettingChange? = null,
    /** Parts the parser was not sure about (anchors, lessons). */
    val extraUnsure: Set<VoiceField> = emptySet(),
    /** An open task with the same meaning; [updateExisting] decides what saving does. */
    val similar: Task? = null,
    val updateExisting: Boolean = false,
    /** The fixed start moved out of an anchor/prayer: the range it avoided. */
    val movedFrom: Int? = null,
    val avoided: MinuteRange? = null,
    /** You are usually slower on this kind of work: [paceMinutes] is the longer time to suggest (or already used when [paceUsed]). */
    val paceMinutes: Int? = null,
    val paceUsed: Boolean = false,
    /** The on-device model filled or changed something: always shown for a check, never auto-saved. */
    val aiUsed: Boolean = false,
    /** What the app understood before the user touched the card; a different final type is a correction to learn from. */
    val understoodType: VoiceItemType? = null,
)

/** Where a saved item landed (tasks) or what was set up (anchors, lessons, settings). */
data class VoicePlacement(
    val taskId: Long,
    val title: String,
    val epochDay: Long?,
    val start: Int?,
    val end: Int?,
    val deadline: LocalDate,
    val lateMinutes: Int,
    val suggestedDeadline: LocalDate?,
    val updated: Boolean,
    val movedFrom: Int?,
    val type: VoiceItemType = VoiceItemType.TASK,
    /** The saved draft, for showing anchors / lessons / settings. */
    val draft: VoiceDraft? = null,
)

sealed interface VoiceUi {
    data object Idle : VoiceUi
    data class Listening(val text: String = "", val preview: List<VoiceItem> = emptyList()) : VoiceUi
    data class Review(val transcript: String, val drafts: List<VoiceDraft>) : VoiceUi
    data object Saving : VoiceUi
    data class Done(
        val placements: List<VoicePlacement>,
        val canUndo: Boolean = true,
        /** Work moved out of the way of new anchors. */
        val anchorRooms: List<com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRoom> = emptyList(),
    ) : VoiceUi
    data class Problem(val transcript: String, val kind: Kind) : VoiceUi {
        enum class Kind { NO_MATCH, NO_TASKS, OFFLINE_UNAVAILABLE, MIC_DENIED, NOT_AVAILABLE, FAILED, HOLD_HINT }
    }
}

@HiltViewModel
class VoiceViewModel @Inject constructor(
    private val tasks: TaskRepository,
    private val schedule: ScheduleRepository,
    private val anchors: AnchorRepository,
    private val learning: LearningRepository,
    private val settingsRepository: SettingsRepository,
    private val voice: VoiceRepository,
    private val time: TimeProvider,
    private val types: com.abdelrahmanashraf.horizonplan.domain.voice.TypeGuesser,
    private val corrections: com.abdelrahmanashraf.horizonplan.domain.voice.CorrectionLog,
) : ViewModel() {

    private val _ui = MutableStateFlow<VoiceUi>(VoiceUi.Idle)
    val ui: StateFlow<VoiceUi> = _ui.asStateFlow()

    /** True when the words were mostly Arabic: the sheet then shows Arabic texts. */
    private val _arabic = MutableStateFlow(false)
    val arabic: StateFlow<Boolean> = _arabic.asStateFlow()

    val voiceSettings: StateFlow<VoiceSettings> = voice.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, VoiceSettings())

    /** "Use online recognition?" question, asked once. */
    val askOnline = MutableStateFlow(false)

    private var memory = VoiceMemory()
    private var lastTranscript = ""
    private val undo = mutableListOf<suspend () -> Unit>()

    init {
        viewModelScope.launch { memory = voice.memory() }
    }

    // ------------------------------------------------------------------ recording

    fun onListening() {
        _ui.value = VoiceUi.Listening()
    }

    /** Typed instead of spoken: same understanding, same review card. */
    fun onTyped(text: String) {
        val t = text.trim()
        if (t.isNotEmpty()) onFinal(t, 1f)
    }

    fun onPartial(text: String) {
        _arabic.value = VoiceCapturePlanner.isArabic(text)
        viewModelScope.launch {
            val preview = commands(settingsRepository.current()).parse(text)
            if (_ui.value is VoiceUi.Listening) _ui.value = VoiceUi.Listening(text, preview)
        }
    }

    fun onFinal(text: String, confidence: Float) {
        lastTranscript = text
        _arabic.value = VoiceCapturePlanner.isArabic(text)
        viewModelScope.launch {
            val settings = settingsRepository.current()
            val items = commands(settings).parse(text, confidence)
            if (items.isEmpty()) {
                _ui.value = VoiceUi.Problem(text, VoiceUi.Problem.Kind.NO_TASKS)
                return@launch
            }
            val open = tasks.observeTasks().first()
            val anchorList = anchors.observePlanningAnchors().first()
            // Room left today, for tasks said without a deadline (today if it fits, else tomorrow).
            val today = time.today()
            val busyToday = AnchorExpander.merge(
                blockedOn(today, anchorList, settings) +
                    runCatching { schedule.observeDay(today).first() }.getOrDefault(emptyList())
                        .filter { it.status != com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus.MISSED }
                        .map { MinuteRange(it.startMinute, it.endMinute) },
            )
            val freeToday = VoiceCapturePlanner.freeMinutes(busyToday, time.nowMinute())
            val pace = runCatching { schedule.paceByCategory() }.getOrDefault(emptyMap())
            var drafts = items.mapIndexed { i, item -> draftOf(i, item, open, anchorList, settings, freeToday, pace) }
            if (types.guess(text) != null) {
                // Understanding: the instant classifier names the type; the card always opens for a check.
                drafts = understand(text, drafts).map { it.copy(understoodType = it.type) }
                _ui.value = VoiceUi.Review(text, drafts)
            } else if (drafts.all { confident(it) }) save(drafts) else _ui.value = VoiceUi.Review(text, drafts)
        }
    }

    private fun draftOf(i: Int, item: VoiceItem, open: List<Task>, anchorList: List<Anchor>, settings: UserSettings, freeToday: Int, pace: Map<com.abdelrahmanashraf.horizonplan.domain.model.Category, Double> = emptyMap()): VoiceDraft {
        val stub = { title: String, minutes: Int -> ParsedVoiceTask(title, item.spoken, minutes, true, time.today(), true, category = VoiceCategory.ADMIN) }
        return when (item) {
            is VoiceItem.TaskItem -> {
                val p = item.task
                var draft = VoiceDraft(key = i, parsed = p, similar = VoiceCapturePlanner.similarTask(p.core, open))
                // Learned pace: not said -> use the longer time; said -> suggest it on the card.
                com.abdelrahmanashraf.horizonplan.domain.planning.ActualTime.longerSuggestion(
                    p.durationMinutes, pace[com.abdelrahmanashraf.horizonplan.domain.model.Category.valueOf(p.category.name)],
                )?.let { longer ->
                    draft = if (p.durationSaid) draft.copy(paceMinutes = longer) else draft.copy(minutes = longer, paceMinutes = longer, paceUsed = true)
                }
                if (!p.deadlineSaid && p.fixedStartMinute == null) {
                    draft = draft.copy(deadline = VoiceCapturePlanner.defaultDeadline(time.today(), draft.minutes, freeToday))
                }
                p.fixedStartMinute?.let { start ->
                    val (moved, avoided) = VoiceCapturePlanner.avoidClash(start, p.durationMinutes, blockedOn(p.deadline, anchorList, settings))
                    if (avoided != null) draft = draft.copy(start = moved, movedFrom = start, avoided = avoided)
                }
                draft
            }
            is VoiceItem.AnchorItem -> VoiceDraft(
                key = i, parsed = stub(item.title, minutesBetween(item.start, item.end)), type = VoiceItemType.ANCHOR,
                anchorKind = item.kind, anchorStart = item.start, anchorEnd = item.end, dayMask = item.dayMask,
                anchorDate = item.date, extraUnsure = item.unsure,
            )
            is VoiceItem.LessonItem -> VoiceDraft(
                key = i, parsed = stub(item.lesson, item.minutes), type = VoiceItemType.LESSON,
                course = item.course, lesson = item.lesson, weeklyMinutes = item.weeklyMinutes, extraUnsure = item.unsure,
            )
            is VoiceItem.SettingItem -> VoiceDraft(
                key = i, parsed = stub(item.spoken, 0), type = VoiceItemType.SETTING, setting = item.change,
            )
        }
    }

    /** The rules read first (instant, exact numbers); then the tiny classifier names the type of each item. */
    private fun understand(text: String, drafts: List<VoiceDraft>): List<VoiceDraft> = drafts.map { d ->
        if (d.type == VoiceItemType.SETTING) return@map d
        val guess = types.guess(d.parsed.spoken.ifBlank { text }) ?: return@map d
        if (guess.type == d.type) d else AiMerge.convert(d, guess.type).copy(aiUsed = true)
    }

    private fun minutesBetween(start: Int, end: Int) = if (end > start) end - start else end + 24 * 60 - start

    /** Saved without a confirmation tap only when nothing is unsure. */
    private fun confident(d: VoiceDraft): Boolean = !d.aiUsed && when (d.type) {
        VoiceItemType.TASK -> d.parsed.isConfident && d.similar == null && d.extraUnsure.isEmpty()
        VoiceItemType.ANCHOR, VoiceItemType.LESSON -> d.extraUnsure.isEmpty()
        VoiceItemType.SETTING -> true
    }

    /** Change what an item is (task <-> anchor <-> lesson), keeping what was said. */
    fun changeType(key: Int, type: VoiceItemType) = updateDraft(key) { d -> AiMerge.convert(d, type) }

    fun onProblem(kind: VoiceUi.Problem.Kind) {
        _ui.value = VoiceUi.Problem(lastTranscript, kind)
    }

    /** Text fixed by hand on the problem screen: parse it like speech. */
    fun retryWithText(text: String) = onFinal(text, 1f)

    fun dismiss() {
        _ui.value = VoiceUi.Idle
        undo.clear()
    }

    fun setLanguage(tag: String) = viewModelScope.launch { voice.setLanguage(tag) }

    fun setOnlineAllowed(allowed: Boolean) = viewModelScope.launch { voice.setOnlineAllowed(allowed) }

    // ------------------------------------------------------------------ review card

    fun updateDraft(key: Int, change: (VoiceDraft) -> VoiceDraft) = _ui.update { ui ->
        if (ui is VoiceUi.Review) ui.copy(drafts = ui.drafts.map { if (it.key == key) change(it) else it }) else ui
    }

    fun removeDraft(key: Int) = _ui.update { ui ->
        if (ui !is VoiceUi.Review) return@update ui
        val left = ui.drafts.filter { it.key != key }
        if (left.isEmpty()) VoiceUi.Idle else ui.copy(drafts = left)
    }

    fun saveReviewed() {
        val ui = _ui.value as? VoiceUi.Review ?: return
        viewModelScope.launch { save(ui.drafts.filter { it.title.isNotBlank() }) }
    }

    // ------------------------------------------------------------------ saving

    private suspend fun save(drafts: List<VoiceDraft>) {
        // First, so a second tap on Add cannot save everything twice.
        _ui.value = VoiceUi.Saving
        try {
            saveAll(drafts)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            _ui.value = VoiceUi.Problem(lastTranscript, VoiceUi.Problem.Kind.FAILED)
        }
    }

    private suspend fun saveAll(drafts: List<VoiceDraft>) {
        // Learn from real mistakes: keep (sentence, corrected type) on the phone when the user changed the type.
        drafts.filter { it.understoodType != null && it.understoodType != it.type && it.type != VoiceItemType.SETTING }.forEach {
            runCatching { corrections.record(it.parsed.spoken.ifBlank { it.title }, it.understoodType!!, it.type) }
        }
        undo.clear()
        val saved = mutableListOf<Pair<Long, VoiceDraft>>()
        val others = mutableListOf<VoicePlacement>()
        val anchorIds = mutableListOf<Long>()
        for (d in drafts) {
            when (d.type) {
                VoiceItemType.TASK -> saved += saveTask(d) to d
                VoiceItemType.ANCHOR -> {
                    val id = anchors.save(
                        Anchor(
                            title = d.title.trim().ifBlank { d.anchorKind.name.lowercase().replaceFirstChar { it.uppercase() } },
                            kind = d.anchorKind,
                            startMinute = d.anchorStart,
                            endMinute = d.anchorEnd,
                            dayMask = d.dayMask,
                            specificEpochDay = d.anchorDate?.toEpochDay(),
                        ),
                    )
                    undo += { anchors.delete(id) }
                    anchorIds += id
                    others += other(d)
                }
                VoiceItemType.LESSON -> {
                    saveLesson(d)
                    others += other(d)
                }
                VoiceItemType.SETTING -> {
                    d.setting?.let { applySetting(it) }
                    others += other(d)
                }
            }
        }
        voice.saveMemory(memory)
        // New anchors push covered work right after them; the planner runs only when there is new work to place.
        val rooms = anchorIds.mapNotNull { runCatching { schedule.makeRoomForAnchor(it) }.getOrNull() }
            .filter { it.moved > 0 || it.pinnedClashes.isNotEmpty() }
        if (drafts.any { it.type != VoiceItemType.ANCHOR }) runCatching { schedule.planWeek() }
        _ui.value = VoiceUi.Done(others + placements(saved), anchorRooms = rooms)
    }

    private fun other(d: VoiceDraft) = VoicePlacement(
        taskId = 0, title = d.title, epochDay = null, start = null, end = null, deadline = d.deadline,
        lateMinutes = 0, suggestedDeadline = null, updated = false, movedFrom = null, type = d.type, draft = d,
    )

    private suspend fun saveTask(d: VoiceDraft): Long {
        val similar = d.similar
        val id = if (d.updateExisting && similar != null) {
            val before = similar
            tasks.save(
                similar.copy(
                    durationMinutes = d.minutes,
                    deadlineEpochDay = d.deadline.toEpochDay(),
                    priority = d.priority,
                    isPinned = d.start != null,
                    pinnedStartMinute = d.start,
                    pinnedEpochDay = d.start?.let { d.deadline.toEpochDay() },
                    voiceNote = d.parsed.spoken,
                ),
            )
            undo += { tasks.save(before) }
            similar.id
        } else {
            val newId = tasks.save(
                Task(
                    title = d.title.trim(),
                    durationMinutes = d.minutes,
                    deadlineEpochDay = d.deadline.toEpochDay(),
                    priority = d.priority,
                    cognitiveLoad = d.load,
                    category = Category.valueOf(d.category.name),
                    isPinned = d.start != null,
                    pinnedStartMinute = d.start,
                    pinnedEpochDay = d.start?.let { d.deadline.toEpochDay() },
                    createdAtMillis = time.millis(),
                    voiceNote = d.parsed.spoken,
                ),
            )
            undo += { tasks.delete(newId) }
            newId
        }
        // Hints are remembered by the meaningful words, so "gym tomorrow 45 min" teaches "gym".
        val hintKey = if (d.title.trim() == d.parsed.title.trim()) d.parsed.core.ifBlank { d.title } else d.title
        memory = VoiceLearning.learn(memory, d.parsed.title, d.title, d.category, d.minutes, hintKey)
        return id
    }

    /** Adds the lesson to a course with the same name, or creates the course. */
    private suspend fun saveLesson(d: VoiceDraft) {
        val goals = learning.observeGoals().first()
        val key = VoiceTaskParser.normalize(d.course).removePrefix("ال")
        val goal = goals.firstOrNull { VoiceTaskParser.normalize(it.skillName).removePrefix("ال") == key }
            ?: goals.firstOrNull { g -> VoiceTaskParser.normalize(g.skillName).let { it.contains(key) || key.contains(it) } && key.length > 2 }
        val module = LearningModule(
            title = d.lesson.trim().ifBlank { d.title },
            orderIndex = (goal?.modules?.maxOfOrNull { it.orderIndex } ?: -1) + 1,
            totalMinutes = d.minutes,
            prerequisiteModuleId = if (goal?.modules.isNullOrEmpty()) null else LearningModule.PREVIOUS_MODULE,
        )
        if (goal != null) {
            val before = goal
            learning.save(goal.copy(modules = goal.modules + module, weeklyTargetMinutes = d.weeklyMinutes ?: goal.weeklyTargetMinutes))
            undo += { learning.save(before) }
        } else {
            val id = learning.save(
                LearningGoal(
                    skillName = d.course.trim(),
                    weeklyTargetMinutes = d.weeklyMinutes ?: maxOf(d.minutes, 120),
                    preferredSessionMinutes = d.minutes.coerceIn(25, 60),
                    modules = listOf(module),
                ),
            )
            undo += { learning.delete(id) }
        }
    }

    /** Applies a spoken setting; Undo puts the previous value back. */
    private suspend fun applySetting(change: SettingChange) {
        val s = settingsRepository.current()
        when (change) {
            is SettingChange.Theme -> {
                settingsRepository.setThemeMode(change.mode)
                undo += { settingsRepository.setThemeMode(s.themeMode) }
            }
            is SettingChange.Language -> {
                settingsRepository.setLanguage(change.language)
                undo += { settingsRepository.setLanguage(s.language) }
            }
            is SettingChange.Prayer -> {
                val location = change.cityId?.let { Cities.byId(it)?.toLocation() } ?: s.prayer.location ?: CAIRO
                settingsRepository.setPrayer(s.prayer.copy(enabled = change.enabled, location = location))
                undo += { settingsRepository.setPrayer(s.prayer) }
            }
            is SettingChange.Ramadan -> {
                settingsRepository.setPrayer(s.prayer.copy(ramadanEnabled = change.enabled))
                undo += { settingsRepository.setPrayer(s.prayer) }
            }
            is SettingChange.PhoneGoal -> {
                settingsRepository.setPhone(s.phone.copy(dailyGoalMinutes = change.minutes))
                undo += { settingsRepository.setPhone(s.phone) }
            }
            is SettingChange.WeekStart -> {
                settingsRepository.setWeekStartDay(change.day)
                undo += { settingsRepository.setWeekStartDay(s.weekStartDay) }
            }
            is SettingChange.BreakRule -> {
                settingsRepository.setBreakRule(change.afterMinutes ?: s.breakAfterMinutes, change.lengthMinutes ?: s.breakLengthMinutes)
                undo += { settingsRepository.setBreakRule(s.breakAfterMinutes, s.breakLengthMinutes) }
            }
            is SettingChange.Style -> {
                settingsRepository.setWeights(change.style.weights())
                undo += { settingsRepository.setWeights(s.weights) }
            }
            is SettingChange.Mode -> {
                settingsRepository.setPlanMode(change.mode)
                undo += { settingsRepository.setPlanMode(s.planMode) }
            }
            is SettingChange.Energy -> {
                settingsRepository.setEnergyPreset(change.preset)
                undo += { settingsRepository.setEnergyPreset(s.energy.preset) }
            }
        }
    }

    private suspend fun placements(saved: List<Pair<Long, VoiceDraft>>): List<VoicePlacement> {
        val today = time.today()
        val blocks = schedule.observeRange(today, today.plusDays(13)).first()
        return saved.map { (id, d) ->
            val mine = blocks.filter { it.taskId == id && it.type != BlockType.BREAK }.sortedWith(compareBy({ it.epochDay }, { it.startMinute }))
            val first = mine.firstOrNull()
            val inTime = mine.filter { it.epochDay <= d.deadline.toEpochDay() }.sumOf { it.durationMinutes }
            val late = (d.minutes - inTime).coerceAtLeast(0)
            VoicePlacement(
                taskId = id,
                title = d.title,
                epochDay = first?.epochDay,
                start = first?.startMinute,
                end = first?.endMinute,
                deadline = d.deadline,
                lateMinutes = late,
                suggestedDeadline = if (late > 0) VoiceCapturePlanner.suggestDeadline(d.deadline, late) else null,
                updated = d.updateExisting && d.similar != null,
                movedFrom = d.movedFrom,
            )
        }
    }

    /** One-tap fix for work that does not fit before its deadline. */
    fun moveDeadline(taskId: Long, newDeadline: LocalDate) {
        viewModelScope.launch {
            val task = tasks.observeTasks().first().firstOrNull { it.id == taskId } ?: return@launch
            tasks.save(task.copy(deadlineEpochDay = newDeadline.toEpochDay()))
            runCatching { schedule.planWeek() }
            val done = _ui.value as? VoiceUi.Done ?: return@launch
            val today = time.today()
            val blocks = schedule.observeRange(today, today.plusDays(13)).first().filter { it.taskId == taskId }
            val inTime = blocks.filter { it.epochDay <= newDeadline.toEpochDay() }.sumOf { it.durationMinutes }
            _ui.value = done.copy(
                placements = done.placements.map { p ->
                    if (p.taskId != taskId) p else p.copy(
                        deadline = newDeadline,
                        lateMinutes = (task.durationMinutes - inTime).coerceAtLeast(0),
                        suggestedDeadline = null,
                    )
                },
            )
        }
    }

    fun undoAll() {
        val steps = undo.toList()
        undo.clear()
        viewModelScope.launch {
            steps.forEach { it() }
            runCatching { schedule.planWeek() }
            _ui.value = VoiceUi.Idle
        }
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun commands(settings: UserSettings) =
        VoiceCommandParser(parser(settings), time.today(), settings.weekStartDay)

    private suspend fun parser(settings: UserSettings): VoiceTaskParser {
        val usual = tasks.observeTasks().first()
            .groupingBy { it.category }.eachCount().maxByOrNull { it.value }?.key
            ?.let { c -> VoiceCategory.entries.firstOrNull { it.name == c.name } }
            ?: VoiceCategory.ADMIN
        return VoiceTaskParser(
            today = time.today(),
            nowMinute = time.nowMinute(),
            weekStart = settings.weekStartDay,
            prayerMinute = { date, prayer -> prayerMinute(date, prayer, settings) },
            memory = memory.copy(usualCategory = usual),
        )
    }

    /** Prayer times work for "before Maghrib" even when prayer blocks are off (city or Cairo). */
    private fun prayerMinute(date: LocalDate, prayer: PrayerWord, settings: UserSettings): Int? {
        val p = settings.prayer
        val location = p.location ?: CAIRO
        val method = if (p.location == null) CalcMethod.AUTO else p.method
        val times = runCatching { PrayerTimesCalculator.calculate(date, location, method, p.hanafiAsr) }.getOrNull() ?: return null
        return when (prayer) {
            PrayerWord.FAJR -> times.fajr
            PrayerWord.DHUHR -> times.dhuhr
            PrayerWord.ASR -> times.asr
            PrayerWord.MAGHRIB -> times.maghrib
            PrayerWord.ISHA -> times.isha
        }
    }

    private fun blockedOn(date: LocalDate, anchorList: List<Anchor>, settings: UserSettings): List<MinuteRange> =
        AnchorExpander.merge(AnchorExpander.blockedRanges(anchorList + PrayerAnchors.forDate(date, settings.prayer), date))

    /** Unsure parts of a draft, for highlighting. */
    fun unsure(d: VoiceDraft): Set<VoiceField> = when (d.type) {
        VoiceItemType.TASK -> buildSet {
            addAll(d.parsed.unsure)
            if (!d.parsed.durationSaid) add(VoiceField.DURATION)
            if (!d.parsed.deadlineSaid) add(VoiceField.DEADLINE)
            addAll(d.extraUnsure)
        }
        else -> d.extraUnsure
    }

    private companion object {
        val CAIRO = PrayerLocation("Cairo", 30.0444, 31.2357, "Africa/Cairo", "EG")
    }
}
