package com.abdelrahmanashraf.horizonplan.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.abdelrahmanashraf.horizonplan.domain.model.AppLanguage
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyPreset
import com.abdelrahmanashraf.horizonplan.domain.model.EnergyProfile
import com.abdelrahmanashraf.horizonplan.domain.model.SolverWeights
import com.abdelrahmanashraf.horizonplan.domain.model.UserSettings
import com.abdelrahmanashraf.horizonplan.domain.prayer.PrayerSettings
import com.abdelrahmanashraf.horizonplan.domain.repository.SettingsRepository
import java.io.IOException
import java.time.DayOfWeek
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Energy profile, burnout cap, break rule, week start, solver weights and language in Preferences DataStore. */
@Singleton
class DataStoreSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {

    private object Keys {
        val PRESET = stringPreferencesKey("energy_preset")
        val CURVE = stringPreferencesKey("energy_custom_curve")
        val HIGH_CAP = intPreferencesKey("high_load_cap")
        val BREAK_AFTER = intPreferencesKey("break_after")
        val BREAK_LENGTH = intPreferencesKey("break_length")
        val WEEK_START = intPreferencesKey("week_start_day")
        val WEIGHTS = stringPreferencesKey("solver_weights")
        val LANGUAGE = stringPreferencesKey("language")
        val SEEDED = booleanPreferencesKey("seeded")
        val ONBOARDED = booleanPreferencesKey("onboarded")
        val DEMO_REMOVED = booleanPreferencesKey("demo_removed")
        val PLAN_MODE = stringPreferencesKey("plan_mode")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val PHONE_ENABLED = booleanPreferencesKey("phone_enabled")
        val SPLIT_MIN_PIECE = intPreferencesKey("split_min_piece")
        val PHONE_GOAL = intPreferencesKey("phone_goal")
        val PHONE_CHECK = booleanPreferencesKey("phone_check_plan")
        val PHONE_RECLAIM = booleanPreferencesKey("phone_reclaim")
        val PRAYER = stringPreferencesKey("prayer_settings")
        val USE_CALENDAR = booleanPreferencesKey("use_calendar")
    }

    override val settings: Flow<UserSettings> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(::toSettings)

    override suspend fun current(): UserSettings = settings.first()

    override suspend fun setUseCalendar(on: Boolean) {
        dataStore.edit { it[Keys.USE_CALENDAR] = on }
    }

    override suspend fun setEnergyPreset(preset: EnergyPreset) {
        dataStore.edit { it[Keys.PRESET] = preset.name }
    }

    override suspend fun setCustomCurve(curve: List<Int>) {
        require(curve.size == 24)
        dataStore.edit {
            it[Keys.CURVE] = curve.joinToString(",") { v -> v.coerceIn(1, 10).toString() }
            it[Keys.PRESET] = EnergyPreset.CUSTOM.name
        }
    }

    override suspend fun setHighLoadCap(minutes: Int) {
        dataStore.edit { it[Keys.HIGH_CAP] = minutes.coerceIn(30, 720) }
    }

    override suspend fun setBreakRule(afterMinutes: Int, lengthMinutes: Int) {
        dataStore.edit {
            it[Keys.BREAK_AFTER] = afterMinutes.coerceIn(30, 240)
            it[Keys.BREAK_LENGTH] = lengthMinutes.coerceIn(5, 60)
        }
    }

    override suspend fun setWeekStartDay(day: DayOfWeek) {
        dataStore.edit { it[Keys.WEEK_START] = day.value }
    }

    override suspend fun setWeights(weights: SolverWeights) {
        dataStore.edit {
            it[Keys.WEIGHTS] = with(weights) { listOf(priority, learning, variance, energy, context, stability, urgency) }
                .joinToString(",")
        }
    }

    override suspend fun setPlanMode(mode: com.abdelrahmanashraf.horizonplan.domain.model.PlanMode) {
        dataStore.edit { it[Keys.PLAN_MODE] = mode.name }
    }

    override suspend fun setThemeMode(mode: com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode) {
        dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    override suspend fun setPhone(phone: com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings) {
        dataStore.edit {
            it[Keys.PHONE_ENABLED] = phone.enabled
            it[Keys.PHONE_GOAL] = phone.dailyGoalMinutes.coerceIn(0, 24 * 60)
            it[Keys.PHONE_CHECK] = phone.checkPlan
            it[Keys.PHONE_RECLAIM] = phone.reclaim
        }
    }

    override suspend fun setSplitMinPiece(minutes: Int) {
        dataStore.edit { it[Keys.SPLIT_MIN_PIECE] = minutes.coerceIn(0, 60) }
    }

    override suspend fun setLanguage(language: AppLanguage) {
        dataStore.edit { it[Keys.LANGUAGE] = language.name }
    }

    override suspend fun markSeeded() {
        dataStore.edit { it[Keys.SEEDED] = true }
    }

    override suspend fun markOnboarded() {
        dataStore.edit { it[Keys.ONBOARDED] = true }
    }

    override suspend fun restartOnboarding() {
        dataStore.edit { it[Keys.ONBOARDED] = false }
    }

    override suspend fun setPrayer(settings: PrayerSettings) {
        dataStore.edit { it[Keys.PRAYER] = PrayerSettingsCodec.encode(settings) }
    }

    override suspend fun markDemoRemoved() {
        dataStore.edit { it[Keys.DEMO_REMOVED] = true }
    }

    private fun toSettings(p: Preferences): UserSettings {
        val defaults = UserSettings()
        val curve = p[Keys.CURVE]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
            ?.takeIf { it.size == 24 } ?: defaults.customCurve
        val preset = p[Keys.PRESET]?.let { runCatching { EnergyPreset.valueOf(it) }.getOrNull() }
            ?: defaults.energy.preset
        val weights = p[Keys.WEIGHTS]?.split(',')?.mapNotNull { it.toIntOrNull() }
            ?.takeIf { it.size == 7 }
            ?.let { SolverWeights(it[0], it[1], it[2], it[3], it[4], it[5], it[6]) }
            ?: defaults.weights
        return UserSettings(
            energy = EnergyProfile.forPreset(preset, curve),
            customCurve = curve,
            highLoadCapMinutes = p[Keys.HIGH_CAP] ?: defaults.highLoadCapMinutes,
            breakAfterMinutes = p[Keys.BREAK_AFTER] ?: defaults.breakAfterMinutes,
            breakLengthMinutes = p[Keys.BREAK_LENGTH] ?: defaults.breakLengthMinutes,
            weekStartDay = p[Keys.WEEK_START]?.let { DayOfWeek.of(it.coerceIn(1, 7)) } ?: defaults.weekStartDay,
            weights = weights,
            language = p[Keys.LANGUAGE]?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() } ?: defaults.language,
            planMode = p[Keys.PLAN_MODE]?.let { runCatching { com.abdelrahmanashraf.horizonplan.domain.model.PlanMode.valueOf(it) }.getOrNull() } ?: com.abdelrahmanashraf.horizonplan.domain.model.PlanMode.FAST,
            themeMode = p[Keys.THEME_MODE]?.let { runCatching { com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.valueOf(it) }.getOrNull() } ?: com.abdelrahmanashraf.horizonplan.domain.model.ThemeMode.SYSTEM,
            phone = com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings().let { d ->
                com.abdelrahmanashraf.horizonplan.domain.phone.PhoneSettings(
                    enabled = p[Keys.PHONE_ENABLED] ?: d.enabled,
                    dailyGoalMinutes = p[Keys.PHONE_GOAL] ?: d.dailyGoalMinutes,
                    checkPlan = p[Keys.PHONE_CHECK] ?: d.checkPlan,
                    reclaim = p[Keys.PHONE_RECLAIM] ?: d.reclaim,
                )
            },
            splitMinPiece = p[Keys.SPLIT_MIN_PIECE] ?: 20,
            isSeeded = p[Keys.SEEDED] ?: false,
            isOnboarded = p[Keys.ONBOARDED] ?: false,
            isDemoRemoved = p[Keys.DEMO_REMOVED] ?: false,
            prayer = p[Keys.PRAYER]?.let(PrayerSettingsCodec::decode) ?: PrayerSettings(),
            useCalendar = p[Keys.USE_CALENDAR] ?: false,
        )
    }
}
