package com.abdelrahmanashraf.horizonplan.data

import com.abdelrahmanashraf.horizonplan.data.seed.SeedDataInstaller
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs on every app start / return to foreground: installs defaults once, then rolls the
 * horizon forward (missed blocks -> MISSED, automatic replan when the day changed).
 */
@Singleton
class AppInitializer @Inject constructor(
    private val seed: SeedDataInstaller,
    private val schedule: ScheduleRepository,
    private val phone: com.abdelrahmanashraf.horizonplan.domain.repository.PhoneUsageRepository,
    private val settings: com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository,
) {
    suspend fun onAppStart() {
        seed.installDefaultsIfNeeded()
        val demoRemoved = seed.removeLegacyDemoData()
        if (demoRemoved) schedule.planWeek() else schedule.rollOverIfNeeded()
        val phoneSettings = settings.current().phone
        if (phoneSettings.enabled) phone.sync(checkPlan = phoneSettings.checkPlan)
    }
}
