package com.abdelrahmanashraf.horizonplan.domain.repository

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyPreset
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.PlanDiagnostics
import com.abdelrahmanashraf.horizonplan.domain.model.ScheduledBlock
import com.abdelrahmanashraf.horizonplan.domain.model.SolverWeights
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.model.UserSettings
import com.abdelrahmanashraf.horizonplan.domain.planning.QuickOption
import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

interface TaskRepository {
    fun observeTasks(): Flow<List<Task>>
    suspend fun save(task: Task): Long
    /** Deletes the task and all of its time, done and missed included (gone from Insights and the calendar). Returns Undo. */
    suspend fun delete(taskId: Long): Undo
}

/** Puts back what a delete removed. */
typealias Undo = suspend () -> Unit

interface LearningRepository {
    fun observeGoals(): Flow<List<LearningGoal>>
    /** Saves the goal and replaces its module list (modules keep ids when present). */
    suspend fun save(goal: LearningGoal): Long
    /** Deletes the goal, its lessons and all their sessions, done and missed included. Returns Undo. */
    suspend fun delete(goalId: Long): Undo
}

interface AnchorRepository {
    fun observeAnchors(): Flow<List<Anchor>>
    /** What planning must avoid: your anchors plus phone-calendar events when that is on. */
    fun observePlanningAnchors(): Flow<List<Anchor>>
    suspend fun save(anchor: Anchor): Long
    suspend fun delete(anchorId: Long)
}

/** Phone screen time, read offline from Android's usage statistics. */
interface PhoneUsageRepository {
    /** True when the user allowed "usage access" for this app. */
    fun hasAccess(): Boolean
    fun observeSessions(from: LocalDate, toInclusive: LocalDate): Flow<List<com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSession>>
    /** Pulls new usage from the system; when [checkPlan] marks passed blocks lost to the phone as missed. */
    suspend fun sync(checkPlan: Boolean)
    /** Human-readable app name (falls back to the package name for removed apps). */
    fun appName(packageName: String): String
}

interface SettingsRepository {
    val settings: Flow<UserSettings>
    suspend fun current(): UserSettings
    suspend fun setEnergyPreset(preset: EnergyPreset)
    suspend fun setCustomCurve(curve: List<Int>)
    suspend fun setHighLoadCap(minutes: Int)
    suspend fun setBreakRule(afterMinutes: Int, lengthMinutes: Int)
    suspend fun setWeekStartDay(day: DayOfWeek)
    suspend fun setWeights(weights: SolverWeights)
    suspend fun setLanguage(language: AppLanguage)
    suspend fun setPlanMode(mode: com.abdelrahmanashraf.horizonplan.domain.model.PlanMode)
    suspend fun setThemeMode(mode: com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode)
    suspend fun setPhone(phone: com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings)
    suspend fun setSplitMinPiece(minutes: Int)
    suspend fun setUseCalendar(on: Boolean)
    suspend fun markSeeded()
    suspend fun markOnboarded()
    /** Shows the setup guide again (Settings → Setup guide). */
    suspend fun restartOnboarding()
    suspend fun markDemoRemoved()
    suspend fun setPrayer(settings: com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings)
}

interface ScheduleRepository {
    fun observeDay(day: LocalDate): Flow<List<ScheduledBlock>>
    fun observeRange(from: LocalDate, toInclusive: LocalDate): Flow<List<ScheduledBlock>>
    fun observeLastPlan(): Flow<PlanDiagnostics?>

    /** Tier 1 + tier 2 over the rolling 7-day horizon. */
    suspend fun planWeek(): PlanDiagnostics
    /** Warm-start re-optimisation of one day (today: from now onward). */
    suspend fun reoptimizeDay(day: LocalDate): PlanDiagnostics
    /** Marks work done. [actualMinutes] is what the user said it took; null works it out from the time of the tap. */
    suspend fun completeBlock(blockId: Long, actualMinutes: Int? = null)
    /**
     * A new or changed anchor covers planned work: move it right after the anchor (later work slides along),
     * split work in progress, keep pinned work and report it. Returns what happened.
     */
    suspend fun makeRoomForAnchor(anchorId: Long): AnchorRoom = AnchorRoom("", 0, emptyList())

    /**
     * Moves one planned block to another day (today .. the last planned day); the planner picks its time there.
     * When that day is after the task's deadline, the deadline moves too.
     */
    suspend fun moveToDay(blockId: Long, date: LocalDate): MoveResult = MoveResult(date, null)

    /**
     * Splits a planned block: the first part stays (same start), [moveMinutes] go to [date] (same day allowed),
     * where the planner picks the time. Parts are at least 15 minutes and are locked.
     */
    suspend fun splitBlock(blockId: Long, moveMinutes: Int, date: LocalDate): MoveResult = MoveResult(date, null)

    /** Ticked off in the task list: all its remaining work counts as done now and took [actualMinutes]. */
    suspend fun completeTask(taskId: Long, actualMinutes: Int) {}

    /** Minutes left today that nothing uses yet. */
    suspend fun freeMinutesToday(): Int = 24 * 60

    /** Done -> not done: its work goes back to the plan (missed if its time has passed). */
    suspend fun undoDone(blockId: Long) {}

    /** Removes one block from its day. A done block gives its work back to the task or lesson. */
    suspend fun deleteBlock(blockId: Long) {}

    /** Corrects done work: when it started and how long it really took. */
    suspend fun editDone(blockId: Long, startMinute: Int, actualMinutes: Int) {}

    /** Records work done on [date] that was never planned: on an existing task ([taskId]) or a new finished one ([title]). */
    suspend fun logWork(
        date: java.time.LocalDate, startMinute: Int, minutes: Int, taskId: Long?, title: String,
        category: com.abdelrahmanashraf.horizonplan.domain.model.Category,
    ) {}

    /** Real time / planned time per category over the last 30 days (only categories with enough done work). */
    suspend fun paceByCategory(): Map<com.abdelrahmanashraf.horizonplan.domain.model.Category, Double> = emptyMap()
    suspend fun setPinned(blockId: Long, pinned: Boolean)
    suspend fun shiftBlock(blockId: Long, newStartMinute: Int)
    suspend fun quickOptions(windowMinutes: Int): List<QuickOption>
    suspend fun applyQuickOption(option: QuickOption)
    /** Day-boundary housekeeping: marks stale blocks missed; replans if the horizon moved. */
    suspend fun rollOverIfNeeded()
}

/** Clock abstraction so planning and tests do not depend on the wall clock. */
interface TimeProvider {
    fun today(): LocalDate
    fun nowMinute(): Int
    fun millis(): Long
}

/** What happened to planned work when an anchor was added: how many items moved and which pinned ones it covers. */
data class AnchorRoom(val anchorTitle: String, val moved: Int, val pinnedClashes: List<String>)

/** Where moved work landed ([day] is null when nothing was free) and the task's new deadline when it moved along. */
data class MoveResult(val day: LocalDate?, val newDeadline: LocalDate?)
