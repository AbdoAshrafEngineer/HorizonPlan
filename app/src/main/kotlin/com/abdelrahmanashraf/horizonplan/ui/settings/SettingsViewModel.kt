package com.abdelrahmanashraf.horizonplan.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdelrahmanashraf.horizonplan.domain.model.Anchor
import com.abdelrahmanashraf.horizonplan.domain.model.AnchorKind
import com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyPreset
import com.abdelrahmanashraf.horizonplan.domain.model.SolverWeights
import com.abdelrahmanashraf.horizonplan.domain.model.UserSettings
import com.abdelrahmanashraf.horizonplan.domain.prayer.Cities
import com.abdelrahmanashraf.horizonplan.domain.prayer.City
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerLocation
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings
import com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.ScheduleRepository
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.DayOfWeek
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AnchorDraft(
    val id: Long = 0,
    val title: String = "",
    val kind: AnchorKind = AnchorKind.WORK,
    val startMinute: Int = 9 * 60,
    val endMinute: Int = 17 * 60,
    val dayMask: Int = Anchor.ALL_DAYS,
    val isActive: Boolean = true,
    /** Set for a one-time anchor ("dentist on Monday"); [dayMask] is then ignored. */
    val date: java.time.LocalDate? = null,
) {
    val isValid: Boolean get() = title.isNotBlank() && (date != null || dayMask != 0) && startMinute != endMinute
}

data class SettingsUiState(
    val settings: UserSettings = UserSettings(),
    val anchors: List<Anchor> = emptyList(),
    val anchorDraft: AnchorDraft? = null,
    val isBusy: Boolean = false,
    /** What a newly saved anchor moved (shown once as a short note). */
    val anchorRoom: com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRoom? = null,
)

private data class SettingsLocal(
    val anchorDraft: AnchorDraft? = null,
    val isBusy: Boolean = false,
    val anchorRoom: com.abdelrahmanashraf.horizonplan.domain.repository.AnchorRoom? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val anchorRepository: AnchorRepository,
    private val schedule: ScheduleRepository,
    private val phoneUsage: com.abdelrahmanashraf.horizonplan.domain.repository.PhoneUsageRepository,
) : ViewModel() {

    /** Re-checked when Settings resumes (the user may come back from the usage-access page). */
    val phoneAccess = MutableStateFlow(phoneUsage.hasAccess())

    fun refreshPhoneAccess() {
        phoneAccess.value = phoneUsage.hasAccess()
        viewModelScope.launch {
            val phone = settingsRepository.current().phone
            if (phone.enabled) runCatching { phoneUsage.sync(phone.checkPlan) }
        }
    }

    fun setUseCalendar(on: Boolean) = persistAndReplan { settingsRepository.setUseCalendar(on) }

    fun setPhone(phone: com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings) = viewModelScope.launch {
        settingsRepository.setPhone(phone)
        phoneAccess.value = phoneUsage.hasAccess()
        if (phone.enabled) runCatching { phoneUsage.sync(phone.checkPlan) }
    }

    private val local = MutableStateFlow(SettingsLocal())

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        anchorRepository.observeAnchors(),
        local,
    ) { s, a, l -> SettingsUiState(s, a, l.anchorDraft, l.isBusy, l.anchorRoom) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setPreset(preset: EnergyPreset) = persistAndReplan {
        if (preset == EnergyPreset.CUSTOM) {
            settingsRepository.setCustomCurve(uiState.value.settings.energy.hourly)
        } else {
            settingsRepository.setEnergyPreset(preset)
        }
    }

    /** Called when a drag on the energy editor ends; the whole curve becomes "custom". */
    fun setCurve(curve: List<Int>) = persistAndReplan { settingsRepository.setCustomCurve(curve) }

    fun setHighLoadCap(minutes: Int) = persistAndReplan { settingsRepository.setHighLoadCap(minutes) }

    fun setBreakRule(after: Int, length: Int) = persistAndReplan { settingsRepository.setBreakRule(after, length) }

    fun setWeekStart(day: DayOfWeek) = persistAndReplan { settingsRepository.setWeekStartDay(day) }

    fun setWeights(weights: SolverWeights) = persistAndReplan { settingsRepository.setWeights(weights) }

    fun resetWeights() = setWeights(SolverWeights())

    fun replanNow() = persistAndReplan { }

    fun openSetupGuide() = viewModelScope.launch { settingsRepository.restartOnboarding() }

    fun setSplitMinPiece(minutes: Int) = persistAndReplan { settingsRepository.setSplitMinPiece(minutes) }

    fun setThemeMode(mode: com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode) = viewModelScope.launch { settingsRepository.setThemeMode(mode) }

    fun setPlanMode(mode: com.abdelrahmanashraf.horizonplan.domain.model.PlanMode) = persistAndReplan { settingsRepository.setPlanMode(mode) }

    /** The UI applies the locale through AppCompatDelegate; this only remembers the choice. */
    fun setLanguage(language: AppLanguage) = viewModelScope.launch { settingsRepository.setLanguage(language) }

    // ---------------------------------------------------------------- prayer times
    fun updatePrayer(transform: (PrayerSettings) -> PrayerSettings) = persistAndReplan {
        settingsRepository.setPrayer(transform(settingsRepository.current().prayer))
    }

    fun chooseCity(city: City) = updatePrayer { it.copy(enabled = true, location = city.toLocation()) }

    /** GPS fix: keep exact coordinates, take country (for the method) from the nearest known city. */
    fun useDeviceLocation(latitude: Double, longitude: Double) {
        val nearest = Cities.nearest(latitude, longitude)
        updatePrayer {
            it.copy(
                enabled = true,
                location = PrayerLocation(Cities.MY_LOCATION_ID, latitude, longitude, java.time.ZoneId.systemDefault().id, nearest.countryCode),
            )
        }
    }

    // ---------------------------------------------------------------- anchors
    fun newAnchor() = local.update { it.copy(anchorDraft = AnchorDraft()) }

    fun editAnchor(anchor: Anchor) = local.update {
        it.copy(anchorDraft = AnchorDraft(anchor.id, anchor.title, anchor.kind, anchor.startMinute, anchor.endMinute, anchor.dayMask, anchor.isActive, anchor.specificEpochDay?.let(java.time.LocalDate::ofEpochDay)))
    }

    fun updateAnchorDraft(transform: (AnchorDraft) -> AnchorDraft) =
        local.update { s -> s.copy(anchorDraft = s.anchorDraft?.let(transform)) }

    fun closeAnchorEditor() = local.update { it.copy(anchorDraft = null) }

    fun saveAnchor() {
        val d = local.value.anchorDraft ?: return
        if (!d.isValid) return
        local.update { it.copy(anchorDraft = null) }
        val anchor = Anchor(
            id = d.id, title = d.title.trim(), kind = d.kind, startMinute = d.startMinute,
            endMinute = d.endMinute, dayMask = d.dayMask, isActive = d.isActive,
            specificEpochDay = d.date?.toEpochDay(),
        )
        if (!d.isActive) {
            persistAndReplan { anchorRepository.save(anchor) }
            return
        }
        // Planned work it covers moves right after it; nothing else is reshuffled.
        viewModelScope.launch {
            local.update { it.copy(isBusy = true) }
            try {
                val saved = anchorRepository.save(anchor)
                val id = if (d.id != 0L) d.id else saved
                val room = schedule.makeRoomForAnchor(id)
                if (room.moved > 0 || room.pinnedClashes.isNotEmpty()) local.update { it.copy(anchorRoom = room) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                runCatching { schedule.planWeek() }
            } finally {
                local.update { it.copy(isBusy = false) }
            }
        }
    }

    fun anchorRoomShown() = local.update { it.copy(anchorRoom = null) }

    fun deleteAnchor(id: Long) {
        local.update { it.copy(anchorDraft = null) }
        persistAndReplan { anchorRepository.delete(id) }
    }

    private fun persistAndReplan(block: suspend () -> Unit) {
        viewModelScope.launch {
            local.update { it.copy(isBusy = true) }
            try {
                block()
                schedule.planWeek()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Settings are still saved; the next plan run will pick them up.
            } finally {
                local.update { it.copy(isBusy = false) }
            }
        }
    }
}
