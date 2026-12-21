package com.abdelrahmanashraf.horizonplan.testing

import com.abdelrahmanashraf.horizonplan.domain.engine.DayItemOutcome
import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveResult
import com.abdelrahmanashraf.horizonplan.domain.engine.EngineStatus
import com.abdelrahmanashraf.horizonplan.domain.engine.QuickWindowRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.SchedulerEngine
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekItemOutcome
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveRequest
import com.abdelrahmanashraf.horizonplan.domain.engine.WeekSolveResult
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyPreset
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyProfile
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.PlanDiagnostics
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.model.SolverWeights
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.model.UserSettings
import com.abdelrahmanashraf.horizonplan.domain.planning.QuickOption
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Deterministic pure-Kotlin engine for JVM tests: greedy, respects capacity, burnout cap,
 * deadlines, prerequisites (week) and blocked/pinned intervals and "now" (day). No breaks.
 */
class GreedyFakeEngine : SchedulerEngine {
    var weekCalls = 0
    var dayCalls = 0
    var lastWeekConfig: com.abdelrahmanashraf.horizonplan.domain.engine.EngineConfig? = null
    var lastDayConfig: com.abdelrahmanashraf.horizonplan.domain.engine.EngineConfig? = null
    var lastDayItems: List<com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveItem> = emptyList()
    val allDayItems = mutableListOf<com.abdelrahmanashraf.horizonplan.domain.engine.DaySolveItem>()

    override fun solveWeek(request: WeekSolveRequest): WeekSolveResult {
        weekCalls++
        lastWeekConfig = request.config
        val days = request.capacity.size
        val used = IntArray(days)
        val high = IntArray(days)
        val assigned = IntArray(request.items.size) { -1 }
        val order = request.items.indices.sortedWith(
            compareBy<Int> { if (request.items[it].prereqIndex >= 0) 1 else 0 }.thenByDescending { request.items[it].priority },
        )
        repeat(2) {
            for (i in order) {
                if (assigned[i] >= 0) continue
                val item = request.items[i]
                val prereqDay = if (item.prereqIndex >= 0) assigned[item.prereqIndex].takeIf { it >= 0 } ?: continue else 0
                val hi = if (item.deadlineDay < 0) days - 1 else minOf(days - 1, item.deadlineDay)
                for (d in maxOf(item.earliestDay, prereqDay, 0)..hi) {
                    val fitsCap = used[d] + item.durationMinutes <= request.capacity[d]
                    val fitsHigh = item.load < 3 || high[d] + item.durationMinutes <= request.highLoadCap[d]
                    if (fitsCap && fitsHigh) {
                        assigned[i] = d
                        used[d] += item.durationMinutes
                        if (item.load >= 3) high[d] += item.durationMinutes
                        break
                    }
                }
            }
        }
        val outcomes = request.items.mapIndexed { i, item ->
            when {
                assigned[i] >= 0 -> WeekItemOutcome(assigned[i], EngineStatus.SCHEDULED, 0)
                item.deadlineDay in 0 until days -> WeekItemOutcome(-1, EngineStatus.DEADLINE_CONFLICT, 1)
                else -> WeekItemOutcome(-1, EngineStatus.DEFERRED, 1)
            }
        }
        val demand = request.items.sumOf { it.durationMinutes }
        val capacity = request.capacity.sum()
        val scheduled = request.items.indices.filter { assigned[it] >= 0 }.sumOf { request.items[it].durationMinutes }
        return WeekSolveResult(outcomes, used.toList(), high.toList(), demand, capacity, maxOf(0, demand - capacity), scheduled, demand - scheduled, 0)
    }

    override fun solveDay(request: DaySolveRequest): DaySolveResult {
        dayCalls++
        lastDayConfig = request.config
        lastDayItems = request.items
        allDayItems += request.items
        val busy = BooleanArray(1440)
        request.blocked.forEach { r -> for (m in r.start until r.end) busy[m] = true }
        request.items.filter { it.pinnedStart >= 0 }.forEach { p ->
            for (m in p.pinnedStart until minOf(1440, p.pinnedStart + p.durationMinutes)) busy[m] = true
        }
        val outcomes = request.items.map { item ->
            if (item.pinnedStart >= 0) return@map DayItemOutcome(item.pinnedStart, EngineStatus.SCHEDULED, 0)
            val firstSlot = ((request.nowMinute + 4) / 5) * 5
            var start = firstSlot
            while (start + item.durationMinutes <= 1440) {
                if ((start until start + item.durationMinutes).none { busy[it] }) {
                    for (m in start until start + item.durationMinutes) busy[m] = true
                    return@map DayItemOutcome(start, EngineStatus.SCHEDULED, 0)
                }
                start += 5
            }
            DayItemOutcome(-1, EngineStatus.DEFERRED, 6)
        }
        return DaySolveResult(outcomes, emptyList(), 0, 0)
    }

    override fun rankQuickWindow(request: QuickWindowRequest): List<Int> =
        request.candidates.indices
            .filter { request.candidates[it].durationMinutes <= request.windowMinutes }
            .sortedByDescending { request.candidates[it].priority }
            .take(request.topK)
}

class FakeTimeProvider(
    var date: LocalDate = LocalDate.of(2026, 12, 6),
    var minute: Int = 8 * 60,
) : TimeProvider {
    override fun today(): LocalDate = date
    override fun nowMinute(): Int = minute
    override fun millis(): Long = 1_000L
}

class FakeSettingsRepository(initial: UserSettings = UserSettings(isSeeded = true)) : SettingsRepository {
    val state = MutableStateFlow(initial)
    override val settings: Flow<UserSettings> = state
    override suspend fun current(): UserSettings = state.value
    override suspend fun setEnergyPreset(preset: EnergyPreset) =
        state.update { it.copy(energy = EnergyProfile.forPreset(preset, it.customCurve)) }
    override suspend fun setCustomCurve(curve: List<Int>) =
        state.update { it.copy(customCurve = curve, energy = EnergyProfile(curve, EnergyPreset.CUSTOM)) }
    override suspend fun setHighLoadCap(minutes: Int) = state.update { it.copy(highLoadCapMinutes = minutes) }
    override suspend fun setBreakRule(afterMinutes: Int, lengthMinutes: Int) =
        state.update { it.copy(breakAfterMinutes = afterMinutes, breakLengthMinutes = lengthMinutes) }
    override suspend fun setWeekStartDay(day: DayOfWeek) = state.update { it.copy(weekStartDay = day) }
    override suspend fun setWeights(weights: SolverWeights) = state.update { it.copy(weights = weights) }
    override suspend fun setLanguage(language: AppLanguage) = state.update { it.copy(language = language) }
    override suspend fun setPlanMode(mode: com.abdelrahmanashraf.horizonplan.domain.model.PlanMode) = state.update { it.copy(planMode = mode) }
    override suspend fun setThemeMode(mode: com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode) = state.update { it.copy(themeMode = mode) }
    override suspend fun setPhone(phone: com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings) = state.update { it.copy(phone = phone) }
    override suspend fun setSplitMinPiece(minutes: Int) = state.update { it.copy(splitMinPiece = minutes) }
    override suspend fun markSeeded() = state.update { it.copy(isSeeded = true) }
    override suspend fun markOnboarded() = state.update { it.copy(isOnboarded = true) }
    override suspend fun restartOnboarding() = state.update { it.copy(isOnboarded = false) }
    override suspend fun markDemoRemoved() = state.update { it.copy(isDemoRemoved = true) }
    override suspend fun setPrayer(settings: com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings) = state.update { it.copy(prayer = settings) }
    override suspend fun setUseCalendar(on: Boolean) = state.update { it.copy(useCalendar = on) }
}

class FakeTaskRepository : TaskRepository {
    val tasks = MutableStateFlow<List<Task>>(emptyList())
    private var nextId = 1L
    override fun observeTasks(): Flow<List<Task>> = tasks
    override suspend fun save(task: Task): Long {
        val id = if (task.id == 0L) nextId++ else task.id
        tasks.update { list -> list.filterNot { it.id == id } + task.copy(id = id) }
        return id
    }
    override suspend fun delete(taskId: Long): com.abdelrahmanashraf.horizonplan.domain.repository.Undo {
        val removed = tasks.value.filter { it.id == taskId }
        tasks.update { list -> list.filterNot { it.id == taskId } }
        return { tasks.update { it + removed } }
    }
}

class FakeLearningRepository : LearningRepository {
    val goals = MutableStateFlow<List<LearningGoal>>(emptyList())
    private var nextId = 1L
    override fun observeGoals(): Flow<List<LearningGoal>> = goals
    override suspend fun save(goal: LearningGoal): Long {
        val id = if (goal.id == 0L) nextId++ else goal.id
        goals.update { list -> list.filterNot { it.id == id } + goal.copy(id = id) }
        return id
    }
    override suspend fun delete(goalId: Long): com.abdelrahmanashraf.horizonplan.domain.repository.Undo {
        val removed = goals.value.filter { it.id == goalId }
        goals.update { list -> list.filterNot { it.id == goalId } }
        return { goals.update { it + removed } }
    }
}

class FakeAnchorRepository(initial: List<Anchor> = emptyList()) : AnchorRepository {
    val anchors = MutableStateFlow(initial)
    override fun observeAnchors(): Flow<List<Anchor>> = anchors
    override fun observePlanningAnchors(): Flow<List<Anchor>> = anchors
    override suspend fun save(anchor: Anchor): Long {
        val id = if (anchor.id == 0L) (anchors.value.maxOfOrNull { it.id } ?: 0) + 1 else anchor.id
        anchors.update { list -> list.filterNot { it.id == id } + anchor.copy(id = id) }
        return id
    }
    override suspend fun delete(anchorId: Long) = anchors.update { list -> list.filterNot { it.id == anchorId } }
}

/** Records calls; blocks are held in memory. */
class FakeScheduleRepository : ScheduleRepository {
    val blocks = MutableStateFlow<List<ScheduledBlock>>(emptyList())
    val lastPlan = MutableStateFlow<PlanDiagnostics?>(null)
    val calls = mutableListOf<String>()
    var nextDiagnostics = PlanDiagnostics(1L, 0, 60, 600, 0, 60, emptyList(), 3)
    var failWith: Exception? = null
    var quick: List<QuickOption> = emptyList()
    /** Lets a test lay out blocks when planning runs. */
    var onPlanWeek: suspend () -> Unit = {}

    override fun observeDay(day: LocalDate): Flow<List<ScheduledBlock>> =
        blocks.map { list -> list.filter { it.epochDay == day.toEpochDay() } }
    override fun observeRange(from: LocalDate, toInclusive: LocalDate): Flow<List<ScheduledBlock>> =
        blocks.map { list -> list.filter { it.epochDay in from.toEpochDay()..toInclusive.toEpochDay() } }
    override fun observeLastPlan(): Flow<PlanDiagnostics?> = lastPlan

    override suspend fun planWeek(): PlanDiagnostics {
        calls += "planWeek"
        failWith?.let { throw it }
        onPlanWeek()
        lastPlan.value = nextDiagnostics
        return nextDiagnostics
    }
    override suspend fun reoptimizeDay(day: LocalDate): PlanDiagnostics {
        calls += "reoptimize:$day"
        failWith?.let { throw it }
        return nextDiagnostics
    }
    override suspend fun completeBlock(blockId: Long, actualMinutes: Int?) { calls += "complete:$blockId" }
    var freeToday = 24 * 60
    override suspend fun freeMinutesToday(): Int = freeToday
    override suspend fun completeTask(taskId: Long, actualMinutes: Int) { calls += "completeTask:$taskId:$actualMinutes" }
    override suspend fun setPinned(blockId: Long, pinned: Boolean) { calls += "pin:$blockId:$pinned" }
    override suspend fun shiftBlock(blockId: Long, newStartMinute: Int) { calls += "shift:$blockId:$newStartMinute" }
    override suspend fun quickOptions(windowMinutes: Int): List<QuickOption> {
        calls += "quick:$windowMinutes"
        return quick.filter { it.minutes <= windowMinutes }
    }
    override suspend fun applyQuickOption(option: QuickOption) { calls += "apply:${option.key}" }
    override suspend fun rollOverIfNeeded() { calls += "rollover" }

    suspend fun awaitBlocks() = blocks.first()
}

class FakePhoneUsageRepository(
    var access: Boolean = true,
    initial: List<com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSession> = emptyList(),
) : com.abdelrahmanashraf.horizonplan.domain.repository.PhoneUsageRepository {
    val sessions = kotlinx.coroutines.flow.MutableStateFlow(initial)
    var syncs = 0
    override fun hasAccess() = access
    override fun observeSessions(from: java.time.LocalDate, toInclusive: java.time.LocalDate) =
        sessions.map { list -> list.filter { it.epochDay in from.toEpochDay()..toInclusive.toEpochDay() } }
    override suspend fun sync(checkPlan: Boolean) {
        syncs++
    }
    override fun appName(packageName: String) = packageName.substringAfterLast('.')
}


/** In-memory correction log for tests. */
class FakeCorrectionLog : com.abdelrahmanashraf.horizonplan.domain.voice.CorrectionLog {
    val records = mutableListOf<Triple<String, com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType, com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType>>()
    override suspend fun record(sentence: String, understood: com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType, corrected: com.abdelrahmanashraf.horizonplan.domain.voice.VoiceItemType) {
        records += Triple(sentence, understood, corrected)
    }
    override suspend fun count() = records.size
    override suspend fun export() = records.joinToString("\n") { it.first }
}
