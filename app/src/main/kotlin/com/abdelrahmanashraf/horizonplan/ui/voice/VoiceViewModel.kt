package com.abdelrahmanashraf.horizonplan.ui.voice

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.domain.engine.MinuteRange
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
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

/** One task on the confirm card, editable. */
data class VoiceDraft(
    val key: Int,
    val parsed: ParsedVoiceTask,
    val title: String = parsed.title,
    val minutes: Int = parsed.durationMinutes,
    val deadline: LocalDate = parsed.deadline,
    val start: Int? = parsed.fixedStartMinute,
    val priority: Int = parsed.priority,
    val category: VoiceCategory = parsed.category,
    val load: Int = parsed.load,
    /** An open task with the same meaning; [updateExisting] decides what saving does. */
    val similar: Task? = null,
    val updateExisting: Boolean = false,
    /** The fixed start moved out of an anchor/prayer: the range it avoided. */
    val movedFrom: Int? = null,
    val avoided: MinuteRange? = null,
)

/** Where a saved task landed in the new plan. */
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
)

sealed interface VoiceUi {
    data object Idle : VoiceUi
    data class Listening(val text: String = "", val preview: List<ParsedVoiceTask> = emptyList()) : VoiceUi
    data class Review(val transcript: String, val drafts: List<VoiceDraft>) : VoiceUi
    data object Saving : VoiceUi
    data class Done(val placements: List<VoicePlacement>, val canUndo: Boolean = true) : VoiceUi
    data class Problem(val transcript: String, val kind: Kind) : VoiceUi {
        enum class Kind { NO_MATCH, NO_TASKS, OFFLINE_UNAVAILABLE, MIC_DENIED, NOT_AVAILABLE, FAILED }
    }
}

@HiltViewModel
class VoiceViewModel @Inject constructor(
    private val tasks: TaskRepository,
    private val schedule: ScheduleRepository,
    private val anchors: AnchorRepository,
    private val settingsRepository: SettingsRepository,
    private val voice: VoiceRepository,
    private val time: TimeProvider,
) : ViewModel() {

    private val _ui = MutableStateFlow<VoiceUi>(VoiceUi.Idle)
    val ui: StateFlow<VoiceUi> = _ui.asStateFlow()

    /** True when the words were mostly Arabic: the sheet then shows Arabic texts. */
    private val _arabic = MutableStateFlow(false)
    val arabic: StateFlow<Boolean> = _arabic.asStateFlow()

    val voiceSettings: StateFlow<VoiceSettings> = voice.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, VoiceSettings())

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

    fun onPartial(text: String) {
        _arabic.value = VoiceCapturePlanner.isArabic(text)
        viewModelScope.launch {
            val preview = parser(settingsRepository.current()).parse(text)
            if (_ui.value is VoiceUi.Listening) _ui.value = VoiceUi.Listening(text, preview)
        }
    }

    fun onFinal(text: String, confidence: Float) {
        lastTranscript = text
        _arabic.value = VoiceCapturePlanner.isArabic(text)
        viewModelScope.launch {
            val settings = settingsRepository.current()
            val parsed = parser(settings).parse(text, confidence)
            if (parsed.isEmpty()) {
                _ui.value = VoiceUi.Problem(text, VoiceUi.Problem.Kind.NO_TASKS)
                return@launch
            }
            val open = tasks.observeTasks().first()
            val anchorList = anchors.observeAnchors().first()
            val drafts = parsed.mapIndexed { i, p ->
                var draft = VoiceDraft(key = i, parsed = p, similar = VoiceCapturePlanner.similarTask(p.title, open))
                p.fixedStartMinute?.let { start ->
                    val blocked = blockedOn(p.deadline, anchorList, settings)
                    val (moved, avoided) = VoiceCapturePlanner.avoidClash(start, p.durationMinutes, blocked)
                    if (avoided != null) draft = draft.copy(start = moved, movedFrom = start, avoided = avoided)
                }
                draft
            }
            if (drafts.all { it.parsed.isConfident && it.similar == null }) save(drafts) else _ui.value = VoiceUi.Review(text, drafts)
        }
    }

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
        _ui.value = VoiceUi.Saving
        undo.clear()
        val saved = mutableListOf<Pair<Long, VoiceDraft>>()
        for (d in drafts) {
            val similar = d.similar
            val category = Category.valueOf(d.category.name)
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
                        category = category,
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
            saved += id to d
            memory = VoiceLearning.learn(memory, d.parsed.title, d.title, d.category, d.minutes)
        }
        voice.saveMemory(memory)
        runCatching { schedule.planWeek() }
        _ui.value = VoiceUi.Done(placements(saved))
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

    private fun blockedOn(date: LocalDate, anchorList: List<com.abdelrahmanashraf.horizonplan.domain.model.Anchor>, settings: UserSettings): List<MinuteRange> =
        AnchorExpander.merge(AnchorExpander.blockedRanges(anchorList + PrayerAnchors.forDate(date, settings.prayer), date))

    /** Unsure parts of a draft, for highlighting. */
    fun unsure(d: VoiceDraft): Set<VoiceField> = buildSet {
        addAll(d.parsed.unsure)
        if (!d.parsed.durationSaid) add(VoiceField.DURATION)
        if (!d.parsed.deadlineSaid) add(VoiceField.DEADLINE)
    }

    private companion object {
        val CAIRO = PrayerLocation("Cairo", 30.0444, 31.2357, "Africa/Cairo", "EG")
    }
}
