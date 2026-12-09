package com.abdelrahmanashraf.horizonplan.domain.model

import java.time.DayOfWeek
import java.time.LocalDate

/** Work category. [nativeId] is the integer passed to the C++ solver. */
enum class Category(val nativeId: Int) {
    CODE(0), STUDY(1), WRITING(2), ADMIN(3), ERRAND(4), LEARNING(5);

    companion object {
        /** Categories a user can pick for a task (LEARNING is reserved for goal sessions). */
        val taskCategories = listOf(CODE, STUDY, WRITING, ADMIN, ERRAND)
    }
}

object CognitiveLoad {
    const val LOW = 1
    const val MEDIUM = 2
    const val HIGH = 3
}

data class Task(
    val id: Long = 0,
    val title: String,
    val durationMinutes: Int,
    val remainingMinutes: Int = durationMinutes,
    val deadlineEpochDay: Long,
    val priority: Int,
    val cognitiveLoad: Int,
    val category: Category,
    val isCompleted: Boolean = false,
    val isPinned: Boolean = false,
    val pinnedStartMinute: Int? = null,
    val pinnedEpochDay: Long? = null,
    val createdAtMillis: Long = 0,
    /** The planner may split this task into pieces to use free gaps (e.g. 40 min now + 50 min later). */
    val allowSplit: Boolean = true,
    /** What you said when this task was added by voice ("You said" in the editor). */
    val voiceNote: String? = null,
)

enum class AnchorKind { WORK, SLEEP, MEAL, MEETING, COMMUTE, OTHER, PRAYER }

/**
 * A fixed block. [endMinute] <= [startMinute] means it crosses midnight (e.g. sleep 23:00-07:00);
 * the part after midnight belongs to the next day. [dayMask] bit 0 = Monday ... bit 6 = Sunday.
 * A non-null [specificEpochDay] makes it a one-off anchor on that date (mask is ignored).
 */
data class Anchor(
    val id: Long = 0,
    val title: String,
    val kind: AnchorKind,
    val startMinute: Int,
    val endMinute: Int,
    val dayMask: Int = ALL_DAYS,
    val specificEpochDay: Long? = null,
    val isActive: Boolean = true,
) {
    val crossesMidnight: Boolean get() = endMinute <= startMinute

    fun occursOn(date: LocalDate): Boolean {
        if (!isActive) return false
        specificEpochDay?.let { return it == date.toEpochDay() }
        return dayMask and maskOf(date.dayOfWeek) != 0
    }

    companion object {
        const val ALL_DAYS = 0b1111111
        fun maskOf(day: DayOfWeek): Int = 1 shl (day.value - 1)
        fun maskOf(vararg days: DayOfWeek): Int = days.fold(0) { acc, d -> acc or maskOf(d) }
    }
}

data class LearningModule(
    val id: Long = 0,
    val goalId: Long = 0,
    val title: String,
    val orderIndex: Int,
    val totalMinutes: Int,
    val completedMinutes: Int = 0,
    val prerequisiteModuleId: Long? = null,
) {
    val remainingMinutes: Int get() = (totalMinutes - completedMinutes).coerceAtLeast(0)
    val isComplete: Boolean get() = remainingMinutes == 0

    companion object {
        /** Used by editors before ids exist: "requires the module right before me in the list". */
        const val PREVIOUS_MODULE = -1L
    }
}

data class LearningGoal(
    val id: Long = 0,
    val skillName: String,
    val weeklyTargetMinutes: Int,
    val preferredSessionMinutes: Int,
    val priority: Int = 3,
    val cognitiveLoad: Int = CognitiveLoad.HIGH,
    /** Minutes completed in the calendar week that starts on [weekStartEpochDay]. */
    val completedMinutesThisWeek: Int = 0,
    val weekStartEpochDay: Long = 0,
    val modules: List<LearningModule> = emptyList(),
) {
    /** Progress for the week starting at [currentWeekStart]; stale weeks count as zero. */
    fun completedIn(currentWeekStart: Long): Int =
        if (weekStartEpochDay == currentWeekStart) completedMinutesThisWeek else 0
}

enum class BlockType { TASK, LEARNING, BREAK }
enum class BlockStatus { PLANNED, DONE, MISSED }

data class ScheduledBlock(
    val id: Long = 0,
    val epochDay: Long,
    val startMinute: Int,
    val durationMinutes: Int,
    val type: BlockType,
    val title: String,
    val category: Category,
    val cognitiveLoad: Int,
    val priority: Int,
    val status: BlockStatus = BlockStatus.PLANNED,
    val isPinned: Boolean = false,
    /** Stable identity of the planned work piece, e.g. "T12#0" or "L4#2"; used for warm starts. */
    val itemKey: String,
    val taskId: Long? = null,
    val goalId: Long? = null,
    val moduleId: Long? = null,
    /** Done work only: minutes it really took (from the planned start to the Done tap). */
    val actualMinutes: Int? = null,
    /** Done work only: minutes that were planned, when the block was cut short on the timeline. */
    val plannedMinutes: Int? = null,
) {
    val endMinute: Int get() = startMinute + durationMinutes
    /** What was planned for this block, even after it was cut to the real time. */
    val plannedOrDuration: Int get() = plannedMinutes ?: durationMinutes
}

enum class EnergyPreset { MORNING_LARK, NIGHT_OWL, CUSTOM }

data class EnergyProfile(
    val hourly: List<Int>,
    val preset: EnergyPreset,
) {
    init {
        require(hourly.size == 24) { "energy curve needs 24 values" }
    }

    fun at(minuteOfDay: Int): Int = hourly[(minuteOfDay / 60).coerceIn(0, 23)]

    companion object {
        val MORNING_LARK = EnergyProfile(
            listOf(1, 1, 1, 1, 1, 2, 4, 6, 8, 9, 9, 9, 7, 5, 3, 3, 5, 6, 6, 5, 4, 3, 2, 1),
            EnergyPreset.MORNING_LARK,
        )
        val NIGHT_OWL = EnergyProfile(
            listOf(5, 3, 2, 1, 1, 1, 1, 2, 3, 4, 5, 6, 6, 5, 4, 5, 6, 7, 8, 9, 9, 9, 8, 7),
            EnergyPreset.NIGHT_OWL,
        )
        fun forPreset(preset: EnergyPreset, custom: List<Int>): EnergyProfile = when (preset) {
            EnergyPreset.MORNING_LARK -> MORNING_LARK
            EnergyPreset.NIGHT_OWL -> NIGHT_OWL
            EnergyPreset.CUSTOM -> EnergyProfile(custom, EnergyPreset.CUSTOM)
        }
    }
}

/** Objective weights. Defaults are tuned; exposed only on the Advanced settings screen. */
data class SolverWeights(
    val priority: Int = 10,
    val learning: Int = 8,
    val variance: Int = 60,
    val energy: Int = 3,
    val context: Int = 12,
    val stability: Int = 2,
    val urgency: Int = 2,
)

enum class AppLanguage(val tag: String) { SYSTEM(""), ENGLISH("en"), ARABIC("ar") }

enum class PlanMode { FAST, BEST }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class UserSettings(
    val planMode: PlanMode = PlanMode.FAST,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Smallest piece when splitting work to fill gaps; 0 turns splitting off everywhere. */
    val splitMinPiece: Int = 20,
    val phone: com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings = com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings(),
    val energy: EnergyProfile = EnergyProfile.MORNING_LARK,
    val customCurve: List<Int> = EnergyProfile.MORNING_LARK.hourly,
    val highLoadCapMinutes: Int = 240,
    val breakAfterMinutes: Int = 90,
    val breakLengthMinutes: Int = 10,
    /** First day of the calendar week used for weekly learning progress. */
    val weekStartDay: DayOfWeek = DayOfWeek.SATURDAY,
    val weights: SolverWeights = SolverWeights(),
    val language: AppLanguage = AppLanguage.SYSTEM,
    val isSeeded: Boolean = false,
    val isOnboarded: Boolean = false,
    val isDemoRemoved: Boolean = false,
    val prayer: com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings = com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings(),
    /** Read the phone's calendar events as fixed blocks (read-only, never written back). */
    val useCalendar: Boolean = false,
)

enum class DeferStatus { DEFERRED, DEADLINE_CONFLICT }

enum class DeferReason(val code: Int) {
    NONE(0), OVER_CAPACITY(1), HIGH_LOAD_CAP(2), PREREQ_UNMET(3), WINDOW_EMPTY(4), TOO_LARGE(5), NO_GAP(6);

    companion object {
        fun fromCode(code: Int): DeferReason = entries.firstOrNull { it.code == code } ?: NONE
    }
}

data class DeferredItem(
    val title: String,
    val minutes: Int,
    val priority: Int,
    val status: DeferStatus,
    val reason: DeferReason,
)

/** Result banner data for the last "Plan My Week" / re-optimisation run. */
data class PlanDiagnostics(
    val runAtMillis: Long,
    val startEpochDay: Long,
    val totalDemandMinutes: Int,
    val totalCapacityMinutes: Int,
    val overCapacityMinutes: Int,
    val scheduledMinutes: Int,
    val deferred: List<DeferredItem>,
    val solveMillis: Long,
) {
    val isFeasible: Boolean get() = deferred.isEmpty()
}
