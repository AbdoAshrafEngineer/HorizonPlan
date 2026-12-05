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
    suspend fun delete(taskId: Long)
}

interface LearningRepository {
    fun observeGoals(): Flow<List<LearningGoal>>
    /** Saves the goal and replaces its module list (modules keep ids when present). */
    suspend fun save(goal: LearningGoal): Long
    suspend fun delete(goalId: Long)
}

interface AnchorRepository {
    fun observeAnchors(): Flow<List<Anchor>>
    suspend fun save(anchor: Anchor): Long
    suspend fun delete(anchorId: Long)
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
    suspend fun markSeeded()
    suspend fun markOnboarded()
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
    suspend fun completeBlock(blockId: Long)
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
