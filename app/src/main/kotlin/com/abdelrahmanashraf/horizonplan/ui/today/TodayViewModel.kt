@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.abdelrahmanashraf.horizonplan.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyProfile
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.planning.AnchorExpander
import com.abdelrahmanashraf.horizonplan.domain.planning.QuickOption
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerAnchors
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import com.abdelrahmanashraf.horizonplan.domain.model.BlockStatus
import com.abdelrahmanashraf.horizonplan.domain.model.BlockType
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TimelineAnchor(val title: String, val kind: AnchorKind, val start: Int, val end: Int)

data class QuickWindowState(
    val minutes: Int = 30,
    val loading: Boolean = false,
    val options: List<QuickOption> = emptyList(),
)

sealed interface TodayMessage {
    data class Reoptimized(val millis: Long, val deferredCount: Int) : TodayMessage
    data class Failure(val detail: String) : TodayMessage
    /** A block went to another day; [newDeadline] is set when the task's deadline moved with it. */
    data class MovedToDay(val day: LocalDate, val newDeadline: LocalDate?) : TodayMessage
    /** No free time was found for moved or split work; it waits in the task list. */
    data object NoRoom : TodayMessage
    /** Part of a block ([minutes]) went to [day]. */
    data class Split(val day: LocalDate, val minutes: Int, val newDeadline: LocalDate?) : TodayMessage
}

/** Phone time for Today (null when tracking is off). */
data class TodayPhone(
    val hasAccess: Boolean,
    val minutes: Int = 0,
    val goalMinutes: Int = 0,
    /** Merged phone-use ranges (minute of day) for the timeline lane. */
    val lane: List<Pair<Int, Int>> = emptyList(),
    /** Usual phone minutes in the current hour, when it is worth reclaiming. */
    val reclaimMinutes: Int? = null,
)

data class TodayUiState(
    /** The day on screen (today unless another day was picked). */
    val date: LocalDate,
    val nowMinute: Int,
    /** The real today. */
    val today: LocalDate = date,
    val blocks: List<ScheduledBlock> = emptyList(),
    val anchors: List<TimelineAnchor> = emptyList(),
    val energy: List<Int> = EnergyProfile.MORNING_LARK.hourly,
    val isBusy: Boolean = false,
    val selectedBlock: ScheduledBlock? = null,
    val quick: QuickWindowState? = null,
    val message: TodayMessage? = null,
    val phone: TodayPhone? = null,
) {
    val isToday: Boolean get() = date == today
    val isPast: Boolean get() = date < today
    /**
     * Planned minutes as Insights counts them: done and missed work plus what is still ahead.
     */
    val plannedMinutes: Int get() = blocks.filter { it.type != BlockType.BREAK }.sumOf {
        if (it.status != BlockStatus.PLANNED) it.plannedOrDuration else if (date >= today) it.durationMinutes else 0
    }
    val didMinutes: Int get() = blocks.filter { it.type != BlockType.BREAK && it.status == BlockStatus.DONE }.sumOf { it.actualMinutes ?: it.durationMinutes }
}

private data class LocalState(
    val isBusy: Boolean = false,
    val selectedBlockId: Long? = null,
    val quick: QuickWindowState? = null,
    val message: TodayMessage? = null,
)

@HiltViewModel
class TodayViewModel @Inject constructor(
    private val schedule: ScheduleRepository,
    anchors: AnchorRepository,
    private val settingsRepository: SettingsRepository,
    private val time: TimeProvider,
    private val phoneUsage: com.abdelrahmanashraf.horizonplan.domain.repository.PhoneUsageRepository,
    tasks: com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository,
) : ViewModel() {

    /** Tasks to pick from when adding work done on a day (open ones first). */
    val taskChoices: StateFlow<List<com.abdelrahmanashraf.horizonplan.domain.model.Task>> =
        tasks.observeTasks().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val local = MutableStateFlow(LocalState())

    /** Emits (today, minute-of-day) every 30 s so the "now" line and date stay current. */
    private val clock = flow {
        while (true) {
            emit(time.today() to time.nowMinute())
            delay(CLOCK_TICK_MS)
        }
    }.distinctUntilChanged()

    /** Picked day; null follows today. */
    private val picked = MutableStateFlow<LocalDate?>(null)
    private val viewDate = combine(clock.map { it.first }.distinctUntilChanged(), picked) { today, p -> p ?: today }.distinctUntilChanged()

    private val dayBlocks = viewDate.flatMapLatest { schedule.observeDay(it) }

    private val phoneSessions = clock.map { it.first }.distinctUntilChanged().flatMapLatest { day ->
        phoneUsage.observeSessions(day.minusDays(com.abdelrahmanashraf.horizonplan.domain.phone.PhoneUsageCalculator.RECLAIM_LOOKBACK_DAYS.toLong()), day)
    }

    private val settingsWithPhone = combine(settingsRepository.settings, phoneSessions) { s, p -> s to p }

    private val clockAndDay = combine(clock, viewDate) { (today, now), day -> Triple(today, now, day) }

    val uiState: StateFlow<TodayUiState> = combine(
        clockAndDay,
        dayBlocks,
        anchors.observePlanningAnchors(),
        settingsWithPhone,
        local,
    ) { (today, now, date), blocks, anchorList, (userSettings, sessions), l ->
        TodayUiState(
            date = date,
            today = today,
            nowMinute = now,
            blocks = blocks,
            anchors = AnchorExpander.spansOn(anchorList + PrayerAnchors.forRange(userSettings.prayer, date.minusDays(1), 2), date).map {
                TimelineAnchor(it.anchor.title, it.anchor.kind, it.range.start, it.range.end)
            },
            energy = userSettings.energy.hourly,
            isBusy = l.isBusy,
            selectedBlock = blocks.firstOrNull { it.id == l.selectedBlockId },
            quick = l.quick,
            message = l.message,
            phone = if (date == today) phoneState(userSettings.phone, sessions, date, now, blocks) else null,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TodayUiState(date = time.today(), nowMinute = time.nowMinute()),
    )

    fun reoptimize() = runBusy {
        val diagnostics = schedule.reoptimizeDay(time.today())
        local.update { it.copy(message = TodayMessage.Reoptimized(diagnostics.solveMillis, diagnostics.deferred.size)) }
    }

    /** Empty-state shortcut: build the whole week from the Today screen. */
    fun planWeek() = runBusy {
        val diagnostics = schedule.planWeek()
        local.update { it.copy(message = TodayMessage.Reoptimized(diagnostics.solveMillis, diagnostics.deferred.size)) }
    }

    /** "Start now": pins the block at the next 5-minute mark and re-plans the rest of today around it. */
    fun startNow(block: ScheduledBlock) {
        selectBlock(null)
        val start = ((time.nowMinute() + 4) / 5) * 5
        runBusy { schedule.shiftBlock(block.id, start) }
    }

    /** Shows another day (any past day, or one of the planned days ahead). */
    fun showDay(date: LocalDate) {
        selectBlock(null)
        picked.value = date.takeIf { it != time.today() }
    }

    fun moveToDay(blockId: Long, day: LocalDate) {
        selectBlock(null)
        runBusy {
            val result = schedule.moveToDay(blockId, day)
            local.update { it.copy(message = result.day?.let { d -> TodayMessage.MovedToDay(d, result.newDeadline) } ?: TodayMessage.NoRoom) }
        }
    }

    fun split(blockId: Long, moveMinutes: Int, day: LocalDate) {
        selectBlock(null)
        runBusy {
            val result = schedule.splitBlock(blockId, moveMinutes, day)
            local.update { it.copy(message = result.day?.let { d -> TodayMessage.Split(d, moveMinutes, result.newDeadline) } ?: TodayMessage.NoRoom) }
        }
    }

    fun undoDone(blockId: Long) {
        selectBlock(null)
        runBusy { schedule.undoDone(blockId) }
    }

    fun deleteBlock(blockId: Long) {
        selectBlock(null)
        runBusy { schedule.deleteBlock(blockId) }
    }

    fun editDone(blockId: Long, startMinute: Int, actualMinutes: Int) {
        selectBlock(null)
        runBusy { schedule.editDone(blockId, startMinute, actualMinutes) }
    }

    fun logWork(startMinute: Int, minutes: Int, taskId: Long?, title: String, category: com.abdelrahmanashraf.horizonplan.domain.model.Category) {
        val day = uiState.value.date
        runBusy { schedule.logWork(day, startMinute, minutes, taskId, title, category) }
    }

    fun selectBlock(blockId: Long?) = local.update { it.copy(selectedBlockId = blockId) }

    fun complete(blockId: Long, actualMinutes: Int? = null) {
        selectBlock(null)
        runBusy { schedule.completeBlock(blockId, actualMinutes) }
    }

    fun togglePin(block: ScheduledBlock) {
        selectBlock(null)
        runBusy { schedule.setPinned(block.id, !block.isPinned) }
    }

    fun shift(block: ScheduledBlock, deltaMinutes: Int) {
        selectBlock(null)
        runBusy { schedule.shiftBlock(block.id, block.startMinute + deltaMinutes) }
    }

    fun setStart(block: ScheduledBlock, minuteOfDay: Int) {
        selectBlock(null)
        runBusy { schedule.shiftBlock(block.id, minuteOfDay) }
    }

    fun openQuickWindow() = setQuickMinutes(local.value.quick?.minutes ?: DEFAULT_QUICK_MINUTES)

    fun setQuickMinutes(minutes: Int) {
        local.update { it.copy(quick = QuickWindowState(minutes = minutes, loading = true)) }
        viewModelScope.launch {
            val options = try {
                schedule.quickOptions(minutes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                local.update { it.copy(message = TodayMessage.Failure(e.message.orEmpty())) }
                emptyList()
            }
            local.update { state ->
                if (state.quick?.minutes == minutes) state.copy(quick = QuickWindowState(minutes, false, options)) else state
            }
        }
    }

    fun applyQuick(option: QuickOption) {
        local.update { it.copy(quick = null) }
        runBusy { schedule.applyQuickOption(option) }
    }

    fun closeQuickWindow() = local.update { it.copy(quick = null) }

    fun messageShown() = local.update { it.copy(message = null) }

    private fun runBusy(block: suspend () -> Unit) {
        viewModelScope.launch {
            local.update { it.copy(isBusy = true) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                local.update { it.copy(message = TodayMessage.Failure(e.message.orEmpty())) }
            } finally {
                local.update { it.copy(isBusy = false) }
            }
        }
    }

    companion object {
        const val CLOCK_TICK_MS = 30_000L
        const val DEFAULT_QUICK_MINUTES = 30
        val QUICK_PRESETS = listOf(15, 30, 45, 60, 90)
    }

    private fun phoneState(
        settings: com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings,
        sessions: List<com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSession>,
        date: LocalDate,
        now: Int,
        blocks: List<ScheduledBlock>,
    ): TodayPhone? {
        if (!settings.enabled) return null
        if (!phoneUsage.hasAccess()) return TodayPhone(hasAccess = false)
        val calc = com.abdelrahmanashraf.horizonplan.domain.phone.PhoneUsageCalculator
        val today = sessions.filter { it.epochDay == date.toEpochDay() }
        val busyNow = blocks.any { it.type != com.abdelrahmanashraf.horizonplan.domain.model.BlockType.BREAK && now in it.startMinute until it.endMinute }
        return TodayPhone(
            hasAccess = true,
            minutes = calc.day(today, date).minutes,
            goalMinutes = settings.dailyGoalMinutes,
            lane = calc.merged(today, joinGap = 2),
            reclaimMinutes = if (settings.reclaim && !busyNow) calc.reclaimHint(sessions, date, now) else null,
        )
    }

    /** Called when the screen resumes (e.g. back from the usage-access settings page). */
    fun refreshPhone() {
        viewModelScope.launch {
            val phone = settingsSnapshot()
            if (phone.enabled) runCatching { phoneUsage.sync(phone.checkPlan) }
        }
    }

    private suspend fun settingsSnapshot() = settingsRepository.current().phone
}
