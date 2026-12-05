package com.abdelrahmanashraf.horizonplan.data.seed

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.Category
import com.abdelrahmanashraf.horizonplan.domain.model.CognitiveLoad
import com.abdelrahmanashraf.horizonplan.domain.model.LearningGoal
import com.abdelrahmanashraf.horizonplan.domain.model.LearningModule
import com.abdelrahmanashraf.horizonplan.domain.model.Task
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TimeProvider
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import javax.inject.Inject
import javax.inject.Singleton

/** Realistic demo data on first launch so optimisation can be tried immediately. */
@Singleton
class SeedDataInstaller @Inject constructor(
    private val tasks: TaskRepository,
    private val anchors: AnchorRepository,
    private val learning: LearningRepository,
    private val settings: SettingsRepository,
    private val time: TimeProvider,
) {
    suspend fun seedIfNeeded(): Boolean {
        if (settings.current().isSeeded) return false
        val today = time.today().toEpochDay()
        val workWeek = Anchor.maskOf(SUNDAY, MONDAY, TUESDAY, WEDNESDAY, THURSDAY)

        listOf(
            Anchor(title = "Sleep", kind = AnchorKind.SLEEP, startMinute = 23 * 60 + 30, endMinute = 7 * 60),
            Anchor(title = "Breakfast", kind = AnchorKind.MEAL, startMinute = 7 * 60, endMinute = 7 * 60 + 30),
            Anchor(title = "Commute", kind = AnchorKind.COMMUTE, startMinute = 8 * 60 + 15, endMinute = 8 * 60 + 45, dayMask = workWeek),
            Anchor(title = "Team stand-up", kind = AnchorKind.MEETING, startMinute = 10 * 60, endMinute = 10 * 60 + 15, dayMask = workWeek),
            Anchor(title = "Lunch", kind = AnchorKind.MEAL, startMinute = 13 * 60, endMinute = 13 * 60 + 45),
            Anchor(title = "Client calls", kind = AnchorKind.WORK, startMinute = 15 * 60, endMinute = 17 * 60, dayMask = workWeek),
            Anchor(title = "Family dinner", kind = AnchorKind.MEAL, startMinute = 19 * 60 + 30, endMinute = 20 * 60 + 30),
            Anchor(title = "Friday prayer & family", kind = AnchorKind.OTHER, startMinute = 11 * 60 + 30, endMinute = 15 * 60, dayMask = Anchor.maskOf(FRIDAY)),
            Anchor(title = "Gym", kind = AnchorKind.OTHER, startMinute = 18 * 60, endMinute = 19 * 60, dayMask = Anchor.maskOf(SATURDAY, MONDAY, WEDNESDAY)),
        ).forEach { anchors.save(it) }

        fun task(title: String, minutes: Int, dueInDays: Long, priority: Int, load: Int, category: Category) =
            Task(
                title = title, durationMinutes = minutes, deadlineEpochDay = today + dueInDays,
                priority = priority, cognitiveLoad = load, category = category,
            )

        listOf(
            task("Fix checkout crash in payment module", 150, 1, 5, CognitiveLoad.HIGH, Category.CODE),
            task("Write client proposal draft", 90, 2, 4, CognitiveLoad.HIGH, Category.WRITING),
            task("Review pull requests", 45, 1, 3, CognitiveLoad.MEDIUM, Category.CODE),
            task("Prepare sprint demo slides", 60, 3, 4, CognitiveLoad.MEDIUM, Category.WRITING),
            task("Reply to client emails", 30, 0, 3, CognitiveLoad.LOW, Category.ADMIN),
            task("Submit expense report", 15, 4, 2, CognitiveLoad.LOW, Category.ADMIN),
            task("Refactor reporting queries", 120, 6, 3, CognitiveLoad.HIGH, Category.CODE),
            task("Grocery run", 45, 2, 2, CognitiveLoad.LOW, Category.ERRAND),
            task("Read OR paper on scheduling", 60, 5, 2, CognitiveLoad.MEDIUM, Category.STUDY),
            task("Pay electricity bill", 15, 3, 3, CognitiveLoad.LOW, Category.ERRAND),
            task("Blog post outline", 45, 8, 2, CognitiveLoad.MEDIUM, Category.WRITING),
        ).forEach { tasks.save(it) }

        learning.save(
            LearningGoal(
                skillName = "Kotlin Coroutines",
                weeklyTargetMinutes = 180,
                preferredSessionMinutes = 45,
                priority = 4,
                cognitiveLoad = CognitiveLoad.HIGH,
                modules = listOf(
                    LearningModule(title = "Structured concurrency", orderIndex = 0, totalMinutes = 90),
                    LearningModule(title = "Flow & operators", orderIndex = 1, totalMinutes = 135, prerequisiteModuleId = LearningModule.PREVIOUS_MODULE),
                    LearningModule(title = "Testing coroutines", orderIndex = 2, totalMinutes = 90, prerequisiteModuleId = LearningModule.PREVIOUS_MODULE),
                ),
            ),
        )
        learning.save(
            LearningGoal(
                skillName = "Operations Research",
                weeklyTargetMinutes = 120,
                preferredSessionMinutes = 30,
                priority = 3,
                cognitiveLoad = CognitiveLoad.HIGH,
                modules = listOf(
                    LearningModule(title = "Linear programming", orderIndex = 0, totalMinutes = 120),
                    LearningModule(title = "Mixed-integer models", orderIndex = 1, totalMinutes = 120, prerequisiteModuleId = LearningModule.PREVIOUS_MODULE),
                    LearningModule(title = "CP-SAT scheduling", orderIndex = 2, totalMinutes = 90, prerequisiteModuleId = LearningModule.PREVIOUS_MODULE),
                ),
            ),
        )
        learning.save(
            LearningGoal(
                skillName = "Arabic calligraphy",
                weeklyTargetMinutes = 90,
                preferredSessionMinutes = 30,
                priority = 2,
                cognitiveLoad = CognitiveLoad.MEDIUM,
                modules = listOf(
                    LearningModule(title = "Ruq'ah basics", orderIndex = 0, totalMinutes = 180),
                ),
            ),
        )
        settings.markSeeded()
        return true
    }
}
