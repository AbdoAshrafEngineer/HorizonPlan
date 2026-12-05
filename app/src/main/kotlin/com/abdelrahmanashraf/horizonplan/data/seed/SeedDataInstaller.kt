package com.abdelrahmanashraf.horizonplan.data.seed

import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.LearningRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.TaskRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * First launch installs only a default sleep anchor (so nothing is planned at night).
 * Earlier builds shipped demo data; [removeLegacyDemoData] deletes exactly those demo
 * items once, leaving anything the user created.
 */
@Singleton
class SeedDataInstaller @Inject constructor(
    private val tasks: TaskRepository,
    private val anchors: AnchorRepository,
    private val learning: LearningRepository,
    private val settings: SettingsRepository,
) {
    suspend fun installDefaultsIfNeeded() {
        if (settings.current().isSeeded) return
        anchors.save(Anchor(title = "Sleep", kind = AnchorKind.SLEEP, startMinute = 23 * 60 + 30, endMinute = 7 * 60))
        settings.markSeeded()
        settings.markDemoRemoved() // fresh installs never had demo data
    }

    /** @return true if demo items were found and deleted. */
    suspend fun removeLegacyDemoData(): Boolean {
        val current = settings.current()
        if (!current.isSeeded || current.isDemoRemoved) return false
        var removed = false
        tasks.observeTasks().first().filter { it.title in DEMO_TASKS }.forEach {
            tasks.delete(it.id)
            removed = true
        }
        learning.observeGoals().first().filter { it.skillName in DEMO_GOALS }.forEach {
            learning.delete(it.id)
            removed = true
        }
        anchors.observeAnchors().first().filter { it.title in DEMO_ANCHORS }.forEach {
            anchors.delete(it.id)
            removed = true
        }
        settings.markDemoRemoved()
        return removed
    }

    private companion object {
        val DEMO_TASKS = setOf(
            "Fix checkout crash in payment module", "Write client proposal draft", "Review pull requests",
            "Prepare sprint demo slides", "Reply to client emails", "Submit expense report",
            "Refactor reporting queries", "Grocery run", "Read OR paper on scheduling",
            "Pay electricity bill", "Blog post outline",
        )
        val DEMO_GOALS = setOf("Kotlin Coroutines", "Operations Research", "Arabic calligraphy")
        // "Sleep" is kept on purpose as a sensible default.
        val DEMO_ANCHORS = setOf(
            "Breakfast", "Commute", "Team stand-up", "Lunch", "Client calls", "Family dinner",
            "Friday prayer & family", "Gym",
        )
    }
}
